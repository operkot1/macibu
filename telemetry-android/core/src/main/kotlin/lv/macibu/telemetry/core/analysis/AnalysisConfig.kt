package lv.macibu.telemetry.core.analysis

/**
 * Thresholds of the analysis. Values are in m/s² (1 g ≈ 9.81 m/s²) and were chosen from published
 * driving-behaviour research ranges (typical comfortable braking ≤ 0.25 g, harsh 0.3–0.45 g,
 * emergency > 0.55 g; comfortable lateral ≤ 0.3 g). They are a starting point — the school can tune
 * them per car class in settings.
 */
data class AnalysisConfig(
    val harshBrakeMps2: Float = 3.0f,
    val highBrakeMps2: Float = 4.0f,
    val emergencyBrakeMps2: Float = 5.5f,
    val harshAccelMps2: Float = 2.5f,
    val highAccelMps2: Float = 3.5f,
    val minLongEventS: Float = 0.4f,
    val throttleJumpPct: Float = 45f,
    val sharpTurnMps2: Float = 3.0f,
    val highTurnMps2: Float = 4.0f,
    val criticalTurnMps2: Float = 5.0f,
    val turnYawRadS: Float = 0.10f,
    val minTurnHeadingDeg: Float = 30f,
    val laneChangeMinMps2: Float = 1.5f,
    val abruptLaneChangeMps2: Float = 2.2f,
    val laneChangeMinSpeedMps: Float = 8f,
    val laneChangeMaxDurationS: Float = 4f,
    val laneChangeMaxHeadingDeg: Float = 15f,
    val roughStopMps2: Float = 2.5f,
    val cruiseWindowS: Int = 30,
    val cruiseMinSpeedMps: Float = 8f,
    val speedCvThreshold: Float = 0.12f,
    val stopAndGoWindowS: Int = 60,
    val stopAndGoMinCycles: Int = 6,
    val speedingToleranceKmh: Float = 3f,
    val speedingMinDurationS: Float = 3f,
    val movingSpeedMps: Float = 1.0f,
    val maxGapMs: Long = 2_000,
    // Minimum exposure before a score is given.
    val minTripDurationS: Long = 180,
    val minTripDistanceM: Double = 1_000.0,
    val minAccelPhases: Int = 3,
    val minBrakePhases: Int = 3,
    val minTurns: Int = 2,
    val minMovingForStabilityS: Long = 120,
    val minLimitKnownMovingS: Long = 60,
    val minAccelCoverage: Float = 0.5f,
)
