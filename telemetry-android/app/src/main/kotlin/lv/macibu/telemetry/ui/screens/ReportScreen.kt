package lv.macibu.telemetry.ui.screens

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.analysis.MomentInspector
import lv.macibu.telemetry.core.auth.AccessPolicy
import lv.macibu.telemetry.core.auth.Permission
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.model.Severity
import lv.macibu.telemetry.data.repo.LessonDetails
import lv.macibu.telemetry.report.PdfExporter
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.ChartMarker
import lv.macibu.telemetry.ui.components.ChartSeries
import lv.macibu.telemetry.ui.components.DemoBadge
import lv.macibu.telemetry.ui.components.RouteMap
import lv.macibu.telemetry.ui.components.ScoreCircle
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.components.SecondaryButton
import lv.macibu.telemetry.ui.components.Stat
import lv.macibu.telemetry.ui.components.TimeChart
import lv.macibu.telemetry.ui.components.fmtDuration
import lv.macibu.telemetry.ui.components.fmtKm
import lv.macibu.telemetry.ui.theme.C
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
private val dateFmt = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US)
private val LONG_THRESHOLDS = floatArrayOf(-3f, 2.5f)
private val LAT_THRESHOLDS = floatArrayOf(-3f, 3f)

private fun eventColor(e: DrivingEvent) = when {
    e.review == ReviewStatus.JUSTIFIED -> C.Muted
    e.needsReview -> C.Demo
    e.severity >= Severity.HIGH -> C.Danger
    else -> C.Warn
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportScreen(container: AppContainer, lessonId: String, onBack: () -> Unit, onProgress: (String) -> Unit) {
    var details by remember { mutableStateOf<LessonDetails?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var cursor by remember { mutableStateOf<Long?>(null) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    LaunchedEffect(lessonId) {
        runCatching { container.lessons.details(lessonId) }.onSuccess { details = it }.onFailure { error = it.message }
    }
    // After an edit only the lesson row, report and comparison are re-read; the (large, encrypted)
    // samples already in memory are kept.
    fun refresh(d: LessonDetails) = scope.launch {
        runCatching { container.lessons.refreshDetails(d) }.onSuccess { details = it }.onFailure { error = it.message }
    }
    val session by container.sessions.session.collectAsStateWithLifecycle()
    val canExport = session?.let { AccessPolicy.has(it.role, Permission.EXPORT_REPORTS) } == true
    val d = details
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Lesson report", onBack) {
            if (d != null) {
                SecondaryButton("Student progress") { onProgress(d.lesson.studentId) }
                if (canExport) SecondaryButton("PDF") {
                    scope.launch {
                        val f = withContext(Dispatchers.IO) { PdfExporter(ctx).export(d) }
                        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf")
                            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "PDF report"))
                    }
                }
            }
        }
        if (error != null) { Text(error!!, color = C.Danger, modifier = Modifier.padding(16.dp)); return }
        if (d == null) { CircularProgressIndicator(Modifier.padding(32.dp)); return }
        ReportBody(
            d, cursor, { cursor = it },
            onReview = { e, status -> scope.launch { container.lessons.setReview(d.lesson.id, e.id, status); refresh(d) } },
            onSaveGrade = { g, c -> scope.launch { container.lessons.setGradeAndComment(d.lesson.id, g, c); container.requestSync(); refresh(d) } },
        )
    }
}

/** Stateless report body: rendered from [LessonDetails] only (also used by screenshot tests). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportBody(
    d: LessonDetails,
    cursor: Long?,
    setCursor: (Long?) -> Unit,
    onReview: (DrivingEvent, ReviewStatus) -> Unit,
    onSaveGrade: (Int?, String?) -> Unit,
    showMap: Boolean = true,
) {
    run {
        val r = d.report
        val events = r?.events ?: emptyList()
        val moment = cursor?.let { MomentInspector.at(d.samples, events, it) }
        // Chart series are built once per sample list and downsampled (min/max, peaks kept): an hour
        // of 5 Hz data is ~18k samples, far more than the chart has pixels.
        val speedSeries = remember(d.samples) { ChartSeries.of(d.samples, time = { it.tMs }) { s -> s.speedMps?.times(3.6f) } }
        val longSeries = remember(d.samples) { ChartSeries.of(d.samples, time = { it.tMs }) { s -> s.longAccMps2 } }
        val latSeries = remember(d.samples) { ChartSeries.of(d.samples, time = { it.tMs }) { s -> s.latAccMps2 } }
        val markers = remember(events) { events.map { ChartMarker((it.startMs + it.endMs) / 2, eventColor(it)) } }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            if (d.lesson.isDemo) DemoBadge()
                            Text(d.studentName, style = MaterialTheme.typography.headlineMedium)
                            Text("${dateFmt.format(Date(d.lesson.startMs))} · instructor ${d.instructorName} · ${d.carPlate ?: "no car"}", color = C.Muted)
                            if (d.lesson.recoveries > 0) Text("Recording was recovered after a crash: ${d.lesson.recoveries} time(s)", color = C.Warn)
                        }
                        ScoreCircle(r?.overallScore, 120.dp, "Overall score")
                    }
                    if (r?.overallScore == null) Text(r?.overallInsufficientReason ?: "Insufficient data for analysis", color = C.Warn)
                    r?.confidenceNote?.let { Text(it, color = C.Muted, fontSize = 14.sp) }
                    if (r != null && !d.hasRawData) Text(
                        "Lesson received from the server: raw data stayed on the device that recorded it. " +
                            "Map and charts are unavailable; event reviews can only be changed there.",
                        color = C.Muted, fontSize = 14.sp,
                    )
                }
            }
            if (r != null) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Stat("Duration", fmtDuration(r.stats.durationS))
                            Stat("Distance", fmtKm(r.stats.distanceM))
                            Stat("Average speed", r.stats.avgMovingSpeedKmh?.let { "%.0f km/h".format(it) } ?: "—")
                            Stat("Max speed", r.stats.maxSpeedKmh?.let { "%.0f km/h".format(it) } ?: "—")
                            Stat("Events", events.size.toString())
                            Stat("Source", if (r.stats.obdAvailable) "GPS+sensors+OBD2" else "GPS+sensors")
                        }
                    }
                }
                item { CategoriesCard(d) }
                if (d.hasRawData) item(key = "map") {
                    Card(Modifier.fillMaxWidth()) {
                        Text("Route and events", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(8.dp))
                        if (showMap) RouteMap(d.samples, events, cursor = moment?.sample, onEventClick = { setCursor((it.startMs + it.endMs) / 2) })
                    }
                }
                if (d.hasRawData) item(key = "moment") { MomentCard(d, cursor, moment, onCursor = { setCursor(it) }) }
                if (d.hasRawData) item(key = "charts") {
                    Card(Modifier.fillMaxWidth()) {
                        Text("Speed, km/h", style = MaterialTheme.typography.titleMedium)
                        TimeChart(speedSeries, markers = markers, cursorMs = cursor, onSelect = { setCursor(it) })
                        Spacer(Modifier.height(10.dp))
                        Text("Acceleration (+) and braking (−), m/s²", style = MaterialTheme.typography.titleMedium)
                        TimeChart(longSeries, color = C.Accent, symmetric = true,
                            markers = markers, cursorMs = cursor, thresholds = LONG_THRESHOLDS, onSelect = { setCursor(it) })
                        Spacer(Modifier.height(10.dp))
                        Text("Lateral acceleration, m/s²", style = MaterialTheme.typography.titleMedium)
                        TimeChart(latSeries, color = C.Warn, symmetric = true,
                            markers = markers, cursorMs = cursor, thresholds = LAT_THRESHOLDS, onSelect = { setCursor(it) })
                    }
                }
                item { Text("Events (${events.size})", style = MaterialTheme.typography.titleLarge) }
                events.forEachIndexed { i, e ->
                    item(key = e.id) {
                        EventRow(i + 1, e, d.canEdit && d.hasRawData, onShow = { setCursor((e.startMs + e.endMs) / 2) }) { status -> onReview(e, status) }
                    }
                }
                if (r.problemSegments.isNotEmpty()) item {
                    Card(Modifier.fillMaxWidth()) {
                        Text("Most problematic segments", style = MaterialTheme.typography.titleLarge)
                        r.problemSegments.forEachIndexed { i, p ->
                            Text("${i + 1}. ${p.summary} — −${p.totalPoints.toInt()} points", modifier = Modifier.clickable {
                                events.firstOrNull { it.id == p.eventIds.first() }?.let { setCursor(it.startMs) }
                            }.padding(vertical = 6.dp))
                        }
                    }
                }
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Text("Recommendations for the next lesson", style = MaterialTheme.typography.titleLarge)
                        r.recommendations.forEach { Text("• $it", modifier = Modifier.padding(vertical = 4.dp)) }
                    }
                }
                if (d.comparison.any { it.previous != null }) item {
                    Card(Modifier.fillMaxWidth()) {
                        Text("Comparison with previous lessons", style = MaterialTheme.typography.titleLarge)
                        d.comparison.forEach { c ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(c.category?.title ?: "Overall score", Modifier.weight(1f))
                                Text("${c.previous ?: "—"} → ${c.current ?: "—"}", Modifier.width(120.dp))
                                val dlt = c.delta
                                Text(dlt?.let { if (it >= 0) "+$it" else "$it" } ?: "", color = when { dlt == null -> C.Muted; dlt >= 0 -> C.Accent; else -> C.Danger }, modifier = Modifier.width(60.dp))
                            }
                        }
                    }
                }
            }
            item { InstructorCard(d, onSaveGrade) }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun CategoriesCard(d: LessonDetails) {
    val r = d.report ?: return
    var expanded by remember { mutableStateOf<Int?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Text("Category scores", style = MaterialTheme.typography.titleLarge)
        Text("Tap a category to see why points were deducted", color = C.Muted, fontSize = 14.sp)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            r.categories.forEachIndexed { i, c ->
                Column(Modifier.clickable { expanded = if (expanded == i) null else i }, horizontalAlignment = Alignment.CenterHorizontally) {
                    ScoreCircle(c.score, 76.dp, c.category.title)
                }
            }
        }
        expanded?.let { i ->
            val c = r.categories[i]
            Spacer(Modifier.height(10.dp))
            Text(c.category.title + ": " + (c.score?.let { "$it of 100" } ?: "not scored"), fontWeight = FontWeight.SemiBold)
            c.insufficientDataReason?.let { Text(it, color = C.Warn) }
            if (c.deductions.isEmpty()) Text("No points deducted.", color = C.Accent)
            c.deductions.forEach { dd ->
                Text((if (dd.waived) "not counted · " else "−%.0f · ".format(dd.points)) + dd.reason, color = if (dd.waived) C.Muted else C.Text,
                    modifier = Modifier.padding(vertical = 3.dp))
            }
        }
    }
}

@Composable
private fun MomentCard(d: LessonDetails, cursor: Long?, moment: lv.macibu.telemetry.core.analysis.Moment?, onCursor: (Long) -> Unit) {
    if (d.samples.size < 2) return
    val t0 = d.samples.first().tMs
    val t1 = d.samples.last().tMs
    Card(Modifier.fillMaxWidth()) {
        Text("Drive moment", style = MaterialTheme.typography.titleLarge)
        Text("Move the slider or tap the chart/an event", color = C.Muted, fontSize = 14.sp)
        Slider(value = ((cursor ?: t0) - t0).toFloat(), onValueChange = { onCursor(t0 + it.toLong()) }, valueRange = 0f..(t1 - t0).toFloat().coerceAtLeast(1f))
        val m = moment ?: return@Card
        val s = m.sample
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Stat("Time", "${timeFmt.format(Date(s.tMs))} (+${fmtDuration((s.tMs - t0) / 1000)})")
            Stat("Speed", s.speedMps?.let { "%.0f km/h".format(it * 3.6f) } ?: "no data")
            Stat("Longitudinal", s.longAccMps2?.let { "%.1f m/s²".format(Locale.US, if (kotlin.math.abs(it) < 0.05f) 0f else it) } ?: "—")
            Stat("Lateral", s.latAccMps2?.let { "%.1f m/s²".format(Locale.US, if (kotlin.math.abs(it) < 0.05f) 0f else it) } ?: "—")
            Stat("RPM", s.rpm?.toString() ?: "—")
            Stat("Speed limit", s.speedLimitKmh?.let { "$it km/h" } ?: "not set")
        }
        if (m.activeEvents.isEmpty()) Text("No events at this moment.", color = C.Muted)
        m.activeEvents.forEach { Text("${it.type.title}: ${it.description}", color = eventColor(it)) }
    }
}

@Composable
private fun EventRow(n: Int, e: DrivingEvent, canEdit: Boolean, onShow: () -> Unit, onReview: (ReviewStatus) -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onShow), padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$n", fontSize = 22.sp, color = eventColor(e), modifier = Modifier.width(40.dp))
            Column(Modifier.weight(1f)) {
                Text("${e.type.title} · ${e.severity.title} · ${timeFmt.format(Date(e.startMs))}", fontWeight = FontWeight.SemiBold, color = eventColor(e))
                Text(e.description, fontSize = 15.sp)
                val status = when {
                    e.review == ReviewStatus.JUSTIFIED -> "Instructor: justified, no points deducted"
                    e.review == ReviewStatus.CONFIRMED -> "Instructor: confirmed as a mistake"
                    e.needsReview -> "Awaiting instructor review"
                    else -> null
                }
                status?.let { Text(it, color = C.Muted, fontSize = 14.sp) }
            }
            if (canEdit) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SecondaryButton("Justified") { onReview(if (e.review == ReviewStatus.JUSTIFIED) ReviewStatus.AUTO else ReviewStatus.JUSTIFIED) }
                SecondaryButton("Mistake") { onReview(if (e.review == ReviewStatus.CONFIRMED) ReviewStatus.AUTO else ReviewStatus.CONFIRMED) }
            }
        }
    }
}

@Composable
private fun InstructorCard(d: LessonDetails, onSave: (Int?, String?) -> Unit) {
    var grade by remember(d.lesson.id) { mutableStateOf(d.lesson.instructorGrade?.toString() ?: "") }
    var comment by remember(d.lesson.id) { mutableStateOf(d.lesson.instructorComment ?: "") }
    var saved by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Text("Instructor grade and comment", style = MaterialTheme.typography.titleLarge)
        if (!d.canEdit) {
            Text("Instructor grade: ${d.lesson.instructorGrade?.let { "$it / 100" } ?: "not set"}")
            Text(d.lesson.instructorComment ?: "No comment", color = C.Muted)
            return@Card
        }
        Text("The automatic score does not replace the instructor's judgement — enter your own.", color = C.Muted, fontSize = 14.sp)
        OutlinedTextField(grade, { v -> grade = v.filter { it.isDigit() }.take(3); saved = false }, label = { Text("Grade 0–100") }, singleLine = true)
        OutlinedTextField(comment, { comment = it; saved = false }, label = { Text("Comment for the student") }, modifier = Modifier.fillMaxWidth().height(140.dp))
        Spacer(Modifier.height(8.dp))
        BigButton(if (saved) "Saved" else "Save", Modifier.fillMaxWidth()) {
            onSave(grade.toIntOrNull(), comment); saved = true
        }
    }
}
