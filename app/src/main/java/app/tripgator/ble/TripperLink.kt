package app.tripgator.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.HandlerThread
import android.os.Handler
import android.util.Log
import androidx.core.content.ContextCompat
import app.tripgator.core.protocol.ClockFormat
import app.tripgator.core.protocol.Commands
import app.tripgator.core.protocol.KeepaliveScheduler
import app.tripgator.core.protocol.TripperPacket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalTime
import java.util.UUID

sealed class LinkState(val label: String) {
    object Off : LinkState("Off")
    object NoPod : LinkState("Not paired - pair your Pod first")
    object Waiting : LinkState("Waiting for Pod (turn ignition on)")
    object Connecting : LinkState("Connecting...")
    object Handshaking : LinkState("Handshaking...")
    object EnterPin : LinkState("Enter the PIN shown on the Pod")
    object Connected : LinkState("Connected")
    data class Problem(val why: String) : LinkState(why)
}

data class FrameLog(val atMs: Long, val outbound: Boolean, val hex: String, val note: String = "")

/** What we remember about the user's Pod. */
interface PodMemory {
    var podAddress: String?
    var paired: Boolean
    val clockFormat: ClockFormat
    val clockOffsetMin: Int
}

/**
 * Owns the whole Pod connection. Design goals, from the official app's weak points:
 *  1. Never drop the link from the phone side (the Pod stops advertising until the ignition is cycled).
 *  2. Never let the Pod's ~5 s watchdog fire: serialized writes + [KeepaliveScheduler].
 *  3. When the Pod drops the link itself (watchdog, out of range, ignition off), go straight back to a
 *     hardware-filtered scan so we reconnect inside its short advertising window.
 *  4. Only whitelisted, CRC-sealed packets can ever reach the radio ([TripperPacket.seal]).
 *
 * All state is touched on one HandlerThread so there are no races between BLE callbacks and coroutines.
 */
@SuppressLint("MissingPermission") // permissions are checked by the UI before start()
class TripperLink(private val context: Context, private val memory: PodMemory) {

    private val thread = HandlerThread("tripper-link").apply { start() }
    private val handler = Handler(thread.looper)
    private val scope = CoroutineScope(SupervisorJob() + handler.asCoroutineDispatcher())

    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = manager?.adapter

    private val _state = MutableStateFlow<LinkState>(LinkState.Off)
    val state: StateFlow<LinkState> = _state.asStateFlow()
    private val _log = MutableStateFlow<List<FrameLog>>(emptyList())
    val log: StateFlow<List<FrameLog>> = _log.asStateFlow()

    private var running = false
    private var pairingRequested = false
    private var server: BluetoothGattServer? = null
    private var serverReady = CompletableDeferred<Boolean>()
    private var gatt: BluetoothGatt? = null
    private var characteristic: BluetoothGattCharacteristic? = null
    private var scanning = false
    private var pendingWrite: CompletableDeferred<Boolean>? = null
    private var sessionJob: Job? = null
    private val keepalive = KeepaliveScheduler()
    private val oneShots = ArrayDeque<TripperPacket>()

    // ---------------------------------------------------------------- public API (thread-safe)

    fun start() = scope.launch {
        if (running) return@launch
        begin()
        resumeScanning()
    }

    private fun begin() {
        if (running) return
        running = true
        ContextCompat.registerReceiver(context, bluetoothReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            null, handler, ContextCompat.RECEIVER_NOT_EXPORTED)
        openServer()
    }

    /** Switching Bluetooth off kills the scan, link and GATT server; rebuild all three when it comes back. */
    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (!running) return
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    cancelConnecting()
                    closeLink(disconnect = false)
                    stopScan()
                    closeServer()
                    _state.value = LinkState.Problem("Turn Bluetooth on")
                }
                BluetoothAdapter.STATE_ON -> { closeServer(); openServer(); if (gatt == null) resumeScanning() }
            }
        }
    }

    private fun cancelConnecting() {
        connectWatchdog?.cancel()
        candidateTimer?.cancel(); candidateTimer = null
        bestCandidate = null
    }

    private fun closeLink(disconnect: Boolean) {
        sessionJob?.cancel(); sessionJob = null
        pendingWrite?.complete(false)
        gatt?.let { runCatching { if (disconnect) it.disconnect(); it.close() } }
        gatt = null; characteristic = null
        oneShots.clear()
    }

    private fun closeServer() {
        runCatching { server?.close() }
        server = null
        serverReady = CompletableDeferred()
    }

    /** Full stop. This is the only place the phone itself disconnects. */
    fun stop() = scope.launch {
        if (running) runCatching { context.unregisterReceiver(bluetoothReceiver) }
        running = false
        pairingRequested = false
        stopScan()
        cancelConnecting()
        closeLink(disconnect = true)
        closeServer()
        _state.value = LinkState.Off
    }

    /** Pair with the nearest Pod: connects to the strongest RE_DISP and asks it to show a PIN. */
    fun startPairing() = scope.launch {
        pairingRequested = true
        memory.paired = false
        begin()
        if (gatt != null && characteristic != null) {
            send(Commands.HANDSHAKE_SHOW_PIN); _state.value = LinkState.EnterPin
        } else if (gatt == null) resumeScanning() // already connecting: the session will ask for the PIN
    }

    fun submitPin(pin: String) = scope.launch {
        runCatching { Commands.pin(pin) }.onSuccess { p ->
            if (!send(p)) { note("PIN could not be sent - try again"); return@launch }
            memory.paired = true
            pairingRequested = false
            delay(300)
            send(clockPacket())
            if (gatt != null) _state.value = LinkState.Connected // the Pod may have dropped us meanwhile
        }.onFailure { note("PIN must be 1-6 letters/digits") }
    }

    fun forgetPod() = scope.launch {
        memory.podAddress = null; memory.paired = false
        pairingRequested = false
        stopScan() // or the next Pod in range would be connected and asked for a PIN
        cancelConnecting()
        closeLink(disconnect = true)
        _state.value = if (running) LinkState.NoPod else LinkState.Off
    }

    /** The screen the Pod must keep showing (navigation/compass). null = go back to the Pod's own clock. */
    fun setScreen(p: TripperPacket?) = scope.launch { keepalive.setScreen(p) }

    /** Send a single packet (clock sync, icon test). */
    fun sendOnce(p: TripperPacket) = scope.launch {
        // Not kept for later: a clock packet sent minutes late would set the wrong time. Connecting sends a fresh one.
        if (characteristic != null) oneShots.addLast(p)
    }

    fun syncClock() = sendOnce(clockPacket())

    // ---------------------------------------------------------------- GATT server (reverse channel)

    private fun openServer() {
        if (server != null) return
        serverReady = CompletableDeferred()
        val s = manager?.openGattServer(context, serverCallback) ?: run {
            _state.value = LinkState.Problem("Bluetooth unavailable"); return
        }
        server = s
        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(
            BluetoothGattCharacteristic(
                CHAR_UUID,
                BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE,
            )
        )
        s.addService(service)
    }

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService?) {
            handler.post { serverReady.complete(status == BluetoothGatt.GATT_SUCCESS) }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            // Any nearby device can reach this server: only log the Pod we're linked to, and only a packet's worth.
            val hex = value?.take(TripperPacket.LENGTH)?.joinToString(" ") { "%02X".format(it) } ?: ""
            handler.post {
                if (device.address == gatt?.device?.address) addLog(FrameLog(System.currentTimeMillis(), outbound = false, hex = hex))
            }
        }
    }

    // ---------------------------------------------------------------- scanning

    private fun resumeScanning() {
        if (!running) return
        if (memory.podAddress == null && !pairingRequested) { _state.value = LinkState.NoPod; return }
        _state.value = LinkState.Waiting
        startScan()
    }

    private var scanStartedAt = 0L
    private var scanMode = -1
    private var scanEscalation: Job? = null

    /**
     * Battery-aware scanning. The Pod only advertises for ~30 s after ignition-on, so we scan hard right
     * after a drop / app start / "Connect now", then back off while the bike is probably parked.
     * Name filtering runs in the Bluetooth controller, so the phone's CPU stays asleep between hits.
     */
    private fun startScan(fresh: Boolean = true) {
        val scanner = adapter?.bluetoothLeScanner ?: run {
            _state.value = LinkState.Problem("Turn Bluetooth on"); return
        }
        if (fresh) scanStartedAt = System.currentTimeMillis()
        val age = System.currentTimeMillis() - scanStartedAt
        val mode = when {
            age < 90_000 -> ScanSettings.SCAN_MODE_LOW_LATENCY
            age < 30 * 60_000 -> ScanSettings.SCAN_MODE_BALANCED
            else -> ScanSettings.SCAN_MODE_LOW_POWER
        }
        if (scanning && mode == scanMode) return
        if (scanning) stopScan()
        val filters = listOf(ScanFilter.Builder().setDeviceName(POD_NAME).build())
        val settings = ScanSettings.Builder()
            .setScanMode(mode)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()
        runCatching { scanner.startScan(filters, settings, scanCallback); scanning = true; scanMode = mode }
            .onFailure { _state.value = LinkState.Problem("Scan failed: ${it.message}") }
        scanEscalation?.cancel()
        if (mode != ScanSettings.SCAN_MODE_LOW_POWER) scanEscalation = scope.launch {
            delay(if (mode == ScanSettings.SCAN_MODE_LOW_LATENCY) 91_000 else 30 * 60_000L)
            if (running && scanning && gatt == null) startScan(fresh = false)
        }
    }

    /** User says the ignition is on: scan at full speed again. */
    fun connectNow() = scope.launch {
        begin()
        if (gatt == null) { stopScan(); resumeScanning() }
    }

    /**
     * Throw away the current link (even a seemingly healthy one) and start again. The Pod may only advertise again
     * after the ignition is switched off and on, so the UI says so before calling this on a live link.
     */
    fun reconnect() = scope.launch {
        begin()
        cancelConnecting()
        closeLink(disconnect = true)
        stopScan()
        closeServer()
        openServer()
        resumeScanning()
    }

    private fun stopScan() {
        scanEscalation?.cancel()
        if (!scanning) return
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
        scanning = false
    }

    private var bestCandidate: ScanResult? = null
    private var candidateTimer: Job? = null

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post { onPodSeen(result) }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post {
                scanning = false
                _state.value = LinkState.Problem("Scan error $errorCode - retrying")
                scope.launch { delay(5_000); if (running && gatt == null) startScan() }
            }
        }
    }

    private fun onPodSeen(r: ScanResult) {
        if (gatt != null || !running) return
        val saved = memory.podAddress
        if (saved != null && !pairingRequested) {
            if (r.device.address.equals(saved, ignoreCase = true)) connect(r.device)
            return
        }
        // Pairing: collect for 2 s and take the strongest signal (handy on group rides).
        if (bestCandidate == null || r.rssi > bestCandidate!!.rssi) bestCandidate = r
        if (candidateTimer == null) candidateTimer = scope.launch {
            delay(2_000)
            candidateTimer = null
            bestCandidate?.let { connect(it.device) }
            bestCandidate = null
        }
    }

    // ---------------------------------------------------------------- connection

    private var connectWatchdog: Job? = null

    private fun connect(device: BluetoothDevice) {
        if (gatt != null) return
        stopScan()
        _state.value = LinkState.Connecting
        connectWatchdog?.cancel()
        connectWatchdog = scope.launch {
            if (withTimeoutOrNull(3_000) { serverReady.await() } != true) note("local GATT server not ready")
            gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            // A connection attempt that never completes (status 147 on some phones).
            delay(15_000)
            if (characteristic == null) { note("connect timeout"); dropAndRescan() } // also covers a Pod that never lists its services
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = handler.post {
            if (g != gatt) { g.close(); return@post }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                note("connected (status $status)")
                _state.value = LinkState.Handshaking
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                note("disconnected (status $status${if (status == 19) " - pod closed the link" else ""})")
                dropAndRescan()
            }
        }.let { }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = handler.post {
            if (g != gatt) return@post
            val c = g.getService(SERVICE_UUID)?.getCharacteristic(CHAR_UUID)
            if (c == null) { _state.value = LinkState.Problem("This doesn't look like a Tripper Pod"); dropAndRescan(); return@post }
            connectWatchdog?.cancel()
            characteristic = c
            startSession(g.device)
        }.let { }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = handler.post {
            pendingWrite?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }.let { }
    }

    private fun dropAndRescan() {
        connectWatchdog?.cancel()
        sessionJob?.cancel(); sessionJob = null
        pendingWrite?.complete(false)
        gatt?.close()
        gatt = null; characteristic = null
        oneShots.clear()
        if (!running) return
        scope.launch { delay(600); if (running && gatt == null) resumeScanning() }
    }

    // ---------------------------------------------------------------- session: handshake + write loop

    private fun startSession(device: BluetoothDevice) {
        sessionJob?.cancel()
        sessionJob = scope.launch {
            delay(250) // the Pod needs a moment after discovery, or it drops the link
            if (pairingRequested || !memory.paired) {
                send(Commands.HANDSHAKE_SHOW_PIN)
                memory.podAddress = device.address
                _state.value = LinkState.EnterPin
            } else {
                send(Commands.HANDSHAKE_RESUME); delay(200)
                send(clockPacket()); delay(150)
                send(Commands.PING); send(Commands.PING); delay(300)
                _state.value = LinkState.Connected
            }
            while (isActive && gatt != null) {
                val now = System.currentTimeMillis()
                val p = oneShots.removeFirstOrNull()
                    ?: (if (_state.value == LinkState.Connected) keepalive.tick(now) else null)
                    ?: (if (now - lastWriteAt >= 1_800) Commands.PING else null)
                if (p == null || !send(p)) delay(100)
            }
        }
    }

    private var lastWriteAt = 0L

    /** Serialized write: waits for the stack's write callback and keeps >= 50 ms between packets. */
    private val writeMutex = Mutex()

    private suspend fun send(p: TripperPacket): Boolean = writeMutex.withLock { sendLocked(p) }

    private suspend fun sendLocked(p: TripperPacket): Boolean {
        val g = gatt ?: return false
        val c = characteristic ?: return false
        val gap = System.currentTimeMillis() - lastWriteAt
        if (gap < MIN_GAP_MS) delay(MIN_GAP_MS - gap)
        val done = CompletableDeferred<Boolean>()
        pendingWrite = done
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val bytes = p.toByteArray()
        val queued = if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(c, bytes, type) == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run { c.writeType = type; c.value = bytes; g.writeCharacteristic(c) }
        }
        val ok = queued && (withTimeoutOrNull(800) { done.await() } ?: false)
        pendingWrite = null
        lastWriteAt = System.currentTimeMillis()
        if (ok) keepalive.onWritten(p, lastWriteAt)
        val shown = if (p[0] == PIN_OPCODE) "20 (PIN hidden)" else p.toHex()
        addLog(FrameLog(lastWriteAt, outbound = true, hex = shown, note = if (ok) "" else "write failed"))
        return ok
    }

    private fun clockPacket(): TripperPacket {
        val t = LocalTime.now().plusMinutes(memory.clockOffsetMin.toLong())
        return Commands.setTime(t.hour, t.minute, memory.clockFormat)
    }

    private fun note(msg: String) {
        Log.i(TAG, msg)
        addLog(FrameLog(System.currentTimeMillis(), outbound = true, hex = "", note = msg))
    }

    private fun addLog(f: FrameLog) {
        val l = _log.value
        _log.value = (if (l.size >= 400) l.drop(l.size - 399) else l) + f
    }

    companion object {
        private const val TAG = "TripperLink"
        const val POD_NAME = "RE_DISP"
        val SERVICE_UUID: UUID = UUID.fromString("01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0")
        val CHAR_UUID: UUID = UUID.fromString("01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0")
        private const val MIN_GAP_MS = 55L
        private const val PIN_OPCODE = 0x20
    }
}
