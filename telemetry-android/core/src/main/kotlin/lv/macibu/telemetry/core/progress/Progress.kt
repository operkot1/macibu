package lv.macibu.telemetry.core.progress

import kotlinx.serialization.Serializable
import lv.macibu.telemetry.core.model.ScoreCategory
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.IsoFields

/** Compact per-lesson numbers stored in the database for fast progress charts. */
@Serializable
data class LessonSummary(
    val lessonId: String,
    val startMs: Long,
    val distanceM: Double,
    val durationS: Long,
    val overallScore: Int?,
    val categoryScores: Map<ScoreCategory, Int?>,
    val eventCounts: Map<ScoreCategory, Int>,
    val totalEvents: Int,
)

enum class Period { WEEK, MONTH, ALL }

data class ProgressPoint(val label: String, val startMs: Long, val value: Double?, val lessons: Int)

data class ProgressReport(
    val overall: List<ProgressPoint>,
    val byCategory: Map<ScoreCategory, List<ProgressPoint>>,
    /** Events per 10 km, per bucket. Falling = improving. */
    val eventsPer10Km: List<ProgressPoint>,
    /** Least-squares slope of overall score per lesson; null with < 3 scored lessons. */
    val trendPerLesson: Double?,
    val weakestCategory: ScoreCategory?,
    val mostImproved: ScoreCategory?,
)

object ProgressAnalyzer {
    /**
     * WEEK  → per lesson within the last 7 days;
     * MONTH → per lesson within the last 30 days;
     * ALL   → per ISO week over the whole training.
     */
    fun build(lessons: List<LessonSummary>, period: Period, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): ProgressReport {
        val sorted = lessons.sortedBy { it.startMs }
        val filtered = when (period) {
            Period.WEEK -> sorted.filter { it.startMs >= nowMs - 7 * DAY }
            Period.MONTH -> sorted.filter { it.startMs >= nowMs - 30 * DAY }
            Period.ALL -> sorted
        }
        val buckets: List<Pair<String, List<LessonSummary>>> = if (period == Period.ALL) {
            filtered.groupBy {
                val d = Instant.ofEpochMilli(it.startMs).atZone(zone)
                "${d.get(IsoFields.WEEK_BASED_YEAR)}-W%02d".format(d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))
            }.toList()
        } else {
            filtered.map { l ->
                val d = Instant.ofEpochMilli(l.startMs).atZone(zone).truncatedTo(ChronoUnit.MINUTES)
                "%02d.%02d".format(d.dayOfMonth, d.monthValue) to listOf(l)
            }
        }
        fun point(label: String, ls: List<LessonSummary>, f: (LessonSummary) -> Double?) =
            ProgressPoint(label, ls.first().startMs, ls.mapNotNull(f).takeIf { it.isNotEmpty() }?.average(), ls.size)

        val overall = buckets.map { (l, ls) -> point(l, ls) { it.overallScore?.toDouble() } }
        val byCat = ScoreCategory.entries.associateWith { c -> buckets.map { (l, ls) -> point(l, ls) { it.categoryScores[c]?.toDouble() } } }
        val ev = buckets.map { (l, ls) ->
            val km = ls.sumOf { it.distanceM } / 1000
            ProgressPoint(l, ls.first().startMs, if (km >= 0.5) ls.sumOf { it.totalEvents } / km * 10 else null, ls.size)
        }
        val scored = filtered.mapNotNull { it.overallScore?.toDouble() }
        val catAvgRecent = ScoreCategory.entries.associateWith { c -> filtered.takeLast(3).mapNotNull { it.categoryScores[c] }.takeIf { it.isNotEmpty() }?.average() }
        val catAvgEarly = ScoreCategory.entries.associateWith { c -> filtered.take(3).mapNotNull { it.categoryScores[c] }.takeIf { it.isNotEmpty() }?.average() }
        return ProgressReport(
            overall = overall,
            byCategory = byCat,
            eventsPer10Km = ev,
            trendPerLesson = slope(scored),
            weakestCategory = catAvgRecent.filterValues { it != null }.minByOrNull { it.value!! }?.key,
            mostImproved = if (filtered.size < 4) null else ScoreCategory.entries
                .mapNotNull { c -> val a = catAvgEarly[c]; val b = catAvgRecent[c]; if (a != null && b != null) c to (b - a) else null }
                .filter { it.second > 0 }.maxByOrNull { it.second }?.first,
        )
    }

    fun slope(ys: List<Double>): Double? {
        if (ys.size < 3) return null
        val n = ys.size
        val xm = (n - 1) / 2.0
        val ym = ys.average()
        var num = 0.0; var den = 0.0
        ys.forEachIndexed { i, y -> num += (i - xm) * (y - ym); den += (i - xm) * (i - xm) }
        return if (den == 0.0) null else num / den
    }

    private const val DAY = 86_400_000L
}
