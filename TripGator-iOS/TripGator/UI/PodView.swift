import SwiftUI
import TripGatorCore
import UIKit

/// The Pod tab: pair, connect, set the clock, run the icon test and read the frame log.
struct PodView: View {
    @EnvironmentObject private var link: PodLink
    @AppStorage("clock12h") private var clock12h = false
    @AppStorage("iconTestNight") private var night = false
    @State private var pin = ""
    @State private var testIndex = 0
    @State private var testing = false
    @State private var confirmForget = false

    /// Every drawable icon, from the shared core (same list as Android).
    private let icons: [(code: Int32, name: String)] = Icons.shared.testable.map {
        (code: $0.first?.int32Value ?? 0, name: ($0.second as String?) ?? "")
    }

    var body: some View {
        NavigationStack {
            Form {
                podSection
                clockSection
                iconTestSection
                logSection
            }
            .navigationTitle("TripGator")
        }
        .onChange(of: link.state) { s in
            // Keep the screen on while linked: iOS pauses the keepalive when the app goes to the background.
            UIApplication.shared.isIdleTimerDisabled = s == .connected
            if s == .enterPin { pin = "" }
        }
        .onChange(of: night) { _ in if testing { showIcon() } }
        .confirmationDialog("Forget this Pod?", isPresented: $confirmForget, titleVisibility: .visible) {
            Button("Forget Pod", role: .destructive) { testing = false; link.forgetPod() }
        } message: {
            Text("You'll need to pair again, with the PIN the Pod shows.")
        }
    }

    // MARK: Sections

    private var podSection: some View {
        Section {
            HStack(spacing: 10) {
                Circle().fill(stateColor).frame(width: 10, height: 10)
                Text(link.state.label)
            }
            if link.state == .enterPin {
                TextField("PIN shown on the Pod", text: $pin)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .keyboardType(.asciiCapable)
                    .font(.system(.title3, design: .monospaced))
                Button("Send PIN") { link.submitPin(pin.trimmingCharacters(in: .whitespaces)) }
                    .disabled(pin.trimmingCharacters(in: .whitespaces).isEmpty)
            }
            Button("Pair Pod") { link.startPairing() }
            Button("Connect now") { link.connectNow() }
            if link.memory.podId != nil {
                Button("Forget Pod", role: .destructive) { confirmForget = true }
            }
        } header: {
            Text("Pod")
        } footer: {
            Text("Bike parked. Force-quit the Royal Enfield app first, then switch the ignition on: the Pod only "
                 + "advertises for about 30 seconds. Keep TripGator open on screen while testing.")
        }
    }

    private var clockSection: some View {
        Section("Clock") {
            Toggle("12-hour clock", isOn: $clock12h)
            Button("Sync clock now") { link.syncClock() }
                .disabled(link.state != .connected)
        }
    }

    private var iconTestSection: some View {
        Section {
            VStack(alignment: .leading, spacing: 4) {
                Text(icons[testIndex].name).font(.headline)
                Text("Code 0x\(String(icons[testIndex].code, radix: 16, uppercase: true))  ·  \(testIndex + 1) of \(icons.count)")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Toggle("Night colours", isOn: $night)
            HStack {
                Button("Prev") { move(-1) }.buttonStyle(.bordered)
                Spacer()
                Button(testing ? "Stop" : "Show") {
                    testing.toggle()
                    if testing { showIcon() } else { link.setScreen(nil) }
                }
                .buttonStyle(.borderedProminent)
                .disabled(link.state != .connected && !testing)
                Spacer()
                Button("Next") { move(1) }.buttonStyle(.bordered)
            }
        } header: {
            Text("Icon test (bike parked)")
        } footer: {
            Text("Shows each icon on the Pod so you can check arrows, roundabouts and U-turns for Indian roads.")
        }
    }

    private var logSection: some View {
        Section("Frame log") {
            ShareLink(item: link.logText) { Label("Share log", systemImage: "square.and.arrow.up") }
                .disabled(link.log.isEmpty)
            ForEach(Array(link.log.suffix(100).reversed())) { f in
                Text(f.line)
                    .font(.system(.caption2, design: .monospaced))
                    .foregroundStyle(f.note.isEmpty ? Color.primary : Color.orange)
                    .textSelection(.enabled)
            }
        }
    }

    // MARK: Actions

    private func move(_ step: Int) {
        testIndex = (testIndex + step + icons.count) % icons.count
        if testing { showIcon() }
    }

    private func showIcon() {
        link.setScreen(Commands.shared.iconTest(icon: icons[testIndex].code, night: night))
    }

    private var stateColor: Color {
        switch link.state {
        case .connected: return .green
        case .enterPin: return .orange
        case .problem: return .red
        case .off, .noPod: return .gray
        default: return .yellow
        }
    }
}
