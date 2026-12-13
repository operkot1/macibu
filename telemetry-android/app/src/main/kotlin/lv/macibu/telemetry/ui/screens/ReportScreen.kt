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
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.model.Severity
import lv.macibu.telemetry.data.repo.LessonDetails
import lv.macibu.telemetry.report.PdfExporter
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.ChartMarker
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

private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
private val dateFmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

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
    var reload by remember { mutableStateOf(0) }
    var cursor by remember { mutableStateOf<Long?>(null) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    LaunchedEffect(lessonId, reload) {
        runCatching { container.lessons.details(lessonId) }.onSuccess { details = it }.onFailure { error = it.message }
    }
    val d = details
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Отчёт о занятии", onBack) {
            if (d != null) {
                SecondaryButton("Прогресс ученика") { onProgress(d.lesson.studentId) }
                SecondaryButton("PDF") {
                    scope.launch {
                        val f = withContext(Dispatchers.IO) { PdfExporter(ctx).export(d) }
                        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf")
                            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Отчёт PDF"))
                    }
                }
            }
        }
        if (error != null) { Text(error!!, color = C.Danger, modifier = Modifier.padding(16.dp)); return }
        if (d == null) { CircularProgressIndicator(Modifier.padding(32.dp)); return }
        ReportBody(
            d, cursor, { cursor = it },
            onReview = { e, status -> scope.launch { container.lessons.setReview(d.lesson.id, e.id, status); reload++ } },
            onSaveGrade = { g, c -> scope.launch { container.lessons.setGradeAndComment(d.lesson.id, g, c); container.requestSync(); reload++ } },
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
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            if (d.lesson.isDemo) DemoBadge()
                            Text(d.studentName, style = MaterialTheme.typography.headlineMedium)
                            Text("${dateFmt.format(Date(d.lesson.startMs))} · инструктор ${d.instructorName} · ${d.carPlate ?: "без авто"}", color = C.Muted)
                            if (d.lesson.recoveries > 0) Text("Запись восстанавливалась после сбоя: ${d.lesson.recoveries} раз(а)", color = C.Warn)
                        }
                        ScoreCircle(r?.overallScore, 120.dp, "Общая оценка")
                    }
                    if (r?.overallScore == null) Text(r?.overallInsufficientReason ?: "Недостаточно данных для анализа", color = C.Warn)
                    r?.confidenceNote?.let { Text(it, color = C.Muted, fontSize = 14.sp) }
                    if (r != null && !d.hasRawData) Text(
                        "Занятие получено с сервера: сырые данные остались на устройстве, где оно записано. " +
                            "Карта и графики недоступны, отметки событий меняются там же.",
                        color = C.Muted, fontSize = 14.sp,
                    )
                }
            }
            if (r != null) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Stat("Длительность", fmtDuration(r.stats.durationS))
                            Stat("Расстояние", fmtKm(r.stats.distanceM))
                            Stat("Средняя скорость", r.stats.avgMovingSpeedKmh?.let { "%.0f км/ч".format(it) } ?: "—")
                            Stat("Максимальная", r.stats.maxSpeedKmh?.let { "%.0f км/ч".format(it) } ?: "—")
                            Stat("Событий", events.size.toString())
                            Stat("Источник", if (r.stats.obdAvailable) "GPS+датчики+OBD2" else "GPS+датчики")
                        }
                    }
                }
                item { CategoriesCard(d) }
                if (d.hasRawData) item {
                    Card(Modifier.fillMaxWidth()) {
                        Text("Маршрут и события", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(8.dp))
                        if (showMap) RouteMap(d.samples, events, cursor = moment?.sample, onEventClick = { setCursor((it.startMs + it.endMs) / 2) })
                    }
                }
                if (d.hasRawData) item { MomentCard(d, cursor, moment, onCursor = { setCursor(it) }) }
                if (d.hasRawData) item {
                    val markers = events.map { ChartMarker((it.startMs + it.endMs) / 2, eventColor(it)) }
                    Card(Modifier.fillMaxWidth()) {
                        Text("Скорость, км/ч", style = MaterialTheme.typography.titleMedium)
                        TimeChart(d.samples.mapNotNull { s -> s.speedMps?.let { s.tMs to it * 3.6f } }, markers = markers, cursorMs = cursor, onSelect = { setCursor(it) })
                        Spacer(Modifier.height(10.dp))
                        Text("Ускорение (+) и торможение (−), м/с²", style = MaterialTheme.typography.titleMedium)
                        TimeChart(d.samples.mapNotNull { s -> s.longAccMps2?.let { s.tMs to it } }, color = C.Accent, symmetric = true,
                            markers = markers, cursorMs = cursor, thresholds = listOf(-3f, 2.5f), onSelect = { setCursor(it) })
                        Spacer(Modifier.height(10.dp))
                        Text("Боковая перегрузка, м/с²", style = MaterialTheme.typography.titleMedium)
                        TimeChart(d.samples.mapNotNull { s -> s.latAccMps2?.let { s.tMs to it } }, color = C.Warn, symmetric = true,
                            markers = markers, cursorMs = cursor, thresholds = listOf(-3f, 3f), onSelect = { setCursor(it) })
                    }
                }
                item { Text("События (${events.size})", style = MaterialTheme.typography.titleLarge) }
                events.forEachIndexed { i, e ->
                    item(key = e.id) {
                        EventRow(i + 1, e, d.canEdit && d.hasRawData, onShow = { setCursor((e.startMs + e.endMs) / 2) }) { status -> onReview(e, status) }
                    }
                }
                if (r.problemSegments.isNotEmpty()) item {
                    Card(Modifier.fillMaxWidth()) {
                        Text("Самые проблемные участки", style = MaterialTheme.typography.titleLarge)
                        r.problemSegments.forEachIndexed { i, p ->
                            Text("${i + 1}. ${p.summary} — −${p.totalPoints.toInt()} баллов", modifier = Modifier.clickable {
                                events.firstOrNull { it.id == p.eventIds.first() }?.let { setCursor(it.startMs) }
                            }.padding(vertical = 6.dp))
                        }
                    }
                }
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Text("Рекомендации на следующее занятие", style = MaterialTheme.typography.titleLarge)
                        r.recommendations.forEach { Text("• $it", modifier = Modifier.padding(vertical = 4.dp)) }
                    }
                }
                if (d.comparison.any { it.previous != null }) item {
                    Card(Modifier.fillMaxWidth()) {
                        Text("Сравнение с предыдущими занятиями", style = MaterialTheme.typography.titleLarge)
                        d.comparison.forEach { c ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(c.category?.titleRu ?: "Общая оценка", Modifier.weight(1f))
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
        Text("Оценки по категориям", style = MaterialTheme.typography.titleLarge)
        Text("Нажмите на категорию, чтобы увидеть, за что сняты баллы", color = C.Muted, fontSize = 14.sp)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            r.categories.forEachIndexed { i, c ->
                Column(Modifier.clickable { expanded = if (expanded == i) null else i }, horizontalAlignment = Alignment.CenterHorizontally) {
                    ScoreCircle(c.score, 76.dp, c.category.titleRu)
                }
            }
        }
        expanded?.let { i ->
            val c = r.categories[i]
            Spacer(Modifier.height(10.dp))
            Text(c.category.titleRu + ": " + (c.score?.let { "$it из 100" } ?: "не оценивается"), fontWeight = FontWeight.SemiBold)
            c.insufficientDataReason?.let { Text(it, color = C.Warn) }
            if (c.deductions.isEmpty()) Text("Баллы не снимались.", color = C.Accent)
            c.deductions.forEach { dd ->
                Text((if (dd.waived) "не учтено · " else "−%.0f · ".format(dd.points)) + dd.reason, color = if (dd.waived) C.Muted else C.Text,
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
        Text("Момент поездки", style = MaterialTheme.typography.titleLarge)
        Text("Передвиньте ползунок или нажмите на график/событие", color = C.Muted, fontSize = 14.sp)
        Slider(value = ((cursor ?: t0) - t0).toFloat(), onValueChange = { onCursor(t0 + it.toLong()) }, valueRange = 0f..(t1 - t0).toFloat().coerceAtLeast(1f))
        val m = moment ?: return@Card
        val s = m.sample
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Stat("Время", "${timeFmt.format(Date(s.tMs))} (+${fmtDuration((s.tMs - t0) / 1000)})")
            Stat("Скорость", s.speedMps?.let { "%.0f км/ч".format(it * 3.6f) } ?: "нет данных")
            Stat("Продольное", s.longAccMps2?.let { "%.1f м/с²".format(it + 0f) } ?: "—")
            Stat("Боковое", s.latAccMps2?.let { "%.1f м/с²".format(it + 0f) } ?: "—")
            Stat("Обороты", s.rpm?.toString() ?: "—")
            Stat("Ограничение", s.speedLimitKmh?.let { "$it км/ч" } ?: "не задано")
        }
        if (m.activeEvents.isEmpty()) Text("В этот момент событий не было.", color = C.Muted)
        m.activeEvents.forEach { Text("${it.type.titleRu}: ${it.description}", color = eventColor(it)) }
    }
}

@Composable
private fun EventRow(n: Int, e: DrivingEvent, canEdit: Boolean, onShow: () -> Unit, onReview: (ReviewStatus) -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onShow), padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$n", fontSize = 22.sp, color = eventColor(e), modifier = Modifier.width(40.dp))
            Column(Modifier.weight(1f)) {
                Text("${e.type.titleRu} · ${e.severity.titleRu} · ${timeFmt.format(Date(e.startMs))}", fontWeight = FontWeight.SemiBold, color = eventColor(e))
                Text(e.description, fontSize = 15.sp)
                val status = when {
                    e.review == ReviewStatus.JUSTIFIED -> "Инструктор: оправдано, баллы не снимаются"
                    e.review == ReviewStatus.CONFIRMED -> "Инструктор: подтверждено как ошибка"
                    e.needsReview -> "Ожидает оценки инструктора"
                    else -> null
                }
                status?.let { Text(it, color = C.Muted, fontSize = 14.sp) }
            }
            if (canEdit) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SecondaryButton("Оправдано") { onReview(if (e.review == ReviewStatus.JUSTIFIED) ReviewStatus.AUTO else ReviewStatus.JUSTIFIED) }
                SecondaryButton("Ошибка") { onReview(if (e.review == ReviewStatus.CONFIRMED) ReviewStatus.AUTO else ReviewStatus.CONFIRMED) }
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
        Text("Оценка и комментарий инструктора", style = MaterialTheme.typography.titleLarge)
        if (!d.canEdit) {
            Text("Оценка инструктора: ${d.lesson.instructorGrade?.let { "$it / 100" } ?: "не выставлена"}")
            Text(d.lesson.instructorComment ?: "Комментария нет", color = C.Muted)
            return@Card
        }
        Text("Автоматическая оценка не заменяет мнение инструктора — укажите свою.", color = C.Muted, fontSize = 14.sp)
        OutlinedTextField(grade, { v -> grade = v.filter { it.isDigit() }.take(3); saved = false }, label = { Text("Оценка 0–100") }, singleLine = true)
        OutlinedTextField(comment, { comment = it; saved = false }, label = { Text("Комментарий для ученика") }, modifier = Modifier.fillMaxWidth().height(140.dp))
        Spacer(Modifier.height(8.dp))
        BigButton(if (saved) "Сохранено" else "Сохранить", Modifier.fillMaxWidth()) {
            onSave(grade.toIntOrNull(), comment); saved = true
        }
    }
}
