# motion

Control a cartoon on a Fire TV with the GPS of your phone. Put the phone in your pocket, walk left, straight, or right, and the cartoon on the TV moves the same way in real time. The phone and the Fire TV only need to be on the same Wi-Fi network. No internet connection or cloud account is required.

## Modules

| Module    | App              | Runs on   | Purpose                                                                 |
|-----------|------------------|-----------|-------------------------------------------------------------------------|
| `:tv`     | Motion TV        | Fire TV   | Draws the cartoon, hosts a WebSocket server, maps GPS to screen position |
| `:mobile` | Motion Controller| Android phone | Reads GPS and streams coordinates to the TV                          |

## How it works

1. The TV app starts a WebSocket server on port `8080` and broadcasts a UDP discovery beacon every 2 s on port `8081` (to `255.255.255.255` and the subnet broadcast address) containing its `ws://<tv-ip>:8080` address. The TV also shows that address on screen.
2. The phone app listens on UDP `8081` and **automatically connects to the first Fire TV it discovers** — no IP entry needed. If discovery does not work on your network (e.g. AP isolation), you can still type the TV IP shown on the TV screen and tap Connect.
3. The phone reads its compass heading from the magnetometer. When a session starts it **auto-calibrates** "forward" to the direction the phone currently faces; you can re-calibrate any time with the **Calibrate** button (face the direction that should be "up" on the TV, then tap).
4. The phone streams GPS fixes (every ~250 ms) as JSON, but only when the phone actually moved more than 0.7 m since the last sent fix (plus a 2 s heartbeat), so a static phone sends nothing and the cartoon never oscillates:

   ```json
   {"type": "location", "lat": 12.9716, "lon": 77.5946, "acc": 4.2, "heading": 273.5}
   ```

5. The TV stores the first received fix as the origin and projects every new fix onto your calibrated body frame:

   - `east = (lon - lon0) * 111320 * cos(lat0)`, `north = (lat - lat0) * 111320`
   - `forward = east * sin(heading) + north * cos(heading)` → screen Y, up (walking forward moves the cartoon up)
   - `right = east * cos(heading) - north * sin(heading)` → screen X (walking to your right moves the cartoon right)

   On top of that the TV drops fixes with accuracy worse than 30 m, applies exponential smoothing (alpha 0.4) and a 0.4 m display dead zone, so jitter never reaches the screen. A displacement of ±10 m (`PLAY_RANGE_METERS / 2` in `GameView.kt`) maps to half of the screen, and the position is clamped to the screen edges.

## Setup

1. Build both debug APKs (requires JDK 17 and the Android SDK with compileSdk 35):

   ```sh
   ./gradlew :tv:assembleDebug :mobile:assembleDebug
   ```

   or open the project in Android Studio and run each module.

   The Gradle 8.10.2 wrapper (scripts + jar) is checked in, so `./gradlew` works directly. Debug APKs are also built automatically by GitHub Actions on every push to the PR branch — see the `apk-latest` release on the Releases page.

2. Install `tv-debug.apk` on the Fire TV (for example `adb connect <fire-tv-ip>` then `adb install`), and `mobile-debug.apk` on your phone.
3. Connect the Fire TV and the phone to the same Wi-Fi network.
4. Open **Motion TV** on the Fire TV, then open **Motion Controller** on the phone. The phone discovers the TV automatically and connects as soon as you allow the location permission. (Fallback: enter the TV IP shown on the TV screen and tap **Connect**.) While standing still, face the direction that should be "up" on the TV and tap **Calibrate** (it also calibrates automatically when connecting).
5. Put the phone in your pocket and walk forward / left / right / backwards. The cartoon on the TV follows your movement immediately — forward = up, your left = left, your right = right, backwards = down.

## Notes

- GPS works best outdoors with a clear view of the sky. Indoors, accuracy can be a few meters; fixes worse than 30 m are dropped and the remaining jitter is smoothed out, so a static phone does not move the cartoon.
- The first GPS fix received by the TV becomes the origin (the crosshair at the center of the screen). Stand at that spot, calibrate, then walk relative to it.
- Calibration uses the phone's compass. Hold the phone upright (as in your pocket) when tapping Calibrate, facing the direction you want to be "up" on the TV.
- The phone app reconnects automatically if the connection to the TV drops.
- UDP broadcast discovery requires both devices on the same Wi-Fi subnet and a router that does not block client-to-client broadcast. If the phone never shows "Found Fire TV", use the manual IP entry.
