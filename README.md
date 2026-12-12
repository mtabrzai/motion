# Motion Chase

A local-network Fire TV workout game controlled by walking around with an Android phone in your pocket. After a short guided calibration, a monster chases your on-screen player while you physically move forward, backward, left, and right to dodge it and collect stars.

The phone and Fire TV communicate directly over the same Wi-Fi network. Internet access, cloud accounts, and GPS are not required for the default input mode.

## Apps

| Module | App | Runs on | Purpose |
|---|---|---|---|
| `:tv` | Motion TV | Fire TV / Android TV | Game display, guided calibration, local WebSocket server, room-size scaling, monster chase, score, and game-over flow |
| `:mobile` | Motion Controller | Android phone | TV discovery, motion-sensor input, calibration controls, play-space and workout-level selection, restart control |

## Play-space and difficulty options

The phone app sends the selected configuration to the TV:

- **Play spaces:** 3 × 4 ft (minimum), 3 × 5 ft, 4 × 6 ft, or 6 × 8 ft
- **Workout levels:** Level 1 easy warmup, Level 2 steady workout, or Level 3 fast chase
- Monster speed also ramps gradually during each round, so a 10–15 minute session becomes progressively more challenging.

## Calibration and gameplay

1. Open **Motion TV** on the Fire TV.
2. Open **Motion Controller** on the phone. The phone listens for the TV's UDP discovery beacon and connects automatically when both devices are on the same Wi-Fi network. Manual IP entry is available as a fallback.
3. Choose the play-space size and workout level on the phone.
4. Stand at the center of the play space and tap **Set as center (OK)**.
5. Hold the phone flat with its top pointing toward the direction that should be up on the TV and tap **Calibrate**; after calibration, keep it in your pocket.
6. Follow the direction prompts shown on both screens:
   - forward moves the player up,
   - left moves the player left,
   - right moves the player right,
   - back moves the player down.
7. After all four directions are verified, the chase begins. Dodge the red monster, collect gold stars, and restart from the phone after game over.

## Input modes

### Motion sensors (default)

Motion mode uses the phone's linear accelerometer and rotation sensor, transforms acceleration into the calibrated room direction, applies dead-band filtering and velocity damping, and streams the estimated position at 10 Hz. It does not request location permission.

This mode is designed for a phone carried upright in a pocket. Motion-only position estimation is inherently approximate and may drift; tap **Set as center (OK)** again if recentering is needed.

### GPS (optional)

A GPS switch remains available for outdoor experimentation. It requests location permission only when enabled and is not the recommended mode for this indoor game.

## Build

Requires JDK 17 and the Android SDK with platform 35:

```sh
./gradlew :tv:assembleDebug :mobile:assembleDebug
```

Outputs:

- `tv/build/outputs/apk/debug/tv-debug.apk`
- `mobile/build/outputs/apk/debug/mobile-debug.apk`

GitHub Actions also builds both APKs and publishes them as `motion-tv-debug.apk` and `motion-mobile-debug.apk` on the `apk-latest` prerelease.

## Install

```sh
adb connect <fire-tv-ip>
adb install motion-tv-debug.apk
```

Install `motion-mobile-debug.apk` on the Android phone using `adb install` or by copying it to the phone. Both devices must be on the same Wi-Fi subnet, and the router must allow client-to-client UDP broadcast/WebSocket traffic.

## Security note

A GitHub token was briefly committed in an early repository commit and remains visible in git history even though it was removed from the current `main` branch. Revoke that token and rotate any related credentials.
