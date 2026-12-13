package lv.macibu.telemetry.core.analysis

import lv.macibu.telemetry.core.model.CategoryScore
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.EventType
import lv.macibu.telemetry.core.model.ProblemSegment
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.model.ScoreCategory
import lv.macibu.telemetry.core.model.TelemetrySample
import lv.macibu.telemetry.core.model.TripReport
import kotlin.math.floor

/** Entry point: samples (+ instructor reviews) → full explainable report. */
class TripAnalyzer(private val cfg: AnalysisConfig = AnalysisConfig()) {
    companion object {
        /**
         * Bump when the analysis changes so that stored reports are recomputed from raw samples.
         * 2 (T-129): GPS-only turns judged over ±1.5 s, never "critical"; braking text shows the whole slowing.
         * 3 (T-130): no distance from inaccurate fixes, coverage judged while driving, single GPS speed glitches and
         *   GPS-only "lane changes"/jerk no longer produce events.
         */
        const val VERSION = 3
    }

    private val detector = EventDetector(cfg)
    private val scorer = Scorer(cfg)

    fun analyze(samples: List<TelemetrySample>, reviews: Map<String, ReviewStatus> = emptyMap()): TripReport {
        val sorted = samples.sortedBy { it.tMs }
        val stats = TripStatsCalculator.compute(sorted, cfg)
        val detection = detector.detect(sorted)
        val events = detection.events.map { e -> reviews[e.id]?.let { e.copy(review = it) } ?: e }
        val (categories, overall) = scorer.score(stats, events, detection.exposure)
        val confidence = buildList {
            if (stats.imuCoverage < 0.5f && stats.accelCoverage > 0f)
                add("Accelerations are derived from GPS/OBD speed changes (sensors not calibrated or missing), so short peaks are smoothed out.")
            if (stats.gpsCoverage < 0.8f) add("No GPS for ${((1 - stats.gpsCoverage) * 100).toInt()}% of the time.")
            if (stats.longestGapS > 10) add(
                "Recording was interrupted for " + (if (stats.longestGapS >= 120) "${stats.longestGapS / 60} min" else "${stats.longestGapS} s") +
                    (if (stats.longestGapS >= 120) " (the device was asleep or the app was stopped); nothing is known about that time." else "."),
            )
        }.joinToString(" ").ifBlank { null }
        return TripReport(
            stats = stats,
            events = events,
            categories = categories,
            overallScore = overall.first,
            overallInsufficientReason = overall.second,
            problemSegments = problemSegments(events),
            recommendations = Recommendations.build(categories, events),
            eventCounts = ScoreCategory.entries.associateWith { c -> events.count { it.type.category == c } },
            confidenceNote = confidence,
            analyzerVersion = VERSION,
        )
    }

    /** Groups penalised events into ~150 m cells and returns the worst cells. */
    fun problemSegments(events: List<DrivingEvent>, cellDeg: Double = 0.0015, top: Int = 5): List<ProblemSegment> {
        val counted = events.filter { it.lat != null && it.lon != null && it.review != ReviewStatus.JUSTIFIED && !it.needsReview }
        return counted.groupBy { Pair(floor(it.lat!! / cellDeg).toLong(), floor(it.lon!! / cellDeg * 0.55).toLong()) }
            .map { (_, evs) ->
                val pts = evs.sumOf { scorer.points(it.severity).toDouble() }.toFloat()
                ProblemSegment(
                    lat = evs.map { it.lat!! }.average(),
                    lon = evs.map { it.lon!! }.average(),
                    eventIds = evs.map { it.id },
                    totalPoints = pts,
                    summary = evs.groupingBy { it.type.title }.eachCount().entries.joinToString { "${it.key} ×${it.value}" },
                )
            }
            .filter { it.eventIds.size >= 2 || it.totalPoints >= 10f }
            .sortedByDescending { it.totalPoints }
            .take(top)
    }
}

/** What was happening at a given moment of the trip — for the timeline scrubber in the report. */
data class Moment(val sample: TelemetrySample, val activeEvents: List<DrivingEvent>, val index: Int)

object MomentInspector {
    fun at(samples: List<TelemetrySample>, events: List<DrivingEvent>, tMs: Long): Moment? {
        if (samples.isEmpty()) return null
        var lo = 0
        var hi = samples.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (samples[mid].tMs < tMs) lo = mid + 1 else hi = mid
        }
        val idx = if (lo > 0 && kotlin.math.abs(samples[lo - 1].tMs - tMs) < kotlin.math.abs(samples[lo].tMs - tMs)) lo - 1 else lo
        val t = samples[idx].tMs
        return Moment(samples[idx], events.filter { t in (it.startMs - 1_000)..(it.endMs + 1_000) }, idx)
    }
}

/** Per-category difference against previous lessons. */
data class Comparison(val category: ScoreCategory?, val current: Int?, val previous: Int?, val avgLast3: Double?) {
    val delta: Int? get() = if (current != null && previous != null) current - previous else null
}

object LessonComparator {
    /** [history] ordered oldest → newest, NOT containing the current lesson. */
    fun compare(current: TripReport, history: List<TripReport>): List<Comparison> {
        val prev = history.lastOrNull()
        val last3 = history.takeLast(3)
        val overall = Comparison(
            null, current.overallScore, prev?.overallScore,
            last3.mapNotNull { it.overallScore }.takeIf { it.isNotEmpty() }?.average(),
        )
        return listOf(overall) + ScoreCategory.entries.map { c ->
            fun scoreIn(r: TripReport) = r.categories.firstOrNull { it.category == c }?.score
            Comparison(
                c, scoreIn(current), prev?.let { scoreIn(it) },
                last3.mapNotNull { scoreIn(it) }.takeIf { it.isNotEmpty() }?.average(),
            )
        }
    }
}
