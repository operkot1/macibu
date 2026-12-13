package lv.macibu.telemetry.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.TipsAndUpdates
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.analysis.MomentInspector
import lv.macibu.telemetry.core.auth.AccessPolicy
import lv.macibu.telemetry.core.auth.Permission
import lv.macibu.telemetry.core.model.CategoryScore
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.model.Severity
import lv.macibu.telemetry.data.db.LessonStatus
import lv.macibu.telemetry.data.repo.LessonDetails
import lv.macibu.telemetry.report.OsmTileSource
import lv.macibu.telemetry.report.PdfExporter
import lv.macibu.telemetry.report.RawCsvExporter
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.ChartMarker
import lv.macibu.telemetry.ui.components.ChartSeries
import lv.macibu.telemetry.ui.components.DemoBadge
import lv.macibu.telemetry.ui.components.KpiTile
import lv.macibu.telemetry.ui.components.parkedMinutes
import lv.macibu.telemetry.ui.components.Pill
import lv.macibu.telemetry.ui.components.RouteLegend
import lv.macibu.telemetry.ui.components.RouteMap
import lv.macibu.telemetry.ui.components.ScoreCircle
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.components.SecondaryButton
import lv.macibu.telemetry.ui.components.SectionHeader
import lv.macibu.telemetry.ui.components.Stat
import lv.macibu.telemetry.ui.components.TimeChart
import lv.macibu.telemetry.ui.components.fmtDuration
import lv.macibu.telemetry.ui.theme.C
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
private val dateFmt = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US)
private val LONG_THRESHOLDS = floatArrayOf(-3f, 2.5f)
private val LAT_THRESHOLDS = floatArrayOf(-3f, 3f)
/** Width from which the report uses two panes (map | events, recommendations | comparison). */
private val WIDE = 900.dp
private val PANE_HEIGHT = 460.dp

/** Peak value in g for acceleration-type events ("0.42 g"), null for other units (km/h, m/s³). */
private fun gText(e: DrivingEvent): String? =
    if (e.unit == "m/s²") "%.2f g".format(Locale.US, kotlin.math.abs(e.peakValue) / 9.81f) else null

private fun eventColor(e: DrivingEvent) = when {
    e.review == ReviewStatus.JUSTIFIED -> C.Muted
    e.needsReview -> C.Demo
    e.severity >= Severity.HIGH -> C.Danger
    else -> C.Warn
}

@Composable
fun ReportScreen(container: AppContainer, lessonId: String, onBack: () -> Unit, onProgress: (String) -> Unit, showMap: Boolean = true) {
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
    var changingStudent by remember { mutableStateOf(false) }
    if (changingStudent && d != null) ChangeStudentDialog(container, d.lesson.studentId, onClose = { changingStudent = false }, onPicked = { sid ->
        changingStudent = false
        scope.launch {
            runCatching { container.lessons.changeStudent(d.lesson.id, sid); container.lessons.details(d.lesson.id) }
                .onSuccess { details = it; container.requestSync() }.onFailure { error = it.message }
        }
    })
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            d?.studentName ?: "Lesson report", onBack,
            subtitle = d?.let { "${dateFmt.format(Date(it.lesson.startMs))} · instructor ${it.instructorName} · ${it.carPlate ?: "no car"}" },
        ) {
            if (d != null) {
                if (d.canEdit && d.lesson.status == LessonStatus.FINISHED) {
                    SecondaryButton("Change student", icon = Icons.Outlined.SwapHoriz) { changingStudent = true }
                }
                SecondaryButton("Progress", icon = Icons.AutoMirrored.Outlined.ShowChart) { onProgress(d.lesson.studentId) }
                if (canExport) {
                    var exporting by remember { mutableStateOf(false) }
                    fun share(make: (android.content.Context) -> java.io.File, mime: String, title: String) {
                        if (exporting) return
                        exporting = true
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { make(ctx) } }
                                .onSuccess { f ->
                                    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime)
                                        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), title))
                                }
                                .onFailure { error = "Export failed: ${it.message}" }
                            exporting = false
                        }
                    }
                    SecondaryButton(if (exporting) "Preparing…" else "PDF", icon = Icons.Outlined.PictureAsPdf, enabled = !exporting) {
                        share({ c -> OsmTileSource(c).let { t -> try { PdfExporter(c, t).export(d) } finally { t.close() } } }, "application/pdf", "PDF report")
                    }
                    if (d.hasRawData) SecondaryButton("Raw CSV", icon = Icons.Outlined.TableChart, enabled = !exporting) {
                        share({ c -> RawCsvExporter(c).export(d) }, "text/csv", "Raw lesson data")
                    }
                }
            }
        }
        if (error != null) { Text(error!!, color = C.Danger, modifier = Modifier.padding(24.dp)); return }
        if (d == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = C.Accent) }; return }
        ReportBody(
            d, cursor, { cursor = it },
            onReview = { e, status -> scope.launch { container.lessons.setReview(d.lesson.id, e.id, status); refresh(d) } },
            onSaveGrade = { g, c -> scope.launch { container.lessons.setGradeAndComment(d.lesson.id, g, c); container.requestSync(); refresh(d) } },
            showMap = showMap,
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
    val r = d.report
    val events = r?.events ?: emptyList()
    val moment = cursor?.let { MomentInspector.at(d.samples, events, it) }
    // Chart series are built once per sample list and downsampled (min/max, peaks kept): an hour
    // of 5 Hz data is ~18k samples, far more than the chart has pixels.
    val speedSeries = remember(d.samples) { ChartSeries.of(d.samples, time = { it.tMs }) { s -> s.speedMps?.times(3.6f) } }
    val longSeries = remember(d.samples) { ChartSeries.of(d.samples, time = { it.tMs }) { s -> s.longAccMps2 } }
    val latSeries = remember(d.samples) { ChartSeries.of(d.samples, time = { it.tMs }) { s -> s.latAccMps2 } }
    val markers = remember(events) { events.map { ChartMarker((it.startMs + it.endMs) / 2, eventColor(it)) } }
    val canReview = d.canEdit && d.hasRawData
    val showEvent: (DrivingEvent) -> Unit = { e -> setCursor((e.startMs + e.endMs) / 2) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= WIDE
        val hPad = if (maxWidth < 600.dp) 16.dp else 24.dp
        LazyColumn(
            Modifier.fillMaxSize(), contentPadding = PaddingValues(start = hPad, end = hPad, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "hero") { HeroSection(d, wide) }
            if (r != null) {
                item(key = "categories") { CategoriesCard(r.categories) }
                if (d.hasRawData) {
                    if (wide) item(key = "map") {
                        Row(Modifier.fillMaxWidth().height(PANE_HEIGHT), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            MapCard(d, events, moment?.sample, showMap, Modifier.weight(0.6f).fillMaxSize(), mapHeight = PANE_HEIGHT - 96.dp, onEvent = showEvent)
                            EventsCard(events, canReview, cursor, onShow = showEvent, onReview = onReview, modifier = Modifier.weight(0.4f).fillMaxSize(), scrollable = true)
                        }
                    } else item(key = "map") {
                        MapCard(d, events, moment?.sample, showMap, Modifier.fillMaxWidth(), mapHeight = 320.dp, onEvent = showEvent)
                    }
                    item(key = "moment") { MomentCard(d, cursor, moment, onCursor = { setCursor(it) }) }
                    item(key = "charts") {
                        Card(Modifier.fillMaxWidth()) {
                            SectionHeader("Telemetry", subtitle = "Tap or drag a chart to inspect a moment")
                            Spacer(Modifier.height(16.dp))
                            ChartBlock("Speed", "km/h", C.Blue) { TimeChart(speedSeries, height = 150.dp, color = C.Blue, markers = markers, cursorMs = cursor, onSelect = { setCursor(it) }) }
                            Spacer(Modifier.height(16.dp))
                            ChartBlock("Acceleration (+) and braking (−)", "m/s²", C.Accent) {
                                TimeChart(longSeries, height = 150.dp, color = C.Accent, symmetric = true, markers = markers, cursorMs = cursor, thresholds = LONG_THRESHOLDS, onSelect = { setCursor(it) })
                            }
                            Spacer(Modifier.height(16.dp))
                            ChartBlock("Lateral acceleration", "m/s²", C.Warn) {
                                TimeChart(latSeries, height = 150.dp, color = C.Warn, symmetric = true, markers = markers, cursorMs = cursor, thresholds = LAT_THRESHOLDS, onSelect = { setCursor(it) })
                            }
                        }
                    }
                }
                // Narrow screens, or lessons without raw data (no map pane): events as a full-width card.
                if (!wide || !d.hasRawData) item(key = "events") {
                    EventsCard(events, canReview, cursor, onShow = showEvent, onReview = onReview, modifier = Modifier.fillMaxWidth(), scrollable = false)
                }
                item(key = "advice") {
                    val rec: @Composable (Modifier) -> Unit = { m -> RecommendationsCard(r.recommendations, m) }
                    val side: @Composable (Modifier) -> Unit = { m ->
                        Column(m, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            if (r.problemSegments.isNotEmpty()) SegmentsCard(r.problemSegments.map { it.summary to it.totalPoints }) { i ->
                                events.firstOrNull { it.id == r.problemSegments[i].eventIds.first() }?.let { setCursor(it.startMs) }
                            }
                            if (d.comparison.any { it.previous != null }) ComparisonCard(d)
                        }
                    }
                    val hasSide = r.problemSegments.isNotEmpty() || d.comparison.any { it.previous != null }
                    if (wide && hasSide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                        rec(Modifier.weight(1f)); side(Modifier.weight(1f))
                    } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { rec(Modifier.fillMaxWidth()); if (hasSide) side(Modifier.fillMaxWidth()) }
                }
            }
            item(key = "instructor") { InstructorCard(d, onSaveGrade, wide) }
        }
    }
}

// ---------- Hero ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroSection(d: LessonDetails, wide: Boolean) {
    val r = d.report
    val scoreCard: @Composable (Modifier) -> Unit = { m ->
        Card(m) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                ScoreCircle(r?.overallScore, 120.dp, "Overall")
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (d.lesson.isDemo) DemoBadge()
                    if (r?.overallScore == null) Note(Icons.Outlined.WarningAmber, r?.overallInsufficientReason ?: "Insufficient data for analysis", C.Warn)
                    if (d.lesson.recoveries > 0) Note(Icons.Outlined.WarningAmber, "Recording was recovered after a crash: ${d.lesson.recoveries} time(s)", C.Warn)
                    r?.confidenceNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Muted) }
                    if (r != null && !d.hasRawData) Text(
                        "Lesson received from the server: raw data stayed on the device that recorded it. " +
                            "Map and charts are unavailable; event reviews can only be changed there.",
                        style = MaterialTheme.typography.bodySmall, color = C.Muted,
                    )
                    val sc = r?.overallScore
                    if (r != null && sc != null && !d.lesson.isDemo && d.lesson.recoveries == 0 && r.confidenceNote == null && d.hasRawData)
                        Text(scoreWord(sc), style = MaterialTheme.typography.titleMedium, color = C.score(sc))
                }
            }
        }
    }
    val tiles: @Composable (Modifier) -> Unit = tiles@{ m ->
        if (r == null) return@tiles
        val s = r.stats
        FlowRow(m, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), maxItemsInEachRow = 3) {
            val tm = Modifier.weight(1f).widthIn(min = 140.dp)
            KpiTile("Duration", fmtDuration(s.durationS), tm, hint = parkedMinutes(s.durationS, s.movingTimeS)?.let { "parked $it min" })
            KpiTile("Distance", "%.1f".format(Locale.US, s.distanceM / 1000), tm, unit = "km")
            // What the analysis really had: never claim sensors the head unit does not have.
            val sources = listOfNotNull("GPS".takeIf { s.gpsCoverage > 0.1f }, "sensors".takeIf { s.imuCoverage > 0.1f }, "OBD2".takeIf { s.obdAvailable })
            KpiTile("Events", r.events.size.toString(), tm, hint = sources.joinToString(" · ").ifEmpty { null }?.let { if (it == "GPS") "GPS only" else it })
            KpiTile("Avg speed", s.avgMovingSpeedKmh?.let { "%.0f".format(Locale.US, it) } ?: "—", tm, unit = "km/h", hint = "while moving")
            KpiTile("Max speed", s.maxSpeedKmh?.let { "%.0f".format(Locale.US, it) } ?: "—", tm, unit = "km/h")
            KpiTile("Moving time", fmtDuration(s.movingTimeS), tm)
        }
    }
    if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
        scoreCard(Modifier.weight(0.42f)); tiles(Modifier.weight(0.58f))
    } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { scoreCard(Modifier.fillMaxWidth()); tiles(Modifier.fillMaxWidth()) }
}

private fun scoreWord(score: Int) = when {
    score >= 90 -> "Smooth, confident drive"
    score >= 75 -> "Good, a few things to work on"
    else -> "Needs practice"
}

@Composable
private fun Note(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, color: Color) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, null, tint = color, modifier = Modifier.size(18.dp).padding(top = 2.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

// ---------- Categories ----------

@Composable
private fun CategoriesCard(categories: List<CategoryScore>) {
    var expanded by remember { mutableStateOf<Int?>(null) }
    Card(Modifier.fillMaxWidth()) {
        SectionHeader("Category scores", subtitle = "Tap a category to see why points were deducted")
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            categories.forEachIndexed { i, c ->
                val open = expanded == i
                Column(
                    Modifier.fillMaxWidth().background(if (open) C.Surface2 else C.Surface, RoundedCornerShape(12.dp))
                        .clickable { expanded = if (open) null else i }.padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(c.category.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(190.dp))
                        ScoreBar(c.score, Modifier.weight(1f))
                        Text(
                            c.score?.toString() ?: "—", color = C.score(c.score), fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
                            modifier = Modifier.width(40.dp),
                        )
                        Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = C.Faint, modifier = Modifier.size(22.dp))
                    }
                    if (c.score == null && !open) Text(
                        "not enough data" + (c.insufficientDataReason?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = C.Faint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 204.dp),
                    )
                    if (open) Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        c.insufficientDataReason?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = C.Warn) }
                        if (c.deductions.isEmpty() && c.score != null) Note(Icons.Outlined.CheckCircle, "No points deducted.", C.Success)
                        c.deductions.forEach { dd ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    if (dd.waived) "0" else "−%.0f".format(Locale.US, dd.points),
                                    color = if (dd.waived) C.Faint else C.Danger, fontWeight = FontWeight.Medium, modifier = Modifier.width(36.dp),
                                )
                                Text(
                                    (if (dd.waived) "not counted · " else "") + dd.reason,
                                    style = MaterialTheme.typography.bodyMedium, color = if (dd.waived) C.Muted else C.Text,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreBar(score: Int?, modifier: Modifier) {
    Box(modifier.height(10.dp).background(C.Surface3, RoundedCornerShape(50))) {
        if (score != null) Box(
            Modifier.fillMaxWidth(score.coerceIn(0, 100) / 100f).height(10.dp).background(C.score(score), RoundedCornerShape(50)),
        )
    }
}

// ---------- Map & events ----------

@Composable
private fun MapCard(
    d: LessonDetails, events: List<DrivingEvent>, cursor: lv.macibu.telemetry.core.model.TelemetrySample?, showMap: Boolean,
    modifier: Modifier, mapHeight: Dp, onEvent: (DrivingEvent) -> Unit,
) {
    Card(modifier, padding = 16.dp) {
        SectionHeader("Route") { RouteLegend() }
        Spacer(Modifier.height(12.dp))
        val mapShape = RoundedCornerShape(14.dp)
        if (showMap) Box(Modifier.fillMaxWidth().background(C.Surface2, mapShape)) {
            RouteMap(d.samples, events, height = mapHeight, cursor = cursor, onEventClick = onEvent)
        } else Box(Modifier.fillMaxWidth().height(mapHeight).background(C.Surface2, mapShape), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.Map, null, tint = C.Faint, modifier = Modifier.size(40.dp))
                Text("Route map", color = C.Faint, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun EventsCard(
    events: List<DrivingEvent>, canReview: Boolean, cursor: Long?, onShow: (DrivingEvent) -> Unit,
    onReview: (DrivingEvent, ReviewStatus) -> Unit, modifier: Modifier, scrollable: Boolean,
) {
    Card(modifier, padding = 16.dp) {
        SectionHeader("Events", subtitle = if (events.isEmpty()) null else "${events.size} found · tap to show on map and charts")
        Spacer(Modifier.height(12.dp))
        if (events.isEmpty()) {
            Note(Icons.Outlined.CheckCircle, "No events in this lesson.", C.Success)
            return@Card
        }
        val list = @Composable {
            events.forEachIndexed { i, e -> EventRow(i + 1, e, canReview, selected = cursor != null && cursor in e.startMs..e.endMs, onShow = { onShow(e) }) { status -> onReview(e, status) } }
        }
        if (scrollable) Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { list() }
        else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { list() }
    }
}

@Composable
private fun EventRow(n: Int, e: DrivingEvent, canEdit: Boolean, selected: Boolean, onShow: () -> Unit, onReview: (ReviewStatus) -> Unit) {
    val color = eventColor(e)
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().background(if (selected) C.AccentSoft else C.Surface2, shape)
            .border(1.dp, if (selected) C.Accent.copy(alpha = 0.5f) else Color.Transparent, shape)
            .clickable(onClick = onShow).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(28.dp).background(color.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", color = color, fontWeight = FontWeight.Medium, fontSize = 13.sp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(e.type.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Pill(e.severity.title, color)
                Text(
                    timeFmt.format(Date(e.startMs)) + (gText(e)?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = C.Faint,
                )
            }
            Text(e.description, style = MaterialTheme.typography.bodySmall, color = C.Muted)
            val status = when {
                e.review == ReviewStatus.JUSTIFIED -> "Instructor: justified, no points deducted"
                e.review == ReviewStatus.CONFIRMED -> "Instructor: confirmed as a mistake"
                e.needsReview -> "Awaiting instructor review"
                else -> null
            }
            status?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = if (e.needsReview && e.review == ReviewStatus.AUTO) C.Demo else C.Faint) }
            if (canEdit) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                ReviewToggle("Justified", e.review == ReviewStatus.JUSTIFIED, C.Accent) {
                    onReview(if (e.review == ReviewStatus.JUSTIFIED) ReviewStatus.AUTO else ReviewStatus.JUSTIFIED)
                }
                ReviewToggle("Mistake", e.review == ReviewStatus.CONFIRMED, C.Danger) {
                    onReview(if (e.review == ReviewStatus.CONFIRMED) ReviewStatus.AUTO else ReviewStatus.CONFIRMED)
                }
            }
        }
    }
}

/** Small tonal toggle: tinted when selected, neutral otherwise. 40 dp tall (inside a 64+ dp row). */
@Composable
private fun ReviewToggle(text: String, selected: Boolean, tint: Color, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.heightIn(min = 40.dp).background(if (selected) tint.copy(alpha = 0.14f) else C.Surface3, shape)
            .border(1.dp, if (selected) tint.copy(alpha = 0.5f) else Color.Transparent, shape)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (selected) Icon(Icons.Outlined.CheckCircle, null, tint = tint, modifier = Modifier.size(16.dp))
        Text(text, color = if (selected) tint else C.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

// ---------- Moment & charts ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MomentCard(d: LessonDetails, cursor: Long?, moment: lv.macibu.telemetry.core.analysis.Moment?, onCursor: (Long) -> Unit) {
    if (d.samples.size < 2) return
    val t0 = d.samples.first().tMs
    val t1 = d.samples.last().tMs
    Card(Modifier.fillMaxWidth()) {
        SectionHeader("Drive moment", subtitle = "Move the slider or tap a chart or an event")
        Slider(
            value = ((cursor ?: t0) - t0).toFloat(), onValueChange = { onCursor(t0 + it.toLong()) },
            valueRange = 0f..(t1 - t0).toFloat().coerceAtLeast(1f),
            colors = SliderDefaults.colors(thumbColor = C.Accent, activeTrackColor = C.Accent, inactiveTrackColor = C.Surface3),
        )
        val m = moment ?: return@Card
        val s = m.sample
        FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat("Time", "${timeFmt.format(Date(s.tMs))} (+${fmtDuration((s.tMs - t0) / 1000)})")
            Stat("Speed", s.speedMps?.let { "%.0f km/h".format(Locale.US, it * 3.6f) } ?: "no data")
            Stat("Longitudinal", s.longAccMps2?.let { "%.1f m/s²".format(Locale.US, if (kotlin.math.abs(it) < 0.05f) 0f else it) } ?: "—")
            Stat("Lateral", s.latAccMps2?.let { "%.1f m/s²".format(Locale.US, if (kotlin.math.abs(it) < 0.05f) 0f else it) } ?: "—")
            Stat("RPM", s.rpm?.toString() ?: "—")
            Stat("Speed limit", s.speedLimitKmh?.let { "$it km/h" } ?: "not set")
        }
        Spacer(Modifier.height(10.dp))
        if (m.activeEvents.isEmpty()) Text("No events at this moment.", style = MaterialTheme.typography.bodyMedium, color = C.Muted)
        m.activeEvents.forEach {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(8.dp).background(eventColor(it), CircleShape))
                Text("${it.type.title}: ${it.description}", style = MaterialTheme.typography.bodyMedium, color = eventColor(it))
            }
        }
    }
}

@Composable
private fun ChartBlock(title: String, unit: String, color: Color, chart: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(unit, style = MaterialTheme.typography.bodySmall, color = C.Faint)
    }
    Box(Modifier.fillMaxWidth().background(C.Surface2, RoundedCornerShape(12.dp)).padding(vertical = 4.dp)) { chart() }
}

// ---------- Advice ----------

@Composable
private fun RecommendationsCard(items: List<String>, modifier: Modifier) {
    Card(modifier) {
        SectionHeader("Recommendations for the next lesson")
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items.forEach {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Outlined.TipsAndUpdates, null, tint = C.Accent, modifier = Modifier.size(20.dp).padding(top = 2.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun SegmentsCard(segments: List<Pair<String, Float>>, onSegment: (Int) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        SectionHeader("Most problematic segments")
        Spacer(Modifier.height(8.dp))
        segments.forEachIndexed { i, (summary, points) ->
            Row(
                Modifier.fillMaxWidth().clickable { onSegment(i) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("${i + 1}", color = C.Faint, fontWeight = FontWeight.Medium, modifier = Modifier.width(20.dp))
                Text(summary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Pill("−${points.toInt()}", C.Danger)
            }
        }
    }
}

@Composable
private fun ComparisonCard(d: LessonDetails) {
    Card(Modifier.fillMaxWidth()) {
        SectionHeader("Compared with previous lessons")
        Spacer(Modifier.height(8.dp))
        d.comparison.forEach { c ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(c.category?.title ?: "Overall score", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text("${c.previous ?: "—"} → ${c.current ?: "—"}", style = MaterialTheme.typography.bodyMedium, color = C.Muted, modifier = Modifier.width(96.dp))
                val dlt = c.delta
                Box(Modifier.width(60.dp), contentAlignment = Alignment.CenterEnd) {
                    if (dlt != null) Pill(if (dlt >= 0) "+$dlt" else "$dlt", if (dlt >= 0) C.Success else C.Danger)
                }
            }
        }
    }
}

// ---------- Instructor ----------

@Composable
private fun InstructorCard(d: LessonDetails, onSave: (Int?, String?) -> Unit, wide: Boolean) {
    var grade by remember(d.lesson.id) { mutableStateOf(d.lesson.instructorGrade?.toString() ?: "") }
    var comment by remember(d.lesson.id) { mutableStateOf(d.lesson.instructorComment ?: "") }
    var saved by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        SectionHeader(
            "Instructor grade and comment",
            subtitle = if (d.canEdit) "The automatic score does not replace the instructor's judgement — enter your own." else null,
        )
        Spacer(Modifier.height(12.dp))
        if (!d.canEdit) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.background(C.Surface2, RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 12.dp)) {
                    Text("Grade", style = MaterialTheme.typography.labelMedium, color = C.Muted)
                    Text(d.lesson.instructorGrade?.toString() ?: "—", fontSize = 28.sp, fontWeight = FontWeight.Medium, color = C.Text)
                }
                Text(d.lesson.instructorComment ?: "No comment", style = MaterialTheme.typography.bodyLarge, color = if (d.lesson.instructorComment == null) C.Muted else C.Text)
            }
            return@Card
        }
        val gradeField = @Composable { m: Modifier ->
            OutlinedTextField(grade, { v -> grade = v.filter { it.isDigit() }.take(3); saved = false }, label = { Text("Grade 0–100") }, singleLine = true, modifier = m)
        }
        val commentField = @Composable { m: Modifier ->
            OutlinedTextField(comment, { comment = it; saved = false }, label = { Text("Comment for the student") }, modifier = m.height(120.dp))
        }
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
            gradeField(Modifier.width(180.dp)); commentField(Modifier.weight(1f))
        } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { gradeField(Modifier.width(200.dp)); commentField(Modifier.fillMaxWidth()) }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            BigButton(if (saved) "Saved" else "Save", icon = if (saved) Icons.Outlined.CheckCircle else Icons.Outlined.Save, modifier = Modifier.widthIn(min = 200.dp)) {
                onSave(grade.toIntOrNull(), comment); saved = true
            }
        }
    }
}
