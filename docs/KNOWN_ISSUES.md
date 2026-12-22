# Known issues awaiting hardware or an owner decision

## Fixed in v4.2.1 (found in v4.2.0)

Found in the on-device log of the first v4.2.0 morning (2026-12-22). All
three are fixed in v4.2.1.

- **The "associate vehicle" system prompt reappears on every app launch
  after being rejected** (`ui/app/CompanionAssociation.kt`). Android
  reports a declined dialog as `onFailure("user_rejected")`, which cleared
  the `companionAsked` mark, so the next launch asked again. The passive
  BLE wait kept working throughout (both morning connects came from it).
  Tapping Allow in More → Connection re-asks deliberately.
- **The connection handshake is sent twice per connect**
  (`transport/RideService.kt`). Both the BLE notification-subscribed
  callback and `onConnected` start `sendHandshakeSequence`, so the rider
  name, mobile-data keepalive, location/climate frames and the weather
  fetch go out twice. The cluster tolerates it.
- **The passive-wait watchdog refreshes every 3 minutes**
  (`transport/LinkController.kt`, `PASSIVE_WATCHDOG_MS`). While the phone
  is awake it closes and re-registers `connectGatt(autoConnect = true)`
  every 3 minutes; in deep sleep the timer stretched to 6–20 minutes.
  Harmless in the 2026-12-22 log (74 refreshes overnight, both connects
  caught the scooter), but needless churn with a small chance of closing
  a connect that is just starting.

Found by reading the code on 2026-12-14. **None has been reproduced.** Each one
changes what the cluster receives or shows, or how the phone acts on a cluster
button, so none should be changed without a live cluster or the owner's say-so.
Line numbers are as of commit `3c31429`.

## Bluetooth link

- **Back-to-back writes still do not wait for completion,** but a write the
  stack reports busy is now retried (up to 5 times, 15 ms apart) instead of
  dropped, and logged as `stack busy`. Against the simulator this recovered
  every busy write seen; a real cluster has not been checked yet.
- **Reconnect limit can be bypassed.** `reconnectAttempt` resets on `CONNECTED`
  (`RideService.kt:468`), which is published before service discovery
  (`ScooterBleService.kt:381`). A cluster that connects and then fails
  discovery is retried indefinitely.
- **Fixed 2026-12-15, checked against the simulator only:**
  - **A waiting reconnect could not be cancelled.** It cleared its own handle as
    its wait began. Picking another cluster during the wait was then switched
    back when the old retry fired, a disconnect left the retry running, and a
    connect timeout started a second retry chain. The handle now stays until
    the retry fires.
  - **The first write raced the notification subscription.** A frame sent
    while the descriptor write was pending (usually the rider name) was
    answered busy and lost without a log line. Writes now wait for the
    subscription to finish, and a failed rider-name write is logged.

## Cluster buttons

- **"Reject" sends the same key as "accept".** `CallButtons.handle`
  (`ClusterButtons.kt:92-99`) maps switch values 1 and 2 both to a headset-hook
  press. On a ringing call, hook answers.

## Navigation frames

- **One-row models get the control frame every 3 s, not 1.5 s.** The loop
  delay in `NavigationBridge.kt:275` uses the text-swap interval when the
  driver is not two-row; the class KDoc says 1.5 s.
- **`ManeuverResolver` rule order** (`Pictogram.kt:141-197`): bare `left`,
  `right` and `exit` rules run before the `head <compass>` rules, so "Head
  north on Exit Rd" resolves to the exit pictogram. `earlier` maps to exit and
  `merge` to right-at-junction.
- **OSRM `continue` ignores its modifier** (`OsrmRoute.kt:154`): a "continue
  left" step shows the straight arrow. Roundabout exit numbers are not used.
- **`distanceFromProgress` treats progress units as metres**
  (`NavParsing.kt:108`). Nothing guarantees a maps app uses metres there.

## Text sent to the cluster

- **Emoji runs are not collapsed.** The comment in `PacketBuilder.sanitize`
  says a run becomes one `X`; the pattern at `PacketBuilder.kt:331` has no
  quantifier, so a multi-codepoint emoji becomes several.
- **Truncate, then trim.** `sanitize` takes 17 characters and then trims
  (`PacketBuilder.kt:286-292`), so a space at the boundary costs a column.
- **`fitStreet` strips every non-ASCII letter and ignores `max`**
  (`NavShortCodes.kt:32-33`): "José" becomes "Jos". `streetLine` then runs the
  instruction compressor over the place name, dropping "in", "the", "a", "at".
- **Brightness frame year byte** is `YEAR and 0xFF` (`ClusterFrames.kt:171`;
  2026 gives `0xEA`), where the keepalive uses `% 100`. May be faithful to the
  vendor app.

## Phone-side state

- **Thermal and low-fuel alerts clear only on reconnect** (`Session.kt`).
- **A stale ride found at start is closed at "now" and left out of totals**
  (`RideLog.kt:114`).
