package lv.macibu.telemetry.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.data.db.LessonRow
import lv.macibu.telemetry.data.db.LessonStatus
import lv.macibu.telemetry.ui.components.Avatar
import lv.macibu.telemetry.ui.components.DemoBadge
import lv.macibu.telemetry.ui.components.EmptyState
import lv.macibu.telemetry.ui.components.Pill
import lv.macibu.telemetry.ui.components.ScoreBadge
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.components.fmtDuration
import lv.macibu.telemetry.ui.components.plural
import lv.macibu.telemetry.ui.components.fmtKm
import lv.macibu.telemetry.ui.theme.C
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val df = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US)

/** One lesson: score, who/when, compact meta line. Recording lessons are outlined in red and not clickable. */
@Composable
fun LessonRowCard(l: LessonRow, showStudent: Boolean = true, onClick: () -> Unit) {
    val recording = l.status == LessonStatus.RECORDING
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().background(C.Surface, shape)
            .then(if (recording) Modifier.border(1.dp, C.Danger, shape) else Modifier)
            .clickable(enabled = l.status == LessonStatus.FINISHED, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScoreBadge(l.overallScore)
        if (showStudent) Avatar(l.studentName ?: "?", 40.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (showStudent) l.studentName ?: "—" else df.format(Date(l.startMs)),
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                if (l.isDemo) DemoBadge()
            }
            Text(
                listOfNotNull(
                    if (showStudent) df.format(Date(l.startMs)) else null,
                    fmtDuration(l.durationS), fmtKm(l.distanceM), plural(l.totalEvents, "event"), l.carPlate,
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium, color = C.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            l.instructorName?.let { Text("Instructor: $it", style = MaterialTheme.typography.bodySmall, color = C.Faint, maxLines = 1) }
        }
        if (recording) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(10.dp).background(C.Danger, CircleShape))
            Text("Recording", color = C.Danger, style = MaterialTheme.typography.labelLarge)
        }
        l.instructorGrade?.let { Pill("Grade $it", C.Blue) }
    }
}

/** All lessons the signed-in user may see; two columns on wide screens. */
@Composable
fun LessonsTab(container: AppContainer, nav: NavController, title: String) {
    val lessons by remember { container.lessons.observeVisible() }.collectAsState(emptyList())
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title, subtitle = if (lessons.isEmpty()) null else "${lessons.size} total")
        if (lessons.isEmpty()) {
            EmptyState(Icons.Outlined.History, "No lessons yet", "Finished lessons appear here with their score and report.")
            return@Column
        }
        LazyVerticalGrid(
            GridCells.Adaptive(520.dp), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(lessons, key = { it.id }) { l -> LessonRowCard(l, showStudent = true) { nav.navigate("report/${l.id}") } }
        }
    }
}

/** Kept for screens that still show a one-line hint. */
@Composable
fun EmptyHint(text: String) = Text(text, color = C.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
