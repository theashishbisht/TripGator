import CoreBluetooth
import Foundation
import TripGatorCore

/// Same states and wording as the Android app's `LinkState`.
enum LinkState: Equatable {
    case off, noPod, waiting, connecting, handshaking, enterPin, connected
    case problem(String)

    var label: String {
        switch self {
        case .off: return "Off"
        case .noPod: return "Not paired - pair your Pod first"
        case .waiting: return "Waiting for Pod (turn ignition on)"
        case .connecting: return "Connecting..."
        case .handshaking: return "Handshaking..."
        case .enterPin: return "Enter the PIN shown on the Pod"
        case .connected: return "Connected"
        case .problem(let why): return why
        }
    }
}

struct FrameLog: Identifiable {
    let id = UUID()
    let at: Date
    let outbound: Bool
    let hex: String
    var note: String = ""

    private static let clock: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "HH:mm:ss.SSS"
        return f
    }()

    var line: String {
        let parts = [Self.clock.string(from: at), outbound ? "→" : "←", hex, note].filter { !$0.isEmpty }
        return parts.joined(separator: " ")
    }
}

/// What we remember about the rider's Pod. iOS never shows a Bluetooth address, so the Pod is kept by the
/// identifier iOS gives it (stable on this iPhone).
final class PodMemory {
    private let store = UserDefaults.standard

    var podId: UUID? {
        get { store.string(forKey: "podId").flatMap(UUID.init(uuidString:)) }
        set { store.set(newValue?.uuidString, forKey: "podId") }
    }
    var paired: Bool {
        get { store.bool(forKey: "paired") }
        set { store.set(newValue, forKey: "paired") }
    }
    var clock12h: Bool { store.bool(forKey: "clock12h") }
}

/// Owns the whole Pod connection. iOS port of Android's `TripperLink`, with the same rules:
///  1. Never drop the link from the phone side (the Pod stops advertising until the ignition is cycled).
///  2. Never let the Pod's ~5 s watchdog fire: one write at a time + `KeepaliveScheduler` from the shared core.
///  3. When the Pod drops the link, go straight back to waiting for it.
///  4. Only whitelisted, CRC-sealed packets (`TripperPacket`, built in core) can ever reach the radio.
///
/// Everything runs on the main queue (CoreBluetooth callbacks included), so there are no races.
/// iOS pauses timers while the app is in the background; the keepalive then needs location updates (step 4).
final class PodLink: NSObject, ObservableObject {
    static let podName = "RE_DISP"
    static let serviceUUID = CBUUID(string: "01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0")
    static let charUUID = CBUUID(string: "01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0")
    private static let minGap: TimeInterval = 0.055
    private static let pinOpcode: Int32 = 0x20

    @Published private(set) var state: LinkState = .off
    @Published private(set) var log: [FrameLog] = []
    let memory = PodMemory()

    private var central: CBCentralManager?
    private var server: CBPeripheralManager?
    private var serverReady = false
    private var serviceAdded = false

    private var running = false
    private var pairingRequested = false
    private var pod: CBPeripheral?
    /// The saved Pod is "connected" in iOS terms while we only wait for it: iOS connects when it appears.
    private var waitingForKnownPod = false
    private var characteristic: CBCharacteristic?
    private var scanning = false
    private var bestCandidate: (peripheral: CBPeripheral, rssi: Int)?
    private var candidateTimer: DispatchWorkItem?
    private var connectWatchdog: DispatchWorkItem?

    // Writing: one packet in flight, handshake steps and one-shots first, then keepalive.
    private struct Outgoing {
        let packet: TripperPacket
        var pauseAfter: TimeInterval = 0
        var done: ((Bool) -> Void)? = nil
    }
    private let keepalive = KeepaliveScheduler(pingAfterMs: 1_800, screenRefreshMs: 1_500)
    private var outbox: [Outgoing] = []
    private var inFlight: Outgoing?
    private var waitingToSend: Data?
    private var writeToken = 0
    private var holdUntil = Date.distantPast
    private var lastWriteAt = Date.distantPast
    private var pump: Timer?

    // MARK: - Public API

    func start() {
        running = true
        if central == nil {
            // Creating these asks for Bluetooth permission the first time; their state callbacks continue below.
            central = CBCentralManager(delegate: self, queue: nil)
            server = CBPeripheralManager(delegate: self, queue: nil)
        } else {
            resume()
        }
    }

    /// Pair with the nearest Pod: connects to the strongest RE_DISP and asks it to show a PIN.
    func startPairing() {
        pairingRequested = true
        memory.paired = false
        guard central != nil else { start(); return }
        running = true
        if characteristic != nil {
            enqueue(Commands.shared.HANDSHAKE_SHOW_PIN) { [weak self] _ in
                if self?.characteristic != nil { self?.state = .enterPin }
            }
        } else if pod == nil || waitingForKnownPod {
            cancelPod()
            resume()
        } // else: already connecting, and the session will ask for the PIN
    }

    func submitPin(_ pin: String) {
        guard characteristic != nil else { note("Not connected - pair again"); return }
        let packet: TripperPacket
        do { packet = try Commands.shared.pin(pin: pin) } catch { note("PIN must be 1-6 letters/digits"); return }
        enqueue(packet) { [weak self] ok in
            guard let self else { return }
            guard ok else { self.note("PIN could not be sent - try again"); return }
            self.memory.paired = true
            self.pairingRequested = false
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
                guard self.characteristic != nil else { return } // the Pod may have dropped us meanwhile
                self.enqueue(self.clockPacket())
                self.state = .connected
            }
        }
    }

    func forgetPod() {
        memory.podId = nil
        memory.paired = false
        pairingRequested = false
        stopScan() // or the next Pod in range would be connected and asked for a PIN
        cancelCandidates()
        cancelPod()
        state = running ? .noPod : .off
    }

    /// The rider says the ignition is on: look for the Pod again now.
    func connectNow() {
        guard central != nil else { start(); return }
        running = true
        if pod == nil { stopScan(); resume() }
    }

    /// The screen the Pod must keep showing (icon test, later navigation). nil = back to the Pod's own clock.
    func setScreen(_ p: TripperPacket?) { keepalive.setScreen(p: p) }

    /// Send one packet now (clock sync). Not kept for later: a late clock packet would set the wrong time.
    func sendOnce(_ p: TripperPacket) { if characteristic != nil { enqueue(p) } }

    func syncClock() { sendOnce(clockPacket()) }

    var logText: String { log.map(\.line).joined(separator: "\n") }

    // MARK: - Finding the Pod

    private func resume() {
        guard running, let central, central.state == .poweredOn, pod == nil else { return }
        if pairingRequested { state = .waiting; startScan(); return }
        guard let id = memory.podId else { state = .noPod; return }
        state = .waiting
        if let known = central.retrievePeripherals(withIdentifiers: [id]).first {
            // iOS keeps this request open and connects the moment the Pod advertises (also in the background).
            connect(known, waitingForIt: true)
        } else {
            startScan() // iOS forgot it (e.g. Bluetooth reset): find it by name, then match the identifier
        }
    }

    private func startScan() {
        guard !scanning, let central, central.state == .poweredOn else { return }
        // iOS can't filter by name in the radio, so every device is reported and checked in onSeen.
        central.scanForPeripherals(withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: true])
        scanning = true
    }

    private func stopScan() {
        guard scanning else { return }
        if central?.state == .poweredOn { central?.stopScan() }
        scanning = false
    }

    private func onSeen(_ p: CBPeripheral, name: String?, rssi: Int) {
        guard name == Self.podName, running, pod == nil else { return }
        if let saved = memory.podId, !pairingRequested {
            if p.identifier == saved { connect(p, waitingForIt: false) }
            return
        }
        // Pairing: collect for 2 s and take the strongest signal (handy on group rides).
        guard rssi != 127 else { return } // 127 = signal strength unknown
        if bestCandidate == nil || rssi > bestCandidate!.rssi { bestCandidate = (p, rssi) }
        if candidateTimer == nil {
            let pick = DispatchWorkItem { [weak self] in
                guard let self else { return }
                self.candidateTimer = nil
                if let best = self.bestCandidate?.peripheral { self.connect(best, waitingForIt: false) }
                self.bestCandidate = nil
            }
            candidateTimer = pick
            DispatchQueue.main.asyncAfter(deadline: .now() + 2, execute: pick)
        }
    }

    private func cancelCandidates() {
        candidateTimer?.cancel(); candidateTimer = nil
        bestCandidate = nil
    }

    // MARK: - Connecting

    private func connect(_ p: CBPeripheral, waitingForIt: Bool) {
        guard pod == nil else { return }
        stopScan()
        pod = p
        p.delegate = self
        waitingForKnownPod = waitingForIt
        if !waitingForIt { state = .connecting }
        // The Pod may look for our own GATT service, so give it up to 3 s to be ready (as on Android).
        whenServerReady(deadline: Date().addingTimeInterval(3)) { [weak self] in
            guard let self, self.pod === p, let central = self.central, central.state == .poweredOn else { return }
            central.connect(p, options: nil)
            if !waitingForIt { self.armWatchdog("connect timeout") }
        }
    }

    private func whenServerReady(deadline: Date, _ go: @escaping () -> Void) {
        if serverReady || Date() >= deadline {
            if !serverReady { note("local GATT server not ready") }
            go()
            return
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) { [weak self] in
            self?.whenServerReady(deadline: deadline, go)
        }
    }

    /// A connection that never finishes, or a Pod that never lists its services.
    private func armWatchdog(_ why: String) {
        connectWatchdog?.cancel()
        let check = DispatchWorkItem { [weak self] in
            guard let self, self.pod != nil, self.characteristic == nil else { return }
            self.note(why)
            self.dropAndRescan()
        }
        connectWatchdog = check
        DispatchQueue.main.asyncAfter(deadline: .now() + 15, execute: check)
    }

    private func notAPod() {
        state = .problem("This doesn't look like a Tripper Pod")
        dropAndRescan()
    }

    /// The link is gone (or never came up): forget it and wait for the Pod again.
    private func dropAndRescan() {
        cancelPod()
        guard running else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { [weak self] in
            guard let self, self.running, self.pod == nil else { return }
            self.resume()
        }
    }

    private func cancelPod() {
        connectWatchdog?.cancel()
        let p = pod
        pod = nil
        characteristic = nil
        waitingForKnownPod = false
        endSession()
        if let p, central?.state == .poweredOn { central?.cancelPeripheralConnection(p) }
    }

    // MARK: - Session: handshake + write loop

    private func startSession(_ p: CBPeripheral) {
        endSession()
        holdUntil = Date().addingTimeInterval(0.25) // the Pod needs a moment after discovery, or it drops the link
        if pairingRequested || !memory.paired {
            memory.podId = p.identifier
            enqueue(Commands.shared.HANDSHAKE_SHOW_PIN) { [weak self] _ in
                if self?.characteristic != nil { self?.state = .enterPin }
            }
        } else {
            enqueue(Commands.shared.HANDSHAKE_RESUME, pauseAfter: 0.2)
            enqueue(clockPacket(), pauseAfter: 0.15)
            enqueue(Commands.shared.PING)
            enqueue(Commands.shared.PING, pauseAfter: 0.3) { [weak self] _ in
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
                    guard let self, self.pod === p, self.characteristic != nil else { return }
                    self.state = .connected
                }
            }
        }
        let timer = Timer(timeInterval: 0.05, repeats: true) { [weak self] _ in self?.tick() }
        RunLoop.main.add(timer, forMode: .common)
        pump = timer
    }

    private func endSession() {
        pump?.invalidate(); pump = nil
        waitingToSend = nil
        let dropped = (inFlight.map { [$0] } ?? []) + outbox
        inFlight = nil
        outbox.removeAll()
        dropped.forEach { $0.done?(false) }
    }

    private func enqueue(_ p: TripperPacket, pauseAfter: TimeInterval = 0, done: ((Bool) -> Void)? = nil) {
        outbox.append(Outgoing(packet: p, pauseAfter: pauseAfter, done: done))
    }

    private func tick() {
        guard pod != nil, characteristic != nil, inFlight == nil else { return }
        let now = Date()
        guard now >= holdUntil, now.timeIntervalSince(lastWriteAt) >= Self.minGap else { return }
        if !outbox.isEmpty { write(outbox.removeFirst()); return }
        if state == .connected, let p = keepalive.tick(now: Self.ms(now), minGapMs: 400) {
            write(Outgoing(packet: p)); return
        }
        if now.timeIntervalSince(lastWriteAt) >= 1.8 { write(Outgoing(packet: Commands.shared.PING)) }
    }

    private func write(_ o: Outgoing) {
        guard let p = pod, let c = characteristic else { o.done?(false); return }
        inFlight = o
        writeToken += 1
        let token = writeToken
        let data = Self.data(o.packet)
        if c.properties.contains(.writeWithoutResponse) {
            if p.canSendWriteWithoutResponse {
                p.writeValue(data, for: c, type: .withoutResponse)
                finishWrite(true)
                return
            }
            waitingToSend = data // sent from peripheralIsReady(toSendWriteWithoutResponse:)
        } else {
            p.writeValue(data, for: c, type: .withResponse)
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.8) { [weak self] in
            guard let self, self.writeToken == token, self.inFlight != nil else { return }
            self.waitingToSend = nil
            self.finishWrite(false)
        }
    }

    private func finishWrite(_ ok: Bool) {
        guard let o = inFlight else { return }
        inFlight = nil
        lastWriteAt = Date()
        if ok { keepalive.onWritten(p: o.packet, now: Self.ms(lastWriteAt)) }
        let shown = o.packet.get(i: 0) == Self.pinOpcode ? "20 (PIN hidden)" : o.packet.toHex()
        addLog(FrameLog(at: lastWriteAt, outbound: true, hex: shown, note: ok ? "" : "write failed"))
        holdUntil = lastWriteAt.addingTimeInterval(o.pauseAfter)
        o.done?(ok)
    }

    private func clockPacket() -> TripperPacket {
        let t = Calendar.current.dateComponents([.hour, .minute], from: Date())
        let format = memory.clock12h ? ClockFormat.h12 : ClockFormat.h24
        return Commands.shared.setTime(hour: Int32(t.hour ?? 0), minute: Int32(t.minute ?? 0), format: format)
    }

    // MARK: - Helpers

    private func note(_ msg: String) {
        addLog(FrameLog(at: Date(), outbound: true, hex: "", note: msg))
    }

    private func addLog(_ f: FrameLog) {
        log.append(f)
        if log.count > 400 { log.removeFirst(log.count - 400) }
    }

    private static func ms(_ d: Date) -> Int64 { Int64(d.timeIntervalSince1970 * 1000) }

    private static func data(_ p: TripperPacket) -> Data {
        let bytes = p.toByteArray()
        var d = Data(capacity: Int(bytes.size))
        for i in 0..<bytes.size { d.append(UInt8(bitPattern: bytes.get(index: i))) }
        return d
    }

    private static func hex(_ d: Data) -> String { d.map { String(format: "%02X", $0) }.joined(separator: " ") }
}

// MARK: - CBCentralManagerDelegate (talking to the Pod)

extension PodLink: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn:
            resume()
        case .poweredOff:
            scanning = false
            cancelCandidates()
            cancelPod()
            if running { state = .problem("Turn Bluetooth on") }
        case .unauthorized:
            state = .problem("Allow Bluetooth for TripGator in iPhone Settings")
        case .unsupported:
            state = .problem("This iPhone has no Bluetooth LE")
        default:
            break
        }
    }

    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
                        advertisementData: [String: Any], rssi RSSI: NSNumber) {
        let name = (advertisementData[CBAdvertisementDataLocalNameKey] as? String) ?? peripheral.name
        onSeen(peripheral, name: name, rssi: RSSI.intValue)
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        guard peripheral === pod else { return }
        waitingForKnownPod = false
        note("connected")
        state = .handshaking
        armWatchdog("the Pod never listed its services")
        peripheral.discoverServices([Self.serviceUUID])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        guard peripheral === pod else { return }
        note("connect failed\(error.map { ": \($0.localizedDescription)" } ?? "")")
        dropAndRescan()
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        guard peripheral === pod else { return }
        note("disconnected\(error.map { " - \($0.localizedDescription)" } ?? "")")
        dropAndRescan()
    }
}

// MARK: - CBPeripheralDelegate (the Pod's service and writes)

extension PodLink: CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard peripheral === pod else { return }
        guard let service = peripheral.services?.first(where: { $0.uuid == Self.serviceUUID }) else { notAPod(); return }
        peripheral.discoverCharacteristics([Self.charUUID], for: service)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard peripheral === pod else { return }
        guard let c = service.characteristics?.first(where: { $0.uuid == Self.charUUID }) else { notAPod(); return }
        connectWatchdog?.cancel()
        characteristic = c
        startSession(peripheral)
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard peripheral === pod else { return }
        finishWrite(error == nil)
    }

    func peripheralIsReady(toSendWriteWithoutResponse peripheral: CBPeripheral) {
        guard peripheral === pod, let data = waitingToSend, inFlight != nil, let c = characteristic else { return }
        waitingToSend = nil
        peripheral.writeValue(data, for: c, type: .withoutResponse)
        finishWrite(true)
    }
}

// MARK: - CBPeripheralManagerDelegate (our own GATT service: the Pod's reverse channel)

extension PodLink: CBPeripheralManagerDelegate {
    func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        guard peripheral.state == .poweredOn else {
            serverReady = false
            serviceAdded = false // iOS drops published services when Bluetooth goes off
            return
        }
        guard !serviceAdded else { return }
        let c = CBMutableCharacteristic(type: Self.charUUID, properties: [.write, .writeWithoutResponse],
                                        value: nil, permissions: [.writeable])
        let s = CBMutableService(type: Self.serviceUUID, primary: true)
        s.characteristics = [c]
        peripheral.add(s)
        serviceAdded = true
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        serverReady = error == nil
        if let error { note("local GATT server: \(error.localizedDescription)") }
    }

    func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        if let first = requests.first { peripheral.respond(to: first, withResult: .success) }
        // Any nearby device can reach this service: only log while linked to the Pod, and only a packet's worth.
        guard characteristic != nil else { return }
        for r in requests {
            if let v = r.value { addLog(FrameLog(at: Date(), outbound: false, hex: Self.hex(v.prefix(20)))) }
        }
    }
}
