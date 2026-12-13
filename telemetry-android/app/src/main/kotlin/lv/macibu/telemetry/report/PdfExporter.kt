package lv.macibu.telemetry.report

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import lv.macibu.telemetry.core.analysis.Comparison
import lv.macibu.telemetry.core.model.AccelSource
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.Severity
import lv.macibu.telemetry.core.model.SpeedSource
import lv.macibu.telemetry.core.model.TelemetrySample
import lv.macibu.telemetry.core.model.TripReport
import lv.macibu.telemetry.data.repo.LessonDetails
import lv.macibu.telemetry.ui.components.ChartSeries
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/** Print palette: light, calm, one accent; the same semantic colours as the app. */
private object P {
    val text = Color.rgb(17, 24, 39)
    val muted = Color.rgb(107, 114, 128)
    val faint = Color.rgb(156, 163, 175)
    val line = Color.rgb(229, 231, 235)
    val surface = Color.rgb(246, 247, 249)
    val accent = Color.rgb(37, 99, 235)
    val success = Color.rgb(22, 163, 74)
    val warn = Color.rgb(217, 119, 6)
    val danger = Color.rgb(220, 38, 38)
    val demo = Color.rgb(124, 58, 237)
    val warnSoft = Color.rgb(255, 247, 237)
    fun score(s: Int) = if (s >= 90) success else if (s >= 75) warn else danger
    fun soft(c: Int, a: Int = 28) = Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))
}

/** How good the recorded signal was: shown in the PDF so a reader can judge the analysis. */
data class DataQuality(
    val gpsCoverage: Float,
    /** Median seconds between new GPS positions; null without GPS. */
    val gpsIntervalS: Double?,
    val longestGpsGapS: Long,
    val obdSpeedShare: Float,
    val gpsSpeedShare: Float,
    val noSpeedShare: Float,
    val imuShare: Float,
) {
    /** Plain-language warnings, empty when the data is fine. */
    val warnings: List<String> get() = buildList {
        if (gpsIntervalS != null && gpsIntervalS > 2.5)
            add("GPS positions arrived only every ${"%.0f".format(Locale.US, gpsIntervalS)} s (normal: 1 s): turns and the route are approximate.")
        if (gpsCoverage < 0.8f) add("GPS position was missing for ${((1 - gpsCoverage) * 100).toInt()}% of the lesson.")
        if (noSpeedShare > 0.2f) add("Speed was unknown for ${(noSpeedShare * 100).toInt()}% of the lesson.")
    }

    companion object {
        fun of(samples: List<TelemetrySample>): DataQuality {
            val n = samples.size.coerceAtLeast(1).toFloat()
            val fixT = ArrayList<Long>()
            var prev: Pair<Double, Double>? = null
            for (s in samples) {
                val la = s.lat ?: continue; val lo = s.lon ?: continue
                if (prev == null || prev.first != la || prev.second != lo) { fixT += s.tMs; prev = la to lo }
            }
            val gaps = fixT.zipWithNext { a, b -> b - a }.sorted()
            return DataQuality(
                gpsCoverage = samples.count { it.lat != null } / n,
                gpsIntervalS = gaps.getOrNull(gaps.size / 2)?.div(1000.0),
                longestGpsGapS = (gaps.lastOrNull() ?: 0) / 1000,
                obdSpeedShare = samples.count { it.speedSource == SpeedSource.OBD } / n,
                gpsSpeedShare = samples.count { it.speedSource == SpeedSource.GPS } / n,
                noSpeedShare = samples.count { it.speedMps == null } / n,
                imuShare = samples.count { it.accelSource == AccelSource.IMU_CALIBRATED } / n,
            )
        }
    }
}

/**
 * A4 lesson report built with Android's PdfDocument (no third-party libraries).
 * Pages are first recorded as [Picture]s so the footer can say "page 2 of 3"; the same pictures are
 * used by the screenshot test to check the layout without a PDF viewer.
 */
class PdfExporter(private val context: Context, private val tiles: TileSource? = null) {
    private val pageW = 595f
    private val pageH = 842f
    private val m = 40f
    private val contentW = pageW - 2 * m
    private val bottom = pageH - 56f

    private val regular = Typeface.create("sans-serif", Typeface.NORMAL)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private fun paint(size: Float, color: Int = P.text, tf: Typeface = regular, align: Paint.Align = Paint.Align.LEFT) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; this.color = color; typeface = tf; textAlign = align
            fontFeatureSettings = "tnum"
        }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private val pages = ArrayList<Picture>()
    private lateinit var c: Canvas
    private var y = 0f
    private val clock = SimpleDateFormat("HH:mm", Locale.US)
    private val clockS = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun export(d: LessonDetails): File {
        val pics = render(d)
        val doc = PdfDocument()
        pics.forEachIndexed { i, pic ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW.toInt(), pageH.toInt(), i + 1).create())
            page.canvas.drawPicture(pic)
            doc.finishPage(page)
        }
        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        // Shared files only need to live until the share sheet has handed them over: drop old ones.
        val cutoff = System.currentTimeMillis() - 24 * 3600_000L
        dir.listFiles()?.forEach { old -> if (old.lastModified() < cutoff) old.delete() }
        val f = File(dir, "lesson-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(d.lesson.startMs))}-${d.lesson.id.take(8)}.pdf")
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return f
    }

    /** Lays out the whole report; each page is a recorded picture with its footer. */
    fun render(d: LessonDetails): List<Picture> {
        pages.clear()
        newPage()
        val r = d.report
        header(d, r)
        if (r == null) {
            callout("Not enough data for the analysis: the lesson was too short or no sensor data was recorded.", P.warn)
        } else {
            kpis(r)
            val dq = if (d.hasRawData) DataQuality.of(d.samples) else null
            val notes = buildList {
                if (d.lesson.isDemo) add("Demonstration data: generated by the physical drive model, not a real lesson.")
                dq?.warnings?.let(::addAll)
                r.confidenceNote?.let(::add)
            }
            if (notes.isNotEmpty()) callout(notes.joinToString("\n"), P.warn)
            instructor(d)
            categories(r)
            if (d.hasRawData) map(d, r) else callout("Map and charts are not included: the lesson was received from the server; raw data stayed on the device that recorded it.", P.muted)
            if (d.hasRawData) charts(d, r)
            recommendations(r)
            comparison(d.comparison)
            events(r)
            problems(r)
            if (dq != null) dataQuality(dq, r)
        }
        endPage()
        val total = pages.size
        // Footers need the page count: replay each page into a new picture with the footer on top.
        return pages.mapIndexed { i, pic ->
            Picture().also { out ->
                val cv = out.beginRecording(pageW.toInt(), pageH.toInt())
                cv.drawPicture(pic)
                footer(cv, d, i + 1, total)
                out.endRecording()
            }
        }
    }

    // ---------- Page plumbing ----------

    private var current: Picture? = null

    private fun newPage() {
        endPage()
        current = Picture().also { c = it.beginRecording(pageW.toInt(), pageH.toInt()) }
        c.drawColor(Color.WHITE)
        y = m
    }

    private fun endPage() { current?.let { it.endRecording(); pages += it }; current = null }

    private fun ensure(h: Float) { if (y + h > bottom) newPage() }

    private fun footer(cv: Canvas, d: LessonDetails, n: Int, total: Int) {
        val p = paint(7.5f, P.faint)
        cv.drawLine(m, pageH - 40f, pageW - m, pageH - 40f, stroke.apply { color = P.line; strokeWidth = 0.6f })
        cv.drawText("Driving School Telemetry · ${d.studentName} · ${SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(d.lesson.startMs))}", m, pageH - 26f, p)
        cv.drawText("$n / $total", pageW - m, pageH - 26f, paint(7.5f, P.faint, align = Paint.Align.RIGHT))
    }

    private fun section(title: String, subtitle: String? = null, need: Float = 60f) {
        ensure(need + 28f)
        y += 14f
        c.drawText(title, m, y + 12f, paint(12.5f, tf = medium))
        y += 18f
        if (subtitle != null) { c.drawText(subtitle, m, y + 9f, paint(8.5f, P.muted)); y += 14f }
        y += 6f
    }

    /** Wrapped text block; returns its height. Draws only when [draw]. */
    private fun wrap(text: String, x: Float, top: Float, width: Float, p: Paint, lineH: Float = p.textSize * 1.4f, draw: Boolean = true, maxLines: Int = 99): Float {
        var yy = top
        var lines = 0
        for (para in text.split('\n')) {
            var rest = para.trim()
            while (rest.isNotEmpty() && lines < maxLines) {
                var n = p.breakText(rest, true, width, null).coerceAtLeast(1)
                if (n < rest.length) rest.lastIndexOf(' ', n).takeIf { it > n / 3 }?.let { n = it + 1 }
                var line = rest.substring(0, n).trimEnd()
                rest = rest.substring(n).trimStart()
                lines++
                if (lines == maxLines && rest.isNotEmpty()) line = line.trimEnd('.', ',') + "…"
                if (draw) c.drawText(line, x, yy + p.textSize, p)
                yy += lineH
            }
        }
        return yy - top
    }

    private fun roundRect(l: Float, t: Float, r: Float, b: Float, color: Int, radius: Float = 8f) {
        fill.color = color; c.drawRoundRect(RectF(l, t, r, b), radius, radius, fill)
    }

    private fun pill(text: String, x: Float, baseline: Float, color: Int): Float {
        val p = paint(7f, color, medium)
        val w = p.measureText(text) + 10f
        roundRect(x, baseline - 8.5f, x + w, baseline + 3f, P.soft(color, 34), 6f)
        c.drawText(text, x + 5f, baseline, p)
        return w
    }

    // ---------- Blocks ----------

    private fun header(d: LessonDetails, r: TripReport?) {
        c.drawText("DRIVING SCHOOL TELEMETRY", m, y + 8f, paint(7.5f, P.accent, medium).apply { letterSpacing = 0.14f })
        c.drawText("Lesson report", pageW - m, y + 8f, paint(8f, P.muted, align = Paint.Align.RIGHT))
        y += 30f
        val ringR = 30f
        c.drawText(d.studentName, m, y + 20f, paint(22f, tf = medium))
        if (d.lesson.isDemo) pill("DEMO", m + paint(22f, tf = medium).measureText(d.studentName) + 10f, y + 16f, P.demo)
        val meta = listOf(
            SimpleDateFormat("EEEE, d MMMM yyyy · HH:mm", Locale.US).format(Date(d.lesson.startMs)),
            "Instructor ${d.instructorName}" + (d.carPlate?.let { " · Car $it" } ?: ""),
        )
        meta.forEachIndexed { i, s -> c.drawText(s, m, y + 40f + i * 13f, paint(9f, P.muted)) }

        // Score ring.
        val cx = pageW - m - ringR; val cy = y + 26f
        val score = r?.overallScore
        stroke.strokeWidth = 5.5f; stroke.strokeCap = Paint.Cap.ROUND
        stroke.color = P.line; c.drawCircle(cx, cy, ringR, stroke)
        if (score != null) {
            stroke.color = P.score(score)
            c.drawArc(RectF(cx - ringR, cy - ringR, cx + ringR, cy + ringR), -90f, 360f * score / 100f, false, stroke)
        }
        c.drawText(score?.toString() ?: "—", cx, cy + 7.5f, paint(21f, if (score == null) P.faint else P.text, medium, Paint.Align.CENTER))
        c.drawText("of 100", cx, cy + ringR + 14f, paint(7.5f, P.faint, align = Paint.Align.CENTER))
        val verdict = when {
            score == null -> r?.overallInsufficientReason?.let { "Score not given" } ?: ""
            score >= 90 -> "Smooth, confident drive"
            score >= 75 -> "Good, a few things to work on"
            else -> "Needs practice"
        }
        if (verdict.isNotEmpty()) c.drawText(verdict, cx - ringR - 14f, cy + 4f, paint(9.5f, P.muted, medium, Paint.Align.RIGHT))
        stroke.strokeCap = Paint.Cap.BUTT
        y += 76f
    }

    private fun kpis(r: TripReport) {
        val s = r.stats
        val items = listOf(
            Triple("Duration", fmtDuration(s.durationS), ""),
            Triple("Distance", "%.1f".format(Locale.US, s.distanceM / 1000), "km"),
            Triple("Avg speed", s.avgMovingSpeedKmh?.toInt()?.toString() ?: "—", "km/h"),
            Triple("Max speed", s.maxSpeedKmh?.toInt()?.toString() ?: "—", "km/h"),
            Triple("Events", r.events.size.toString(), ""),
        )
        val gap = 8f
        val w = (contentW - gap * (items.size - 1)) / items.size
        val h = 50f
        items.forEachIndexed { i, (label, value, unit) ->
            val l = m + i * (w + gap)
            roundRect(l, y, l + w, y + h, P.surface)
            c.drawText(label, l + 10f, y + 16f, paint(7.5f, P.muted))
            val vp = paint(16f, tf = medium)
            c.drawText(value, l + 10f, y + 38f, vp)
            if (unit.isNotEmpty()) c.drawText(unit, l + 13f + vp.measureText(value), y + 38f, paint(8f, P.muted))
        }
        y += h + 12f
    }

    private fun callout(text: String, color: Int) {
        val p = paint(8.5f, P.text)
        val h = wrap(text, 0f, 0f, contentW - 34f, p, draw = false) + 16f
        ensure(h + 8f)
        roundRect(m, y, pageW - m, y + h, if (color == P.warn) P.warnSoft else P.surface)
        fill.color = color; c.drawCircle(m + 13f, y + 13.5f, 3f, fill)
        wrap(text, m + 24f, y + 7f, contentW - 34f, p)
        y += h + 10f
    }

    private fun instructor(d: LessonDetails) {
        val g = d.lesson.instructorGrade; val cm = d.lesson.instructorComment
        if (g == null && cm.isNullOrBlank()) return
        val text = listOfNotNull(g?.let { "Instructor grade: $it / 100" }, cm?.takeIf { it.isNotBlank() }?.let { "“$it”" }).joinToString("\n")
        callout(text, P.accent)
    }

    private fun categories(r: TripReport) {
        section("Scores by category", need = r.categories.size * 22f)
        val nameW = 150f; val valueW = 40f
        val barL = m + nameW; val barR = pageW - m - valueW
        r.categories.forEach { cs ->
            val reason = cs.insufficientDataReason?.takeIf { cs.score == null }
            ensure(if (reason != null) 30f else 20f)
            c.drawText(cs.category.title, m, y + 10f, paint(9.5f))
            fill.color = P.line; c.drawRoundRect(RectF(barL, y + 5f, barR, y + 10f), 2.5f, 2.5f, fill)
            if (cs.score != null) {
                fill.color = P.score(cs.score!!)
                c.drawRoundRect(RectF(barL, y + 5f, barL + (barR - barL) * cs.score!! / 100f, y + 10f), 2.5f, 2.5f, fill)
                c.drawText(cs.score.toString(), pageW - m, y + 11f, paint(10f, P.score(cs.score!!), medium, Paint.Align.RIGHT))
            } else c.drawText("not scored", pageW - m, y + 11f, paint(8f, P.faint, align = Paint.Align.RIGHT))
            y += 19f
            if (reason != null) {
                y += wrap(reason, barL, y - 6f, barR - barL, paint(7.5f, P.faint), maxLines = 1)
                y += 2f
            }
        }
    }

    private fun sevColor(e: DrivingEvent) = when {
        e.needsReview -> P.demo
        e.severity >= Severity.HIGH -> P.danger
        e.severity == Severity.MODERATE -> P.warn
        else -> P.faint
    }

    private fun map(d: LessonDetails, r: TripReport) {
        val route = d.samples.mapNotNull { s -> if (s.lat != null && s.lon != null) MapPoint(s.lat!!, s.lon!!) else null }
        if (route.size < 2) return
        // Thin to every ~2nd metre is plenty for print; keeps the bitmap work small.
        val thin = route.filterIndexed { i, _ -> i % 3 == 0 } + route.last()
        val left = bottom - y - 64f
        val h = if (left >= 230f) left.coerceAtMost(330f) else 300f
        section("Route", "Numbers match the events table · ${r.events.count { it.lat != null }} events on the map", need = h)
        val scale = 1.5f
        val img = StaticMapRenderer.render(
            thin, r.events.mapIndexedNotNull { i, e -> if (e.lat != null && e.lon != null) MapMarker(e.lat!!, e.lon!!, "${i + 1}", sevColor(e)) else null },
            (contentW * scale).toInt(), (h * scale).toInt(), tiles, P.accent, P.success, P.text,
        )
        val rect = RectF(m, y, pageW - m, y + h)
        c.save()
        c.clipPath(Path().apply { addRoundRect(rect, 10f, 10f, Path.Direction.CW) })
        c.drawBitmap(img.bitmap, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
        c.restore()
        if (img.hasTiles) {
            val att = "© OpenStreetMap contributors"
            val ap = paint(6.5f, P.muted)
            val w = ap.measureText(att)
            roundRect(rect.right - w - 10f, rect.bottom - 13f, rect.right - 3f, rect.bottom - 3f, Color.argb(210, 255, 255, 255), 4f)
            c.drawText(att, rect.right - w - 6.5f, rect.bottom - 5.5f, ap)
        }
        y += h + 8f
        // Legend.
        var x = m
        fun item(color: Int, label: String) {
            fill.color = color; c.drawCircle(x + 3.5f, y + 5f, 3.5f, fill)
            c.drawText(label, x + 11f, y + 8f, paint(7.5f, P.muted)); x += 22f + paint(7.5f).measureText(label)
        }
        item(P.success, "Start"); item(P.text, "Finish"); item(P.danger, "High"); item(P.warn, "Moderate"); item(P.faint, "Low"); item(P.demo, "Awaiting review")
        if (!img.hasTiles) c.drawText("Map background unavailable offline", pageW - m, y + 8f, paint(7.5f, P.faint, align = Paint.Align.RIGHT))
        y += 16f
    }

    private fun charts(d: LessonDetails, r: TripReport) {
        section("Speed and forces", "Coloured ticks mark detected events", need = 3 * 104f)
        chart(d.samples, r.events, "Speed", "km/h", P.accent, symmetric = false, area = true) { it.speedMps?.times(3.6f) }
        chart(d.samples, r.events, "Acceleration (+) / braking (−)", "m/s²", P.accent, symmetric = true) { it.longAccMps2 }
        chart(d.samples, r.events, "Cornering force", "m/s²", P.warn, symmetric = true) { it.latAccMps2 }
    }

    private fun chart(
        samples: List<TelemetrySample>, events: List<DrivingEvent>, title: String, unit: String, color: Int,
        symmetric: Boolean, area: Boolean = false, f: (TelemetrySample) -> Float?,
    ) {
        val h = 74f
        ensure(h + 30f)
        c.drawText(title, m, y + 9f, paint(8.5f, tf = medium))
        c.drawText(unit, m + paint(8.5f, tf = medium).measureText(title) + 5f, y + 9f, paint(7.5f, P.faint))
        y += 14f
        val plotL = m + 26f
        val rect = RectF(plotL, y, pageW - m, y + h)
        val series = ChartSeries.of(samples, buckets = (rect.width() * 1.5f).toInt(), time = { it.tMs }, value = f)
        if (series.size < 2) {
            c.drawText("no data", rect.left, rect.centerY(), paint(8f, P.faint)); y += h + 16f; return
        }
        val t0 = samples.first().tMs; val t1 = samples.last().tMs.coerceAtLeast(t0 + 1)
        var lo = series.minV; var hi = series.maxV
        if (symmetric) { val mm = maxOf(abs(lo), abs(hi), 1f); lo = -mm; hi = mm } else { lo = 0f; hi = max(hi, 1f) * 1.08f }
        fun px(t: Long) = rect.left + (t - t0).toFloat() / (t1 - t0) * rect.width()
        fun py(v: Float) = rect.bottom - (v - lo) / (hi - lo) * rect.height()
        // Grid + labels.
        val grid = Paint().apply { this.color = P.line; strokeWidth = 0.6f }
        val gridVals = if (symmetric) listOf(lo, 0f, hi) else listOf(0f, hi / 2, hi)
        val lp = paint(6.5f, P.faint, align = Paint.Align.RIGHT)
        gridVals.forEach { v ->
            c.drawLine(rect.left, py(v), rect.right, py(v), grid)
            c.drawText(if (abs(v) >= 10) "%.0f".format(Locale.US, v) else "%.1f".format(Locale.US, v), rect.left - 4f, py(v) + 2.3f, lp)
        }
        // Event ticks.
        events.forEach { e ->
            if (e.startMs in t0..t1) {
                val x = px((e.startMs + e.endMs) / 2)
                c.drawLine(x, rect.top, x, rect.bottom, Paint().apply { this.color = P.soft(sevColor(e), 60); strokeWidth = 1f })
            }
        }
        // Line (and soft area for speed).
        val path = Path(); val areaPath = Path()
        var open = false; var segStartX = 0f; var lastX = 0f
        for (i in 0 until series.size) {
            val x = px(series.t[i]); val yy = py(series.v[i])
            if (!open || series.breakBefore[i]) {
                if (open && area) { areaPath.lineTo(lastX, rect.bottom); areaPath.lineTo(segStartX, rect.bottom); areaPath.close() }
                path.moveTo(x, yy); if (area) { areaPath.moveTo(x, yy) }
                segStartX = x; open = true
            } else { path.lineTo(x, yy); if (area) areaPath.lineTo(x, yy) }
            lastX = x
        }
        if (area && open) { areaPath.lineTo(lastX, rect.bottom); areaPath.lineTo(segStartX, rect.bottom); areaPath.close() }
        if (area) { fill.color = P.soft(color, 26); c.drawPath(areaPath, fill) }
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1f; this.color = color; strokeJoin = Paint.Join.ROUND
        })
        // Time axis.
        val tp = paint(6.5f, P.faint, align = Paint.Align.CENTER)
        val ticks = 5
        for (k in 0..ticks) {
            val t = t0 + (t1 - t0) * k / ticks
            val align = when (k) { 0 -> Paint.Align.LEFT; ticks -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            c.drawText(clock.format(Date(t)), px(t), rect.bottom + 9f, Paint(tp).apply { textAlign = align })
        }
        y += h + 18f
    }

    private fun recommendations(r: TripReport) {
        if (r.recommendations.isEmpty()) return
        section("For the next lesson", need = 40f)
        val p = paint(9f)
        r.recommendations.forEach { rec ->
            val h = wrap(rec, 0f, 0f, contentW - 30f, p, draw = false) + 14f
            ensure(h + 6f)
            roundRect(m, y, pageW - m, y + h, P.surface)
            fill.color = P.accent; c.drawRoundRect(RectF(m, y, m + 3f, y + h), 1.5f, 1.5f, fill)
            wrap(rec, m + 14f, y + 6f, contentW - 30f, p)
            y += h + 6f
        }
    }

    private fun comparison(rows: List<Comparison>) {
        if (rows.isEmpty() || rows.all { it.previous == null && it.avgLast3 == null }) return
        section("Compared with previous lessons", need = rows.size * 18f + 20f)
        val cols = floatArrayOf(m, m + 200f, m + 285f, m + 370f, pageW - m)
        val hp = paint(7.5f, P.muted)
        c.drawText("Category", cols[0], y + 8f, hp)
        listOf("This lesson", "Previous", "Avg of last 3", "Change").forEachIndexed { i, s ->
            c.drawText(s, cols[i + 1], y + 8f, Paint(hp).apply { textAlign = Paint.Align.RIGHT })
        }
        y += 13f
        val grid = Paint().apply { this.color = P.line; strokeWidth = 0.6f }
        rows.forEach { row ->
            ensure(18f)
            c.drawLine(m, y, pageW - m, y, grid)
            val bold = row.category == null
            c.drawText(row.category?.title ?: "Overall", cols[0], y + 12f, paint(9f, tf = if (bold) medium else regular))
            val rp = paint(9f, align = Paint.Align.RIGHT, tf = if (bold) medium else regular)
            c.drawText(row.current?.toString() ?: "—", cols[1], y + 12f, rp)
            c.drawText(row.previous?.toString() ?: "—", cols[2], y + 12f, Paint(rp).apply { color = P.muted })
            c.drawText(row.avgLast3?.let { "%.0f".format(Locale.US, it) } ?: "—", cols[3], y + 12f, Paint(rp).apply { color = P.muted })
            val dlt = row.delta
            val (txt, col) = when {
                dlt == null -> "—" to P.faint
                dlt > 0 -> "▲ $dlt" to P.success
                dlt < 0 -> "▼ ${-dlt}" to P.danger
                else -> "0" to P.muted
            }
            c.drawText(txt, cols[4], y + 12f, Paint(rp).apply { color = col })
            y += 18f
        }
    }

    private fun events(r: TripReport) {
        if (r.events.isEmpty()) return
        val points = r.categories.flatMap { it.deductions }.filter { it.eventId != null }.associateBy { it.eventId }
        section("Events", "${r.events.size} detected · points are deducted from the category score", need = 60f)
        val xNum = m; val xTime = m + 22f; val xEvent = m + 70f; val xValue = pageW - m - 52f; val xPts = pageW - m
        val hp = paint(7.5f, P.muted)
        c.drawText("Time", xTime, y + 8f, hp); c.drawText("Event", xEvent, y + 8f, hp)
        c.drawText("Peak", xValue, y + 8f, Paint(hp).apply { textAlign = Paint.Align.RIGHT })
        c.drawText("Points", xPts, y + 8f, Paint(hp).apply { textAlign = Paint.Align.RIGHT })
        y += 13f
        val grid = Paint().apply { this.color = P.line; strokeWidth = 0.6f }
        val dp = paint(7.5f, P.muted)
        r.events.forEachIndexed { i, e ->
            val desc = e.description
            val dh = wrap(desc, 0f, 0f, xValue - 60f - xEvent, dp, draw = false, maxLines = 2)
            val rowH = 18f + dh + 4f
            ensure(rowH)
            c.drawLine(m, y, pageW - m, y, grid)
            val col = sevColor(e)
            fill.color = col; c.drawCircle(xNum + 7f, y + 10f, 7f, fill)
            c.drawText("${i + 1}", xNum + 7f, y + 12.6f, paint(7f, Color.WHITE, medium, Paint.Align.CENTER))
            c.drawText(clockS.format(Date(e.startMs)), xTime, y + 13f, paint(8.5f, P.muted))
            val tp = paint(9f, tf = medium)
            c.drawText(e.type.title, xEvent, y + 13f, tp)
            pill(if (e.needsReview) "awaiting review" else e.severity.title, xEvent + tp.measureText(e.type.title) + 6f, y + 12.5f, col)
            val value = if (e.unit == "m/s²") "%.1f m/s²".format(Locale.US, e.peakValue) else "%.0f %s".format(Locale.US, e.peakValue, e.unit)
            c.drawText(value, xValue, y + 13f, paint(8.5f, align = Paint.Align.RIGHT))
            val ded = points[e.id]
            val ptsText = when { ded == null -> "—"; ded.waived -> "not counted"; else -> "−%.0f".format(Locale.US, ded.points) }
            c.drawText(ptsText, xPts, y + 13f, paint(8.5f, if (ded == null || ded.waived) P.faint else P.text, medium, Paint.Align.RIGHT))
            wrap(desc, xEvent, y + 17f, xValue - 60f - xEvent, dp, maxLines = 2)
            y += rowH
        }
    }

    private fun problems(r: TripReport) {
        if (r.problemSegments.isEmpty()) return
        val index = r.events.withIndex().associate { (i, e) -> e.id to i + 1 }
        section("Problem areas", "Places where several points were lost", need = r.problemSegments.size * 18f)
        r.problemSegments.forEachIndexed { i, p ->
            ensure(18f)
            roundRect(m, y, pageW - m, y + 16f, P.surface, 5f)
            c.drawText("${i + 1}", m + 8f, y + 11f, paint(8.5f, P.muted, medium))
            val nums = p.eventIds.mapNotNull { index[it] }.joinToString(", ") { "#$it" }
            c.drawText(p.summary + (if (nums.isNotEmpty()) "   ·   events $nums" else ""), m + 24f, y + 11f, paint(8.5f))
            c.drawText("−%.0f".format(Locale.US, p.totalPoints), pageW - m - 8f, y + 11f, paint(8.5f, P.danger, medium, Paint.Align.RIGHT))
            y += 20f
        }
    }

    private fun dataQuality(q: DataQuality, r: TripReport) {
        section("Data quality", "How the measurements were obtained on this head unit", need = 80f)
        fun pct(f: Float) = "${(f * 100).toInt()}%"
        val rows = listOf(
            "GPS position available" to pct(q.gpsCoverage),
            "New GPS position every" to (q.gpsIntervalS?.let { "%.1f s (longest gap %d s)".format(Locale.US, it, q.longestGpsGapS) } ?: "—"),
            "Speed from" to listOfNotNull(
                q.obdSpeedShare.takeIf { it > 0.005f }?.let { "OBD2 ${pct(it)}" },
                q.gpsSpeedShare.takeIf { it > 0.005f }?.let { "GPS ${pct(it)}" },
                q.noSpeedShare.takeIf { it > 0.005f }?.let { "unknown ${pct(it)}" },
            ).joinToString(" · ").ifEmpty { "—" },
            "Accelerations from" to if (q.imuShare > 0.5f) "calibrated accelerometer (${pct(q.imuShare)})" else "speed changes (no calibrated accelerometer)",
            "Longest recording gap" to "${r.stats.longestGapS} s",
        )
        rows.forEach { (k, v) ->
            ensure(15f)
            c.drawText(k, m, y + 10f, paint(8.5f, P.muted))
            c.drawText(v, m + 170f, y + 10f, paint(8.5f))
            y += 15f
        }
    }

    private fun fmtDuration(s: Long) = if (s >= 3600) "%d:%02d:%02d".format(Locale.US, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(Locale.US, s / 60, s % 60)
}
