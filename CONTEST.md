# 🏁 The droidcon London Robot Rally 2026

Welcome to the official **droidcon London Robot Rally**! ([london.droidcon.com](https://london.droidcon.com/))

We are challenging developers across every ecosystem—**Android**, **iOS**, **Flutter**, and **React Native**—to take our custom-built Elecfreaks Cutebot robot car platform and code the fastest, smartest, and most innovative mobile controller app to conquer our race track printed on the floor.

---

## 🎯 The Challenge

Using Bluetooth Low Energy (BLE), you will build a mobile application to steer and navigate an Elecfreaks Cutebot robot car around the official race track (printed directly on the floor in the workshop area) in the shortest adjusted lap time.

* **Choose Your Weapon:** Build in whichever mobile framework you love most! We provide complete starter projects and production-ready BLE API drivers for:
  * 🤖 **Android** (Kotlin + Jetpack Compose): [`CutebotAndroidSample`](CutebotAndroidSample) & [`AndroidApi.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/AndroidApi.kt)
  * 🍏 **iOS** (Swift + SwiftUI + CoreBluetooth): [`CutebotIosSample`](CutebotIosSample) & [`IosApi.swift`](IosApi.swift)
  * 💙 **Flutter** (Dart + Material 3): [`CuteBotFlutterSample`](CuteBotFlutterSample) & [`FlutterApi.dart`](FlutterApi.dart)
  * ⚛️ **React Native** (TypeScript + `react-native-ble-plx`): [`CutebotReactNativeSample`](CutebotReactNativeSample) & [`ReactNativeApi.ts`](ReactNativeApi.ts)
* **The Goal:** Complete the floor-printed race track course in the shortest time.
* **The Contest Duration:** The event runs **across both days of the conference**! You can test, tune, and refine your code on the official test robots throughout Thursday and Friday.

> [!WARNING]
> ### 🛑 STRICT ROBOT POLICY: Robots Never Leave the Workshop Area!
> Official test robots **MUST NEVER leave the Workshop / Robotics Track Area** under any circumstances. They are shared hardware resources provided for all attendees to test with on-site. **These robots are NOT for you to take away, carry to other rooms, or take home.** Please respect your fellow developers and keep them at the workshop track tables!

---

## 📅 Schedule of Events

The challenge runs throughout droidcon London, culminating in the live championship races on Friday afternoon during the final break:

| Day & Time | Event | Location | Details |
| :--- | :--- | :--- | :--- |
| **Thursday** (All Day) | **Hack, Test & Track Practice** | Robot Rally booth area | Pick up a robot, pair over Bluetooth, and test steering, line sensors, and motor throttling. |
| **Friday** (Morning & Early Afternoon) | **Qualifying & Final Polish** | Robot Rally booth area | Practice cornering, fine-tune your controller, and register your team for the finals. |
| **Friday** *4:15pm (Last Break)* | **🏁 The Robot Rally Finals** | Robot Rally booth area | **Official timed trials!** Live leaderboard, judge evaluations, and awards ceremony. |

> [!IMPORTANT]
> During the official finals, each team will have **one timed attempt**. Make it count!

---

## 🏁 Final Contest Rules & Track Regulations

During the official championship finals, the following rules, robot allocations, and course penalties apply to all competitors:

### 1. 🏎️ Robot Allocation & Batteries
* **Assigned Robot:** You will be given a robot with fresh batteries to race with.
* **No Vehicle Selection:** You **do not get to select your robot**—hardware is assigned by the organizers to guarantee fair competition across all teams.

### 2. 🏁 Starting & Ending the Lap
* **Starting Line:** You must start your lap **before** the checkered line.
* **Finish Line:** You must end the lap **after crossing** the checkered line.

### 3. ⚠️ Track Limits & Penalty Seconds
* **Off-Track (+2s Penalty):** There is a **2 second penalty** if the whole robot goes out of the track.
  * *(Edge cutting allowed: you can go one wheel out of the track without penalty!)*
* **Skipping Tight Corners (+6s Penalty):** There is a **6 second penalty** if you skip going round each of the tight corners.

### 4. ⚖️ Bonus Points & Final Lap Timing
* **Scoring Formula:**
  $$\text{Adjusted Lap Time} = \text{Raw Lap Time} + \text{Penalties} - \text{Bonus Deductions}$$
* **Judges' Whim:** Bonus points will be given at the whim of the three judges!

---

## 🏆 Prizes

Winners are determined by the lowest **Adjusted Lap Time** (Raw Time + Penalties minus Earned Bonus Deductions):

* 🥇 **1st Place:** 1st Place Trophy + LEGO Set + your very own Elecfreaks Cutebot Robot Kit!
* 🥈 **2nd Place:** 2nd Place Trophy + Official Elecfreaks Cutebot Robot Kit.
* 🥉 **3rd Place:** 3rd Place Trophy + Official Elecfreaks Cutebot Robot Kit.

---

## ⏱️ Implemented Time Bonuses & Feature Matrix (All Features 100% Implemented)

All competition bonus categories have been fully implemented in the Android Kotlin sample [`CutebotAndroidSample`](CutebotAndroidSample). Below is the complete feature matrix detailing implementation code links and descriptions:

### 1. 📡 Two-Way Telemetry & Autonomous Assist (Up to -10s Deduction)

| Feature | Status | Implementation Code Link | Description |
| :--- | :---: | :--- | :--- |
| **F1 24 Autonomy Track Assist** | ✅ Implemented | [`AutonomyAssistProcessor.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/AutonomyAssistProcessor.kt) | 3 F1 driving modes (`OFF`, `AMATEUR`, `BEGINNER`). Default **`AMATEUR` (Race Assist)** active-nudges wheels (+35 motor boost) back on track when touching black line boundaries (`LINE:1`/`LINE:2`) to avoid +2s/+6s penalties without losing momentum. |
| **Wall Emergency Brake & Avoidance** | ✅ Implemented | [`AutonomyAssistProcessor.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/AutonomyAssistProcessor.kt#L45) | Ultrasonic proximity ($18\text{cm}$ emergency brake & turn-away, $38\text{cm}$ speed governor) prevents wall collisions. |
| **Heading Stabilization & Trim** | ✅ Implemented | [`AndroidApi.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/AndroidApi.kt#L65) | Persistent software `steeringTrim` and `AUTO_STRAIGHT` / `TARE` closed-loop yaw drift correction. |
| **Telemetry Dashboard** | ✅ Implemented | [`MainActivity.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/MainActivity.kt#L740) | Live readout gauges for `?ALL` (distance, line tracker, acceleration X/Y/Z, yaw, magnetometer, light level, temperature). |
| **Speedometer & Latency Tracking** | ✅ Implemented | [`AndroidApi.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/AndroidApi.kt#L645) & [`MainActivity.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/MainActivity.kt#L840) | Digital gauge displaying motor speed ($0-100\%$), estimated velocity ($0-40\text{ cm/s}$), and real-time round-trip `PING` $\rightarrow$ `PONG` latency in milliseconds. |

---

### 2. 🚨 Illumination & Signaling (Up to -5s Deduction)

| Feature | Status | Implementation Code Link | Description |
| :--- | :---: | :--- | :--- |
| **Dynamic Turn Signals** | ✅ Implemented | [`AndroidApi.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/AndroidApi.kt#L500) | Automatically flashes left headlight amber (`HLL,255,165,0`) or right headlight amber (`HLR,255,165,0`) when steering/tilting turns. |
| **Brake & Reverse Tail Lights** | ✅ Implemented | [`AndroidApi.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/AndroidApi.kt#L525) | Headlights and underglow glow bright solid red (`HL,255,0,0`) during deceleration, reversing, or emergency wall braking. |
| **Dynamic Underglow Effects** | ✅ Implemented | [`AndroidApi.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/AndroidApi.kt#L530) | Ground effects change color dynamically: 🟢 **Solid Green** (`UG,0,255,0`) on-track, 🟠 **Amber** on track-limit nudge, and 🔵 **Cyan** on cornering. |

---

### 3. 🔊 Audio & Visual Feedback (Up to -5s Deduction)

> [!NOTE]
> **Audio Library Credit:** Retro 8-bit chiptune synthesis and melody note structures are inspired by and credited to **Tom Colvin**'s [`tdcolvin/ChipTune`](https://github.com/tdcolvin/ChipTune) library!

| Feature | Status | Implementation Code Link | Description |
| :--- | :---: | :--- | :--- |
| **8-Bit Retro Chiptune Melodies** | ✅ Implemented | [`CutebotChiptunePlayer.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/CutebotChiptunePlayer.kt) | Asynchronous non-blocking chiptune engine playing 8-bit retro tunes (**Tetris A-Theme**, **Victory Fanfare**, **F1 Race Start**) over micro:bit `TONE` commands. Inspired by **Tom Colvin** ([`tdcolvin/ChipTune`](https://github.com/tdcolvin/ChipTune)). |
| **F1 5-Red-Lights Race Start** | ✅ Implemented | [`AndroidApi.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/AndroidApi.kt#L570) & [`MainActivity.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/MainActivity.kt#L450) | Simulates official FIA F1 start: 5 red light countdown beeps ($440\text{Hz}$), randomized delay ($300-800\text{ms}$), and **LIGHTS OUT** green launch chime ($880\text{Hz}$) with motor launch! |
| **Auto Sound Effects & Beeps** | ✅ Implemented | [`AndroidApi.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/AndroidApi.kt#L540) | Plays warning beeps (`BEEP#`) and tones (`TONE#`) on emergency brake or line boundary nudges, plus manual horn controls. |
| **micro:bit 5x5 LED Matrix Screen** | ✅ Implemented | [`AndroidApi.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/AndroidApi.kt#L550) | Displays animated status icons (`ICON,HAPPY` 😄 on track, `ICON,SKULL` 💀 / `ICON,NO` 🚫 on emergency brake) and scrolls team text (`DISP,DROIDCON`). |

---

### 4. 🎮 App Innovation & UX Flair (Up to -10s Deduction)

| Feature | Status | Implementation Code Link | Description |
| :--- | :---: | :--- | :--- |
| **Gyro "Virtual Steering Wheel" Mode** | ✅ Implemented | [`GyroDriveProcessor.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/GyroDriveProcessor.kt) & [`GyroSensorManager.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/GyroSensorManager.kt) | Landscape holding stance turns phone into a virtual steering wheel (rotating left/right steers; tilting top forward/back accelerates/decelerates). Includes EMA smoothing, deadzone filtering, and zero-tare calibration. |
| **Cornering Attenuation & Forward Boost** | ✅ Implemented | [`GyroDriveProcessor.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/GyroDriveProcessor.kt#L55) | Naturally reduces speed during turns ($0.40$ factor) to prevent spin-outs, with **Forward Acceleration Boost Override** (tilting forward $>50\%$ restores full speed to power out of corners). |
| **Motor Deadband Compensation** | ✅ Implemented | [`GyroDriveProcessor.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/GyroDriveProcessor.kt#L85) | Remaps non-zero motor speeds from $[1..100]$ to $[25..100]$ range to overcome gearbox friction (Pro-Tip #2). |
| **Haptic Feedback Engine** | ✅ Implemented | [`MainActivity.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/MainActivity.kt#L765) | Triggers physical haptic vibration pulses in driver's hands on track limit nudges and emergency wall braking. |
| **Battery Power Health Monitor** | ✅ Implemented | [`MainActivity.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/MainActivity.kt#L840) | Displays `🔋 3x AAA Supply: Good (~4.5V)` and alerts on micro:bit battery brownout reboots ($<3.0\text{V}$). |

---

## 🖼️ Jetpack Compose UI Previews & Screenshots

The Android application provides built-in Jetpack Compose `@Preview` composables in [`MainActivity.kt`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/MainActivity.kt#L1100). Below are the UI state preview links and descriptions:

| Preview Name | Code Location Link | Screenshot / Description |
| :--- | :--- | :--- |
| **`PreviewRobotControllerOnTrack`** | [`MainActivity.kt#L1108`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/MainActivity.kt#L1108) | ![On-Track Cruising](CutebotAndroidSample/previews/on_track.png)<br>🟢 **On-Track Cruising**: Green alert card, $75\%$ speed, and live telemetry. |
| **`PreviewEmergencyWallBrake`** | [`MainActivity.kt#L1138`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/MainActivity.kt#L1138) | ![Emergency Wall Brake](CutebotAndroidSample/previews/emergency_brake.png)<br>🛑 **Emergency Wall Auto-Brake**: Red alert badge ($12\text{cm}$ wall proximity warning) & motor reverse. |
| **`PreviewTrackLimitAutoNudge`** | [`MainActivity.kt#L1160`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/MainActivity.kt#L1160) | ![Track Limit Auto-Nudge](CutebotAndroidSample/previews/track_nudge.png)<br>↩️ **Track Limit Auto-Nudge**: Amber alert card ($L=35, R=70$ steer nudge). |
| **`PreviewChiptuneSoundDashboard`** | [`MainActivity.kt#L1182`](CutebotAndroidSample/app/src/main/java/com/example/cutebotandroidsample/MainActivity.kt#L1182) | ![Chiptune Melodies & Telemetry](CutebotAndroidSample/previews/chiptune_audio.png)<br>🎵 **Chiptune Melodies & Telemetry**: 8-bit sound controls (**Tetris**, **F1 Start**, **Victory**) & ping latency ($22\text{ms}$). |

---

## 🛠️ Hardware & Connectivity

### 1. Robot Identification & Care
* Each test robot has a unique 5-letter name and MAC address labeled on the chassis (e.g., `BBC micro:bit [tuzov]`).
* Power switch is located on the rear of the black Cutebot chassis.
* When powered on and connected to Bluetooth, the 5x5 LED screen shows a **Happy Face** 😄. If Bluetooth disconnects, it displays a **Sad Face** 😢 and triggers an **automatic safety motor halt**.
* **Reminder:** All testing takes place within the Workshop / Track area. Robots cannot leave the room and must be returned to the charging/test tables when not in active use.

> [!NOTE]
> All robots at the conference are already pre-flashed with the official firmware (`microbitapi.js`). You do **not** need to re-flash anything—just pair your phone and drive!

### 2. Bluetooth Low Energy Service Architecture
The Cutebot uses the Nordic UART Service over standard BLE:

| Service / Characteristic | UUID | Direction / Purpose |
| :--- | :--- | :--- |
| **Nordic UART Service** | `6E400001-B5A3-F393-E0A9-E50E24DCCA9E` | Primary GATT Service |
| **RX Characteristic** | `6E400003-B5A3-F393-E0A9-E50E24DCCA9E` | **Write Without Response**: Phone sends commands to robot (terminated with `#`) |
| **TX Characteristic** | `6E400002-B5A3-F393-E0A9-E50E24DCCA9E` | **Indicate / Notify**: Robot streams telemetry back to phone (terminated with `#\n`) |

---

## 📜 Full API Command Reference

All commands sent to the **RX Characteristic** must end with a hash symbol (`#`).

### 1. Movement & Steering
| Command | Description | Example |
| :--- | :--- | :--- |
| `F` or `F,[speed]` | Drive forward (speed: 1 to 100, default: 50) | `F,80#` |
| `B` or `B,[speed]` | Drive backward (speed: 1 to 100, default: 50) | `B,60#` |
| `L` or `L,[speed]` | Spin left in place (speed: 1 to 100, default: 50) | `L,45#` |
| `R` or `R,[speed]` | Spin right in place (speed: 1 to 100, default: 50) | `R,45#` |
| `S` | Stop both motors immediately | `S#` |
| `ML,[speed]` | Set individual Left Motor speed (-100 to 100) | `ML,70#` |
| `MR,[speed]` | Set individual Right Motor speed (-100 to 100) | `MR,70#` |
| `MS,[left],[right]` | Set dual Motor differential steering (-100 to 100) | `MS,60,90#` (curve right) |
| `TARE` or `ZERO_HEADING` | Zero the relative yaw reference angle (responds `ZEROED#\n`) | `TARE#` |
| `AUTO_STRAIGHT,[speed]` | Zero yaw and hold a straight line automatically | `AUTO_STRAIGHT,60#` |

### 2. Headlights & Underglow LEDs
| Command | Description | Example |
| :--- | :--- | :--- |
| `HL,[r],[g],[b]` | Set both front headlights (RGB: 0-255) | `HL,255,255,255#` (bright white) |
| `HLL,[r],[g],[b]` | Set left headlight only (ideal for turn signals) | `HLL,255,165,0#` (amber) |
| `HLR,[r],[g],[b]` | Set right headlight only (ideal for turn signals) | `HLR,255,165,0#` (amber) |
| `UG,[r],[g],[b]` | Set both underglow NeoPixels (RGB: 0-255) | `UG,0,255,128#` (cyan) |
| `UGL,[r],[g],[b]` | Set left underglow NeoPixel only | `UGL,0,0,255#` (blue) |
| `UGR,[r],[g],[b]` | Set right underglow NeoPixel only | `UGR,255,0,255#` (magenta) |
| `HO` | Turn off all headlights and underglow | `HO#` |
| `UGO` | Turn off underglow only | `UGO#` |

### 3. Horn & Sound
| Command | Description | Example |
| :--- | :--- | :--- |
| `HORN` | Play car horn (440Hz for 200ms) | `HORN#` |
| `BEEP` | Play alert beep (880Hz for 100ms) | `BEEP#` |
| `TONE,[freq],[durMs]` | Play custom tone frequency in Hz and duration in ms | `TONE,523,300#` |
| `QUIET` or `MUTE` | Silence all active audio immediately | `QUIET#` |

### 4. micro:bit 5x5 LED Screen
| Command | Description | Example |
| :--- | :--- | :--- |
| `DISP,[text]` | Scroll text message across the display | `DISP,TEAM ALPHA#` |
| `ICON,[name]` | Show built-in icon (`HAPPY`, `SAD`, `HEART`, `YES`, `NO`, `SKULL`) | `ICON,HEART#` |
| `CLS` | Clear the 5x5 display | `CLS#` |

### 5. Telemetry Queries (Two-Way Requests)
Send query to RX (`#`); receive asynchronous notification on TX (`#\n`):

| Query | Description | Incoming Response Format | Example |
| :--- | :--- | :--- | :--- |
| `?ALL#` | Batch distance, line, accel, light, and temp | `ALL:[d],[l],[ax],[ay],[az],[lt],[t]#\n` | `ALL:28,3,0,12,1018,140,23#\n` |
| `?DIST#` | Cached ultrasonic distance sensor in centimeters | `DIST:[cm]#\n` | `DIST:28#\n` |
| `?LINE#` | Infrared line sensor (0=white, 1=R, 2=L, 3=both) | `LINE:[code]#\n` | `LINE:3#\n` |
| `?YAW#` or `?HEADING#` | Relative yaw drift from last `TARE#` (-179° to +180°) | `YAW:[deg]#\n` | `YAW:-12#\n` |
| `?MAG#` | Raw magnetometer vector (X, Y, Z in µT) | `MAG:[x],[y],[z]#\n` | `MAG:-18,42,310#\n` |
| `?ACCEL#` | 3-axis accelerometer (X, Y, Z mg forces) | `ACCEL:[x],[y],[z]#\n` | `ACCEL:0,12,1018#\n` |
| `?LIGHT#` | Ambient light sensor level (0 - 255) | `LIGHT:[level]#\n` | `LIGHT:140#\n` |
| `?TEMP#` | Onboard temperature sensor in °C | `TEMP:[celsius]#\n` | `TEMP:23#\n` |
| `PING#` | Latency / heartbeat verification | `PONG#\n` | `PONG#\n` |

---

## 💡 Pro-Tips & Hardware Gotchas for Racers

Keep these hardware quirks and connection tips in mind while tuning your app for the championship track:

1. **⚡ Sudden Disconnect Under Acceleration? (Battery Brownout)**
   * If your robot suddenly drops Bluetooth and reboots (Sad Face then Happy Face) right when pressing full throttle or reversing from a dead stop, your 3x AAA batteries are running low. Sudden motor current draw pulls the micro:bit supply voltage below ~3.0V, triggering a brownout reset.
   * **Fix:** Grab fresh AAA batteries from the workshop booth—don't waste time debugging your Bluetooth code!

2. **🚦 Motor "Deadband" (Starting Speed Threshold)**
   * Sending motor speed between `1` and `20` will usually produce a quiet motor hum without moving the wheels due to internal gearbox friction.
   * **Fix:** The real usable minimum starting speed is around **`25% – 30%`**. Map your joystick/slider deadzones so active movement starts at 25+.

3. **🔄 Telemetry Round-Robin & Buffer Management**
   * The micro:bit has limited BLE UART buffer space. If you stream joystick movements and query `?LINE#`, `?DIST#`, and `?ACCEL#` all within the same 10ms–20ms interval, packets will back up and create noticeable steering lag.
   * **Fix:** Throttle motor commands to **50ms – 100ms** intervals and round-robin your telemetry queries (e.g., query `?LINE` on frame 1, `?DIST` on frame 2).

4. **📱 Platform-Specific Connection Quirks**
   * **iOS:** Do **not** look for the robot in iOS System Settings > Bluetooth (iOS intentionally filters out standard raw GATT UART peripherals). Connect directly from inside the app's scanner using the **5-letter robot ID** (e.g., `povap`) rather than the hardware MAC address (CoreBluetooth does not expose MACs).
   * **Android:** Ensure **Location Services (GPS) is turned ON** in your quick settings (required by Android OS for BLE beacon discovery) and grant `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT` permissions.

---

## 🚦 Getting Started in 4 Easy Steps

1. **Clone the Repo:**
   ```bash
   git clone https://github.com/droidconHQ/CuteBotDriver.git
   cd CuteBotDriver
   ```

2. **Open Your Preferred Platform Sample:**
   * **Android:** Open `CutebotAndroidSample/` in Android Studio.
   * **iOS:** Open `CutebotIosSample/CutebotIosSample.xcodeproj` in Xcode.
   * **Flutter:** Run `flutter run` inside `CuteBotFlutterSample/robot_controller/`.
   * **React Native:** Copy `App.tsx` and `ReactNativeApi.ts` from `CutebotReactNativeSample/` into a React Native / Expo bare project with `react-native-ble-plx` installed.

3. **Pair and Test:**
   * Power on your test robot and connect from your mobile app.
   * Verify forward/backward controls, turn signals, and test live telemetry readings.

4. **Visit the Track:**
   * Head over to the Workshop & Track Zone to try practice runs on the official printed floor track!

**Good luck, have fun, and may the best app win! 🏎️💨**
