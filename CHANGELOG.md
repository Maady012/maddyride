# Changelog

Highlights only. Protocol evidence and open questions live in
[docs/PROTOCOL.md](docs/PROTOCOL.md), [docs/NAVIGATION.md](docs/NAVIGATION.md)
and [docs/CAPTURE.md](docs/CAPTURE.md).

## v4.4.3 — 2026-12-22 (versionCode 58)

- **Service & document reminders.** Analytics → Rides & Tips now has a Documents card for Insurance, PUC and RC expiry dates (tap to set, "Clear" to unset). Status turns orange within 30 days and when expired. The Next Service tile (km + days) feeds the same alert.
- **One reminder notification per day** when service is due/due soon (within 500 km or 14 days) or a document is due/expired. Silent when everything is OK or unset; needs the notification permission the app already asks for. Checked at app start, after a ride saves, and when you edit a date.
- Stored in SharedPreferences, so no database change and no risk to rides/fill-ups. Pure date logic is unit-tested (`ReminderCalculatorTest`).
- **TVS Cloud screen is service-only now.** Mobile + OTP sign-in stays; after sign-in the screen shows just **Next Service**, **Last Service** and the dealer **Service History** — VIN, fuel bars, mileage, speeds, RPM, CO₂ and cloud rides are no longer shown. Next service is calculated from your closed dealer job cards and advances through every service: 1st free → 2nd free → 3rd free → periodic paid every 6000 km from the last service odometer. An unclosed free service is shown as due instead of being skipped. Session expiry is now caught on every TVS call, and non-JSON server responses show a plain error message.

## v4.4.2 — 2026-12-22 (versionCode 57)

- **Updates can no longer wipe your data.** The database upgrade path used to drop every table when the schema changed, which would have erased all rides, fill-ups and routes on a future update. It now adds missing columns in place, and a new Robolectric test upgrades an old database and proves every row survives.
- **Backups are complete now.** Export used to leave out fill-up notes, battery voltage, engine temperature, RPM, throttle, 0–60 time, trip F metres, cluster economy/DTE, service/MIL/side-stand flags and **all route waypoints**. Export format v3 includes them; importing a v2 backup still works (missing fields fall back to defaults), and a round-trip test checks every field.
- **Feature flags** (`prefs/FeatureFlags`): local on/off switches so a risky feature can be staged or disabled without a new APK.
- **Self-calibrating fuel gauge.** Gauge-estimated mileage (partial fills) no longer assumes 0.85 L per bar forever: once you have two full-tank fills, the app uses the median litres-per-bar measured from your own pump litres and bar readings. Falls back to 0.85 L until then.

## v4.4.1 — 2026-12-22 (versionCode 56)

- **Analytics accuracy audit** (data fetching, formulas and outputs traced end to end):
  - **Rides group by start day.** A ride crossing midnight was saved under the next day, skewing "Today" and "This week".
  - **Riding-style stats are time-based now.** Telemetry arrives at the BLE frame rate (~10 Hz), not once a second. Harsh brakes and smooth starts now measure acceleration over a 0.5 s window of real elapsed time (the old per-frame math missed almost every hard brake and called nearly every start smooth). Eco/Cruise/Power shares, idle share, ISG seconds and average speed are true time shares.
  - **No invented range.** Est. range / until-reserve show "—" until a real km/L exists (fill-ups or cluster) instead of silently assuming 45 km/L. CO₂ saved is hidden until there is a real figure. Same for the Full Fuel Report card.
  - **Fuel tab ₹/km** no longer divides the month's fuel cost by a 1 km placeholder when no rides were logged that month (it showed a huge ₹/km).
  - **Running cost fixed.** Full Fuel Report "Running cost" now excludes the first fill-up (it only topped the tank for the tracked distance), so ₹/km is not overstated by one fill.
  - **Monthly summary km/L** now comes from fill segments ending in that month, instead of dividing one month's riding by another month's fill litres (null when no segment ends in the month).
  - **No fake ISG measurement.** The suggestion no longer claims "ISG covers X% of idle" (the telemetry has no ISG flag, so it was always 0%); high idle share now gives a plain switch-off tip.
  - **Battery tile fixed.** Rides & Tips showed 1.2 V instead of 12.4 V (decivolts divided by 10 twice).
  - **Service-due prediction fixed.** It now averages km over 30 calendar days (not just the days you rode, which overstated daily use and made service look due sooner), and shows distance only ("Next Service: In N km") until there is riding history — no placeholder 20 km/day.
  - **Ride Detail:** the "ISG Idle Saved" tile is hidden when no ISG time was recorded (the scooter sends no ISG signal, so 0 s looked like a measurement).
  - **Small fixes:** Today/week/month refresh after midnight; Fuel Report fill-up odometer fallback includes the last fill-up; trend chart uses only valid segments; "1 fill-up" wording.

## v4.4.0 — 2026-12-22 (versionCode 55)

- **Cloud sync now saves every recorded field.** Fill-up notes were never
  written to the cloud backup, and nine ride fields the tracker records
  (start/end battery voltage, start/end fuel bars, cluster average km/L,
  cluster distance-to-empty, MIL, side-stand trigger, service-due) were
  dropped by the codec. All of them now round-trip through Supabase; older
  backups still decode and merge unchanged.
- **Exact mileage from full-tank-to-full-tank fills.** When two consecutive
  fills are both marked Full Tank, the litres pumped at the second fill are
  exactly what was burned over that distance, so km/L is computed from pump
  litres with no gauge guesswork. Partial fills still use the six-bar
  estimate. Segments under 30 km or 0.8 L are ignored as noise, the headline
  mileage prefers exact segments, and every segment is tagged **exact** or
  **estimated**.
- **Mileage suggestions.** The Fuel report and the Rides tab now list short
  tips built from your own data: how to get an exact number when you have
  none, best-vs-worst fill spread, cluster economy vs real fill-up mileage,
  time in the Power zone (>65 km/h), harsh braking rate, smooth-acceleration
  share, idle time vs IntelliGo use, and short-trip effect. If riding looks
  efficient it says so.
- **Analytics screen rebuilt from scratch.** A glance strip (mileage, est.
  range, odometer) stays on top above three tabs:
  **Mileage** (real km/L with Exact/Estimated badge, last/best/worst segment,
  efficiency trend, how-to card), **Fuel** (tank level, range, recent
  fill-ups with edit, full report button), and **Rides & Tips** (recent rides,
  all-time dashboard, riding style, suggestions, next service). A **Fill-Up**
  button is always visible in the header; the cloud pill opens History &
  Backup. Everything from the old screen is kept — auto-refill confirmation,
  JSON export/import, CSV export, ride detail, driving tips, telematics log.

## v4.3.0 — 2026-12-22 (versionCode 54)

- **Dashboard remembers the last scooter data while offline.** The last
  cluster snapshot (odometer, fuel bars, top speed, average economy,
  battery, engine mode, firmware, check-engine, timestamp) is saved to
  disk while connected and restored when the app starts again. Overview
  and Analytics now show those values with an "Offline — last known,
  updated …" caption instead of a screen of dashes; current speed and RPM
  still show `—` while disconnected. The Analytics connection pill uses
  the real link state (it used to treat any telemetry as "connected"), and
  mileage falls back to the cluster's 0x19 economy when fewer than two
  fill-ups exist.
- **Tap the Fuel & Tank card for a full Fuel & Performance report:**
  live/last-known fuel level, estimated range and reserve range, real-world
  mileage (best/worst/latest segment), fuel spend and cost per km,
  efficiency trend chart, ride performance summary (rides, distance, eco
  score, top speed, estimated fuel used/cost, harsh brakes), monthly fuel
  summary per month, consistency warnings, and the full fill-up history.
- **Edit or delete any logged fill-up.** Every fill-up row (in the Fuel
  report and the History dialog) has Edit and Delete actions. The sheet
  now edits date/time, odometer, litres, cost, full-tank flag, before/after
  gauge bars and notes, validates inputs, shows the computed price per
  litre, and recalculates mileage/segments immediately. Deletions and
  re-keyed edits are tombstoned so Supabase sync cannot restore an old
  copy.
- **Six-bar fuel calibrations now applied everywhere.** Telemetry accepts
  only 0–6 bars for every model (raw 7 is rejected, not clamped to full),
  the auto-refill detector uses six bars and the 5.1 L Jupiter 125 tank,
  and segment mileage is computed from recorded gauge bars instead of the
  old 8-bar percentages. Fuel mapping remains PROVISIONAL until checked
  against the live dash.

## v4.2.1 — 2026-12-22 (versionCode 53)

Fixes for the three known issues found in the first v4.2.0 morning log:

- **The "associate vehicle" prompt no longer reappears after a rejection.**
  A declined dialog (`user_rejected`) and a cancelled dialog are recorded as
  a decision, so the app asks once instead of on every launch. Tapping
  **Allow** in More → Connection still asks deliberately, and an approved
  association that later disappears is still re-requested.
- **The connection handshake is sent once per connect.** The notification
  subscription callback and `onConnected` share one once-per-link guard, so
  rider name, mobile-data keepalive, location/climate frames and the weather
  fetch are no longer duplicated.
- **Passive-wait watchdog interval raised from 3 to 10 minutes** (600 s).
  Still self-heals a silently dropped `connectGatt(autoConnect = true)`
  registration, with far fewer close/re-register cycles overnight.

## v4.2.0 — 2026-12-22 (versionCode 52)

- **Screen-off auto-connect.** With Auto-connect on, the app waits with a
  passive BLE connect (`connectGatt(autoConnect = true)`), so the phone
  connects when the scooter is switched on hours later without the screen
  ever being on. Boot, sticky restart and app launch all start passively.
  After a drop it tries two quick active reconnects, then waits passively.
  Verified on a Jupiter 125 SmartXonnect on 2026-12-22: passive connects
  at 09:24 and 09:35 with the app never opened.
- **Companion Device re-association.** If Android has dropped the
  companion association (or only the old "already asked" mark exists),
  the app asks again. More → Connection shows **Background connection:
  Allowed / Not allowed** with an **Allow** button.
- **Telemetry matches what the Jupiter 125 actually sends.** Removed
  never-received tiles (engine temperature, throttle, 0–60, Trip F,
  distance-to-empty, instant economy, service due, side stand) from
  Overview, Analytics and Ride Detail, and surfaced the real fields
  (current speed, top speed, RPM, average economy, battery voltage,
  ECO/Power mode, check-engine status, firmware). Fuel percentage now
  uses the six-bar gauge (`Telemetry.FUEL_BAR_MAX`), not eight.
- **Ride tracking:** ghost micro-rides (under 0.2 km or 30 s moving) are
  discarded, the GPS sampler resets per ride, fixes worse than 25 m
  accuracy are ignored, odometer jumps are clamped, and the cloud merge
  no longer restores ghost rides. Per-ride and all-time Analytics
  dashboards with maps and CSV export.
- **Reconnect fixes** from earlier reviews: negative-attempt delay clamp,
  low engine-temperature readings ignored, fuel low-nibble decoding,
  handshake sequence, and BLE writes retried while the stack reports busy.

### Known issues in v4.2.0 (fixed in v4.2.1)

- **The "associate vehicle" system prompt reappears on every app launch
  after being rejected.** Android reports a declined dialog as
  `onFailure("user_rejected")`, which cleared the "already asked" mark,
  so the next launch asked again. The passive BLE wait is unaffected.
- **The connection handshake is sent twice per connect.** Both the BLE
  notification-subscribed callback and `onConnected` start the handshake,
  so rider name, mobile-data keepalive and location/climate frames (and
  the weather fetch) go out twice. The cluster tolerates it.
- **The passive-wait watchdog refreshes every 3 minutes.** While the
  phone is awake it closes and re-registers the passive connect every
  3 minutes (in deep sleep the timer stretched to 6–20 minutes). Harmless
  in the 2026-12-22 log — 74 refreshes overnight and both morning
  connects still caught the scooter — but needless churn.

## v4.1.0 — 2026-12-15 (versionCode 51)

- **Ntorq 150 TFT** is now a supported model: its cluster scrambles
  frames (XOR 0xEA), handled by a transport codec so drivers and logs
  still see plain frames. TFT telemetry, navigation (including
  cluster clear at route end), music title/artist/time frames,
  WhatsApp/Facebook/Instagram **counts**, caller frames, and the
  cluster accept/reject buttons (`ANSWER_PHONE_CALLS`, with the
  headset-hook fallback when declined) are supported. Every other
  model builds identical bytes to before.
- Night-mode flips no longer end in-app navigation (`uiMode`/`density`
  config changes handled).
- Transport hardening from the code-quality series: BLE writes the
  stack reports busy are retried, writes are held until subscribed,
  caller ID comes from the phone-state broadcast (a message no longer
  replaces a call), group-summary notifications are no longer mirrored
  as messages, and link state lives in a dedicated LinkController.
- Structure: protocol cleanup with byte-identical pin tests,
  MapNavViewModel, thinner MainActivity with AppViewModel and
  observable prefs, MoreScreen split into sections with externalised
  strings, and Roborazzi screenshot tests for every screen
  (light/dark) in CI.

## v4.0.3 — 2026-12-14 (versionCode 50)

- Dark-mode switch no longer ends in-app navigation: `uiMode` (and
  `density`) added to MainActivity's handled config changes. Without
  `uiMode`, a night-mode flip recreated the activity, wiping the
  navigation session held in Compose state (route, destination,
  banner) — reproduced on API 37 with activity relaunch logs and no
  touch input (Discussion #8).

## v4.0.2 — 2026-12-14 (versionCode 49)

- Privacy: the Home “Last Parked” card no longer shows the raw parked
  latitude/longitude on the main screen. It shows a neutral subtitle
  instead (the ago/away info and tap-to-open behaviour are unchanged).

## v4.0.1 — 2026-12-14 (versionCode 48)

- Boot/presence/sticky-started processes now register protocol drivers:
  `Nucleus.init()` ran only in the activity, so a process started by the
  boot receiver, companion presence or sticky restart resolved every
  model to the generic driver — connected, but decoding nothing.
  `RideService.onCreate` now registers too (idempotent).
- Voice guidance no longer writes the spoken instruction (street
  names) to the log, and exported logs redact announce lines left by
  older builds.

## v4.0.0 — 2026-12-14 (versionCode 47)

Major release: in-app navigation graduates, and the 0.3.x hardening
series ships as one stable line.

- **In-app navigation (OpenStreetMap)**: keyless tiles, Nominatim
  search with recent destinations, OSRM routing with alternatives,
  spoken turn guidance at real distances, automatic rerouting, and
  screen-off guidance. The map is full-bleed with floating overlays
  (search pill, maneuver banner, Start/Stop, remaining/ETA pill,
  zoom/recenter rail); Follow, Steps and route-alternatives live in a
  Menu. Everything mirrors to the cluster over the same HUD as
  provider-notification navigation — no Google account, no API key,
  no TVS contact.
- **Google Maps mirroring** end-to-end including screen-off, with the
  pictogram/readout fixes from the 0.3.x line.
- **Reliability**: GATT writes time out instead of wedging the link
  forever; boot resume falls back correctly when the location
  foreground-service type is refused from the background; sticky
  restart and companion-presence auto-connect actually reconnect
  (manifest feature declaration added); declining a caller-ID
  permission now turns the switch off instead of leaving it
  apparently on.
- **Guidance correctness**: follow mode cancels only on a genuine
  pan, voice guidance announces actual distances, progress tracking
  is hinted to the rider's along-route position, and the engine
  ticks on time so a stationary off-route rider still reroutes.

## v0.3.27 — 2026-12-13 (versionCode 46)

- Extra-apps picker: suggestions no longer re-offer packages that are
  already in “Added” (Maps appeared in both lists with a no-op Add
  button). The suggestion pool refreshes on add/remove.

## v0.3.26 — 2026-12-13 (versionCode 45)

- Presence auto-connect can now actually associate: the manifest was
  missing `android.software.companion_device_setup`, so every
  `CompanionDeviceManager.associate()` call was refused while the More
  switch happily read On. Declared (not required) alongside the existing
  companion permissions/service.
- Extra-apps picker: manually added package names are now validated
  against the installed-apps list. A typo previously persisted forever
  as a dead entry in “Added” (verified on device with a bogus package);
  duplicates and this app’s own package are rejected too, with an inline
  error.

## v0.3.25 — 2026-12-13 (versionCode 44)

- Boot resume fixed: starting the ride service from the boot receiver
  failed on Android 14+ because the `location` foreground-service type is
  refused from the background without background-location eligibility —
  the service stopped itself (blaming Bluetooth in the log) and never
  connected. Startup now falls back to a `connectedDevice`-only
  foreground entry and widens to the location type once the app is
  foregrounded again.

## v0.3.24 — 2026-12-13 (versionCode 43)

- Scan: Back with a device row expanded (the model picker) now collapses
  the row instead of closing the whole scan screen and stopping the scan.
  A second Back closes Scan as before.

## v0.3.23 — 2026-12-13 (versionCode 42)

- More → Alerts: declining a caller-ID permission (phone state, contacts
  or call log) now actually turns "Phone & app calls" off. The switch and
  its preference previously stayed On after a denial — at first run and
  via the toggle's re-ask alike — claiming caller display was active with
  no permission behind it. The preference reverts on denial and the
  switch re-reads it on resume; toggling on again re-asks only what is
  still missing.

## v0.3.22 — 2026-12-13 (versionCode 41)

- In-app navigation: the guidance engine now also ticks once a second
  while navigating, not only on new GPS fixes. A rider stopped off-route
  (or a provider repeating an identical fix) previously never triggered
  the reroute timer, because an unchanged position does not relaunch the
  effect that evaluates it.

## v0.3.21 — 2026-12-13 (versionCode 40)

- In-app navigation: the map is now full-bleed with floating overlays
  instead of stacked panels that squeezed it to a strip (in landscape the
  map was ~100 px tall). Search lives behind a pill, Follow/Steps/
  route-alternatives/Stop moved into a Menu (Steps open as a dialog),
  Start/Stop sits bottom-left, remaining/ETA bottom-center, and zoom/
  recenter on the right rail.
- Follow mode can no longer switch itself off: the map's initial
  programmatic centring sometimes fires its scroll event >500 ms late,
  which looked exactly like a user pan. Follow now cancels only on a
  genuine single-finger pan past touch slop (pinch/taps never cancel it),
  and the map returns to north-up when follow is off instead of staying
  at the last heading.
- Voice guidance announces the actual distance to the turn; starting a
  navigation already 100 m from the turn no longer says "350 meters".
- Progress tracking is biased to the rider's last along-route position, so
  loop/parallel geometry cannot snap progress across the route; the
  keyboard search key now submits a search; a missing GPS fix says so
  instead of leaving Start silently disabled; a reroute finishing after
  Stop no longer resurrects the route.

## v0.3.20 — 2026-12-13 (versionCode 39)

- BLE transport: a GATT write that the stack never answers no longer wedges
  the write lock forever (it silently killed keepalive, navigation frames
  and rider-name updates on 2026-12-13). Writes now time out after 3 s, the
  link is closed, and the existing reconnect backoff takes over.

## v0.3.19 — 2026-12-13 (versionCode 38)

- In-app navigation: rotating the device no longer loses the navigation
  session (the activity now handles orientation config changes instead of
  recreating), and follow mode no longer cancels itself on the map's
  initial centering.

## v0.3.18 — 2026-12-13 (versionCode 37)

- In-app navigation: follow mode no longer cancels itself — programmatic
  centering is timestamp-guarded so only a genuine user pan turns follow
  off. Dropped pins are no longer recorded as recent destinations.

## v0.3.17 — 2026-12-13 (versionCode 36)

- In-app navigation: fix the follow-cancel listener signatures
  (`MapListener.onScroll(ScrollEvent)`) so the build passes and panning
  the map reliably turns follow off.

## v0.3.16 — 2026-12-13 (versionCode 35)

- In-app navigation: the destination search block collapses while
  navigating (map gets the space), and the follow camera no longer fights
  the rider — it only drives while navigating, panning the map turns
  follow off, and the recenter button brings it back. The map can finally
  be explored freely.

## v0.3.15 — 2026-12-13 (versionCode 34)

- In-app navigation: pinch-to-zoom now works (osmdroid's multitouch
  controller is off by default and must be enabled explicitly), and the
  map view receives proper resume/pause lifecycle forwarding.

## v0.3.14 — 2026-12-13 (versionCode 33)

- In-app navigation: clip the heading-rotated map to its layout bounds so
  it no longer draws over the maneuver banner and controls.

## v0.3.13 — 2026-12-13 (versionCode 32)

- In-app navigation map tiles: standard OpenStreetMap tiles in both themes.
  The CARTO dark basemap now requires an API key (tiles come back
  watermarked), so the app chrome follows the theme while the map stays
  keyless.

## v0.3.12 — 2026-12-13 (versionCode 31)

- In-app navigation is now full-featured: large next-turn banner with arrow
  and distance, remaining-distance/ETA/speed bar, spoken turn guidance
  (on-device TTS at 350/150/60 m), route alternatives to choose from,
  automatic rerouting when well off-route, follow-me camera with
  heading-up rotation, zoom/recenter controls, tap-the-map destination drop,
  multi-result place search with recent destinations, a turn-by-turn steps
  list, and theme-aware map tiles (dark CARTO basemap in dark mode).

## v0.3.11 — 2026-12-13 (versionCode 30)

- In-app navigation now keeps updating with the screen off: the ride
  service enters foreground with the `location` type (only when a location
  permission is granted), so GPS delivery continues in the background
  instead of freezing the HUD at its last instruction. Verified on a
  tablet against the cluster simulator with a mock-GPS ride, screen off.

## v0.3.10 — 2026-12-13 (versionCode 29)

- In-app navigation (keyless): new **In-app navigation (OSM)** screen with an
  OpenStreetMap view, Nominatim place search and OSRM routing — its own
  maneuver engine publishes into the same HUD/session pipeline as provider
  notifications, so turn-by-turn reaches the cluster with no other maps app
  involved. Network access (`INTERNET`) is used only by this feature, against
  fixed OSM/OSRM/Nominatim hosts; CI continues to assert the exact merged
  permission set.
- Verified end-to-end on a tablet against the laptop cluster simulator with
  a mock-GPS ride: Google Maps navigation (including with the screen off)
  and in-app navigation both mirror distance, ETA and pictogram updates.

## v0.3.9 — 2026-12-11 (versionCode 28)

Full-codebase review release. Highlights:

- Navigation: roundabout ordinal exits resolve correctly ("second exit at
  the roundabout" is exit 2, not 1; Spanish `segunda`/`tercera salida`
  likewise); destination/exit/fork phrases beat generic left/right; unknown
  pictograms fall back to straight, not left. The TVS provider's trip-metrics
  string is no longer mistaken for a street (line 2 stays clean and its
  rolling window no longer resets every repost). Clock-only ETAs with a
  trailing "ETA" word and 24-hour clocks parse. The Google Maps arrow
  classifier now handles dark (non-white) arrows and 3px shafts, and the
  icon is only rendered when text resolution found no pictogram. The bridge
  caches the Jupiter pictogram-by-name frame only after a successful write
  and advances rolling windows only on successful sends.
- Protocol: inbound frames must have the fixed 20-byte shape, terminator and
  (for layouts) an accepted start byte — short/bad frames no longer refresh
  telemetry freshness. Keepalive bytes follow the per-model layouts
  (Jupiter byte 5 = 0, network code at byte 11, unknown ambient no longer
  claims a fabricated 25 °C). UTF-8 truncation no longer mangles astral
  characters. Frame-table fixes (calibration reserved field, Wi-Fi password
  field overlap, SM3 end byte). Dead builders/catalogues removed; the
  superseded zero-clock keepalive is renamed `mobileDataLegacyNoClock`.
  Capability flags made truthful (Ntorq caller/text on, calibration/Wi-Fi
  off, find-my off for the 125 Race).
- Transport/session/log: `START_STICKY` restarts now actually resume the
  last connection (null intent was a no-op). GATT connects time out after
  15 s instead of hanging forever; async service-discovery failures retry
  and then fail the link loudly instead of sitting "connected" with no
  write path. The reconnect loop can no longer wedge on a stuck CONNECTING
  state. Bridge keepalive/navigation stop on disconnect; an alert that
  arrived while disconnected is replayed on reconnect. HUD/scanner state
  updates are atomic; scanner merges preserve device identity signals and
  a failed scan no longer leaves a timeout armed for the next scan.
  "WARMED UP" can fire again after a connect reset, and a ride retained
  across process death keeps its distance. Log exports now mask caller,
  navigation and media text frames (not just rider name/SMS), and Clear
  truncates the log files so the next export matches the screen.
- UI/build: Home cards are now derived from driver capabilities (models
  with the generic driver are no longer offered navigation/find-my they
  cannot perform). The phantom `INTERNET` permission and unused osmdroid
  dependency are removed, along with every embedded-maps claim that
  described code which never shipped; CI now asserts the exact merged
  permission set. First-run asks for location on Android 12+ too (Last
  Parked was dead there), caller-ID permissions can be re-asked from More,
  permanently-denied Bluetooth shows a path to system settings, and
  rotation no longer loses the scan screen or the pending permission
  operation. Find-My persists and re-syncs on connect; companion
  association can be retried after transient failure or an explicit
  toggle. Release notes are generated from this changelog, and the bump
  script refuses a release with no changelog section or a duplicate tag.
- Tools: `decode-snoop` tags frames by ATT opcode/value offset (and its
  fixture now builds real ATT Write Commands), `jupiter-bench` decodes
  keepalive time and calibration from the correct bytes, and
  `ntorq-bridge` now ticks its physics decay with ignition off.

## v0.3.8 — 2026-12-09 (versionCode 27)

- Back now closes Scan, returns to Home from any tab, and on Home asks before
  leaving: `Stop & exit` (same as More's `Exit app`) or `Keep running`. Back
  again dismisses the dialog, so repeated Back presses cannot stop the service.
- Navigation (Jupiter 110/125): send the pictogram-by-name frame (`0x5B 0x50`)
  the Jupiter driver already built but the bridge never sent, use the full
  17-character rows instead of the Ntorq 10/12 widths, and treat a
  `navigation` channel id as a live route for the stale-step watchdog (Maps
  often leaves the notification category null), so text no longer vanishes
  after ~60 s of quiet. Unverified on Jupiter hardware.


## v0.3.7 — 2026-12-02 (versionCode 26)

- Navigation: read Google Maps' turn arrow from the navigation notification's
  large icon (`Notification.getLargeIcon()`) and map it to a cluster pictogram,
  so Maps now produces real turn-by-turn instead of only "GO" + street. Text
  keyword resolution still wins when a provider supplies an instruction.
- The arrow grid is logged on change for calibration; JVM tests pin right/left/
  straight classification. This is verified against Google Maps' own icon,
  not against hardware.

## v0.3.6 — 2026-12-02 (versionCode 25)

- Navigation: fixed a regression in v0.3.5 where clearing `activeNavPackage`
  on notification removal weakened the stale-step watchdog. Google Maps
  cancels and reposts its nav notification ~9–13 s apart; removal no longer
  blinds the watchdog, the pending-clear re-checks liveness, and
  `activeNavPackage` is cleared only on a real clear.

## v0.3.5 — 2026-12-01 (versionCode 24)

- Navigation: after a BLE reconnect, the live navigation notification is
  replayed. Turns posted while the link was down were previously discarded and
  never recovered when the maps app went quiet — regardless of whether that app
  was in the foreground or the screen was locked.

## v0.3.4 — 2026-12-01 (versionCode 23)

- Navigation: the 60 s stale-step watchdog no longer blanks the cluster when
  Maps stops reposting because the rider opened the camera or another app. A
  quiet route keeps its last turn while the ongoing navigation notification is
  still present; a listener that is temporarily unbound also no longer clears.
  The policy is covered by JVM tests.
- Home: a **Start navigation** button under Mirror navigation opens a picker of
  installed maps apps (including rider-added ones, with an "Other apps…"
  chooser). Our app stays connected and keeps mirroring while the chosen app is
  in the foreground.

## v0.3.1–v0.3.3 — 2026-11-28/29 (versionCodes 20–22)

- v0.3.1: log-follow re-anchoring when the level filter changes; telemetry
  and log collection scoped to small composables.
- v0.3.2: permission and reconnect edge-case fixes.
- v0.3.3: scanner timeout preserved across filter changes (stale scan
  results pruned on stop; a changed filter no longer cancels the new
  scan's timeout); first-launch defaults test aligned to the Ntorq 125
  default model.

## v0.3.0 — 2026-11-28 (versionCode 19)

[Release](https://github.com/athulkrishna2015/TVSRideCompanion/releases/tag/v0.3.0).
First release carrying the v0.2.x work below.

- Navigation: any maps app via notification listener; extra maps, message and
  call apps selectable in More. Two-line cluster layout — maneuver on the
  10-character line 1, place/ETA rolling on the 12-character line 2.
- Spanish instructions parsed from notification content (not a UI locale
  switch); roundabout exits 1–7 and street-name road-word abbreviations.
- Alerts: notification-repost dedup, 60 s stale-nav watchdog, and a More-tab
  notification-access state that reflects the real listener bind.
- Telemetry/UI: low-fuel and engine warm-up/hot labels computed phone-side from
  telemetry (never sent to the cluster), model-aware Home cards configurable in
  More, `Exit app` stops the background service and companion observation,
  `Keep screen on` is foreground-scoped.
- Log/export: `Export…` uses the system Create Document picker (SAF); the
  app-scoped `adb pull` route still works. Log and JSON exports are redacted
  (MAC, nav text, call/message details, rider name, coordinates).
- Development: `tools/ntorq-bridge.py` is a local Ntorq bridge on
  `ws://127.0.0.1:8766` (`TVSBT800450`, no service UUID) — an app-level aid,
  not hardware verification. Outbound nav byte order remains UNVERIFIED.
- No TVS account/server; `INTERNET` is only for fixed-host map tiles, search and
  routing.

## v0.2.x — earlier releases (v0.2.0 … v0.2.15)

- v0.2.15: SAF log export, alert dedup / stale-nav watchdog / progress
  distance, low-fuel and engine warm-up/hot labels, listener bind state,
  tolerance of all-zero connect frames, documented outbound byte-order gap.
- v0.2.14: Spanish/content-driven navigation and roundabout rules, place-name
  fitting and rolling, route replay, ride-flow fixes, explicit `Exit app` action.
- v0.2.13: exported-log privacy fixes, media command constants, telemetry
  formatting fixes.
- v0.2.0–v0.2.12: protocol/simulator work and per-model drivers; see
  `git log v0.2.0..v0.2.12` for the individual changes.
