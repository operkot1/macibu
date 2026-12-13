package lv.macibu.telemetry.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.core.content.ContextCompat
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
        // Android 12+ ignores a FINE-only request: both must be asked together; the user may then pick "approximate".
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 31 && container.settings.obdAddress != null) add(Manifest.permission.BLUETOOTH_CONNECT)
    }.toTypedArray()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val sid = studentId ?: return@rememberLauncherForActivityResult
        if (!pendingDemo) {
            val fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (!fine && !coarse) {
                message = "Recording is impossible without location access. Allow it in Android settings."
                return@rememberLauncherForActivityResult
            }
            if (!fine) {
                // The drive screen opens right away, so a toast (not the inline message) carries the warning.
                Toast.makeText(ctx, "Approximate location only: speed and route will be less precise. Allow precise location in Android settings.", Toast.LENGTH_LONG).show()
            }
        }
        message = null
        RecordingService.start(ctx, sid, session.userId, carId, pendingDemo)
        nav.navigate("drive")
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Instructor: ${session.displayName}") { SecondaryButton("Settings") { nav.navigate("settings") } }
        Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("1. Student", style = MaterialTheme.typography.titleLarge)
                Card(Modifier.fillMaxWidth().weight(1f), padding = 8.dp) {
                    if (students.isEmpty()) EmptyHint("No students assigned. The administrator assigns students to instructors.")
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
                Text("2. Car", style = MaterialTheme.typography.titleLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(cars.filter { it.active }, key = { it.id }) { c ->
                        FilterChip(selected = carId == c.id, onClick = { carId = c.id }, label = { Text("${c.plate} ${c.model}", fontSize = 18.sp, modifier = Modifier.padding(10.dp)) })
                    }
                }
                message?.let { Text(it, color = C.Danger) }
                BigButton("Start lesson", Modifier.fillMaxWidth(), enabled = studentId != null) { pendingDemo = false; launcher.launch(permissions) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Demo drive (no car)", Modifier.weight(1f), enabled = studentId != null) { pendingDemo = true; launcher.launch(permissions) }
                    SecondaryButton("Student progress", Modifier.weight(1f), enabled = studentId != null) { nav.navigate("progress/$studentId") }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Recent lessons", style = MaterialTheme.typography.titleLarge)
                if (lessons.isEmpty()) EmptyHint("No lessons yet. To try it without a car: \"Demo drive\" or Settings → \"Create demo history\".")
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(lessons, key = { it.id }) { l -> LessonRowCard(l) { nav.navigate("report/${l.id}") } }
                }
            }
        }
    }
}
