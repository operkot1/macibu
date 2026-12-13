package lv.macibu.telemetry.core

import lv.macibu.telemetry.core.analysis.LessonComparator
import lv.macibu.telemetry.core.analysis.MomentInspector
import lv.macibu.telemetry.core.analysis.TripAnalyzer
import lv.macibu.telemetry.core.demo.DemoPipeline
import lv.macibu.telemetry.core.demo.DemoTripGenerator
import lv.macibu.telemetry.core.demo.Step
import lv.macibu.telemetry.core.model.EventType
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.model.ScoreCategory
import lv.macibu.telemetry.core.model.SpeedSource
import lv.macibu.telemetry.core.model.TelemetrySample
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnalysisTest {
    private val standard by lazy { DemoPipeline.run(DemoTripGenerator().generate()).samples }
    private val report by lazy { TripAnalyzer().analyze(standard) }

    private fun count(t: EventType) = report.events.count { it.type == t }

    @Test
    fun injectedMistakesAreDetected() {
        println(report.events.joinToString("\n") { "${it.type} ${it.severity} ${it.peakValue} ${it.description}" })
        assertTrue(count(EventType.HARSH_BRAKING) >= 1, "harsh braking")
        assertEquals(1, count(EventType.EMERGENCY_BRAKING), "emergency braking")
        assertTrue(count(EventType.HARSH_ACCELERATION) >= 1, "harsh acceleration")
        assertTrue(count(EventType.SHARP_TURN) >= 1, "sharp turn")
        assertEquals(1, count(EventType.ABRUPT_LANE_CHANGE), "abrupt lane change (the smooth one must not count)")
        assertEquals(1, count(EventType.SPEEDING), "speeding")
        assertTrue(count(EventType.SPEED_INSTABILITY) >= 1, "speed instability")
    }

    @Test
    fun statsMatchScript() {
        val s = report.stats
        assertTrue(s.distanceM in 3_000.0..7_000.0, "distance ${s.distanceM}")
        assertTrue(s.maxSpeedKmh!! in 57f..62f, "max speed ${s.maxSpeedKmh}")
        assertTrue(s.obdAvailable)
        assertTrue(s.maxBrakeMps2!! > 5.5f, "emergency brake visible in stats: ${s.maxBrakeMps2}")
    }

    @Test
    fun scoringIsExplainableAndEmergencyBrakeWaitsForReview() {
        assertNotNull(report.overallScore)
        val braking = report.categories.first { it.category == ScoreCategory.BRAKING }
        val emergency = braking.deductions.first { it.eventId?.startsWith("EMERGENCY") == true }
        assertTrue(emergency.waived && emergency.points == 0f, "emergency braking must not be auto-penalised")
        report.categories.filter { it.score != null }.forEach { c ->
            val lost = c.deductions.filterNot { it.waived }.sumOf { it.points.toDouble() }
            assertEquals((100 - lost).coerceIn(0.0, 100.0), c.score!!.toDouble(), 1.0, "score of ${c.category} = 100 − deductions")
        }
        // Instructor confirms the emergency brake was a mistake → braking score drops.
        val confirmed = TripAnalyzer().analyze(standard, mapOf(emergency.eventId!! to ReviewStatus.CONFIRMED))
        val b2 = confirmed.categories.first { it.category == ScoreCategory.BRAKING }.score!!
        assertTrue(b2 < braking.score!!, "confirmed emergency brake costs points")
        // Instructor justifies the harsh brake → it costs nothing.
        val harshId = report.events.first { it.type == EventType.HARSH_BRAKING }.id
        val justified = TripAnalyzer().analyze(standard, mapOf(harshId to ReviewStatus.JUSTIFIED))
        assertTrue(justified.categories.first { it.category == ScoreCategory.BRAKING }.score!! > braking.score!!)
    }

    @Test
    fun speedingCapsScoreAndIsNeverRewarded() {
        // Same lesson but faster: 70 km/h in a 50 zone must give a LOWER overall score.
        val fast = DemoTripGenerator().generate(
            DemoTripGenerator.standardLesson().map { if (it == Step.Accelerate(59.0, 1.6)) Step.Accelerate(75.0, 1.6) else it },
        )
        val r2 = TripAnalyzer().analyze(DemoPipeline.run(fast).samples)
        assertTrue(r2.overallScore!! <= 60, "critical speeding caps at 60, got ${r2.overallScore}")
        assertTrue(r2.overallScore!! < report.overallScore!!)
    }

    @Test
    fun speedComplianceNotScoredWithoutKnownLimit() {
        val noLimit = standard.map { it.copy(speedLimitKmh = null) }
        val r = TripAnalyzer().analyze(noLimit)
        val c = r.categories.first { it.category == ScoreCategory.SPEED_COMPLIANCE }
        assertNull(c.score)
        assertNotNull(c.insufficientDataReason)
    }

    @Test
    fun shortTripGetsNoFakeScore() {
        val short = standard.take(300) // 60 s
        val r = TripAnalyzer().analyze(short)
        assertNull(r.overallScore)
        assertNotNull(r.overallInsufficientReason)
        assertTrue(r.categories.all { it.score == null })
    }

    @Test
    fun calmDriveScoresHighAndHasNoEvents() {
        val calm = listOf(
            Step.Stop(6.0), Step.SetLimit(50),
            Step.Accelerate(40.0, 1.2), Step.Cruise(30.0), Step.Brake(20.0, 1.5), Step.Turn(90.0, 15.0),
            Step.Accelerate(45.0, 1.2), Step.Cruise(40.0), Step.Brake(20.0, 1.5), Step.Turn(-90.0, 15.0),
            Step.Accelerate(45.0, 1.2), Step.Cruise(40.0), Step.LaneChange(1.2, 4.5), Step.Cruise(30.0),
            Step.Brake(20.0, 1.5), Step.Turn(90.0, 15.0), Step.Accelerate(45.0, 1.2), Step.Cruise(30.0),
            Step.Brake(0.0, 1.6), Step.Stop(4.0),
        )
        val r = TripAnalyzer().analyze(DemoPipeline.run(DemoTripGenerator().generate(calm)).samples)
        println(r.events)
        println(r.categories.map { "${it.category}=${it.score} ${it.insufficientDataReason ?: ""}" })
        assertTrue(r.events.none { it.severity.ordinal >= 1 }, "no moderate+ events: ${r.events}")
        assertTrue(r.overallScore!! >= 90, "calm drive score ${r.overallScore}")
    }

    @Test
    fun gpsOnlyModeWorksWithoutObdAndGyro() {
        val trip = DemoTripGenerator(withObd = false, withGyro = false).generate()
        val r = TripAnalyzer().analyze(DemoPipeline.run(trip, hasGyro = false).samples)
        assertTrue(!r.stats.obdAvailable)
        assertTrue(r.events.any { it.type == EventType.HARSH_BRAKING || it.type == EventType.EMERGENCY_BRAKING })
        assertTrue(r.events.any { it.type == EventType.SPEEDING })
    }

    @Test
    fun gapsDoNotInventDistanceOrEvents() {
        val s = mutableListOf<TelemetrySample>()
        for (i in 0..100) s += TelemetrySample(i * 200L, speedMps = 10f, speedSource = SpeedSource.GPS, longAccMps2 = 0f)
        for (i in 0..100) s += TelemetrySample(600_000L + i * 200L, speedMps = 10f, speedSource = SpeedSource.GPS, longAccMps2 = 0f)
        val r = TripAnalyzer().analyze(s)
        assertTrue(r.stats.distanceM < 500, "10-minute gap without positions must not add distance: ${r.stats.distanceM}")
        assertTrue(r.stats.longestGapS >= 500)
        assertNotNull(r.confidenceNote)
    }

    @Test
    fun momentInspectorFindsEventAtTime() {
        val e = report.events.first { it.type == EventType.SHARP_TURN }
        val m = assertNotNull(MomentInspector.at(standard, report.events, (e.startMs + e.endMs) / 2))
        assertTrue(m.activeEvents.any { it.id == e.id })
    }

    @Test
    fun comparisonWithPreviousLesson() {
        val calmer = TripAnalyzer().analyze(standard, report.events.associate { it.id to ReviewStatus.JUSTIFIED })
        val cmp = LessonComparator.compare(calmer, listOf(report))
        val overall = cmp.first { it.category == null }
        assertTrue(overall.delta!! > 0)
    }

    @Test
    fun problemSegmentsAndRecommendations() {
        assertTrue(report.recommendations.isNotEmpty())
        assertTrue(report.recommendations.any { it.contains("экстренные", ignoreCase = true) })
    }
}
