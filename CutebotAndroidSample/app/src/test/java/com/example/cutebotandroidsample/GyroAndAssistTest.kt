package com.example.cutebotandroidsample

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class GyroAndAssistTest {

    private lateinit var gyroProcessor: GyroDriveProcessor
    private lateinit var autonomyProcessor: AutonomyAssistProcessor

    @Before
    fun setUp() {
        gyroProcessor = GyroDriveProcessor(
            maxPitchDeg = 35.0f,
            maxRollDeg = 35.0f,
            pitchDeadzone = 4.0f,
            rollDeadzone = 4.0f,
            smoothingAlpha = 1.0f, // Disable smoothing for deterministic tests
            corneringReductionFactor = 0.40f,
            forwardBoostThreshold = 0.50f,
            maxSpeedLimit = 100
        )
        autonomyProcessor = AutonomyAssistProcessor(
            assistLevel = AutonomyAssistLevel.BEGINNER,
            emergencyWallDistanceCm = 18,
            warningWallDistanceCm = 38,
            amateurLineSteerBoost = 30,
            beginnerLineSteerBoost = 50
        )
    }

    @Test
    fun testGyroForwardAndBackwardTilt() {
        // Forward tilt (30 degrees pitch, 0 roll)
        val fwdOutput = gyroProcessor.processTilt(pitchDeg = 30.0f, rollDeg = 0.0f)
        assertTrue("Forward left speed should be positive", fwdOutput.rawLeftSpeed > 0)
        assertTrue("Forward right speed should be positive", fwdOutput.rawRightSpeed > 0)
        assertEquals(fwdOutput.rawLeftSpeed, fwdOutput.rawRightSpeed)

        // Backward tilt (-30 degrees pitch, 0 roll)
        gyroProcessor.resetSmoothing()
        val bwdOutput = gyroProcessor.processTilt(pitchDeg = -30.0f, rollDeg = 0.0f)
        assertTrue("Reverse left speed should be negative", bwdOutput.rawLeftSpeed < 0)
        assertTrue("Reverse right speed should be negative", bwdOutput.rawRightSpeed < 0)
        assertEquals(bwdOutput.rawLeftSpeed, bwdOutput.rawRightSpeed)
    }

    @Test
    fun testGyroDifferentialSteering() {
        // Roll right (0 pitch, 25 degrees roll)
        gyroProcessor.resetSmoothing()
        val rightRoll = gyroProcessor.processTilt(pitchDeg = 0.0f, rollDeg = 25.0f)
        assertTrue("Turning right should increase left motor relative to right", rightRoll.rawLeftSpeed > rightRoll.rawRightSpeed)

        // Roll left (0 pitch, -25 degrees roll)
        gyroProcessor.resetSmoothing()
        val leftRoll = gyroProcessor.processTilt(pitchDeg = 0.0f, rollDeg = -25.0f)
        assertTrue("Turning left should increase right motor relative to left", leftRoll.rawRightSpeed > leftRoll.rawLeftSpeed)
    }

    @Test
    fun testCorneringSpeedReductionAndForwardBoost() {
        // Case 1: Pitch within normal range (20 deg) + sharp roll (30 deg) -> Cornering attenuation active
        gyroProcessor.resetSmoothing()
        val corneringOutput = gyroProcessor.processTilt(pitchDeg = 20.0f, rollDeg = 30.0f)

        // Case 2: Deliberately tilting forward hard (35 deg pitch > forwardBoostThreshold) into the corner
        gyroProcessor.resetSmoothing()
        val boostOutput = gyroProcessor.processTilt(pitchDeg = 35.0f, rollDeg = 30.0f)

        assertTrue(
            "Cornering attenuation should reduce throttle during sharp turns when not boosting",
            corneringOutput.corneringAttenuation < 1.0f
        )
        assertTrue(
            "Tilting forward hard into corners should restore cornering attenuation factor toward 1.0",
            boostOutput.corneringAttenuation > corneringOutput.corneringAttenuation
        )
    }

    @Test
    fun testAutonomyAssistTrackLimits() {
        autonomyProcessor.assistLevel = AutonomyAssistLevel.BEGINNER

        // 1. Right sensor on black boundary (lineCode = 1) -> Auto-Steer Left
        val rightEdgeCorrection = autonomyProcessor.evaluate(
            manualLeft = 50,
            manualRight = 50,
            distanceCm = 100,
            lineCode = 1
        )
        assertEquals(AssistAlertLevel.LINE_CORRECTION_LEFT, rightEdgeCorrection.alertLevel)
        assertTrue(rightEdgeCorrection.assistActive)
        assertTrue("Right motor should be boosted or left motor slowed to steer left", rightEdgeCorrection.finalRightSpeed > rightEdgeCorrection.finalLeftSpeed)

        // 2. Left sensor on black boundary (lineCode = 2) -> Auto-Steer Right
        val leftEdgeCorrection = autonomyProcessor.evaluate(
            manualLeft = 50,
            manualRight = 50,
            distanceCm = 100,
            lineCode = 2
        )
        assertEquals(AssistAlertLevel.LINE_CORRECTION_RIGHT, leftEdgeCorrection.alertLevel)
        assertTrue(leftEdgeCorrection.assistActive)
        assertTrue("Left motor should be boosted or right motor slowed to steer right", leftEdgeCorrection.finalLeftSpeed > leftEdgeCorrection.finalRightSpeed)
    }

    @Test
    fun testAutonomyAssistWallEmergencyBrake() {
        autonomyProcessor.assistLevel = AutonomyAssistLevel.BEGINNER

        // Wall 10 cm ahead (less than emergency distance 18 cm)
        val wallOutput = autonomyProcessor.evaluate(
            manualLeft = 70,
            manualRight = 70,
            distanceCm = 10,
            lineCode = 0
        )

        assertEquals(AssistAlertLevel.EMERGENCY_BRAKE, wallOutput.alertLevel)
        assertTrue(wallOutput.assistActive)
        assertTrue("Emergency wall brake should prevent forward speed", wallOutput.finalLeftSpeed <= 0 && wallOutput.finalRightSpeed <= 0)
    }

    @Test
    fun testAutonomyAssistOffMode() {
        autonomyProcessor.assistLevel = AutonomyAssistLevel.OFF

        val output = autonomyProcessor.evaluate(
            manualLeft = 60,
            manualRight = 40,
            distanceCm = 10,
            lineCode = 1
        )

        assertFalse(output.assistActive)
        assertEquals(60, output.finalLeftSpeed)
        assertEquals(40, output.finalRightSpeed)
        assertEquals(AssistAlertLevel.CLEAR, output.alertLevel)
    }

    @Test
    fun testDynamicLightingAutomation() {
        val sent = mutableListOf<String>()
        CutebotController.rawWriteOverride = { sent.add(it) }
        CutebotController.autoLightingEnabled = true

        // Steering Left triggers amber left turn signal
        CutebotController.updateDynamicLighting(
            gatt = null,
            steeringRoll = -15.0f,
            isReversing = false,
            alertLevel = AssistAlertLevel.CLEAR
        )
        // Flush queued telemetry/lighting commands
        CutebotController.flushNextCommand()
        CutebotController.flushNextCommand()

        assertTrue("Dynamic turn signals should transmit lighting commands", sent.contains("HLL,255,165,0") || sent.contains("UG,0,255,255"))
    }

    @Test
    fun testChiptunePlayerMelody() {
        val sent = mutableListOf<String>()
        CutebotController.rawWriteOverride = { sent.add(it) }

        CutebotController.playChiptune(null, ChiptuneMelodies.VICTORY_FANFARE)
        Thread.sleep(800L)

        assertTrue("Chiptune player should send TONE commands over BLE", sent.any { it.startsWith("TONE,") })
    }

    @Test
    fun testF1RaceStartLaunchSequence() {
        val sent = mutableListOf<String>()
        CutebotController.rawWriteOverride = { sent.add(it) }

        CutebotController.launchF1RaceStart(null, launchSpeed = 80)
        Thread.sleep(4500L)
        repeat(15) { CutebotController.flushNextCommand() }

        assertTrue("F1 race start should transmit countdown/launch commands", sent.isNotEmpty())
    }
}
