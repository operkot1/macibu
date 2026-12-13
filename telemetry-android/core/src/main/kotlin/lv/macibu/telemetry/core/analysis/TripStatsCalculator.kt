package lv.macibu.telemetry.core.analysis

import lv.macibu.telemetry.core.geo.Geo
import lv.macibu.telemetry.core.model.AccelSource
import lv.macibu.telemetry.core.model.SpeedSource
import lv.macibu.telemetry.core.model.TelemetrySample
import lv.macibu.telemetry.core.model.TripStats

object TripStatsCalculator {
    fun compute(samples: List<TelemetrySample>, config: AnalysisConfig = AnalysisConfig()): TripStats {
        require(samples.isNotEmpty()) { "no samples" }
        var distance = 0.0
        var moving = 0L
        var longestGap = 0L
        for (i in 1 until samples.size) {
            val a = samples[i - 1]
            val b = samples[i]
            val dtMs = b.tMs - a.tMs
            if (dtMs > longestGap) longestGap = dtMs
            if (dtMs <= 0) continue
            val va = a.speedMps
            val vb = b.speedMps
            if (dtMs <= config.maxGapMs && va != null && vb != null) {
                distance += (va + vb) / 2.0 * dtMs / 1000.0
                if ((va + vb) / 2 >= config.movingSpeedMps) moving += dtMs
            } else if (dtMs > config.maxGapMs && a.lat != null && a.lon != null && b.lat != null && b.lon != null) {
                // Across a recording gap: straight line between the fixes on both sides, but only when both are
                // accurate and the move is larger than their combined error. (This used to run for every pair of
                // samples without speed: a car parked under a roof with jumping 60–100 m fixes "drove" tens of km.)
                val accA = a.gpsAccuracyM ?: MAX_FIX_ACCURACY_M
                val accB = b.gpsAccuracyM ?: MAX_FIX_ACCURACY_M
                val d = Geo.distanceM(a.lat, a.lon, b.lat, b.lon)
                if (accA <= MAX_FIX_ACCURACY_M && accB <= MAX_FIX_ACCURACY_M && d > accA + accB) distance += d
            }
        }
        val durationS = (samples.last().tMs - samples.first().tMs) / 1000
        // Coverage of acceleration data is judged where it matters: while driving. Parked time without a fix (speed
        // unknown, so no acceleration either) used to count as "no data" and could unscore braking and acceleration.
        // A sample with unknown speed counts as driving only if the last known speed before it was a driving speed
        // (a tunnel), not a standstill (a garage).
        var lastKnownMoving = false
        var drivingN = 0
        var drivingWithAcc = 0
        for (x in samples) {
            val v = x.speedMps
            if (v != null) lastKnownMoving = v >= config.movingSpeedMps
            if (lastKnownMoving) { drivingN++; if (x.longAccMps2 != null) drivingWithAcc++ }
        }
        val n = samples.size.toFloat()
        val speeds = samples.mapNotNull { it.speedMps }
        val longs = samples.mapNotNull { it.longAccMps2 }
        val lats = samples.mapNotNull { it.latAccMps2 }
        return TripStats(
            startMs = samples.first().tMs,
            endMs = samples.last().tMs,
            durationS = durationS,
            movingTimeS = moving / 1000,
            distanceM = distance,
            avgSpeedKmh = if (durationS > 0 && speeds.isNotEmpty()) (distance / durationS * 3.6).toFloat() else null,
            avgMovingSpeedKmh = if (moving > 0) (distance / (moving / 1000.0) * 3.6).toFloat() else null,
            maxSpeedKmh = speeds.maxOrNull()?.times(3.6f),
            maxLongAccMps2 = longs.maxOrNull(),
            maxBrakeMps2 = longs.minOrNull()?.let { -it }?.takeIf { it > 0 },
            maxLatAccMps2 = lats.maxOfOrNull { kotlin.math.abs(it) },
            speedCoverage = speeds.size / n,
            accelCoverage = if (drivingN > 0) drivingWithAcc / drivingN.toFloat() else longs.size / n,
            imuCoverage = samples.count { it.accelSource == AccelSource.IMU_CALIBRATED } / n,
            gpsCoverage = samples.count { it.lat != null } / n,
            obdAvailable = samples.any { it.speedSource == SpeedSource.OBD || it.rpm != null },
            longestGapS = longestGap / 1000,
        )
    }
}

/** Same limit as the fusion uses for derivatives (FusionConfig.maxGpsAccuracyM). */
private const val MAX_FIX_ACCURACY_M = 50f
