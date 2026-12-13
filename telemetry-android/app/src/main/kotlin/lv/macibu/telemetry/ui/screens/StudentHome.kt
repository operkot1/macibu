package lv.macibu.telemetry.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.model.TripReport
import lv.macibu.telemetry.data.repo.AppJson
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.components.SecondaryButton
import lv.macibu.telemetry.ui.theme.C

@Composable
fun StudentHome(container: AppContainer, nav: NavController) {
    val session = container.sessions.current()
    val rows by remember { container.lessons.observeVisible() }.collectAsState(emptyList())
    val finished by remember { container.lessons.observeFinishedForStudent(session.userId) }.collectAsState(emptyList())
    var lastReport by remember { mutableStateOf<TripReport?>(null) }
    LaunchedEffect(finished) { lastReport = finished.lastOrNull()?.reportJson?.let { AppJson.decodeFromString<TripReport>(it) } }
    val last = finished.lastOrNull()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Мои занятия: ${session.displayName}") { SecondaryButton("Выйти") { container.sessions.logout(); nav.navigate("login") { popUpTo(0) } } }
        LazyColumn(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { BigButton("Мой прогресс", Modifier.fillMaxWidth()) { nav.navigate("progress/${session.userId}") } }
            if (last != null) item {
                Card(Modifier.fillMaxWidth()) {
                    Text("Рекомендации после последнего занятия", style = MaterialTheme.typography.titleLarge)
                    last.instructorComment?.let { Text("Инструктор: $it", color = C.Blue) }
                    lastReport?.recommendations?.forEach { Text("• $it", modifier = Modifier.padding(vertical = 3.dp)) }
                }
            }
            if (finished.isNotEmpty()) item {
                Card(Modifier.fillMaxWidth()) {
                    Text("История ошибок", style = MaterialTheme.typography.titleLarge)
                    val counts = finished.mapNotNull { it.reportJson?.let { j -> AppJson.decodeFromString<TripReport>(j) } }
                        .flatMap { r -> r.events }.groupingBy { it.type.titleRu }.eachCount().entries.sortedByDescending { it.value }
                    if (counts.isEmpty()) Text("Ошибок не зафиксировано", color = C.Accent)
                    counts.forEach { Text("${it.key}: ${it.value}") }
                }
            }
            item { Text("Все занятия", style = MaterialTheme.typography.titleLarge) }
            if (rows.isEmpty()) item { EmptyHint("Занятий пока нет") }
            items(rows, key = { it.id }) { l -> LessonRowCard(l, showStudent = false) { nav.navigate("report/${l.id}") } }
        }
    }
}
