package lv.macibu.telemetry.core.analysis

import lv.macibu.telemetry.core.model.CategoryScore
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.EventType
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.model.ScoreCategory

/** Rule-based recommendations for the next lesson. Deterministic and explainable. */
object Recommendations {
    private val advice = mapOf(
        EventType.HARSH_BRAKING to "Practice smooth braking: read the traffic ahead, start braking earlier and with less force, in stages.",
        EventType.EMERGENCY_BRAKING to "Go through the emergency braking events with the instructor: was the situation predictable, could you have slowed down earlier?",
        EventType.ROUGH_STOP to "Soft-stop exercise: ease off the brake pedal 1–2 m before stopping.",
        EventType.HARSH_ACCELERATION to "Smooth-start exercise: reach 50 km/h without jerks, pressing the throttle gradually.",
        EventType.HARSH_THROTTLE to "Meter the throttle: press the pedal smoothly, especially when pulling away.",
        EventType.UNEVEN_ACCELERATION to "Practice jerk-free gear changes: coordinate clutch and throttle.",
        EventType.SHARP_TURN to "Turns: slow down BEFORE entering the turn and hold a constant speed through it.",
        EventType.JERKY_STEERING to "Steering: turn the wheel smoothly and continuously, no extra corrections; look at the turn exit.",
        EventType.ABRUPT_LANE_CHANGE to "Lane changes: mirrors → signal → smooth move over 3–4 s.",
        EventType.SPEED_INSTABILITY to "Holding speed: check the speedometer briefly but regularly; keep the throttle steady.",
        EventType.STOP_AND_GO to "Keep a larger gap and coast, so you alternate throttle and brake less often.",
        EventType.SPEEDING to "Speed: watch the signs and the speedometer; speeding is never acceptable, even for the sake of smoothness.",
    )

    fun build(categories: List<CategoryScore>, events: List<DrivingEvent>): List<String> {
        val counted = events.filter { it.review != ReviewStatus.JUSTIFIED }
        val byType = counted.groupingBy { it.type }.eachCount()
        val out = mutableListOf<String>()
        // Worst categories first.
        categories.filter { it.score != null && it.score < 85 }.sortedBy { it.score }.forEach { c ->
            val types = byType.keys.filter { it.category == c.category }.sortedByDescending { byType[it] }
            val t = types.firstOrNull()
            out += "${c.category.title} (${c.score}/100): " +
                (if (t != null) advice.getValue(t) else "focus on this category in the next lesson.")
        }
        // Events in categories without a score still deserve advice.
        byType.keys.filter { t -> out.none { it.startsWith(t.category.title) } }.forEach { t -> out += advice.getValue(t) }
        if (events.any { it.needsReview }) out += "Some emergency braking events are awaiting instructor review: mark whether they were justified."
        if (categories.firstOrNull { it.category == ScoreCategory.SPEED_COMPLIANCE }?.score == null)
            out += "To score speed compliance, set the speed limit with the button on the drive screen."
        if (out.isEmpty()) out += "No mistakes detected. Next step: harder conditions such as heavy traffic, roundabouts and parking."
        return out.distinct()
    }
}
