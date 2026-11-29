# motion

Control a cartoon on a Fire TV with the GPS of your phone. Put the phone in your pocket, walk left, straight, or right, and the cartoon on the TV moves the same way in real time. The phone and the Fire TV only need to be on the same Wi-Fi network. No internet connection or cloud account is required.

## Modules

| Module    | App              | Runs on   | Purpose                                                                 |
|-----------|------------------|-----------|-------------------------------------------------------------------------|
| `:tv`     | Motion TV        | Fire TV   | Draws the cartoon, hosts a WebSocket server, maps GPS to screen position |
| `:mobile` | Motion Controller| Android phone | Reads GPS and streams coordinates to the TV                          |

## How it works

1. The TV app starts a WebSocket server on port `8080` and shows its address on screen, e.g. `ws://192.168.1.20:8080`.
2. The phone app connects to that address and streams each GPS fix as JSON:

   ```json
   {"type": "location", "lat": 12.9716, "lon": 77.5946, "acc": 4.2}
   ```

3. The TV stores the first received fix as the origin and converts every new fix into meters of displacement:

   - `east = (lon - lon0) * 111320 * cos(lat0)` → screen X (walking west/left moves the cartoon left)
   - `north = (lat - lat0) * 111320` → screen Y (walking north/straight moves the cartoon up)

   A displacement of ±10 m (`PLAY_RANGE_METERS / 2` in `GameView.kt`) maps to half of the screen, and the position is clamped to the screen edges. Movements below 0.25 m are ignored to filter GPS jitter.

## Setup

1. Build both debug APKs (requires JDK 17 and the Android SDK with compileSdk 35):

   ```sh
   ./gradlew :tv:assembleDebug :mobile:assembleDebug
   ```

   or open the project in Android Studio and run each module.

   Note: the wrapper jar (`gradle/wrapper/gradle-wrapper.jar`) is not checked in. If `./gradlew` reports it missing, run `gradle wrapper` once with any local Gradle 8.x install, or open the project in Android Studio, which generates it automatically.

2. Install `tv-debug.apk` on the Fire TV (for example `adb connect <fire-tv-ip>` then `adb install`), and `mobile-debug.apk` on your phone.
3. Connect the Fire TV and the phone to the same Wi-Fi network.
4. Open **Motion TV** on the Fire TV and note the `ws://...` address shown on the screen.
5. Open **Motion Controller** on the phone, allow the location permission, enter the TV's IP address, and tap **Connect**.
6. Put the phone in your pocket and walk. The cartoon on the TV follows your movement.

## Notes

- GPS works best outdoors with a clear view of the sky. Indoors, accuracy can be a few meters, so small movements may be smoothed out by the dead zone.
- The first GPS fix received by the TV becomes the origin (the crosshair at the center of the screen). Walk relative to that spot.
- The phone app reconnects automatically if the connection to the TV drops.
