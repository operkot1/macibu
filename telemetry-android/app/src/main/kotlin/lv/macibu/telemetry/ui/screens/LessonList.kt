package lv.macibu.telemetry.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lv.macibu.telemetry.data.db.LessonRow
import lv.macibu.telemetry.data.db.LessonStatus
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.DemoBadge
import lv.macibu.telemetry.ui.components.ScoreCircle
import lv.macibu.telemetry.ui.components.fmtDuration
import lv.macibu.telemetry.ui.components.fmtKm
import lv.macibu.telemetry.ui.theme.C
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val df = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

@Composable
fun LessonRowCard(l: LessonRow, showStudent: Boolean = true, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(enabled = l.status == LessonStatus.FINISHED, onClick = onClick), padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScoreCircle(l.overallScore, 60.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (showStudent) l.studentName ?: "—" else df.format(Date(l.startMs)), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    if (l.isDemo) { Spacer(Modifier.width(8.dp)); DemoBadge() }
                }
                Text(
                    (if (showStudent) df.format(Date(l.startMs)) + " · " else "") +
                        "${fmtDuration(l.durationS)} · ${fmtKm(l.distanceM)} · событий ${l.totalEvents}" +
                        (l.carPlate?.let { " · $it" } ?: "") + (l.instructorName?.let { " · инстр. $it" } ?: ""),
                    color = C.Muted, fontSize = 15.sp,
                )
                if (l.status == LessonStatus.RECORDING) Text("Идёт запись", color = C.Danger)
                l.instructorGrade?.let { Text("Оценка инструктора: $it", color = C.Blue, fontSize = 15.sp) }
            }
        }
    }
}

@Composable
fun EmptyHint(text: String) = Text(text, color = C.Muted, modifier = Modifier.padding(16.dp))
