package com.example.cutebotandroidsample

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class TelemetryParsingTest {

    @Before
    fun setUp() {
        CutebotController.resetBuffer()
        CutebotController.clearCommandQueue()
        CutebotController.resetBrownoutState()
        CutebotController.onTelemetry = null
        CutebotController.onBrownoutWarning = null
        CutebotController.rawWriteOverride = null
        CutebotController.autoLightingEnabled = false
        CutebotController.lastWriteTimeMs = 0L
        CutebotController.steeringTrim = 0
        CutebotController.throttleIntervalMs = 70L
        CutebotController.currentTimeProvider = { System.currentTimeMillis() }
    }

    @After
    fun tearDown() {
        CutebotController.clearCommandQueue()
        CutebotController.rawWriteOverride = null
        CutebotController.currentTimeProvider = { System.currentTimeMillis() }
    }

    @Test
    fun testDistanceTelemetry() {
        var received: CutebotTelemetry? = null
        CutebotController.onTelemetry = { received = it }

        CutebotController.handleNotification("DIST:42#\n".toByteArray(Charsets.UTF_8))

        assertTrue(received is CutebotTelemetry.Distance)
        assertEquals(42, (received as CutebotTelemetry.Distance).cm)
    }

    @Test
    fun testLineTelemetry() {
        val lineCodes = listOf(
            0 to "White (0)",
            1 to "Right Black (1)",
            2 to "Left Black (2)",
            3 to "Both Black (3)"
        )

        for ((code, expectedDesc) in lineCodes) {
            var received: CutebotTelemetry? = null
            CutebotController.onTelemetry = { received = it }

            CutebotController.handleNotification("LINE:$code#\n".toByteArray(Charsets.UTF_8))

            assertTrue(received is CutebotTelemetry.LineTracker)
            val line = received as CutebotTelemetry.LineTracker
            assertEquals(code, line.code)
            assertEquals(expectedDesc, line.description)
        }
    }

    @Test
    fun testAllTelemetry() {
        var received: CutebotTelemetry? = null
        CutebotController.onTelemetry = { received = it }

        CutebotController.handleNotification("ALL:28,2,10,-20,1015,140,25#\n".toByteArray(Charsets.UTF_8))

        assertTrue(received is CutebotTelemetry.All)
        val all = received as CutebotTelemetry.All
        assertEquals(28, all.distanceCm)
        assertEquals(2, all.lineCode)
        assertEquals("Left Black (2)", all.lineDescription)
        assertEquals(10, all.accelX)
        assertEquals(-20, all.accelY)
        assertEquals(1015, all.accelZ)
        assertEquals(140, all.lightLevel)
        assertEquals(25, all.temperatureCelsius)
    }

    @Test
    fun testYawAndZeroedTelemetry() {
        val received = mutableListOf<CutebotTelemetry>()
        CutebotController.onTelemetry = { received.add(it) }

        CutebotController.handleNotification("ZEROED#\nYAW:-12#\n".toByteArray(Charsets.UTF_8))

        assertEquals(2, received.size)
        assertTrue(received[0] is CutebotTelemetry.Zeroed)
        assertTrue(received[1] is CutebotTelemetry.Yaw)
        assertEquals(-12, (received[1] as CutebotTelemetry.Yaw).degrees)
    }

    @Test
    fun testMagneticForceTelemetry() {
        var received: CutebotTelemetry? = null
        CutebotController.onTelemetry = { received = it }

        CutebotController.handleNotification("MAG:-45,12,330#\n".toByteArray(Charsets.UTF_8))

        assertTrue(received is CutebotTelemetry.MagneticForce)
        val mag = received as CutebotTelemetry.MagneticForce
        assertEquals(-45, mag.x)
        assertEquals(12, mag.y)
        assertEquals(330, mag.z)
    }

    @Test
    fun testAccelerationTelemetry() {
        var received: CutebotTelemetry? = null
        CutebotController.onTelemetry = { received = it }

        CutebotController.handleNotification("ACCEL:12,-45,1024#\n".toByteArray(Charsets.UTF_8))

        assertTrue(received is CutebotTelemetry.Acceleration)
        val accel = received as CutebotTelemetry.Acceleration
        assertEquals(12, accel.x)
        assertEquals(-45, accel.y)
        assertEquals(1024, accel.z)
    }

    @Test
    fun testLightLevelTelemetry() {
        var received: CutebotTelemetry? = null
        CutebotController.onTelemetry = { received = it }

        CutebotController.handleNotification("LIGHT:185#\n".toByteArray(Charsets.UTF_8))

        assertTrue(received is CutebotTelemetry.LightLevel)
        assertEquals(185, (received as CutebotTelemetry.LightLevel).level)
    }

    @Test
    fun testTemperatureTelemetry() {
        var received: CutebotTelemetry? = null
        CutebotController.onTelemetry = { received = it }

        CutebotController.handleNotification("TEMP:26#\n".toByteArray(Charsets.UTF_8))

        assertTrue(received is CutebotTelemetry.Temperature)
        assertEquals(26, (received as CutebotTelemetry.Temperature).celsius)
    }

    @Test
    fun testPongTelemetry() {
        var received: CutebotTelemetry? = null
        CutebotController.onTelemetry = { received = it }

        CutebotController.handleNotification("PONG#\n".toByteArray(Charsets.UTF_8))

        assertTrue(received is CutebotTelemetry.Pong)
    }

    @Test
    fun testFragmentedPackets() {
        var received: CutebotTelemetry? = null
        CutebotController.onTelemetry = { received = it }

        // Chunk 1: Incomplete packet
        CutebotController.handleNotification("DIST:1".toByteArray(Charsets.UTF_8))
        assertNull(received)

        // Chunk 2: Completion of packet
        CutebotController.handleNotification("5#\n".toByteArray(Charsets.UTF_8))
        assertTrue(received is CutebotTelemetry.Distance)
        assertEquals(15, (received as CutebotTelemetry.Distance).cm)
    }

    @Test
    fun testMultiplePacketsInSingleChunk() {
        val list = mutableListOf<CutebotTelemetry>()
        CutebotController.onTelemetry = { list.add(it) }

        CutebotController.handleNotification("DIST:30#\nTEMP:22#\n".toByteArray(Charsets.UTF_8))

        assertEquals(2, list.size)
        assertTrue(list[0] is CutebotTelemetry.Distance)
        assertEquals(30, (list[0] as CutebotTelemetry.Distance).cm)
        assertTrue(list[1] is CutebotTelemetry.Temperature)
        assertEquals(22, (list[1] as CutebotTelemetry.Temperature).celsius)
    }

    @Test
    fun testSteeringTrimCalculationAndClamping() {
        val fwd = CutebotController.computeTrimmedMotors(speed = 60, forward = true, trim = 8)
        assertEquals(68 to 52, fwd)

        val fwdClamped = CutebotController.computeTrimmedMotors(speed = 95, forward = true, trim = 15)
        assertEquals(100 to 80, fwdClamped)

        val bwd = CutebotController.computeTrimmedMotors(speed = 60, forward = false, trim = 8)
        assertEquals(-68 to -52, bwd)

        val bwdClamped = CutebotController.computeTrimmedMotors(speed = 95, forward = false, trim = -15)
        assertEquals(-80 to -100, bwdClamped)
    }

    @Test
    fun testBrownoutDetection() {
        var now = 10_000L
        var warning: String? = null
        CutebotController.currentTimeProvider = { now }
        CutebotController.onBrownoutWarning = { warning = it }

        // Unexpected disconnect followed by reconnect within 3 seconds triggers warning
        CutebotController.notifyDisconnected(intentional = false)
        now += 1500L
        assertTrue(CutebotController.notifyConnected())
        assertEquals(CutebotController.BROWNOUT_MESSAGE, warning)

        // Reconnect after > 3 seconds does not trigger warning
        warning = null
        CutebotController.notifyDisconnected(intentional = false)
        now += 3500L
        assertFalse(CutebotController.notifyConnected())
        assertNull(warning)

        // Intentional disconnect followed by quick reconnect does not trigger warning
        CutebotController.notifyDisconnected(intentional = true)
        now += 500L
        assertFalse(CutebotController.notifyConnected())
        assertNull(warning)
    }

    @Test
    fun testThrottlerCoalescingEmergencyStopAndInterleaving() {
        var now = 1_000L
        val sent = mutableListOf<String>()
        CutebotController.currentTimeProvider = { now }
        CutebotController.throttleIntervalMs = 70L
        CutebotController.rawWriteOverride = { sent.add(it) }

        // First command goes out immediately
        CutebotController.sendRawCommand(null, "F,50")
        assertEquals(listOf("F,50"), sent)

        // Within throttle window: motor commands coalesce (latest wins) & telemetry interleaves
        now += 10L
        CutebotController.sendRawCommand(null, "F,60")
        CutebotController.sendRawCommand(null, "F,70")
        CutebotController.sendRawCommand(null, "?ALL")
        CutebotController.sendRawCommand(null, "?ALL") // duplicate query deduplicated
        CutebotController.sendRawCommand(null, "PING")
        assertEquals(listOf("F,50"), sent)

        // Flush interleaved commands
        now += 70L
        CutebotController.flushNextCommand()
        CutebotController.flushNextCommand()
        CutebotController.flushNextCommand()
        assertEquals(listOf("F,50", "F,70", "?ALL", "PING"), sent)

        // Emergency stop 'S' bypasses throttle and clears pending motor command
        now += 5L
        CutebotController.sendRawCommand(null, "F,90")
        CutebotController.sendRawCommand(null, "S")
        assertEquals(listOf("F,50", "F,70", "?ALL", "PING", "S"), sent)
        CutebotController.flushNextCommand()
        assertEquals(listOf("F,50", "F,70", "?ALL", "PING", "S"), sent)
    }
}
