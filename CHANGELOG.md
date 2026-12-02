# Change log

## Unreleased (on top of 0.2.0), 2026-11-29

### iPhone app, first version (iOS 0.1.0, `ios` branch), 2026-12-02
- New **TripGator-iOS** app with one Pod screen: **Pair Pod** with the PIN, **Connect now**, **Forget Pod**, clock sync
  (12 h / 24 h), the full **icon test** and the frame log with **Share log**. Not yet tested on the bike.
- Keep the app open on screen for now: iOS pauses the keepalive in the background. Background riding comes with GPS.
- Built on GitHub's Mac (**Build iOS** workflow) as an unsigned `TripGator.ipa`, installed with SideStore or AltStore.
- `core` is now shared by Android and iPhone, so both send exactly the same packets. Its tests run on both.
- Android: no change for the rider. GitHub build actions updated to current versions.

### Pod controls, pins and route choices
- **Reconnect** button on the Ride and Pod screens.
- **Pick on map:** move the map under a pin, then set it as destination, start or "go via here".
- Choose the starting point (search or pin) and **Swap** start and destination.
- Route choices: other roads show in grey; tap one, or its button, to choose it. Needs a single destination.
- Pod screen mode: **Auto / Light / Dark** for navigation, compass and icon test.
- Pod clock card: 24 h / 12 h (moved from Settings), **Set time**, **Use phone time**.
- Saved routes remember a chosen start.
- The frame log moved behind **Show frame log**, with a Back button.
- Removed the Studio tab. Its code stays in the project.

Clock faces were not added: no known command changes the Pod's clock design.

### Route backup and tunnels (0.4.0)
- **Settings > Saved routes:** **Export** saves your routes to a file; **Import** adds them back. Routes already on the
  phone are kept as they are.
- Google routes are exported as places only and planned again online, because Google allows copies for only 30 days.
- When GPS drops, the distance counts down at your last speed for up to 30 seconds and holds 50 m before the turn.
  After that the Pod shows Recalculating, with no distance, and the phone says "GPS signal lost" until GPS returns.
- Arrival now ends by itself even if GPS stops at the destination.

### Own signing key (0.3.5)
- Release builds use TripGator's own key instead of this PC's Android debug key. No other app change.
- Installing it over 0.3.4 or older needs one uninstall, which deletes saved routes, settings and pairing.
- A release build stops if the key is missing, instead of quietly using the wrong one.

**Rider test, 2026-11-30:** 0.3.4 reported working fine on the phone and the bike.

### Rerouting on a poor signal (0.3.4)
- "Recalculating" shows for at most 12 seconds; then the stored route guides again while the request continues.
- Getting back on the route cancels the request at once and guidance resumes.

### Audit fixes, keyboard and map buttons (0.3.3)
- The keyboard closes as soon as a place is chosen, when you tap the map, or search. It opens again when you tap the
  search box, or **From**, **Via** or **To** in the plan, which now replaces that place.
- **My location** is a small target button at the top right again, with a small **Pick location** below it.
- Guidance no longer jumps or slips backwards where a route returns along the same road.
- A shared place with `%` in its name no longer crashes the app.
- GPS stops when the app is in the background and you are not riding.
- Old positions are never used for planning; indoors, network position is used until GPS is ready.
- Dragging the map while riding stays put until you tap **My location**.
- Changing the clock while the Pod is away no longer sets an old time later. A stuck connection is retried.
- Search messages no longer hide route errors; "No places found" and "Turn on Location" are shown.
- The permission screen can open the phone's settings. Back returns to Ride. Rotation keeps the tab.
- Saving again keeps the route's name, and a failed save can't destroy the old copy.

### Route colour and rider marker (0.3.2)
- The chosen route is blue with a navy edge on both maps, so it no longer blends into green traffic.
- **Settings > Your marker on the map:** Dot, Bike, Arrow or Cube. Bike and Arrow turn the way you ride.
- **My location** button on the Ride screen for both maps (replaces Google's own button).

### Logo v1, title font and review site
- The v1 logo and icon are now used for the launcher, themed and notification icons, the README and the review pages.
- `branding/make_android_icons.py` makes the app icons from the newest icon SVG.
- Titles use Inter Tight Black capitals, in the style of The Odyssey film poster.
- App colours are defined once, in `Theme.kt`. The colours themselves did not change.
- The review folder is now a site: UI changes, Framework, change log, code changes, testing and security.

### Security (0.3.1)
- Install the **release** APK from now on: it can't be inspected over USB the way a debug build can.
- Places sent by other apps or web pages ask before they are added; bad coordinates and odd labels are rejected.
- The pairing PIN is hidden in the frame log, and only the linked Pod can add to it.
- Saved routes, settings and the pod address no longer go to cloud backup.
- Gradle download checksum and GitHub Actions versions are pinned; the workflow can only read the code.

### Logo
- New map-pin logo with "Live Long, Travel Long", as SVG in `branding/`. The launcher, themed and notification
  icons use its mark.

### Review page
- `review/index.html` shows status, screen drawings, this log, changed lines and the test checklist. It is rebuilt
  after every debug build.

### Earlier changes

### Fixed
- **Crash on launch after changing any setting.** Driving side and the live-traffic toggle shared one storage key.
  The toggle now uses `show_traffic`, and data written by the old build is read safely. A driving side that the old
  build had already overwritten returns to Left (India).
- A loop ride (ending where it started) could report "arrived" at the start.
- Turning phone Bluetooth off and on did not reconnect the pod.
- "Forget this Pod" kept scanning and could connect to a nearby pod.
- A PIN that failed to send still marked the pod as paired.
- After Android killed and restarted the background service, the pod link was not resumed.
- Older search and route results could overwrite newer ones, or change a ride that had ended.
- Planning a route before the first GPS fix never retried.
- A network failure with two-wheeler routing triggered a pointless second request.
- The compass could stop updating with the screen off, because the background service did not declare location use.

- Google errors are no longer reported as "needs internet"; the message now names the API and Google's reason.
- Added a **Retry** button when routing fails.
- The pod status label has a solid background.
- Studio's Undo, Redo, Mirror and Flip no longer sit off screen.

### Changed
- The Google map is now light by default; **Settings > Dark map** brings back the dark one.
- In OpenStreetMap mode, search runs only when you press the keyboard's search key (the Nominatim usage policy
  forbids search-as-you-type). Google mode still searches as you type.

### Added
- Unit test for loop rides.
- Backup rules for Android 8 to 11.
- Themed (monochrome) launcher icon for Android 13+.
- `CHANGELOG.md`, `AUDIT_LOG.md` and `INSTRUCTIONS_MODULE.md`.

### Maintenance
- Moved the launcher icon from `mipmap-anydpi-v26` to `mipmap-anydpi`.
- Replaced the deprecated list icon.
