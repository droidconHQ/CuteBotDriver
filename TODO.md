# 📋 CuteBot Driver & Firmware Roadmap (TODO)

This document tracks improvements, optimizations, and architectural enhancements for the Cutebot starter firmware (`microbitapi.js`), BLE API protocol, and native client apps.

> [!IMPORTANT]
> **Pre-Event Reminder:** Before flashing robots for droidcon London, open [Microsoft MakeCode](https://makecode.microbit.org/), paste the updated `microbitapi.js`, and export a refreshed `microbit-cutebot.hex`.

---

## 🎯 1. Directional Feedback & Heading Stabilization (Option B) — ✅ Implemented

### Background
The standard BBC micro:bit `input.compassHeading()` API assumes the board is lying horizontally (flat on a table). When mounted vertically in the Cutebot chassis (pitch $\approx 90^\circ$), the tilt-compensation math encounters Euler angle gimbal lock, and the proximity to the chassis DC drive motors creates hard-iron magnetic distortion. The legacy `?COMPASS#` endpoint has been removed in favor of relative yaw tracking and steering trim.

### Implemented: Relative Yaw Drift ("Option B")
Instead of trying to determine absolute geographic North, robots driving on a competition track need to know if they are drifting off-course relative to their starting heading when beginning a straightaway.

1. ✅ **Tare / Zero Command (`TARE#` or `ZERO_HEADING#`)**:
   * Takes a baseline snapshot of $\theta_0 = \text{atan2}(X_0, Z_0)$ in the robot's driving plane and acknowledges with `ZEROED#\n`.
2. ✅ **Relative Heading Telemetry (`?HEADING#` or `?YAW#`)**:
   * Computes $\Delta\theta = (\theta - \theta_0)$ normalized to $(-180^\circ, +180^\circ]$ and responds `YAW:[deg]#\n`.
3. ✅ **Raw Magnetometer Telemetry (`?MAG#`)**:
   * Returns `MAG:[x],[y],[z]#\n` (rounded $\mu\text{T}$) via `input.magneticForce(...)` without triggering blocking calibration.
4. ✅ **Onboard Steering Stabilization Mode (`AUTO_STRAIGHT,[speed]#`)**:
   * Zeroes the yaw baseline and runs a 20Hz background proportional correction loop (`cuteBot.motors(leftSpeed, rightSpeed)`) until stopped or overridden by a manual movement command.

---

## ⚡ 2. Firmware Latency & Processing Optimizations (`microbitapi.js`) — ✅ Implemented

1. ✅ **A. Non-Blocking Audio & LED Display**:
   * `HORN`, `BEEP`, `TONE`, `DISP`, `ICON`, `CLS`, and lifecycle icons run inside `control.inBackground(...)` so motor commands and emergency stops are never delayed.
2. ✅ **B. Allocation-Free & Fast-Path Command Parsing**:
   * Replaced `.split(",")` with index-based `indexOf` / `substr` parsing and first-character `charCodeAt(0)` dispatch into category handlers.
3. ✅ **C. Non-Blocking UART Buffer Drain**:
   * Drains all buffered bytes per `onUartDataReceived("#", ...)` event via `bluetooth.uartReadBuffer()` without calling blocking `uartReadUntil("#")` in an infinite loop.
4. ✅ **D. Single-Roundtrip Batch Telemetry Query (`?ALL#`)**:
   * Responds with `ALL:[dist],[line],[ax],[ay],[az],[light],[temp]#\n`, cutting full-dashboard round-trips by >80%.
5. ✅ **E. Ultrasonic Ping Timeout Protection**:
   * Polls `cuteBot.ultrasonic(Centimeters)` in a 10Hz `basic.forever` fiber into `cachedDistance` so `?DIST#` and `?ALL#` return immediately without blocking UART on `pulseIn`.

---

## 📱 3. Client Starter App & SDK Enhancements — ✅ Implemented

Implemented consistently across `AndroidApi.kt` + `CutebotAndroidSample`, `FlutterApi.dart` + `CuteBotFlutterSample`, `IosApi.swift` + `CutebotIosSample`, and `ReactNativeApi.ts` + `CutebotReactNativeSample`:

1. ✅ **Software Steering Trim Control**:
   * Added `steeringTrim` in all 4 client SDKs (mapping `moveForward` / `moveBackward` to `MS,left,right` when non-zero) and trim UI controls in all 4 sample apps (persisted in Android `SharedPreferences` and iOS `@AppStorage`).
2. ✅ **Automated BLE Queue Throttler**:
   * Built a 70ms rate-limiter into all 4 client SDKs with latest-wins motor command coalescing, telemetry query deduplication & interleaving, and immediate bypass for `S#` emergency stops.
3. ✅ **Battery Brownout Detection in Telemetry**:
   * Detects unexpected disconnect followed by reconnect within 3 seconds and surfaces a dismissible warning banner: *"Robot may have experienced a battery brownout. Check AAA batteries!"*

---

## 🔜 Next Pre-Event Hardware Tasks
* Compile `microbitapi.js` in [Microsoft MakeCode](https://makecode.microbit.org/), update `microbit-cutebot.hex`, and flash all event robots.
* Run physical track verification for `AUTO_STRAIGHT`, `?YAW#`, `?ALL#`, and steering trim on a Cutebot chassis.
