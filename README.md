# motion

A Fire TV **game** controlled by moving your phone — no location permission needed by default. Hold the phone upright (as in your pocket) and walk forward / left / right / back: your smiley on the TV moves the same way in real time. Dodge the randomly roaming red monster, grab the gold stars for points. The phone and the Fire TV only need to be on the same Wi-Fi network. No internet connection or cloud account is required.

## Modules

| Module    | App               | Runs on       | Purpose |
|-----------|-------------------|---------------|---------|
| `:tv`     | Motion TV         | Fire TV       | Animated game scene (starry sky, smiley player, roaming monster, stars, score, game over), WebSocket server, guided on-screen calibration, movement mapping |
| `:mobile` | Motion Controller | Android phone | Auto-discovers the TV, sends movement (motion sensors by default, GPS optional), calibration buttons, mirrors the TV's instructions on its own screen |

## Input modes (phone app)

- **Motion sensors (default, no permission needed):** the phone double-integrates the linear accelerometer (with dead-band + damping) while held upright, giving dead-reckoned movement in meters: phone top = forward, phone right = right. Sent at 10 Hz as `{"type":"motion","forward":...,"right":...}`. Best indoors / without GPS; slight drift is normal — re-tap "Set as center (OK)" to re-zero.
- **GPS location (optional switch):** asks for location permission, streams GPS fixes every ~250 ms as `{"type":"location","lat":...,"lon":...,"acc":...,"heading":...}` — but only when the phone actually moved more than 0.7 m since the last sent fix (plus a 2 s heartbeat), so a static phone sends nothing.

## How it works

1. The TV app starts a WebSocket server on port `8080` and broadcasts a UDP discovery beacon every 2 s on port `8081` (to `255.255.255.255` and the subnet broadcast address) containing its `ws://<tv-ip>:8080` address. The TV also shows that address on screen.
2. The phone app listens on UDP `8081` and **automatically connects to the first Fire TV it discovers** — no IP entry needed. (Fallback: type the TV IP shown on the TV and tap Connect.)
3. **Guided 5-step calibration, instructed on BOTH screens** (the TV broadcasts each phase to the phone, which mirrors it). The game (monster, stars, score) only appears after step 5:
   - **1/5** TV: "Open Motion Controller on your phone." Phone auto-connects.
   - **2/5** TV: "Stand at the CENTER of the room, then tap 'Set as center (OK)' on the phone." Phone: same instruction. That point becomes the origin (the crosshair); the player snaps to center.
   - **3/5** TV: "Face the direction that should be UP, then tap 'Calibrate'." Phone sends its compass heading (`{"type":"calibrate","heading":...}`); the TV locks it. (In motion mode the phone's own axes are the body frame, so this step is mostly visual.)
   - **4/5** Direction verification, one direction at a time. TV: "I'm moving UP — you move FORWARD now", phone: "You move FORWARD — the smiley on the TV moves up." Then LEFT, RIGHT, BACK the same way. The TV advances each sub-step only when the smiley actually moved >0.8 m in the expected direction — if you moved the wrong way, nothing advances.
   - **5/5** "Calibration done! Walk to play." The game starts now: monster roams random waypoints (faster over time), gold stars spawn every ~2 s (+10 points), score = survival seconds + star points, touching the monster = game over, **Restart game** on the phone starts a new round.
4. Movement mapping (GPS mode): `east = (lon - lon0) * 111320 * cos(lat0)`, `north = (lat - lat0) * 111320`; then `forward = east*sin(heading) + north*cos(heading)` → screen up, `right = east*cos(heading) - north*sin(heading)` → screen right.
5. **Room-scale range:** ±0.6 m horizontally (~4 ft) and ±0.9 m forward/back (~6 ft) map to half of the TV screen (`PLAY_HALF_RANGE_X_M` / `PLAY_HALF_RANGE_Y_M` in `GameView.kt`); position is clamped to the screen edges and the player glides toward the target each frame.
6. **Anti-oscillation:** in GPS mode the TV drops fixes with accuracy > 30 m, applies exponential smoothing (alpha 0.4) and a 0.4 m display dead zone; in motion mode the phone applies an acceleration dead-band and velocity damping. A static phone never moves the smiley.

## Setup

1. Build both debug APKs (requires JDK 17 and the Android SDK with compileSdk 35):

   ```sh
   ./gradlew :tv:assembleDebug :mobile:assembleDebug
   ```

   or open the project in Android Studio and run each module. The Gradle 8.10.2 wrapper (scripts + jar) is checked in, so `./gradlew` works directly. Debug APKs are also built automatically by GitHub Actions on every push to the PR branch — see the `apk-latest` release on the Releases page.

2. Install `motion-tv-debug.apk` on the Fire TV (for example `adb connect <fire-tv-ip>` then `adb install`), and `motion-mobile-debug.apk` on your phone.
3. Connect the Fire TV and the phone to the same Wi-Fi network.
4. Open **Motion TV** on the Fire TV, then **Motion Controller** on the phone — it discovers the TV automatically and connects. No location permission is asked in the default motion mode; enable the GPS switch only if you want GPS-based movement.
5. Follow the instructions shown on **both screens**: stand at the center of the room → **Set as center (OK)** → face the "up" direction → **Calibrate** → move forward/left/right/back when asked (4/5) → then walk to play (5/5).

## Notes

- UDP broadcast discovery requires both devices on the same Wi-Fi subnet and a router that does not block client-to-client broadcast. If the phone never shows "Found Fire TV", use the manual IP entry.
- Motion mode assumes the phone is held roughly upright (portrait), top of the phone = forward. GPS mode works best outdoors; fixes worse than 30 m accuracy are dropped.
- The phone app reconnects automatically if the connection to the TV drops, and re-discovers the TV if you leave and come back.
- Tune the play area to your room via `PLAY_HALF_RANGE_X_M` / `PLAY_HALF_RANGE_Y_M` in `tv/.../GameView.kt`.
