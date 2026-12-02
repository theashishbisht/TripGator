# Making TripGator for iOS

Plan for an iPhone version of TripGator that can be built on GitHub and installed from a GitHub download.

**Short answer:** yes, it's possible. The app ports well to iPhone. The hard part is installing it from GitHub, because iPhones don't accept a downloaded file the way Android accepts an APK (see [Installing from GitHub](#5-installing-from-github)).

**Where it lives:** in this same repo, in `TripGator-iOS/`, so the iPhone app can use `core/` directly (see [Why the same repo](#4-why-the-same-repo)).

---

## 1. What TripGator is today (Android)

About **5,200 lines of Kotlin**, in two parts:

| Part | Size | Contents | Can iOS reuse it? |
|---|---|---|---|
| `core/` | ~1,100 lines | Pod protocol (packets, CRC, safety whitelist, keepalive rules), navigation (route tracking, Google/OSRM turn parsing, pod frames, day/night), pixel-art engine, unit tests | **Yes**, almost unchanged |
| `app/` | ~4,100 lines | Bluetooth link (`ble/TripperLink.kt`), Google Maps + MapLibre maps, providers, saved routes, settings, ride service, 5 Compose screens | No, Android-only. Rewrite for iOS |

Build today: `.github/workflows/build.yml` runs the tests and builds a signed APK on GitHub Actions. You download it and install it on the phone.

---

## 2. Can each feature work on iPhone?

| Feature | iOS | Notes |
|---|---|---|
| Connecting to the pod and sending data | ✅ | CoreBluetooth, iOS's Bluetooth framework, does this |
| Pod writing back to the phone (reverse channel) | ✅ | iOS can set up the same channel the Android app opens for the pod (service `01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0`) |
| Pairing PIN | ✅ | The PIN is sent as an app packet (`Commands.pin`), not through the phone's own Bluetooth pairing. That's lucky, because iOS gives apps very little control over pairing |
| Scanning for `RE_DISP` | ⚠️ | iOS can't filter a scan by device name, so the app must check every device it sees. Works in the foreground. In the background, iOS only scans for a specific service ID, and **we don't know yet whether the pod advertises one** (test this first) |
| Reconnecting to a known pod | ✅ | iOS can wait for a pod it has met before without scanning, even in the background. This replaces Android's scan back-off logic |
| Screen off / phone in pocket | ✅ | Navigation apps may keep running in the background (Bluetooth + location background modes), so the keepalive under 5 s can continue |
| Google Maps (phone map) | ✅ | Google Maps SDK for iOS |
| Google Routes + Places | ✅ | Plain web requests, same as Android |
| Offline OpenStreetMap mode | ✅ | MapLibre Native for iOS supports offline packs |
| Saved routes, settings | ✅ | Files and app settings on the phone |
| Opening `geo:` links from other apps | ⚠️ | iOS has no `geo:` link. Use a share extension or Apple/Google Maps links instead |
| Pixel Studio | ✅ | The engine is in `core/`. Only the screen and photo picker are new |
| "Allow unrestricted battery" setting | n/a | Not needed on iOS |

---

## 3. Recommended approach

**Share `core/`, write the iPhone screens natively in Swift.**

### 3.1 Share `core/` with Kotlin Multiplatform
`core/` is almost pure Kotlin. Only a few spots tie it to Android/Java:

| File | Problem | Fix |
|---|---|---|
| `core/.../nav/PodFrames.kt` | `import java.time.LocalTime` | Pass hour/minute as plain numbers, or use `kotlinx-datetime` |
| `core/.../protocol/Packet.kt` (2 places) | `"%02X".format(...)` | Small hex helper in common Kotlin |
| `core/.../image/PixelArt.kt` | `"0x%04X".format(...)` | Same hex helper |

After that, Kotlin Multiplatform (KMP) can turn `core/` into an iOS framework (`TripGatorCore.xcframework`). Then:
- Android and iOS share the exact same pod protocol code.
- The byte-exact pod tests run for both.
- A protocol fix happens once, not twice.

The Android build and its tests must keep passing at every step.

### 3.2 Write the iPhone side in Swift
Roughly **3,000–4,000 lines**:

| iOS piece | Replaces (Android) | Uses |
|---|---|---|
| `PodLink.swift` | `ble/TripperLink.kt` | CoreBluetooth (central + peripheral) |
| Ride controller + location | `RideController.kt`, `RideService.kt` | CoreLocation, background modes |
| Providers | `data/GoogleApis.kt`, `Routing.kt`, `Providers.kt` | `URLSession` |
| Route storage, settings | `RouteStore.kt`, `RouteFile.kt`, `Settings.kt` | Files, `UserDefaults` |
| Maps | `GoogleRideMap.kt`, `PodMap.kt`, `map/OfflineMaps.kt` | Google Maps SDK for iOS, MapLibre Native iOS |
| Screens: Ride, Routes, Pod, Settings, Studio | `ui/*.kt` | SwiftUI |

### 3.3 Alternative considered: Compose Multiplatform
Compose Multiplatform could share the screens too. But maps, Bluetooth and background running are iOS-specific anyway, so we wouldn't save much. Native SwiftUI also feels right on iPhone. **Recommendation: SwiftUI.**

### 3.4 Folder layout
```
TripGator/                  (one git repo)
  core/                     shared Kotlin (Android + iOS), with tests
  app/                      Android app
  TripGator-iOS/
    IOS-making.md           this file
    project.yml             XcodeGen spec (generates the Xcode project on CI)
    TripGator/
      Ble/                  PodLink.swift
      Data/                 providers, route store, settings
      Map/                  Google + MapLibre views
      UI/                   SwiftUI screens
      Info.plist            background modes, Bluetooth/location usage texts
  .github/workflows/
    build.yml               Android APK (existing)
    build-ios.yml           iOS IPA (new)
```

---

## 4. Why the same repo

- **`core/` is the main thing the two apps share.** In one repo, the iPhone build uses `core/` directly, so a protocol fix or a new pod icon reaches both apps at once.
- **A separate repo would need a way to copy or link `core/`** (a published package, a git submodule, or copying by hand). Copies drift apart, and the pod protocol is the last thing that should differ between the two apps.
- **The `core/` tests cover both apps.** They replay real pod packets, so one test run checks Android and iPhone together.
- **One place for releases.** A single GitHub Release can carry both the APK and the IPA.

---

## 5. Installing from GitHub

iPhones only run apps signed by Apple. The options:

| Option | Cost | How it works | Limits |
|---|---|---|---|
| **A. Unsigned IPA + SideStore / AltStore** | Free | Actions puts an `.ipa` in GitHub Releases. You install it with SideStore or AltStore (AltServer runs on Windows) using your ordinary Apple ID | The app stops opening after **7 days** unless refreshed. SideStore can refresh from the phone over Wi-Fi. Max **3** sideloaded apps per Apple ID |
| **B. Paid Apple Developer account** | $99 / year | Actions signs the app. Install it from TestFlight, or from a GitHub link for up to 100 registered devices | A signed build works for up to a year. TestFlight builds last 90 days |
| C. App Store | $99 / year + review | Normal public release | Apple may reject an app that controls another company's hardware, and you'd need to handle the Royal Enfield naming |

- **Option A** is closest to how the Android APK is installed today.
- **Option B** is less hassle if you ride often and don't want to refresh every week.

### Option A: one-time setup
1. On Windows, install **iTunes** and **iCloud** (the versions from Apple's website, not the Microsoft Store), then **AltServer**.
2. Connect the iPhone by cable and install **AltStore** (or **SideStore**) on it with your Apple ID.
3. On the iPhone: *Settings → Privacy & Security → Developer Mode → On* (iOS 16+), then restart.
4. Download `TripGator.ipa` from the GitHub Release, open it in AltStore/SideStore and install.
5. Refresh in AltStore/SideStore at least once every 7 days.

### Option B: secrets for the workflow
- `IOS_CERTIFICATE_P12_BASE64` and `IOS_CERTIFICATE_PASSWORD` (distribution certificate)
- `IOS_PROVISIONING_PROFILE_BASE64` (ad-hoc or App Store profile)
- `MAPS_API_KEY_IOS` (separate Google key restricted to the iOS bundle ID)

---

## 6. Building without a Mac

Apple's tools (Xcode) only run on macOS, but **GitHub Actions has Mac build machines**, so a Windows PC is enough.

| Repo | Cost |
|---|---|
| Public | Mac builds are free |
| Private | Mac minutes count **10×** against your monthly allowance. A free account gets 2,000 minutes, so about **200 Mac minutes**: roughly 15–20 builds a month |

The iOS workflow (`build-ios.yml`) would:
1. Build `core/` into `TripGatorCore.xcframework`.
2. Run the `core/` tests.
3. Generate the Xcode project and build the iOS app with `xcodebuild`, with the `MAPS_API_KEY_IOS` secret injected.
4. Package it as an `.ipa` and attach it to a **GitHub Release** (unsigned for option A, signed for option B).

---

## 7. Google Maps API key for iOS

1. In the same Google Cloud project, enable **Maps SDK for iOS** (Routes API and Places API (New) are already on).
2. Create a **second API key**, restricted to *iOS apps* with the bundle ID (for example `app.tripgator`).
3. Add it as a GitHub secret (`MAPS_API_KEY_IOS`).

Without a key, the iOS app falls back to OpenStreetMap mode, same as Android.

---

## 8. Risks and things to know

- **Bluetooth testing needs a real iPhone and the bike.** Simulators have no Bluetooth. Each pod test means: build in Actions → install the IPA → go to the bike. Expect slow back-and-forth while the Bluetooth link is being sorted out.
- **Background scanning is unknown.** If the pod doesn't advertise a service ID, iOS can't *find* a new pod in the background. Reconnecting to an already-known pod still works.
- **No easy Bluetooth logs on iOS.** Android's HCI snoop log has no simple iOS equivalent. Keep using the Android app for protocol debugging.
- **The 7-day expiry (option A)** can stop the app on a long trip if you forget to refresh. Refresh before leaving.
- **Royal Enfield's official app** may hold the pod connection. Force-quit it before riding, same as on Android.

---

## 9. Step-by-step plan

1. **Make `core/` multiplatform** — done on Windows 2026-12-02; the iOS half is checked by the `Build iOS` workflow
   - [x] Fix `LocalTime`, `Math.*` and `.format` (section 3.1). `PodFrameBuilder.build` now takes the time as seconds since midnight.
   - [x] Sources moved to `core/src/commonMain` and `core/src/commonTest`. `core/build.gradle.kts` converted to KMP (JVM + `iosArm64` + `iosSimulatorArm64`).
   - [x] `core/src/jvmTest/.../JavaParityTest.kt` proves the replacements give exactly the old Java results.
   - [x] `./gradlew :core:test` (21 tests), `:app:testDebugUnitTest` and `:app:assembleDebug` pass.
   - [x] The shared tests pass on the iPhone simulator too (`Build iOS` workflow, 2026-12-02).
2. **iOS workflow** — done 2026-12-02
   - [x] `build-ios.yml` runs on pushes to the `ios` branch: simulator tests → `TripGatorCore.framework` → XcodeGen → unsigned `TripGator.ipa` (download it from the run's *Artifacts*).
   - [ ] Attach the IPA (and the APK) to a GitHub Release once the app is worth installing.
3. **Prove the pod works on iPhone** — app built 2026-12-02 (version 0.1.0), **not yet tested on the bike**
   - [x] `TripGator-iOS/TripGator/Ble/PodLink.swift`: port of `TripperLink` (name scan → strongest pod, reverse-channel GATT service, PIN handshake, resume handshake, keepalive via the shared `KeepaliveScheduler`, reconnect to the saved pod).
   - [x] `TripGator-iOS/TripGator/UI/PodView.swift`: status, Pair / Connect now / Forget, PIN entry, clock, icon test, frame log with *Share log*.
   - [ ] On the bike: pair, icon test, ignition off/on reconnect (see section 12).
   - [ ] With the screen locked the link will drop: iOS pauses the keepalive in the background. This is fixed with background location in step 4.
4. **Ride screen**: Google Maps, place search, two-wheeler routes, turn-by-turn to the pod, background location.
5. **Routes and Settings**: saved multi-stop routes (30-day Google rule), avoid tolls/highways, map choice.
6. **OpenStreetMap offline mode** with MapLibre offline packs.
7. **Pixel Studio** (optional, tab is hidden on Android for now).
8. **README**: iOS install steps (SideStore/AltStore or TestFlight).

---

## 10. Decisions (2026-12-02)

- [x] **Installing: option A.** Unsigned IPA on GitHub Releases, installed with SideStore / AltStore. No paid Apple account.
- [x] **Repo: private for now** (changed 2026-12-02). Mac builds count 10× against the free 2,000 minutes; one `Build iOS` run takes about 3 minutes (≈30 minutes of allowance). It can go public later: section 11 checked it's safe.
- [x] **Bundle ID: `app.tripgator`**, same as Android. Each GitHub Release carries both the APK and the IPA.
- [x] **Minimum iOS version: iOS 16.**

---

## 11. Keeping the public repo safe

Checked on 2026-12-02, before making the repo public:

| Check | Result |
|---|---|
| API keys, passwords, keystores in any commit (full history) | None. Keys come from `local.properties`, `~/.tripgator/` or GitHub secrets, all outside git |
| Commit author email | GitHub's private no-reply address on every commit |
| `local.properties`, `*.jks`, `*.b64`, `signing.properties` | Ignored by `.gitignore` |
| `.claude/` and `Intelligence talks.md` | Not tracked (local exclude in `.git/info/exclude`) |
| Personal places in code/tests | Only general Bengaluru city-centre coordinates and a road name ("Officers Colony") in a test |

**Rules from now on**
- Secrets live only in GitHub secrets (`MAPS_API_KEY`, `MAPS_API_KEY_IOS`, `TRIPGATOR_KEYSTORE_BASE64`, `TRIPGATOR_KEYSTORE_PASSWORD`). Secrets are never given to builds started from other people's pull requests.
- No screenshots, ride logs, HCI snoop logs or exported routes from real rides in the repo. They can show home, work and pod addresses.
- **The Google key ships inside every APK/IPA**, and anyone can download those from a public release and pull the key out. The Android/iOS app restrictions help, but someone determined can copy the headers. So in Google Cloud:
  - Keep the app and API restrictions on both keys.
  - Set **daily quota caps** on Routes API, Places API (New) and the Maps SDKs (*APIs & Services → each API → Quotas*), low enough that abuse can't cost money.
  - Keep the **budget alert**.

---

## 12. Installing and testing the iPhone app (step 3)

**Get the IPA**
1. GitHub → *Actions* → **Build iOS** → newest green run → *Artifacts* → **TripGator-ipa**.
2. Unzip it: inside is `TripGator.ipa`. Put it on the iPhone (Files app, AirDrop from a Mac, or a cloud drive).

**Install it** (one-time setup in section 5, option A)
1. Open `TripGator.ipa` with **SideStore** or **AltStore** → it signs it with your Apple ID and installs it.
2. First launch: allow **Bluetooth**.
3. Refresh in SideStore/AltStore at least every 7 days, or the app stops opening.

**Test on the bike (parked)**
1. Force-quit the Royal Enfield app on *every* phone near the bike, and turn the Android phone's Bluetooth off, so it doesn't grab the pod first.
2. Open TripGator → **Pair Pod** → switch the ignition on (the pod advertises for ~30 s).
3. The status goes *Waiting → Connecting → Handshaking → Enter the PIN* and the pod shows a PIN. Type it → **Send PIN** → *Connected*, and the pod's clock is set.
4. **Icon test** → **Show**, then **Next** through the icons. Each one should appear on the pod and stay there (it's resent every 1.5 s).
5. Ignition **off** → status goes back to *Waiting*. Ignition **on** → it should reconnect by itself, without a PIN.
6. If anything fails: **Frame log → Share log**, and send the text. It shows every packet (the PIN is hidden).

**Known limits of this first version**
- Keep TripGator open on screen: with the screen locked or the app in the background, iOS pauses the keepalive and the pod drops the link after ~5 s. (Step 4 fixes this with background location, as navigation apps do.)
- iPhones never show Bluetooth addresses, so the pod is remembered by an identifier iOS gives it. After **Forget Pod** (or *Reset Network Settings*), pair again.
