# TripGator instructions

How to set up, build, install, use and test the app. See `README.md` for features and background.
Commands are for Windows PowerShell, run from the project folder.

## 1. Requirements
- JDK 17
- Android SDK with `sdk.dir` set in `local.properties` (for example `sdk.dir=E:/Android/Sdk`)
- An Android 8 or newer phone with Bluetooth LE
- Optional: a Google Maps API key (without it the app uses OpenStreetMap)

## 2. Google Maps API key
1. In Google Cloud Console, create a project with billing.
2. Enable **Maps SDK for Android**, **Routes API** and **Places API (New)**.
3. Create an API key and restrict it to those three APIs.
4. Restrict it to Android apps: package `app.tripgator` plus your signing certificate's SHA-1. For debug builds:

   ```powershell
   & "C:\Program Files\Java\jdk-17\bin\keytool.exe" -list -v -keystore "$env:USERPROFILE\.android\debug.keystore" -alias androiddebugkey -storepass android
   ```
5. Add `MAPS_API_KEY=your_key` to `local.properties`. Never commit or share this file.
6. Set daily quotas (they cap use) and a budget alert (it only warns).

## 3. Build
```powershell
.\gradlew :core:test            # unit tests
.\gradlew :app:assembleDebug    # APK in app\build\outputs\apk\debug
.\gradlew :app:lintDebug        # report in app\build\reports
```
If `clean` fails with "Unable to delete directory", run `.\gradlew --stop` and try again.

For your own signing key and GitHub Actions builds, see the README. Moving from a debug build to your own key means
uninstalling first, which deletes saved routes and pairing (export the routes first in **Settings**).

**Review pages:** open `review/index.html` in a browser. Each build refreshes them; to refresh without building,
run `python review/update.py`. Tick **Auto-refresh** to leave it open.

**APK to install and share:** `.\gradlew :app:assembleRelease`, then use
`app\build\outputs\apk\release\app-release.apk`. Avoid debug builds on your daily phone: anyone with the unlocked
phone and USB debugging can read their data.

**Signing key:** release builds use the key in `%USERPROFILE%\.tripgator`. Keep a backup of that folder off this PC:
without it you can never update the installed app. Never share it, upload it or put it in the project. Debug builds
use a different key, so they can't be installed over a release.

## 4. Install
Turn on USB debugging, connect the phone, then:
```powershell
E:\Android\Sdk\platform-tools\adb.exe install -r app\build\outputs\apk\debug\app-debug.apk
E:\Android\Sdk\platform-tools\adb.exe logcat -s TripperLink AndroidRuntime
```
The second command shows pod connection messages and crashes.

## 5. First use
1. Force-stop the official Royal Enfield app.
2. Allow location, nearby devices and notifications.
3. **Pod** tab: tap **Pair Pod** with the ignition on, and enter the PIN the pod shows. The pod advertises for only
   about 30 seconds after ignition-on.
4. **Settings:** allow unrestricted battery use. On Xiaomi phones also enable Autostart.
5. **Pod** tab: run **Icon test** with the bike parked.

## 6. Daily use
| Tab | Use it to |
|---|---|
| Ride | Search, long-press or **Pick location**, choose a route, then **Ride** or **Save**; **Reconnect Pod** |
| Routes | Reuse saved routes and download offline maps |
| Pod | Pair, reconnect, screen mode, clock, icon test, frame log |
| Settings | Map engine, route options, pod display, battery, and export or import of saved routes |

- In OpenStreetMap mode, press the keyboard's search key to search.
- Google routes are kept for 30 days, then need planning again online.
- Tap **From** and then search to start somewhere else; **Swap** reverses the trip.
- Other roads show only with a single destination. To force a road, use **Pick location > Go via here**.
- The pod cannot show custom images, and its clock design cannot be changed.

## 7. Test checklist

### Without the bike
- [ ] The map shows your location.
- [ ] Change driving side and live traffic, force-stop, reopen: the app opens and keeps both.
- [ ] Search and routing work in Google mode and in OpenStreetMap mode.
- [ ] A saved route opens in airplane mode.
- [ ] A downloaded offline area shows without data (OpenStreetMap mode).
- [ ] **Pick location** places destination, start and via point exactly under the pin.
- [ ] Tapping a grey road selects it; **Ride** and **Save** use the selected one.
- [ ] The blue route is easy to see with traffic on, on the light and the dark map.
- [ ] Each rider marker shows on both maps; Bike and Arrow turn while moving.
- [ ] The keyboard closes after choosing a place and stays closed; tapping the search box, **From** or **To** opens it.
- [ ] Tapping **To** and searching replaces the destination.
- [ ] **My location** centres the map on you; while riding, dragging the map stays until you tap it.
- [ ] A route out and back on one road gives the right distances both ways.
- [ ] **Swap** reverses the route; a saved route keeps its start.
- [ ] **Export** makes a file. Delete one route, **Import** the file: only that route comes back.
- [ ] An imported Google route plans again online and rides.
- [ ] Importing some other file shows a message and changes nothing.
- [ ] **Show frame log** opens, and both Back buttons return to the Pod screen.

### With the pod, bike parked
- [ ] Pairing works.
- [ ] **Reconnect** recovers a lost link (note whether an ignition cycle was needed).
- [ ] Light and Dark visibly change the icon test screen.
- [ ] 24 h, 12 h, **Set time** and **Use phone time** change the pod clock, also after ignition off and on.
- [ ] Icons are correct, especially clockwise roundabouts and U-turn.
- [ ] It reconnects after ignition off and on.
- [ ] It reconnects after phone Bluetooth off and on.
- [ ] It stays connected for 15 minutes with the screen off.
- [ ] After **Forget this Pod**, it does not reconnect by itself.

### Moving (walk first, set up before you move)
- [ ] Arrows and distances match the road.
- [ ] A wrong turn recalculates.
- [ ] With mobile data off, a wrong turn shows Recalculating briefly, then guidance returns; rejoining the road resumes it.
- [ ] Guidance continues without mobile data.
- [ ] In a tunnel the distance keeps counting; after 30 s the Pod shows Recalculating; guidance returns outside.
- [ ] A loop route does not say "arrived" at the start.
- [ ] Arrival shows the destination icon, then navigation ends.
- [ ] The compass updates with the screen off.

## 8. Troubleshooting
| Problem | Try |
|---|---|
| Blank Google map or "Google 403" | Check the key, enabled APIs, SHA-1 restriction and billing, then rebuild |
| Pod not found | Close the official app, switch the ignition off and on, tap **Connect now** |
| Pod disconnects with the screen off | Allow unrestricted battery use |
| App crashes | Capture the `logcat` output above |

Remove your PIN and location details from logs before sharing them.
