package lv.macibu.telemetry.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.TrendingDown
import androidx.compose.material.icons.automirrored.outlined.TrendingFlat
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.model.ScoreCategory
import lv.macibu.telemetry.core.progress.LessonSummary
import lv.macibu.telemetry.core.progress.Period
import lv.macibu.telemetry.core.progress.ProgressAnalyzer
import lv.macibu.telemetry.data.repo.AppJson
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.KpiTile
import lv.macibu.telemetry.ui.components.ProgressChart
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.components.SectionHeader
import lv.macibu.telemetry.ui.theme.C
import java.util.Locale

private val CATEGORIES = listOf(
    ScoreCategory.BRAKING, ScoreCategory.CORNERING, ScoreCategory.ACCELERATION,
    ScoreCategory.STABILITY, ScoreCategory.MANEUVERS, ScoreCategory.SPEED_COMPLIANCE,
)

/** [onBack] is null when the screen is a student's own tab (no back arrow). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProgressScreen(container: AppContainer, studentId: String, onBack: (() -> Unit)?, onLesson: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    LaunchedEffect(studentId) { name = container.users.byId(studentId)?.displayName ?: "" }
    // Flows are created once per student: building them inline would restart both Room queries (and
    // flash an empty list) on every recomposition, e.g. when the period chip changes.
    val lessonsFlow = remember(studentId) { container.lessons.observeFinishedForStudent(studentId) }
    val rowsFlow = remember(studentId) { container.lessons.observeForStudent(studentId) }
    val lessons by lessonsFlow.collectAsStateWithLifecycle(emptyList())
    val rows by rowsFlow.collectAsStateWithLifecycle(emptyList())
    var period by remember { mutableStateOf(Period.ALL) }
    val summaries = remember(lessons) { lessons.mapNotNull { l -> l.summaryJson?.let { AppJson.decodeFromString<LessonSummary>(it) } } }
    val progress = remember(summaries, period) { ProgressAnalyzer.build(summaries, period, System.currentTimeMillis()) }
    // Headline figures over all finished lessons.
    val avgScore = remember(summaries) { summaries.mapNotNull { it.overallScore }.takeIf { it.isNotEmpty() }?.average() }
    val mistakesPer10 = remember(summaries) {
        val km = summaries.sumOf { it.distanceM } / 1000.0
        if (km < 1.0) null else summaries.sumOf { it.totalEvents } / km * 10.0
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(name.ifBlank { "Progress" }, onBack, subtitle = if (name.isBlank()) null else "Progress")
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 900.dp
            val hPad = if (maxWidth < 600.dp) 16.dp else 24.dp
            LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(start = hPad, end = hPad, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item(key = "period") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(Period.WEEK to "Week", Period.MONTH to "Month", Period.ALL to "All training (weekly)").forEach { (p, t) ->
                            PeriodChip(t, period == p) { period = p }
                        }
                    }
                }
                item(key = "kpi") {
                    val trend = progress.trendPerLesson
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), maxItemsInEachRow = 4) {
                        val tm = Modifier.weight(1f).widthIn(min = 150.dp)
                        KpiTile("Lessons", summaries.size.toString(), tm, hint = "finished")
                        KpiTile(
                            "Average score", avgScore?.let { "%.0f".format(Locale.US, it) } ?: "—", tm,
                            valueColor = if (avgScore == null) C.Text else C.score(avgScore.toInt()),
                        )
                        KpiTile(
                            "Trend", trend?.let { (if (it >= 0) "+" else "−") + "%.1f".format(Locale.US, kotlin.math.abs(it)) } ?: "—", tm,
                            unit = trend?.let { "pts / lesson" },
                            hint = when {
                                trend == null -> "needs 3 scored lessons"
                                trend > 0.5 -> "improving"
                                trend < -0.5 -> "needs attention"
                                else -> "stable"
                            },
                            valueColor = when { trend == null -> C.Text; trend > 0.5 -> C.Success; trend < -0.5 -> C.Danger; else -> C.Text },
                            icon = when {
                                trend == null -> null
                                trend > 0.5 -> Icons.AutoMirrored.Outlined.TrendingUp
                                trend < -0.5 -> Icons.AutoMirrored.Outlined.TrendingDown
                                else -> Icons.AutoMirrored.Outlined.TrendingFlat
                            },
                        )
                        KpiTile("Mistakes per 10 km", mistakesPer10?.let { "%.1f".format(Locale.US, it) } ?: "—", tm, hint = "lower is better")
                    }
                }
                item(key = "main") {
                    val overall: @Composable (Modifier) -> Unit = { m ->
                        Card(m) {
                            SectionHeader("Overall score")
                            Spacer(Modifier.height(16.dp))
                            ProgressChart(progress.overall.map { it.label to it.value }, color = C.Accent)
                            if (progress.weakestCategory != null || progress.mostImproved != null) Spacer(Modifier.height(12.dp))
                            progress.weakestCategory?.let { Insight("Current weak spot", it.title, C.Warn) }
                            progress.mostImproved?.let { Insight("Most improved", it.title, C.Success) }
                        }
                    }
                    val mistakes: @Composable (Modifier) -> Unit = { m ->
                        Card(m) {
                            SectionHeader("Mistakes per 10 km", subtitle = "Lower is better")
                            Spacer(Modifier.height(16.dp))
                            ProgressChart(progress.eventsPer10Km.map { it.label to it.value }, maxY = 1.0, color = C.Warn)
                        }
                    }
                    if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                        overall(Modifier.weight(1f)); mistakes(Modifier.weight(1f))
                    } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { overall(Modifier.fillMaxWidth()); mistakes(Modifier.fillMaxWidth()) }
                }
                item(key = "catTitle") { SectionHeader("By category", Modifier.padding(top = 8.dp)) }
                val catRows = if (wide) CATEGORIES.chunked(2) else CATEGORIES.map { listOf(it) }
                items(catRows, key = { r -> "cat-" + r.joinToString { it.name } }) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        row.forEach { c ->
                            Card(Modifier.weight(1f)) {
                                Text(c.title, style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.height(12.dp))
                                ProgressChart(progress.byCategory.getValue(c).map { it.label to it.value }, height = 140.dp, color = C.Accent)
                            }
                        }
                    }
                }
                item(key = "lessonsTitle") { SectionHeader("Lessons", Modifier.padding(top = 8.dp)) }
                if (rows.isEmpty()) item(key = "empty") { EmptyHint("No lessons yet") }
                items(rows, key = { it.id }) { LessonRowCard(it, showStudent = false) { onLesson(it.id) } }
            }
        }
    }
}

@Composable
private fun Insight(label: String, value: String, color: Color) {
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).background(color, RoundedCornerShape(50)))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = C.Muted)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = C.Text, fontWeight = FontWeight.Medium)
    }
}

/** Calm segmented-style chip: soft accent tint + hairline when selected. */
@Composable
private fun PeriodChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Text(
        text,
        color = if (selected) C.Accent else C.Muted, fontSize = 15.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.background(if (selected) C.AccentSoft else C.Surface2, shape)
            .border(1.dp, if (selected) C.Accent.copy(alpha = 0.5f) else Color.Transparent, shape)
            .clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
    )
}
