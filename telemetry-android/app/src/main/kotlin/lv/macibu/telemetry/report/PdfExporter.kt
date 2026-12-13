package lv.macibu.telemetry.report

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import lv.macibu.telemetry.core.model.TelemetrySample
import lv.macibu.telemetry.data.repo.LessonDetails
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Builds a multi-page A4 PDF report with the built-in Android PdfDocument (no third-party libraries). */
class PdfExporter(private val context: Context) {
    private val pageW = 595
    private val pageH = 842
    private val margin = 40f

    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 18f; typeface = Typeface.DEFAULT_BOLD; color = Color.BLACK }
    private val h2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; color = Color.BLACK }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f; color = Color.rgb(30, 30, 30) }
    private val muted = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = Color.rgb(110, 110, 110) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f; color = Color.rgb(20, 120, 200) }
    private val grid = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 0.5f; color = Color.rgb(210, 210, 210) }
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(220, 60, 60) }

    private lateinit var doc: PdfDocument
    private var page: PdfDocument.Page? = null
    private var y = 0f
    private var pageNo = 0

    fun export(d: LessonDetails): File {
        doc = PdfDocument()
        pageNo = 0
        newPage()
        val r = d.report
        val df = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        text("Отчёт о занятии" + if (d.lesson.isDemo) "  [ДЕМО — демонстрационные данные]" else "", title, 24f)
        text("Ученик: ${d.studentName}    Инструктор: ${d.instructorName}    Автомобиль: ${d.carPlate ?: "—"}", body)
        text("Дата: ${df.format(Date(d.lesson.startMs))}    Длительность: ${(d.lesson.durationS / 60)} мин", body, 18f)
        if (r == null) {
            text("Недостаточно данных для анализа.", h2)
        } else {
            val s = r.stats
            text("Общая оценка: ${r.overallScore?.let { "$it / 100" } ?: "не выставлена — " + (r.overallInsufficientReason ?: "")}", h2, 18f)
            d.lesson.instructorGrade?.let { text("Оценка инструктора: $it / 100", body) }
            d.lesson.instructorComment?.let { wrap("Комментарий инструктора: $it", body) }
            text("Расстояние: ${"%.2f".format(s.distanceM / 1000)} км   Средняя: ${s.avgMovingSpeedKmh?.toInt() ?: "—"} км/ч   " +
                "Макс.: ${s.maxSpeedKmh?.toInt() ?: "—"} км/ч   Событий: ${r.events.size}", body, 16f)
            r.confidenceNote?.let { wrap("Примечание о данных: $it", muted) }

            section("Оценки по категориям")
            for (c in r.categories) {
                text("${c.category.titleRu}: ${c.score?.let { "$it/100" } ?: "нет оценки (${c.insufficientDataReason})"}", body)
                c.deductions.forEach { dd -> wrap("   ${if (dd.waived) "не учтено" else "−${"%.0f".format(dd.points)}"}: ${dd.reason}", muted) }
            }

            if (d.hasRawData) {
                section("Скорость, км/ч")
                chart(d.samples) { it.speedMps?.times(3.6f) }
                section("Продольное ускорение, м/с² (+разгон / −торможение)")
                chart(d.samples, symmetric = true) { it.longAccMps2 }
                section("Боковая перегрузка, м/с²")
                chart(d.samples, symmetric = true) { it.latAccMps2 }
                section("Маршрут (красные точки — события)")
                route(d)
            } else {
                wrap("Графики и маршрут не включены: занятие получено с сервера, сырые данные остались на устройстве, где оно записано.", muted)
            }

            if (r.problemSegments.isNotEmpty()) {
                section("Проблемные участки")
                r.problemSegments.forEachIndexed { i, p -> wrap("${i + 1}. ${"%.5f, %.5f".format(p.lat, p.lon)} — ${p.summary} (−${p.totalPoints.toInt()})", body) }
            }
            section("Рекомендации на следующее занятие")
            r.recommendations.forEach { wrap("• $it", body) }
            if (d.comparison.isNotEmpty()) {
                section("Сравнение с предыдущими занятиями")
                d.comparison.forEach { c ->
                    text("${c.category?.titleRu ?: "Общая"}: сейчас ${c.current ?: "—"}, прошлое ${c.previous ?: "—"}, " +
                        "среднее за 3 — ${c.avgLast3?.toInt() ?: "—"}${c.delta?.let { if (it >= 0) "  (+$it)" else "  ($it)" } ?: ""}", body)
                }
            }
        }
        finishPage()
        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val f = File(dir, "lesson-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(d.lesson.startMs))}-${d.lesson.id.take(8)}.pdf")
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return f
    }

    private val canvas: Canvas get() = page!!.canvas

    private fun newPage() {
        finishPage()
        pageNo++
        page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
        y = margin
        canvas.drawText("Driving School Telemetry — стр. $pageNo", margin, pageH - 20f, muted)
    }

    private fun finishPage() { page?.let { doc.finishPage(it) }; page = null }

    private fun ensure(h: Float) { if (y + h > pageH - margin) newPage() }

    private fun text(s: String, p: Paint, advance: Float = p.textSize + 5f) {
        ensure(advance)
        canvas.drawText(s, margin, y + p.textSize, p)
        y += advance
    }

    private fun wrap(s: String, p: Paint) {
        val maxW = pageW - 2 * margin
        var rest = s
        while (rest.isNotEmpty()) {
            val n = p.breakText(rest, true, maxW, null).coerceAtLeast(1)
            var cut = n
            if (n < rest.length) rest.lastIndexOf(' ', n).takeIf { it > n / 2 }?.let { cut = it + 1 }
            text(rest.substring(0, cut).trimEnd(), p)
            rest = rest.substring(cut)
        }
    }

    private fun section(s: String) { y += 6f; text(s, h2, 20f) }

    private fun chart(samples: List<TelemetrySample>, symmetric: Boolean = false, f: (TelemetrySample) -> Float?) {
        val h = 110f
        ensure(h + 10)
        val rect = RectF(margin, y, pageW - margin, y + h)
        canvas.drawRect(rect, grid)
        val vals = samples.mapNotNull { s -> f(s)?.let { s.tMs to it } }
        if (vals.size < 2) { canvas.drawText("нет данных", rect.left + 6, rect.centerY(), muted); y += h + 10; return }
        val t0 = vals.first().first.toFloat(); val t1 = vals.last().first.toFloat()
        var lo = vals.minOf { it.second }; var hi = vals.maxOf { it.second }
        if (symmetric) { val m = maxOf(kotlin.math.abs(lo), kotlin.math.abs(hi), 1f); lo = -m; hi = m } else { lo = minOf(lo, 0f); hi = maxOf(hi, 1f) }
        fun px(t: Long) = rect.left + (t - t0) / (t1 - t0).coerceAtLeast(1f) * rect.width()
        fun py(v: Float) = rect.bottom - (v - lo) / (hi - lo) * rect.height()
        if (symmetric) canvas.drawLine(rect.left, py(0f), rect.right, py(0f), grid)
        val path = Path()
        var started = false
        var lastT = 0L
        for ((t, v) in vals) {
            if (!started || t - lastT > 3_000) path.moveTo(px(t), py(v)) else path.lineTo(px(t), py(v))
            started = true; lastT = t
        }
        canvas.drawPath(path, line)
        canvas.drawText("%.1f".format(hi), rect.left + 3, rect.top + 10, muted)
        canvas.drawText("%.1f".format(lo), rect.left + 3, rect.bottom - 3, muted)
        y += h + 10
    }

    private fun route(d: LessonDetails) {
        val pts = d.samples.filter { it.lat != null && it.lon != null }
        val h = 260f
        ensure(h + 10)
        val rect = RectF(margin, y, pageW - margin, y + h)
        canvas.drawRect(rect, grid)
        if (pts.size < 2) { canvas.drawText("нет GPS-данных", rect.left + 6, rect.centerY(), muted); y += h + 10; return }
        val latMin = pts.minOf { it.lat!! }; val latMax = pts.maxOf { it.lat!! }
        val lonMin = pts.minOf { it.lon!! }; val lonMax = pts.maxOf { it.lon!! }
        val k = kotlin.math.cos(Math.toRadians((latMin + latMax) / 2))
        val spanX = ((lonMax - lonMin) * k).coerceAtLeast(1e-6); val spanY = (latMax - latMin).coerceAtLeast(1e-6)
        val scale = minOf((rect.width() - 20) / spanX, (rect.height() - 20) / spanY)
        fun px(lon: Double) = (rect.left + 10 + (lon - lonMin) * k * scale).toFloat()
        fun py(lat: Double) = (rect.bottom - 10 - (lat - latMin) * scale).toFloat()
        val path = Path()
        pts.forEachIndexed { i, p -> if (i == 0) path.moveTo(px(p.lon!!), py(p.lat!!)) else path.lineTo(px(p.lon!!), py(p.lat!!)) }
        canvas.drawPath(path, line)
        d.report?.events?.forEachIndexed { i, e ->
            if (e.lat != null && e.lon != null) {
                canvas.drawCircle(px(e.lon!!), py(e.lat!!), 4f, marker)
                canvas.drawText("${i + 1}", px(e.lon!!) + 5, py(e.lat!!) - 3, muted)
            }
        }
        y += h + 10
        d.report?.events?.forEachIndexed { i, e ->
            wrap("${i + 1}. ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(e.startMs))} ${e.type.titleRu} (${e.severity.titleRu})" +
                (if (e.needsReview) " — ожидает оценки" else "") + ": ${e.description}", muted)
        }
    }
}
