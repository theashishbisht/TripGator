# Audit log

## 2026-11-30: rider test (version 0.3.4)

The rider reported the app working fine on the phone and the bike. Individual checks were not recorded, so "untested"
below still means that no separate test of that item is on record.

## 2026-11-30: bug audit (version 0.3.3)

**Scope:** guidance, Pod link, location, planning, storage, permissions and screens, by reading the code.
**Not covered:** running on a phone or Pod.

| Severity | Finding | Status |
|---|---|---|
| High | Out-and-back routes: guidance could jump 1.5 km ahead or run backwards | Fixed, tested |
| High | A shared place with `%` in its name crashed the app (added in 0.3.1) | Fixed, untested |
| High | A place hours old could be used as your position | Fixed, untested |
| Medium | GPS kept running in the background after leaving the Ride screen open | Fixed, untested |
| Medium | Clock change while disconnected set a wrong time later | Fixed, untested |
| Medium | A connection that never finished was not retried | Fixed, untested |
| Medium | Map pulled back to you every second while riding | Fixed, untested |
| Medium | Denied permissions left no way forward | Fixed, untested |
| Low | "Officers Colony" ramp shown as an exit | Fixed, tested |
| Low | Search errors replaced route errors | Fixed, untested |
| Low | Pointless second Google request after a refusal | Fixed, untested |
| Low | Offline map offered for Google routes | Fixed, untested |
| Low | Saving could rename a route or damage its file | Fixed, untested |
| Low | Back closed the app from any tab; rotation lost the tab | Fixed, untested |
| Medium | In a tunnel the Pod kept the last distance until GPS returned | Fixed in 0.4.0: decision logic tested, not ridden |
| Medium | Guidance paused up to 40 s while a reroute request was running | Fixed in 0.3.4: decision logic tested, not ridden |
| Open | Google places stay in the plan if you switch to OpenStreetMap | Not changed |

## 2026-11-29: security review (version 0.3.1)

**Scope:** manifest, links from other apps, Bluetooth, storage, backup, logs, build tools and GitHub workflow.
**Not covered:** a penetration test, a scan of third-party libraries for known flaws, Google Cloud settings, running on a phone.

| Severity | Finding | Status |
|---|---|---|
| High | Published APK was debuggable, exposing saved places over USB | Fixed in the release build; 0.3.0 download still to be removed |
| Medium | Any web page could add a destination and trigger routing | Fixed; link parsing tested |
| Medium | Saved routes and pod address were included in cloud backup | Fixed |
| Low | Pairing PIN visible in the frame log | Fixed, untested |
| Low | Any Bluetooth device could fill the frame log | Fixed, untested |
| Low | Build downloads and workflow actions not pinned | Fixed |
| Open | Google key can be extracted from any APK | Limit it in Google Cloud: restrictions and quotas |
| Open | Signed with the Android debug key from this PC | Fixed in 0.3.5: own 4096-bit key |
| Open | The Pod protocol has no encryption of its own; a nearby device could imitate a Pod | Pair away from other bikes |


## 2026-11-29

**Scope:** code review of the `core` and `app` modules, a debug build, unit tests and Android lint.
**Not covered:** running on a phone, Bluetooth behaviour with a real pod, live Google API calls, security testing.

**Status words**
- **Fixed, tested:** an automated test covers it.
- **Fixed, untested:** it compiles, but nothing has exercised the behaviour.
- **Open:** not changed.

### Findings

| # | Severity | Area | Finding | Status |
|---|---|---|---|---|
| 1 | Critical | Settings | Two settings shared the key `traffic` with different types, so the app would crash on launch after any setting change (found by reading the code) | Fixed, untested |
| 2 | High | Navigation | Loop rides could report arrival at the start | Fixed, tested |
| 3 | High | Bluetooth | No recovery after Bluetooth was switched off and on | Fixed, untested |
| 4 | Medium | Pairing | Forgetting a pod left scanning active | Fixed, untested |
| 5 | Medium | Pairing | A failed PIN send still saved the pod as paired | Fixed, untested |
| 6 | Medium | Background | Restarted service did not resume the pod link | Fixed, untested |
| 7 | Medium | Planning | Stale search or route results could overwrite newer state | Fixed, untested |
| 8 | Medium | Planning | No retry when the first GPS fix arrived late | Fixed, untested |
| 9 | Medium | Compass | Updates could stop with the screen off | Fixed, untested |
| 10 | Medium | Search | Search-as-you-type against Nominatim broke its usage policy | Fixed, untested |
| 11 | Low | Routing | Redundant retry after a network failure | Fixed, untested |
| 12 | Low | Backup | No backup rules for Android 8 to 11 | Fixed, untested |
| 13 | Low | UI | Missing themed icon, redundant icon folder, deprecated icon | Fixed, untested |
| 14 | Low | Dependencies | Newer versions of four AndroidX libraries exist | Open: upgrade after on-bike testing |
| 15 | Low | Logging | Lint suggests the Timber library instead of `Log` | Open: not needed |
| 16 | Note | Coroutines | `runCatching` catches cancellation; later `ensureActive()` calls handle it | Open: style only |

### Verification results
- Unit tests: 4 passed, 0 failed.
- Android lint: 0 errors, 5 warnings (items 14 and 15).
- Clean debug build: successful.

### Things to keep in mind
- Only the pure Kotlin `core` module has tests. Settings, Bluetooth, GPS, search and UI have none.
- The README says some pod icons (clockwise roundabouts and U-turn) are not independently confirmed. Check them with
  **Icon test**.
- The folder is not a git repository, so there is no history to compare these changes against.
