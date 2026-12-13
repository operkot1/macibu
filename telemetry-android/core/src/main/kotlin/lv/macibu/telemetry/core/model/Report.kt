package lv.macibu.telemetry.core.model

import kotlinx.serialization.Serializable

@Serializable
data class TripStats(
    val startMs: Long,
    val endMs: Long,
    val durationS: Long,
    val movingTimeS: Long,
    val distanceM: Double,
    val avgSpeedKmh: Float?,
    val avgMovingSpeedKmh: Float?,
    val maxSpeedKmh: Float?,
    val maxLongAccMps2: Float?,
    val maxBrakeMps2: Float?,
    val maxLatAccMps2: Float?,
    /** Share of samples having a speed value, 0..1. */
    val speedCoverage: Float,
    /** Share of samples having longitudinal acceleration, 0..1. */
    val accelCoverage: Float,
    /** Share of samples whose acceleration came from a calibrated accelerometer, 0..1. */
    val imuCoverage: Float,
    val gpsCoverage: Float,
    val obdAvailable: Boolean,
    val longestGapS: Long,
)

@Serializable
data class Deduction(
    val eventId: String?,
    val points: Float,
    val reason: String,
    /** True if the event was found but not counted (justified, or waiting for review). */
    val waived: Boolean = false,
)

@Serializable
data class CategoryScore(
    val category: ScoreCategory,
    /** Null when there is not enough data to judge this category honestly. */
    val score: Int?,
    val deductions: List<Deduction>,
    val insufficientDataReason: String? = null,
)

@Serializable
data class ProblemSegment(
    val lat: Double,
    val lon: Double,
    val eventIds: List<String>,
    val totalPoints: Float,
    val summary: String,
)

@Serializable
data class TripReport(
    val stats: TripStats,
    val events: List<DrivingEvent>,
    val categories: List<CategoryScore>,
    /** Null = not enough data; the UI must show "insufficient data", never a made-up number. */
    val overallScore: Int?,
    val overallInsufficientReason: String?,
    val problemSegments: List<ProblemSegment>,
    val recommendations: List<String>,
    val eventCounts: Map<ScoreCategory, Int>,
    val confidenceNote: String?,
    /**
     * Which analysis produced this report (TripAnalyzer.VERSION). Reports stored before the field existed read as 1.
     * A lesson whose raw samples are still on the device is re-analysed when its report is older than the analyzer.
     */
    val analyzerVersion: Int = 1,
)
