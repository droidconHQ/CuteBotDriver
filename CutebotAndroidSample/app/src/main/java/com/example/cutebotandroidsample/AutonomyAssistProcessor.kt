package com.example.cutebotandroidsample

import kotlin.math.max

enum class AutonomyAssistLevel {
    OFF,
    AMATEUR,   // Line edge auto-nudge & wall warning
    BEGINNER   // F1 24 style full assist: line boundary centering + active wall auto-braking
}

enum class AssistAlertLevel {
    CLEAR,
    LINE_CORRECTION_LEFT,
    LINE_CORRECTION_RIGHT,
    WALL_WARNING,
    EMERGENCY_BRAKE
}

data class AssistOutput(
    val finalLeftSpeed: Int,
    val finalRightSpeed: Int,
    val assistActive: Boolean,
    val description: String,
    val alertLevel: AssistAlertLevel
)

class AutonomyAssistProcessor(
    var assistLevel: AutonomyAssistLevel = AutonomyAssistLevel.AMATEUR,
    var emergencyWallDistanceCm: Int = 18,
    var warningWallDistanceCm: Int = 38,
    var amateurLineSteerBoost: Int = 35,
    var beginnerLineSteerBoost: Int = 50
) {

    /**
     * Applies autonomy track assistance to manual motor inputs based on telemetry.
     *
     * @param manualLeft Manual target left motor speed (-100 to 100)
     * @param manualRight Manual target right motor speed (-100 to 100)
     * @param distanceCm Latest distance telemetry reading in cm (null if unknown)
     * @param lineCode Latest line tracker telemetry reading (0=White, 1=Right Black, 2=Left Black, 3=Both Black)
     * @return AssistOutput containing corrected motor speeds and UI status
     */
    fun evaluate(
        manualLeft: Int,
        manualRight: Int,
        distanceCm: Int?,
        lineCode: Int?
    ): AssistOutput {
        if (assistLevel == AutonomyAssistLevel.OFF) {
            return AssistOutput(
                finalLeftSpeed = manualLeft,
                finalRightSpeed = manualRight,
                assistActive = false,
                description = "Assist OFF (Manual)",
                alertLevel = AssistAlertLevel.CLEAR
            )
        }

        var left = manualLeft
        var right = manualRight
        var assistActive = false
        var description = "On Track"
        var alertLevel = AssistAlertLevel.CLEAR

        // 1. Obstacle & Wall Auto-Braking / Auto-Steering Assist
        if (distanceCm != null && distanceCm in 1..250) {
            if (distanceCm <= emergencyWallDistanceCm && (left > 0 || right > 0)) {
                // Emergency Wall Avoidance & Auto-Brake
                assistActive = true
                alertLevel = AssistAlertLevel.EMERGENCY_BRAKE
                description = "EMERGENCY BRAKE! Wall ${distanceCm}cm"

                // Auto-brake to 0 or reverse, and turn away from wall
                val isNearRight = (lineCode == 1)
                if (isNearRight) {
                    left = -30
                    right = -60
                } else {
                    left = -60
                    right = -30
                }
            } else if (distanceCm <= warningWallDistanceCm && (left > 0 || right > 0)) {
                // Wall Proximity Speed Limit
                assistActive = true
                alertLevel = AssistAlertLevel.WALL_WARNING
                description = "Proximity Speed Limit (${distanceCm}cm)"

                val maxAllowed = max(15, (distanceCm - emergencyWallDistanceCm) * 3)
                left = left.coerceIn(-100, maxAllowed)
                right = right.coerceIn(-100, maxAllowed)
            }
        }

        // 2. Line Tracker Track Limit Auto-Correction
        if (alertLevel != AssistAlertLevel.EMERGENCY_BRAKE && lineCode != null) {
            val boost = if (assistLevel == AutonomyAssistLevel.BEGINNER) beginnerLineSteerBoost else amateurLineSteerBoost

            when (lineCode) {
                1 -> {
                    // Right sensor on black boundary line -> Drifting Right -> Auto-Steer Left
                    assistActive = true
                    alertLevel = AssistAlertLevel.LINE_CORRECTION_LEFT
                    description = "Track Limit: Auto-Nudge Left"
                    // Steer left: slow/reverse right motor, boost left motor
                    left = (left - boost / 2).coerceIn(-100, 100)
                    right = (right + boost).coerceIn(-100, 100)
                }
                2 -> {
                    // Left sensor on black boundary line -> Drifting Left -> Auto-Steer Right
                    assistActive = true
                    alertLevel = AssistAlertLevel.LINE_CORRECTION_RIGHT
                    description = "Track Limit: Auto-Nudge Right"
                    // Steer right: boost right motor, slow/reverse left motor
                    left = (left + boost).coerceIn(-100, 100)
                    right = (right - boost / 2).coerceIn(-100, 100)
                }
                3 -> {
                    // Both sensors on black line -> Crossing track boundary / Chicane -> Auto Brake & Center
                    assistActive = true
                    alertLevel = AssistAlertLevel.EMERGENCY_BRAKE
                    description = "Track Limit: Chicane / Off-Track Brake"
                    left = (left * 0.30f).toInt()
                    right = (right * 0.30f).toInt()
                }
            }
        }

        return AssistOutput(
            finalLeftSpeed = left.coerceIn(-100, 100),
            finalRightSpeed = right.coerceIn(-100, 100),
            assistActive = assistActive,
            description = description,
            alertLevel = alertLevel
        )
    }
}
