package lv.macibu.telemetry.core.analysis

import lv.macibu.telemetry.core.model.CategoryScore
import lv.macibu.telemetry.core.model.Deduction
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.EventType
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.model.ScoreCategory
import lv.macibu.telemetry.core.model.Severity
import lv.macibu.telemetry.core.model.TripStats
import kotlin.math.roundToInt

/**
 * Explainable 0..100 scoring. Every lost point is a [Deduction] with a human-readable reason.
 * A category without enough driving of its kind gets `score = null` with a reason — never a guess.
 *
 * Design rules:
 * - Scores never improve with higher speed. Speeding caps the overall score.
 * - Emergency braking is not an error by default (it may have avoided a collision): it is shown as
 *   "waiting for instructor review" and counted only after the instructor confirms it.
 * - Events the instructor marked as justified are listed, but cost no points.
 */
class Scorer(private val cfg: AnalysisConfig = AnalysisConfig()) {

    fun points(sev: Severity): Float = when (sev) {
        Severity.LOW -> 3f
        Severity.MODERATE -> 8f
        Severity.HIGH -> 15f
        Severity.CRITICAL -> 25f
    }

    fun score(stats: TripStats, events: List<DrivingEvent>, exposure: Exposure): Pair<List<CategoryScore>, Pair<Int?, String?>> {
        val byCat = events.groupBy { it.type.category }
        val categories = ScoreCategory.entries.map { cat ->
            val insufficient = insufficientReason(cat, stats, exposure)
            val deductions = (byCat[cat] ?: emptyList()).map { deductionFor(it) }.toMutableList()
            continuousDeduction(cat, exposure)?.let { deductions += it }
            if (insufficient != null) {
                CategoryScore(cat, null, deductions, insufficient)
            } else {
                val lost = deductions.filterNot { it.waived }.sumOf { it.points.toDouble() }
                CategoryScore(cat, (100 - lost).roundToInt().coerceIn(0, 100), deductions)
            }
        }
        return Pair(categories, overall(stats, categories, events))
    }

    private fun deductionFor(e: DrivingEvent): Deduction {
        val p = points(e.severity)
        val base = "${e.type.titleRu} (${e.severity.titleRu}): ${e.description}"
        return when {
            e.review == ReviewStatus.JUSTIFIED -> Deduction(e.id, 0f, "$base — инструктор отметил как оправданное", waived = true)
            e.type == EventType.EMERGENCY_BRAKING && e.review == ReviewStatus.AUTO ->
                Deduction(e.id, 0f, "$base — ожидает оценки инструктора", waived = true)
            else -> Deduction(e.id, p, base)
        }
    }

    private fun continuousDeduction(cat: ScoreCategory, x: Exposure): Deduction? = when (cat) {
        ScoreCategory.STABILITY -> x.medianCruiseCv?.takeIf { it > 0.08f }?.let {
            val pts = ((it - 0.08f) * 100f).coerceAtMost(15f)
            Deduction(null, pts, "Средние колебания скорости на ровных участках — ${(it * 100).roundToInt()}% (норма до 8%)")
        }
        ScoreCategory.MANEUVERS -> x.lateralJerkRms?.takeIf { it > 1.0f }?.let {
            val pts = ((it - 1.0f) * 10f).coerceAtMost(15f)
            Deduction(null, pts, "Резкость руления: боковой рывок ${"%.1f".format(java.util.Locale.US, it)} м/с³ (норма до 1.0)")
        }
        else -> null
    }

    private fun insufficientReason(cat: ScoreCategory, s: TripStats, x: Exposure): String? {
        if (s.durationS < cfg.minTripDurationS) return "Поездка короче ${cfg.minTripDurationS / 60} мин"
        if (s.distanceM < cfg.minTripDistanceM) return "Пройдено меньше ${(cfg.minTripDistanceM / 1000).toInt()} км"
        val accOk = s.accelCoverage >= cfg.minAccelCoverage
        return when (cat) {
            ScoreCategory.ACCELERATION -> when {
                !accOk -> "Нет данных об ускорении на большей части поездки"
                x.accelPhases < cfg.minAccelPhases -> "Слишком мало разгонов (${x.accelPhases})"
                else -> null
            }
            ScoreCategory.BRAKING -> when {
                !accOk -> "Нет данных об ускорении на большей части поездки"
                x.brakePhases < cfg.minBrakePhases -> "Слишком мало торможений (${x.brakePhases})"
                else -> null
            }
            ScoreCategory.CORNERING -> if (x.turns < cfg.minTurns) "Слишком мало поворотов (${x.turns}) или нет гироскопа/GPS-курса" else null
            ScoreCategory.STABILITY -> if (x.movingS < cfg.minMovingForStabilityS) "Слишком мало времени в движении" else null
            ScoreCategory.MANEUVERS -> when {
                // Without a gyroscope/accelerometer lane changes are invisible: a "100" here would be invented.
                x.lateralSensorShare < 0.5f -> "Перестроения не определяются без гироскопа или акселерометра (по GPS-курсу их не видно)"
                x.lateralJerkRms == null && x.laneChanges == 0 -> "Нет данных о боковом движении"
                else -> null
            }
            ScoreCategory.SPEED_COMPLIANCE -> if (x.limitKnownMovingS < cfg.minLimitKnownMovingS)
                "Инструктор не задавал ограничение скорости — скоростной режим не оценивается (данные не выдумываются)" else null
        }
    }

    private fun overall(stats: TripStats, cats: List<CategoryScore>, events: List<DrivingEvent>): Pair<Int?, String?> {
        val weights = mapOf(
            ScoreCategory.BRAKING to 0.20, ScoreCategory.CORNERING to 0.20, ScoreCategory.ACCELERATION to 0.15,
            ScoreCategory.STABILITY to 0.15, ScoreCategory.MANEUVERS to 0.15, ScoreCategory.SPEED_COMPLIANCE to 0.15,
        )
        val available = cats.filter { it.score != null }
        if (available.size < 3) {
            return Pair(null, "Недостаточно данных для общей оценки: оценено ${available.size} из ${cats.size} категорий " +
                "(нужно минимум 3). Длительность ${stats.durationS / 60} мин, ${"%.1f".format(java.util.Locale.US, stats.distanceM / 1000)} км.")
        }
        val wSum = available.sumOf { weights.getValue(it.category) }
        var total = available.sumOf { it.score!! * weights.getValue(it.category) } / wSum
        val speeding = events.filter { it.type == EventType.SPEEDING && it.review != ReviewStatus.JUSTIFIED }
        val cap = when {
            speeding.any { it.severity == Severity.CRITICAL } -> 60.0
            speeding.any { it.severity == Severity.HIGH } -> 80.0
            else -> 100.0
        }
        total = minOf(total, cap)
        return Pair(total.roundToInt(), null)
    }
}
