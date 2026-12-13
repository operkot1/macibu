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
            } else if (a.lat != null && a.lon != null && b.lat != null && b.lon != null) {
                // Speed missing or long gap: fall back to straight-line distance between fixes.
                distance += Geo.distanceM(a.lat, a.lon, b.lat, b.lon)
            }
        }
        val durationS = (samples.last().tMs - samples.first().tMs) / 1000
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
            accelCoverage = longs.size / n,
            imuCoverage = samples.count { it.accelSource == AccelSource.IMU_CALIBRATED } / n,
            gpsCoverage = samples.count { it.lat != null } / n,
            obdAvailable = samples.any { it.speedSource == SpeedSource.OBD || it.rpm != null },
            longestGapS = longestGap / 1000,
        )
    }
}
