package lv.macibu.telemetry.core.analysis

import lv.macibu.telemetry.core.model.CategoryScore
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.EventType
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.model.ScoreCategory

/** Rule-based recommendations for the next lesson. Deterministic and explainable. */
object Recommendations {
    private val advice = mapOf(
        EventType.HARSH_BRAKING to "Отработать плавное торможение: заранее оценивать обстановку, начинать тормозить раньше и с меньшим усилием, ступенчато.",
        EventType.EMERGENCY_BRAKING to "Разобрать с инструктором экстренные торможения: была ли ситуация предсказуема и можно ли было снизить скорость заранее.",
        EventType.ROUGH_STOP to "Упражнение «мягкая остановка»: за 1–2 м до остановки ослаблять давление на педаль тормоза.",
        EventType.HARSH_ACCELERATION to "Упражнение на плавный старт: набор скорости до 50 км/ч без рывков, педаль газа — постепенно.",
        EventType.HARSH_THROTTLE to "Следить за дозировкой газа: нажимать педаль плавно, особенно при трогании.",
        EventType.UNEVEN_ACCELERATION to "Отработать переключение передач без рывков: согласовывать сцепление и газ.",
        EventType.SHARP_TURN to "Повороты: снижать скорость ДО входа в поворот, в повороте держать постоянную скорость.",
        EventType.JERKY_STEERING to "Руление: плавное непрерывное вращение руля, без подруливаний; смотреть в точку выхода из поворота.",
        EventType.ABRUPT_LANE_CHANGE to "Перестроения: зеркала → указатель → плавное смещение за 3–4 с.",
        EventType.SPEED_INSTABILITY to "Поддержание скорости: смотреть на спидометр реже, но регулярно; держать педаль газа ровно.",
        EventType.STOP_AND_GO to "Держать большую дистанцию и использовать накат, чтобы реже чередовать газ и тормоз.",
        EventType.SPEEDING to "Скоростной режим: следить за знаками и спидометром; превышение недопустимо даже ради «плавности».",
    )

    fun build(categories: List<CategoryScore>, events: List<DrivingEvent>): List<String> {
        val counted = events.filter { it.review != ReviewStatus.JUSTIFIED }
        val byType = counted.groupingBy { it.type }.eachCount()
        val out = mutableListOf<String>()
        // Worst categories first.
        categories.filter { it.score != null && it.score < 85 }.sortedBy { it.score }.forEach { c ->
            val types = byType.keys.filter { it.category == c.category }.sortedByDescending { byType[it] }
            val t = types.firstOrNull()
            out += "${c.category.titleRu} (${c.score}/100): " +
                (if (t != null) advice.getValue(t) else "уделить внимание этой категории на следующем занятии.")
        }
        // Events in categories without a score still deserve advice.
        byType.keys.filter { t -> out.none { it.startsWith(t.category.titleRu) } }.forEach { t -> out += advice.getValue(t) }
        if (events.any { it.needsReview }) out += "Есть экстренные торможения, ожидающие оценки инструктора — отметьте, были ли они оправданы."
        if (categories.firstOrNull { it.category == ScoreCategory.SPEED_COMPLIANCE }?.score == null)
            out += "Чтобы оценивать скоростной режим, задавайте ограничение скорости кнопкой на экране поездки."
        if (out.isEmpty()) out += "Ошибок не обнаружено. Следующий шаг — более сложные условия: плотный трафик, кольца, парковка."
        return out.distinct()
    }
}
