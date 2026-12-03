// Elecfreaks Cutebot BLE UART API Firmware for BBC micro:bit V2
// Controls Cutebot motors, headlights, underglow NeoPixels, buzzer,
// micro:bit 5x5 LED display, relative yaw stabilization, and real-time sensor telemetry.

let leftSpeed = 0
let rightSpeed = 0
let cachedDistance = 0
let tareAngle = 0
let hasTare = false
let autoStraightActive = false
let autoStraightSpeed = 50
let uartRxBuffer = ""
let isPlayingAudio = false
let isUpdatingDisplay = false

// Initialize Underglow NeoPixels (Pin 15 on Cutebot, 2 RGB LEDs)
let strip = neopixel.create(DigitalPin.P15, 2, NeoPixelMode.RGB)

// ==========================================
// Helpers (Allocation-Free & Stabilization)
// ==========================================
function clampSpeed(v: number): number {
    if (isNaN(v)) return 0
    if (v > 100) return 100
    if (v < -100) return -100
    return v
}

function getLineStatus(): number {
    // Return codes: 0 = both white, 1 = right black, 2 = left black, 3 = both black
    if (cuteBot.tracking(cuteBot.TrackingState.L_R_line)) {
        return 3
    } else if (cuteBot.tracking(cuteBot.TrackingState.L_line_R_unline)) {
        return 2
    } else if (cuteBot.tracking(cuteBot.TrackingState.L_unline_R_line)) {
        return 1
    }
    return 0
}

function readRawYawDeg(): number {
    // Upright robot driving plane uses lateral (X) and longitudinal (Z) magnetometer axes.
    // Does not trigger MakeCode's blocking compass calibration routine.
    return Math.atan2(
        input.magneticForce(Dimension.X),
        input.magneticForce(Dimension.Z)
    ) * 180 / Math.PI
}

function normalizeAngle180(deg: number): number {
    while (deg > 180) deg -= 360
    while (deg <= -180) deg += 360
    return Math.round(deg)
}

function tareHeading(): void {
    tareAngle = readRawYawDeg()
    hasTare = true
}

function getRelativeYaw(): number {
    if (!hasTare) {
        tareHeading()
        return 0
    }
    return normalizeAngle180(readRawYawDeg() - tareAngle)
}

function stopAutoStraight(): void {
    autoStraightActive = false
}

function parseIntArg(raw: string, startIdx: number): number {
    if (startIdx < 0 || startIdx >= raw.length) return 0
    let endIdx = raw.indexOf(",", startIdx)
    let token = endIdx < 0 ? raw.substr(startIdx) : raw.substr(startIdx, endIdx - startIdx)
    let parsed = parseInt(token.trim())
    return isNaN(parsed) ? 0 : parsed
}

function nextArgStart(raw: string, startIdx: number): number {
    if (startIdx < 0 || startIdx >= raw.length) return -1
    let comma = raw.indexOf(",", startIdx)
    return comma < 0 ? -1 : comma + 1
}

function setMotors(l: number, r: number): void {
    leftSpeed = clampSpeed(l)
    rightSpeed = clampSpeed(r)
    cuteBot.motors(leftSpeed, rightSpeed)
}

function sendUart(msg: string): void {
    if (msg.length <= 20) {
        bluetooth.uartWriteString(msg)
        return
    }
    for (let i = 0; i < msg.length; i += 20) {
        let len = msg.length - i
        if (len > 20) len = 20
        bluetooth.uartWriteString(msg.substr(i, len))
    }
}

function playToneAsync(freq: number, dur: number): void {
    if (isPlayingAudio) return
    isPlayingAudio = true
    control.inBackground(function () {
        music.playTone(freq, dur)
        isPlayingAudio = false
    })
}

function showIconAsync(icon: IconNames, force: boolean = false): void {
    if (isUpdatingDisplay && !force) return
    isUpdatingDisplay = true
    control.inBackground(function () {
        basic.showIcon(icon)
        isUpdatingDisplay = false
    })
}

function showStringAsync(msg: string): void {
    if (isUpdatingDisplay) return
    isUpdatingDisplay = true
    control.inBackground(function () {
        basic.showString(msg)
        isUpdatingDisplay = false
    })
}

function clearScreenAsync(): void {
    if (isUpdatingDisplay) return
    isUpdatingDisplay = true
    control.inBackground(function () {
        basic.clearScreen()
        isUpdatingDisplay = false
    })
}

// ==========================================
// Background Sensors & Stabilization Loops
// ==========================================

// Cache ultrasonic distance at 10Hz so ?DIST and ?ALL never block UART on pulseIn timeouts
basic.forever(function () {
    cachedDistance = cuteBot.ultrasonic(cuteBot.SonarUnit.Centimeters)
    basic.pause(100)
})

// Closed-loop steering stabilization when AUTO_STRAIGHT mode is active
control.inBackground(function () {
    while (true) {
        if (autoStraightActive) {
            let drift = getRelativeYaw()
            let correction = Math.round(-drift * 0.8)
            if (correction > 35) correction = 35
            if (correction < -35) correction = -35
            leftSpeed = clampSpeed(autoStraightSpeed + correction)
            rightSpeed = clampSpeed(autoStraightSpeed - correction)
            cuteBot.motors(leftSpeed, rightSpeed)
        }
        basic.pause(50)
    }
})

// ==========================================
// BLE Lifecycle & Safety Fail-Safe
// ==========================================
bluetooth.startUartService()
showIconAsync(IconNames.Happy, true)

bluetooth.onBluetoothDisconnected(function () {
    stopAutoStraight()
    cuteBot.motors(0, 0)
    leftSpeed = 0
    rightSpeed = 0
    uartRxBuffer = ""
    cuteBot.closeheadlights()
    strip.clear()
    strip.show()
    music.stopAllSounds()
    isPlayingAudio = false
    showIconAsync(IconNames.Sad, true)
})

bluetooth.onBluetoothConnected(function () {
    showIconAsync(IconNames.Happy, true)
})

// ==========================================
// Category Command Handlers (Fast-Path)
// ==========================================
function handleTelemetryQuery(cmd: string): void {
    if (cmd == "?ALL") {
        let lineStatus = getLineStatus()
        let ax = input.acceleration(Dimension.X)
        let ay = input.acceleration(Dimension.Y)
        let az = input.acceleration(Dimension.Z)
        let light = input.lightLevel()
        let temp = input.temperature()
        sendUart(
            "ALL:" + cachedDistance + "," + lineStatus + "," +
            ax + "," + ay + "," + az + "," + light + "," + temp + "#\n"
        )
    } else if (cmd == "?DIST") {
        sendUart("DIST:" + cachedDistance + "#\n")
    } else if (cmd == "?LINE") {
        sendUart("LINE:" + getLineStatus() + "#\n")
    } else if (cmd == "?ACCEL") {
        let ax = input.acceleration(Dimension.X)
        let ay = input.acceleration(Dimension.Y)
        let az = input.acceleration(Dimension.Z)
        sendUart("ACCEL:" + ax + "," + ay + "," + az + "#\n")
    } else if (cmd == "?LIGHT") {
        sendUart("LIGHT:" + input.lightLevel() + "#\n")
    } else if (cmd == "?TEMP") {
        sendUart("TEMP:" + input.temperature() + "#\n")
    } else if (cmd == "?YAW" || cmd == "?HEADING") {
        sendUart("YAW:" + getRelativeYaw() + "#\n")
    } else if (cmd == "?MAG") {
        let mx = Math.round(input.magneticForce(Dimension.X))
        let my = Math.round(input.magneticForce(Dimension.Y))
        let mz = Math.round(input.magneticForce(Dimension.Z))
        sendUart("MAG:" + mx + "," + my + "," + mz + "#\n")
    }
}

function handleHeadlightOrHorn(cmd: string, rawStr: string, arg1: number): void {
    if (cmd == "HORN") {
        playToneAsync(440, 200)
    } else if (cmd == "HO") {
        cuteBot.closeheadlights()
        strip.clear()
        strip.show()
    } else if (arg1 >= 0) {
        let arg2 = nextArgStart(rawStr, arg1)
        let arg3 = nextArgStart(rawStr, arg2)
        if (arg2 >= 0 && arg3 >= 0) {
            let rHead = parseIntArg(rawStr, arg1)
            let gHead = parseIntArg(rawStr, arg2)
            let bHead = parseIntArg(rawStr, arg3)
            if (cmd == "HL") {
                cuteBot.singleheadlights(cuteBot.RGBLights.RGB_L, rHead, gHead, bHead)
                cuteBot.singleheadlights(cuteBot.RGBLights.RGB_R, rHead, gHead, bHead)
            } else if (cmd == "HLL") {
                cuteBot.singleheadlights(cuteBot.RGBLights.RGB_L, rHead, gHead, bHead)
            } else if (cmd == "HLR") {
                cuteBot.singleheadlights(cuteBot.RGBLights.RGB_R, rHead, gHead, bHead)
            }
        }
    }
}

function handleUnderglow(cmd: string, rawStr: string, arg1: number): void {
    if (cmd == "UGO") {
        strip.clear()
        strip.show()
    } else if (arg1 >= 0) {
        let arg2 = nextArgStart(rawStr, arg1)
        let arg3 = nextArgStart(rawStr, arg2)
        if (arg2 >= 0 && arg3 >= 0) {
            let rUnder = parseIntArg(rawStr, arg1)
            let gUnder = parseIntArg(rawStr, arg2)
            let bUnder = parseIntArg(rawStr, arg3)
            if (cmd == "UG") {
                strip.showColor(neopixel.rgb(rUnder, gUnder, bUnder))
            } else if (cmd == "UGL") {
                strip.setPixelColor(0, neopixel.rgb(rUnder, gUnder, bUnder))
                strip.show()
            } else if (cmd == "UGR") {
                strip.setPixelColor(1, neopixel.rgb(rUnder, gUnder, bUnder))
                strip.show()
            }
        }
    }
}

function handleIconCommand(rawStr: string, arg1: number): void {
    if (arg1 < 0) return
    let iconName = rawStr.substr(arg1).trim().toUpperCase()
    if (iconName == "HAPPY") {
        showIconAsync(IconNames.Happy)
    } else if (iconName == "SAD") {
        showIconAsync(IconNames.Sad)
    } else if (iconName == "HEART") {
        showIconAsync(IconNames.Heart)
    } else if (iconName == "YES") {
        showIconAsync(IconNames.Yes)
    } else if (iconName == "NO") {
        showIconAsync(IconNames.No)
    } else if (iconName == "SKULL") {
        showIconAsync(IconNames.Skull)
    }
}

function processCommand(rawInput: string): void {
    let rawStr = rawInput.trim()
    if (rawStr.length == 0) return

    let commaIdx = rawStr.indexOf(",")
    let cmd = commaIdx < 0 ? rawStr : rawStr.substr(0, commaIdx).trim()
    if (cmd.length == 0) return

    let arg1 = commaIdx < 0 ? -1 : commaIdx + 1
    let firstChar = cmd.charCodeAt(0)

    if (firstChar == 63) { // '?' Telemetry
        handleTelemetryQuery(cmd)
    } else if (firstChar == 70) { // 'F'
        if (cmd == "F") {
            stopAutoStraight()
            let spd = arg1 >= 0 ? parseIntArg(rawStr, arg1) : 50
            setMotors(spd, spd)
        }
    } else if (firstChar == 66) { // 'B'
        if (cmd == "B") {
            stopAutoStraight()
            let spd = arg1 >= 0 ? parseIntArg(rawStr, arg1) : 50
            setMotors(-spd, -spd)
        } else if (cmd == "BEEP") {
            playToneAsync(880, 100)
        }
    } else if (firstChar == 76) { // 'L'
        if (cmd == "L") {
            stopAutoStraight()
            let spd = arg1 >= 0 ? parseIntArg(rawStr, arg1) : 50
            setMotors(-spd, spd)
        }
    } else if (firstChar == 82) { // 'R'
        if (cmd == "R") {
            stopAutoStraight()
            let spd = arg1 >= 0 ? parseIntArg(rawStr, arg1) : 50
            setMotors(spd, -spd)
        }
    } else if (firstChar == 83) { // 'S'
        if (cmd == "S") {
            stopAutoStraight()
            setMotors(0, 0)
        }
    } else if (firstChar == 77) { // 'M' (ML, MR, MS, MUTE)
        if (cmd == "ML" && arg1 >= 0) {
            stopAutoStraight()
            setMotors(parseIntArg(rawStr, arg1), rightSpeed)
        } else if (cmd == "MR" && arg1 >= 0) {
            stopAutoStraight()
            setMotors(leftSpeed, parseIntArg(rawStr, arg1))
        } else if (cmd == "MS" && arg1 >= 0) {
            let arg2 = nextArgStart(rawStr, arg1)
            if (arg2 >= 0) {
                stopAutoStraight()
                setMotors(parseIntArg(rawStr, arg1), parseIntArg(rawStr, arg2))
            }
        } else if (cmd == "MUTE") {
            music.stopAllSounds()
            isPlayingAudio = false
        }
    } else if (firstChar == 65) { // 'A' (AUTO_STRAIGHT)
        if (cmd == "AUTO_STRAIGHT") {
            let spd = arg1 >= 0 ? clampSpeed(parseIntArg(rawStr, arg1)) : 50
            if (spd <= 0) {
                stopAutoStraight()
                setMotors(0, 0)
            } else {
                tareHeading()
                autoStraightSpeed = spd
                autoStraightActive = true
                setMotors(spd, spd)
            }
        }
    } else if (firstChar == 84) { // 'T' (TARE, TONE)
        if (cmd == "TARE") {
            tareHeading()
            sendUart("ZEROED#\n")
        } else if (cmd == "TONE" && arg1 >= 0) {
            let arg2 = nextArgStart(rawStr, arg1)
            if (arg2 >= 0) {
                playToneAsync(parseIntArg(rawStr, arg1), parseIntArg(rawStr, arg2))
            }
        }
    } else if (firstChar == 90) { // 'Z' (ZERO_HEADING)
        if (cmd == "ZERO_HEADING") {
            tareHeading()
            sendUart("ZEROED#\n")
        }
    } else if (firstChar == 72) { // 'H' (HL, HLL, HLR, HO, HORN)
        handleHeadlightOrHorn(cmd, rawStr, arg1)
    } else if (firstChar == 85) { // 'U' (UG, UGL, UGR, UGO)
        handleUnderglow(cmd, rawStr, arg1)
    } else if (firstChar == 81) { // 'Q' (QUIET)
        if (cmd == "QUIET") {
            music.stopAllSounds()
            isPlayingAudio = false
        }
    } else if (firstChar == 68) { // 'D' (DISP)
        if (cmd == "DISP" && arg1 >= 0) {
            showStringAsync(rawStr.substr(arg1))
        }
    } else if (firstChar == 73) { // 'I' (ICON)
        if (cmd == "ICON") {
            handleIconCommand(rawStr, arg1)
        }
    } else if (firstChar == 67) { // 'C' (CLS)
        if (cmd == "CLS") {
            clearScreenAsync()
        }
    } else if (firstChar == 80) { // 'P' (PING)
        if (cmd == "PING") {
            sendUart("PONG#\n")
        }
    }
}

// Non-blocking UART drain loop: drains all buffered packets per event without blocking on SYNC_SLEEP
bluetooth.onUartDataReceived("#", function () {
    let buf = bluetooth.uartReadBuffer()
    let chunk = ""
    for (let i = 0; i < buf.length; i++) {
        let code = buf.getNumber(NumberFormat.UInt8LE, i)
        if (code == 35) { // '#'
            processCommand(uartRxBuffer + chunk)
            uartRxBuffer = ""
            chunk = ""
        } else {
            chunk += String.fromCharCode(code)
        }
    }
    if (chunk.length > 0) {
        uartRxBuffer += chunk
        if (uartRxBuffer.length > 128) {
            uartRxBuffer = ""
        }
    }
})
