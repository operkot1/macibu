package lv.macibu.telemetry.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.model.TripReport
import lv.macibu.telemetry.data.repo.AppJson
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.EmptyState
import lv.macibu.telemetry.ui.components.ScoreCircle
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.components.SectionHeader
import lv.macibu.telemetry.ui.theme.C
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val heroDate = SimpleDateFormat("d MMM yyyy", Locale.US)

/**
 * Student's own lessons: last result with the instructor's comment and recommendations, which mistakes
 * repeat most often, then every lesson. Wide screens: summary | lessons side by side.
 */
@Composable
fun StudentLessonsTab(container: AppContainer, nav: NavController) {
    val session = container.sessions.current()
    val rows by remember { container.lessons.observeVisible() }.collectAsState(emptyList())
    val finished by remember { container.lessons.observeFinishedForStudent(session.userId) }.collectAsState(emptyList())
    var lastReport by remember { mutableStateOf<TripReport?>(null) }
    var mistakes by remember { mutableStateOf<List<Pair<String, Int>>>(emptyList()) }
    LaunchedEffect(finished) {
        // Decoding every report is not free: off the main thread, once per change of the list.
        withContext(Dispatchers.Default) {
            val reports = finished.mapNotNull { it.reportJson?.let { j -> runCatching { AppJson.decodeFromString<TripReport>(j) }.getOrNull() } }
            lastReport = finished.lastOrNull()?.reportJson?.let { j -> runCatching { AppJson.decodeFromString<TripReport>(j) }.getOrNull() }
            mistakes = reports.flatMap { it.events }.groupingBy { it.type.title }.eachCount().entries
                .sortedByDescending { it.value }.map { it.key to it.value }
        }
    }
    val last = finished.lastOrNull()

    val summary: @Composable (Modifier) -> Unit = { mod ->
        Column(mod, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (last != null) Card(Modifier.fillMaxWidth(), padding = 20.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    ScoreCircle(last.overallScore, 104.dp)
                    Column(Modifier.weight(1f)) {
                        Text("Last lesson", style = MaterialTheme.typography.labelMedium, color = C.Muted)
                        Text(heroDate.format(Date(last.startMs)), style = MaterialTheme.typography.headlineSmall)
                        last.instructorComment?.takeIf { it.isNotBlank() }?.let {
                            Text("“$it”", style = MaterialTheme.typography.bodyMedium, color = C.Text, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
                val recs = lastReport?.recommendations.orEmpty()
                if (recs.isNotEmpty()) {
                    Text("For the next lesson", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 6.dp))
                    recs.forEach { r ->
                        Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.padding(top = 9.dp).width(6.dp).height(6.dp).background(C.Accent, RoundedCornerShape(3.dp)))
                            Text(r, style = MaterialTheme.typography.bodyMedium, color = C.Muted)
                        }
                    }
                }
            }
            if (finished.isNotEmpty()) Card(Modifier.fillMaxWidth(), padding = 20.dp) {
                SectionHeader("Recurring mistakes", subtitle = "Across all your lessons")
                if (mistakes.isEmpty()) {
                    EmptyState(Icons.Outlined.TaskAlt, "No mistakes recorded")
                } else {
                    val max = mistakes.first().second.coerceAtLeast(1)
                    Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        mistakes.take(6).forEach { (title, n) -> MistakeBar(title, n, n.toFloat() / max) }
                    }
                }
            }
        }
    }

    val lessonsList: @Composable (Modifier) -> Unit = { mod ->
        Column(mod, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader("All lessons", subtitle = if (rows.isEmpty()) null else "${rows.size} total")
            if (rows.isEmpty()) EmptyState(Icons.Outlined.History, "No lessons yet", "Your lessons appear here after the instructor finishes them.")
            rows.forEach { l -> LessonRowCard(l, showStudent = false) { nav.navigate("report/${l.id}") } }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("My lessons", subtitle = session.displayName)
            if (wide) {
                Row(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) { summary(Modifier.fillMaxWidth()) }
                    Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) { lessonsList(Modifier.fillMaxWidth()) }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    summary(Modifier.fillMaxWidth())
                    lessonsList(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun MistakeBar(title: String, count: Int, fraction: Float) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("$count×", style = MaterialTheme.typography.titleSmall, color = C.Muted)
        }
        Box(Modifier.fillMaxWidth().height(6.dp).background(C.Surface2, RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0.04f, 1f)).height(6.dp).background(C.Warn, RoundedCornerShape(3.dp)))
        }
    }
}
