package lv.macibu.telemetry.core.model

import kotlinx.serialization.Serializable

enum class ScoreCategory(val title: String) {
    ACCELERATION("Smooth acceleration"),
    BRAKING("Braking quality"),
    CORNERING("Cornering"),
    STABILITY("Speed stability"),
    MANEUVERS("Smooth maneuvers"),
    SPEED_COMPLIANCE("Speed compliance"),
}

enum class EventType(val title: String, val category: ScoreCategory) {
    HARSH_ACCELERATION("Harsh acceleration", ScoreCategory.ACCELERATION),
    HARSH_THROTTLE("Abrupt throttle", ScoreCategory.ACCELERATION),
    UNEVEN_ACCELERATION("Uneven acceleration", ScoreCategory.ACCELERATION),
    HARSH_BRAKING("Harsh braking", ScoreCategory.BRAKING),
    /** Very strong deceleration. Never penalised automatically: may have been necessary. */
    EMERGENCY_BRAKING("Emergency braking", ScoreCategory.BRAKING),
    ROUGH_STOP("Jerky stop", ScoreCategory.BRAKING),
    SHARP_TURN("Sharp turn", ScoreCategory.CORNERING),
    JERKY_STEERING("Jerky steering in turn", ScoreCategory.CORNERING),
    ABRUPT_LANE_CHANGE("Abrupt lane change", ScoreCategory.MANEUVERS),
    SPEED_INSTABILITY("Unstable speed", ScoreCategory.STABILITY),
    STOP_AND_GO("Stop-and-go", ScoreCategory.STABILITY),
    SPEEDING("Speeding", ScoreCategory.SPEED_COMPLIANCE),
}

enum class Severity(val title: String) { LOW("low"), MODERATE("moderate"), HIGH("high"), CRITICAL("critical") }

/** Instructor decision on an event. */
enum class ReviewStatus {
    /** Default: auto-detected, penalty applies (except EMERGENCY_BRAKING, which waits for review). */
    AUTO,
    /** Instructor confirmed it was a driver's mistake. */
    CONFIRMED,
    /** Instructor marked the manoeuvre as justified by the traffic situation — no penalty. */
    JUSTIFIED,
}

@Serializable
data class DrivingEvent(
    val id: String,
    val type: EventType,
    val severity: Severity,
    val startMs: Long,
    val endMs: Long,
    /** Peak value of the measured quantity, in [unit]. */
    val peakValue: Float,
    val unit: String,
    val lat: Double?,
    val lon: Double?,
    val speedKmh: Float?,
    val description: String,
    val review: ReviewStatus = ReviewStatus.AUTO,
) {
    val needsReview: Boolean get() = type == EventType.EMERGENCY_BRAKING && review == ReviewStatus.AUTO
}
