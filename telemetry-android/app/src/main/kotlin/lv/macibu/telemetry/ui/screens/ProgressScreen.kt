package lv.macibu.telemetry.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.model.ScoreCategory
import lv.macibu.telemetry.core.progress.LessonSummary
import lv.macibu.telemetry.core.progress.Period
import lv.macibu.telemetry.core.progress.ProgressAnalyzer
import lv.macibu.telemetry.data.repo.AppJson
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.ProgressChart
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.theme.C
import java.util.Locale

@Composable
fun ProgressScreen(container: AppContainer, studentId: String, onBack: () -> Unit, onLesson: (String) -> Unit) {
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

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Progress: $name", onBack)
        LazyColumn(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(Period.WEEK to "Week", Period.MONTH to "Month", Period.ALL to "All training (weekly)").forEach { (p, t) ->
                        FilterChip(selected = period == p, onClick = { period = p }, label = { Text(t) })
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Text("Overall score", style = MaterialTheme.typography.titleLarge)
                    val trend = progress.trendPerLesson
                    Text(
                        when {
                            trend == null -> "A trend needs at least 3 scored lessons"
                            trend > 0.5 -> "Trend: +%.1f points per lesson — improving".format(Locale.US, trend)
                            trend < -0.5 -> "Trend: %.1f points per lesson — needs attention".format(Locale.US, trend)
                            else -> "Trend: stable"
                        },
                        color = when { trend == null -> C.Muted; trend > 0.5 -> C.Accent; trend < -0.5 -> C.Danger; else -> C.Text },
                    )
                    ProgressChart(progress.overall.map { it.label to it.value })
                    progress.weakestCategory?.let { Text("Current weak spot: ${it.title}", color = C.Warn) }
                    progress.mostImproved?.let { Text("Most improved: ${it.title}", color = C.Accent) }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Text("Mistakes per 10 km (lower is better)", style = MaterialTheme.typography.titleLarge)
                    ProgressChart(progress.eventsPer10Km.map { it.label to it.value }, maxY = 1.0, color = C.Warn)
                }
            }
            items(listOf(ScoreCategory.BRAKING, ScoreCategory.CORNERING, ScoreCategory.ACCELERATION, ScoreCategory.STABILITY, ScoreCategory.MANEUVERS, ScoreCategory.SPEED_COMPLIANCE)) { c ->
                Card(Modifier.fillMaxWidth()) {
                    Text("Trend: ${c.title}", style = MaterialTheme.typography.titleMedium)
                    ProgressChart(progress.byCategory.getValue(c).map { it.label to it.value }, height = 140.dp, color = C.Blue)
                }
            }
            item { Text("Lessons", style = MaterialTheme.typography.titleLarge) }
            if (rows.isEmpty()) item { EmptyHint("No lessons yet") }
            items(rows, key = { it.id }) { LessonRowCard(it, showStudent = false) { onLesson(it.id) } }
        }
    }
}
