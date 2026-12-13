package lv.macibu.telemetry.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.recording.RecordingService
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.components.SecondaryButton
import lv.macibu.telemetry.ui.theme.C

@Composable
fun InstructorHome(container: AppContainer, nav: NavController) {
    val session = container.sessions.current()
    val students by remember { container.users.observeMyStudents() }.collectAsState(emptyList())
    val cars by remember { container.cars.observeAll() }.collectAsState(emptyList())
    val lessons by remember { container.lessons.observeVisible() }.collectAsState(emptyList())
    var studentId by remember { mutableStateOf<String?>(null) }
    var carId by remember { mutableStateOf<String?>(null) }
    var pendingDemo by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current

    val permissions = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 31 && container.settings.obdAddress != null) add(Manifest.permission.BLUETOOTH_CONNECT)
    }.toTypedArray()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val sid = studentId ?: return@rememberLauncherForActivityResult
        if (!pendingDemo && res[Manifest.permission.ACCESS_FINE_LOCATION] == false) {
            message = "Без доступа к геолокации запись невозможна. Разрешите доступ в настройках Android."
            return@rememberLauncherForActivityResult
        }
        RecordingService.start(ctx, sid, session.userId, carId, pendingDemo)
        nav.navigate("drive")
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Инструктор: ${session.displayName}") { SecondaryButton("Настройки") { nav.navigate("settings") } }
        Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("1. Ученик", style = MaterialTheme.typography.titleLarge)
                Card(Modifier.fillMaxWidth().weight(1f), padding = 8.dp) {
                    if (students.isEmpty()) EmptyHint("Нет назначенных учеников. Администратор назначает учеников инструктору.")
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(students, key = { it.id }) { s ->
                            val sel = s.id == studentId
                            Text(
                                s.displayName, fontSize = 22.sp,
                                modifier = Modifier.fillMaxWidth().background(if (sel) C.Accent.copy(alpha = 0.25f) else C.Surface2, RoundedCornerShape(12.dp))
                                    .clickable { studentId = s.id }.padding(18.dp),
                            )
                        }
                    }
                }
                Text("2. Автомобиль", style = MaterialTheme.typography.titleLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(cars.filter { it.active }, key = { it.id }) { c ->
                        FilterChip(selected = carId == c.id, onClick = { carId = c.id }, label = { Text("${c.plate} ${c.model}", fontSize = 18.sp, modifier = Modifier.padding(10.dp)) })
                    }
                }
                message?.let { Text(it, color = C.Danger) }
                BigButton("Начать занятие", Modifier.fillMaxWidth(), enabled = studentId != null) { pendingDemo = false; launcher.launch(permissions) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Демо-поездка (без авто)", Modifier.weight(1f), enabled = studentId != null) { pendingDemo = true; launcher.launch(permissions) }
                    SecondaryButton("Прогресс ученика", Modifier.weight(1f), enabled = studentId != null) { nav.navigate("progress/$studentId") }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Последние занятия", style = MaterialTheme.typography.titleLarge)
                if (lessons.isEmpty()) EmptyHint("Занятий пока нет. Для проверки без автомобиля: «Демо-поездка» или Настройки → «Создать демо-историю».")
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(lessons, key = { it.id }) { l -> LessonRowCard(l) { nav.navigate("report/${l.id}") } }
                }
            }
        }
    }
}
