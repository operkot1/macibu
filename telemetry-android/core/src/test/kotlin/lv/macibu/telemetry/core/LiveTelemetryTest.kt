package lv.macibu.telemetry.core

import lv.macibu.telemetry.core.analysis.TripAnalyzer
import lv.macibu.telemetry.core.demo.DemoPipeline
import lv.macibu.telemetry.core.demo.DemoTripGenerator
import lv.macibu.telemetry.core.live.LateralSource
import lv.macibu.telemetry.core.live.LiveEventKind
import lv.macibu.telemetry.core.live.LiveLevel
import lv.macibu.telemetry.core.live.LiveTelemetry
import lv.macibu.telemetry.core.live.QualityLevel
import lv.macibu.telemetry.core.model.AccelSource
import lv.macibu.telemetry.core.model.EventType
import lv.macibu.telemetry.core.model.ScoreCategory
import lv.macibu.telemetry.core.model.SpeedSource
import lv.macibu.telemetry.core.model.TelemetrySample
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveTelemetryTest {
    private val full = DemoPipeline.run(DemoTripGenerator().generate()).samples

    @Test fun snapshotMatchesFinalReport() {
        val live = LiveTelemetry()
        full.forEach { live.add(it) }
        val snap = live.snapshot()
        val stats = TripAnalyzer().analyze(full).stats
        assertTrue(abs(snap.distanceM - stats.distanceM) / stats.distanceM < 0.05, "distance ${snap.distanceM} vs ${stats.distanceM}")
        assertTrue(abs(snap.maxKmh!! - stats.maxSpeedKmh!!) < 1f, "max ${snap.maxKmh} vs ${stats.maxSpeedKmh}")
        assertTrue(snap.avgMovingKmh!! in 10f..snap.maxKmh!!)
        assertTrue(snap.peakBrake!! > 3f && snap.peakAccel!! > 1f && snap.peakLeft!! > 1f && snap.peakRight!! > 1f, "$snap")
        assertEquals(25, snap.history.size, "snapshot copies only the drawn trail (5 s at 5 Hz)")
        assertEquals(full.last().tMs, snap.history.last().tMs, "trail ends at the newest sample")
        assertTrue(live.route().size > 20, "route is kept for on-demand use")
        assertEquals(QualityLevel.GOOD, snap.quality.lateralQuality, "gyro present in the standard demo")
    }

    /** The drive screen shows harsh accelerations/brakings live; they must agree with the report. */
    @Test fun liveEventsAgreeWithTheReport() {
        val live = LiveTelemetry()
        full.forEach { live.add(it) }
        val ev = live.snapshot().events
        val r = TripAnalyzer().analyze(full).events
        val brakes = r.count { it.type == EventType.HARSH_BRAKING || it.type == EventType.EMERGENCY_BRAKING }
        val accels = r.count { it.type == EventType.HARSH_ACCELERATION }
        assertEquals(brakes, ev.count { it.kind == LiveEventKind.BRAKING }, "brakings: live $ev vs report")
        assertEquals(accels, ev.count { it.kind == LiveEventKind.ACCELERATION }, "accelerations: live $ev vs report")
        assertTrue(ev.zipWithNext().all { (a, b) -> a.tMs <= b.tMs }, "chronological")
        val emergency = ev.filter { it.level == LiveLevel.CRITICAL }
        assertEquals(r.count { it.type == EventType.EMERGENCY_BRAKING }, emergency.size)
        assertTrue(ev.all { it.peakG in 0.2f..1.2f }, "plausible g values: $ev")
    }

    @Test fun previewUsesTheSameAnalysisAsTheReport() {
        val p = assertNotNull(LiveTelemetry.preview(full, 0))
        val r = TripAnalyzer().analyze(full)
        assertEquals(r.overallScore, p.overallScore)
        assertEquals(r.events.map { it.id }, p.events.map { it.id })
        assertNotNull(p.category(ScoreCategory.BRAKING))
        assertNull(LiveTelemetry.preview(full.take(1), 0), "no preview from a single sample")
    }

    /** Head unit without accelerometer and gyroscope (e.g. Unisoc UMS512 units): GPS only, no OBD2. */
    @Test fun headUnitWithoutAnyMotionSensors() {
        val trip = DemoTripGenerator(withObd = false, withGyro = false).generate()
        val samples = DemoPipeline.run(trip, hasGyro = false, hasAccelerometer = false).samples
        assertTrue(samples.none { it.accelSource == AccelSource.IMU_CALIBRATED }, "nothing may claim sensor data")
        assertTrue(samples.none { it.yawRateRadS != null }, "no invented yaw rate")
        val live = LiveTelemetry()
        samples.forEach { live.add(it) }
        val q = live.snapshot().quality
        assertEquals(LateralSource.GPS_COURSE, q.lateralSource)
        assertEquals(QualityLevel.POOR, q.accelQuality, "1 Hz GPS derivative is coarse, the UI must say so")
        assertEquals(QualityLevel.POOR, q.lateralQuality)
        val r = TripAnalyzer().analyze(samples)
        assertTrue(r.events.any { it.type == EventType.HARSH_BRAKING || it.type == EventType.EMERGENCY_BRAKING }, "strong braking still visible: ${r.events.map { it.type }}")
        assertTrue(r.events.any { it.type == EventType.SPEEDING })
        assertTrue(r.stats.distanceM > 1000)
        val maneuvers = r.categories.first { it.category == ScoreCategory.MANEUVERS }
        assertNull(maneuvers.score, "lane changes cannot be seen by GPS course: no score instead of a made-up 100")
        assertNotNull(maneuvers.insufficientDataReason)
        println("GPS-only: events=${r.events.map { it.type }} categories=${r.categories.map { "${it.category}=${it.score}" }} note=${r.confidenceNote}")
    }

    @Test fun gpsRateAndCrashRecoverySeed() {
        val live = LiveTelemetry()
        assertNull(live.snapshot().quality.gpsHz)
        for (i in 0..10) live.onGpsFix(i * 1000L)
        assertEquals(1f, live.snapshot().quality.gpsHz!!, 0.01f)
        val restored = LiveTelemetry().apply { seed(full.take(500)) }
        assertEquals(500, restored.sampleCount)
        assertTrue(restored.snapshot().distanceM > 0)
        assertEquals(QualityLevel.NONE, LiveTelemetry().apply { add(TelemetrySample(0, speedSource = SpeedSource.NONE)) }.snapshot().quality.speedQuality)
    }
}
