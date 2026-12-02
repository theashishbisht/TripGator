# TripGator 🐊

<img src="branding/tripgator-logo-v1.svg" alt="TripGator: live long, travel long" width="320">

Your own Android app for the **Royal Enfield Hunter 350 Tripper pod** (BLE name `RE_DISP`, the small round
turn-by-turn pod). It also fits other bikes with the same pod (Meteor, Classic). Google Maps navigation, no RE account,
and a pixel-art studio for your photos.

> Independent personal project. Not affiliated with or endorsed by Royal Enfield or Google.

## Features

| | |
|---|---|
| **Google Maps** | Google map on the phone (dark, live traffic), Google place search, and **two-wheeler routes** from the Routes API (traffic-aware, with avoid tolls/highways options). Turn-by-turn goes to the pod. |
| **Offline when you need it** | A planned route rides with **no mobile data**: guidance runs on GPS alone. For trips with no signal at all, switch *Settings → Maps* to **OpenStreetMap** to get downloadable offline maps and saved routes that never expire. |
| **No disconnects** | Never drops the link from the phone side. Keepalives always beat the pod's 5 s watchdog. Instant reconnect when the pod comes back, and a foreground service so it keeps working with the screen off. |
| **No account** | Nothing to sign into. Pairing, routes and settings stay on your phone. |
| **Battery** | GPS only while navigating. Bluetooth scanning backs off while the bike is parked. The wake lock is released when the ignition goes off. |
| **Saved routes** | Multi-stop routes. Google routes are kept 30 days (Google's caching rule), then re-planned automatically next time you ride them online. |
| **Pixel Studio** (tab hidden for now) | Photo → 16×16 to 64×64 LED pixel art (Anime, Natural, Retro 16, Handheld, Mono), with an LED-panel preview, a round pod-size preview, and drawing tools (pencil, eraser, fill, colour picker, mirror, undo/redo). Export as PNG, or as RGB565 / RGB888 / C header for LED matrix panels. |
| **Future-proof** | Map, routing and search sit behind swappable providers (`RouteProvider`, `PlaceProvider`). Pixel art goes to displays through `PixelDisplay`. Adding a new service or screen doesn't touch the rest of the app. |

### About images on the Tripper pod
The Hunter 350's pod **can't show custom images, in any format**. Its firmware can only draw its built-in icons and
digits, and no known command transfers pixels. (Community analysis also links some opcodes on the same channel to
firmware updates, so blind experiments risk bricking the pod.) The Studio is ready anyway: the *Send to display* button
is wired to a `PixelDisplay` slot that's marked unsupported for the pod. If you ever see the official RE app put a
picture on the pod, record a Bluetooth HCI snoop log while it happens and the command can be added. The raw exports
work today with LED matrix frames and ESP32/HUB75 panels.

## 1. Get a Google Maps API key (once, free for one rider)

1. Open <https://console.cloud.google.com/>, create a project and add a billing account. Google requires a card, but
   personal use stays inside the monthly free allowance.
2. In **APIs & Services → Library**, enable: **Maps SDK for Android**, **Routes API**, **Places API (New)**.
3. In **APIs & Services → Credentials**, click **Create credentials → API key**.
4. Restrict the key: *Android apps* → package `app.tripgator` + your signing key's **SHA-1** (step 2 below), and
   *API restrictions* → the three APIs above.
5. Optional: set a **budget alert** (e.g. ₹100) under Billing so you'd hear about any surprise.

Without a key the app still works, in OpenStreetMap mode.

## 2. Make one signing key (keeps updates installable)

```bash
keytool -genkeypair -v -keystore tripgator.jks -alias tripgator -keyalg RSA -keysize 2048 -validity 10000
keytool -list -v -keystore tripgator.jks -alias tripgator   # copy the SHA1 line into the API key restriction
base64 -w0 tripgator.jks > tripgator.jks.b64                 # macOS: base64 -i tripgator.jks
```
Keep `tripgator.jks` safe and **never commit it**.

## 3. Build the APK

**GitHub Actions (no Android Studio needed)**
1. Push this folder to a **private** GitHub repo.
2. In *Settings → Secrets and variables → Actions*, add:
   `MAPS_API_KEY`, `TRIPGATOR_KEYSTORE_BASE64` (contents of `tripgator.jks.b64`), and `TRIPGATOR_KEYSTORE_PASSWORD`.
3. The **Build APK** workflow runs the tests and builds the app. Download the `TripGator-apk` artifact and install it on your phone.

**Android Studio**: put `MAPS_API_KEY=your_key` in `local.properties` (it's ignored by git), then *Run*.

## 4. First ride checklist (bike parked)

1. Force-stop the official Royal Enfield app.
2. **Pod** tab → **Pair Pod** → switch the ignition on (the pod only advertises for ~30 s) → type the PIN it shows.
3. **Settings → Allow unrestricted battery** (essential on Redmi/Realme/Vivo/Oppo/Samsung). On Xiaomi also enable *Autostart*.
4. **Pod → Icon test**: check the arrows, especially *Roundabout clockwise* and *U-turn (clockwise, India)*.
5. **Ride** tab: search a place, tap **Ride**, and do a slow lap.

## Project layout

```
core/  shared Kotlin Multiplatform code (Android + iOS) + unit tests
       protocol/  pod packets, CRC, safety whitelist, keepalive rules
       nav/       route tracking, Google/OSRM manoeuvre parsing, pod frames, day/night
       image/     pixel-art engine (styles, palettes, outlines, dithering, edit ops, LED exports)
app/   Android
       ble/       TripperLink (BLE link: GATT client and server, reconnects)
       data/      providers (Google Routes/Places, OSRM/Nominatim), parsers, saved routes, settings
       studio/    Pixel Studio state, image I/O, exports, PixelDisplay slot
       ui/        Compose screens (Ride, Routes, Studio, Pod, Settings), Google + MapLibre maps
TripGator-iOS/  iPhone app (in progress, see TripGator-iOS/IOS-making.md)
```
`./gradlew :core:test` replays packets captured from real Tripper pods (byte-exact), and also tests the Google turn
mapping and the pixel-art engine.

## Credits
The pod protocol comes from community work: WazeTripper (jnsdias), Hunter Lab (sergiobfj) and OpenTripper
(pedagogico-dev). TripGator's code is original. Google Maps Platform (Maps SDK, Routes API, Places API) is used under
Google's terms. Map data in OpenStreetMap mode is © OpenStreetMap contributors (OSRM, Nominatim, OpenFreeMap).
