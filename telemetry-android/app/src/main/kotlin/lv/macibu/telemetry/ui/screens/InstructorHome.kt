package lv.macibu.telemetry.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.data.db.CarEntity
import lv.macibu.telemetry.data.db.LessonRow
import lv.macibu.telemetry.data.db.LessonStatus
import lv.macibu.telemetry.data.db.UserEntity
import lv.macibu.telemetry.recording.RecordingService
import lv.macibu.telemetry.ui.components.Avatar
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.EmptyState
import lv.macibu.telemetry.ui.components.ListRow
import lv.macibu.telemetry.ui.components.ScoreBadge
import lv.macibu.telemetry.ui.components.plural
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.components.SecondaryButton
import lv.macibu.telemetry.ui.components.SectionHeader
import lv.macibu.telemetry.ui.theme.C
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val shortDate = SimpleDateFormat("d MMM", Locale.US)

/** Last finished lesson per student, from the lessons flow the screen already observes (newest first). */
private fun lastByStudent(lessons: List<LessonRow>): Map<String, LessonRow> =
    lessons.filter { it.status == LessonStatus.FINISHED }.groupBy { it.studentId }.mapValues { it.value.first() }

private fun lastLessonText(l: LessonRow?): String = l?.let { "Last lesson ${shortDate.format(Date(it.startMs))}" } ?: "No lessons yet"

/**
 * "New lesson": pick a student and a car, then start. Wide screens: students | car + actions + recent;
 * narrower screens stack everything in one scrolling column.
 */
@Composable
fun InstructorStartTab(container: AppContainer, nav: NavController) {
    val session = container.sessions.current()
    val students by remember { container.users.observeMyStudents() }.collectAsState(emptyList())
    val cars by remember { container.cars.observeAll() }.collectAsState(emptyList())
    val lessons by remember { container.lessons.observeVisible() }.collectAsState(emptyList())
    var studentId by remember { mutableStateOf<String?>(null) }
    var carId by remember { mutableStateOf<String?>(null) }
    var pendingDemo by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    if (adding) StudentEditorDialog(container, null, onSaved = { id -> adding = false; studentId = id; query = "" }, onClose = { adding = false })

    val permissions = buildList {
        // Android 12+ ignores a FINE-only request: both must be asked together; the user may then pick "approximate".
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 31 && container.settings.obdAddress != null) add(Manifest.permission.BLUETOOTH_CONNECT)
    }.toTypedArray()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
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

    val last = remember(lessons) { lastByStudent(lessons) }
    val shown = remember(students, query) { students.filter { query.isBlank() || it.displayName.contains(query.trim(), ignoreCase = true) } }
    val selected = students.firstOrNull { it.id == studentId }
    val activeCars = cars.filter { it.active }

    val studentPanel: @Composable (Modifier) -> Unit = { mod ->
        Card(mod, padding = 16.dp) {
            SectionHeader("Student", subtitle = "${students.size} assigned to you") {
                SecondaryButton("New student", icon = Icons.Outlined.PersonAdd, tint = C.Accent) { adding = true }
            }
            if (students.size > 5) {
                SearchField(query, { query = it }, Modifier.fillMaxWidth().padding(top = 12.dp))
            }
            if (students.isEmpty()) {
                EmptyState(Icons.Outlined.Groups, "No students yet", "Tap \"New student\" to add one yourself — no administrator needed.")
            } else {
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    shown.forEach { s ->
                        val l = last[s.id]
                        ListRow(
                            s.displayName, subtitle = lastLessonText(l), selected = s.id == studentId,
                            leading = { Avatar(s.displayName) },
                            trailing = { if (l?.overallScore != null) ScoreBadge(l.overallScore) },
                            onClick = { studentId = s.id },
                        )
                    }
                    if (shown.isEmpty()) Text("Nobody matches \"$query\"", color = C.Muted, modifier = Modifier.padding(8.dp))
                }
            }
        }
    }

    val actionsPanel: @Composable (Modifier) -> Unit = { mod ->
        Column(mod, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Card(Modifier.fillMaxWidth(), padding = 16.dp) {
                SectionHeader("Car", subtitle = if (activeCars.isEmpty()) "Optional — no cars added" else "Optional")
                if (activeCars.isNotEmpty()) CarPicker(activeCars, carId, { carId = if (carId == it) null else it }, Modifier.padding(top = 12.dp))
            }
            Card(Modifier.fillMaxWidth(), padding = 16.dp) {
                Text(
                    selected?.let { "Ready: ${it.displayName}" } ?: "Choose a student to start",
                    style = MaterialTheme.typography.titleLarge, color = if (selected != null) C.Text else C.Muted,
                )
                Text(
                    activeCars.firstOrNull { it.id == carId }?.let { "${it.plate} · ${it.model}" } ?: "No car selected",
                    style = MaterialTheme.typography.bodyMedium, color = C.Muted, modifier = Modifier.padding(bottom = 12.dp),
                )
                message?.let { Text(it, color = C.Danger, modifier = Modifier.padding(bottom = 8.dp)) }
                BigButton("Start lesson", Modifier.fillMaxWidth(), enabled = studentId != null, icon = Icons.Outlined.PlayArrow) {
                    pendingDemo = false; launcher.launch(permissions)
                }
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Demo drive", Modifier.weight(1f), enabled = studentId != null, icon = Icons.Outlined.Science) {
                        pendingDemo = true; launcher.launch(permissions)
                    }
                    SecondaryButton("Progress", Modifier.weight(1f), enabled = studentId != null, icon = Icons.AutoMirrored.Outlined.ShowChart) {
                        nav.navigate("progress/$studentId")
                    }
                }
            }
            Card(Modifier.fillMaxWidth(), padding = 16.dp) {
                SectionHeader("Recent lessons")
                val recent = lessons.take(3)
                if (recent.isEmpty()) {
                    EmptyState(Icons.Outlined.History, "No lessons yet", "Try it without a car: choose a student and tap \"Demo drive\".")
                } else {
                    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        recent.forEach { l ->
                            ListRow(
                                l.studentName ?: "—", subtitle = shortDate.format(Date(l.startMs)) + " · " + plural(l.totalEvents, "event"),
                                leading = { ScoreBadge(l.overallScore) },
                                onClick = if (l.status == LessonStatus.FINISHED) ({ nav.navigate("report/${l.id}") }) else null,
                            )
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("New lesson", subtitle = "Hello, ${session.displayName}")
            if (wide) {
                Row(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.weight(1.1f).fillMaxHeight().verticalScroll(rememberScrollState())) { studentPanel(Modifier.fillMaxWidth()) }
                    Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { actionsPanel(Modifier.fillMaxWidth()) }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    studentPanel(Modifier.fillMaxWidth())
                    actionsPanel(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    TextField(
        value, onChange, modifier = modifier, singleLine = true, placeholder = { Text("Search students") },
        leadingIcon = { Icon(Icons.Outlined.Search, null, tint = C.Muted) },
        shape = RoundedCornerShape(14.dp), keyboardOptions = KeyboardOptions.Default,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = C.Surface2, unfocusedContainerColor = C.Surface2,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CarPicker(cars: List<CarEntity>, selected: String?, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cars.forEach { c ->
            val sel = c.id == selected
            val shape = RoundedCornerShape(14.dp)
            Row(
                Modifier.width(200.dp).heightIn(min = 64.dp)
                    .background(if (sel) C.AccentSoft else C.Surface2, shape)
                    .then(if (sel) Modifier.border(1.dp, C.Accent, shape) else Modifier)
                    .clickable { onSelect(c.id) }.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(if (sel) Icons.Outlined.CheckCircle else Icons.Outlined.DirectionsCar, null, tint = if (sel) C.Accent else C.Muted, modifier = Modifier.size(24.dp))
                Column {
                    Text(c.plate, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(c.model, color = C.Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** The instructor's students as cards; tap opens their progress. */
@Composable
fun InstructorStudentsTab(container: AppContainer, nav: NavController) {
    val students by remember { container.users.observeMyStudents() }.collectAsState(emptyList())
    val lessons by remember { container.lessons.observeVisible() }.collectAsState(emptyList())
    val last = remember(lessons) { lastByStudent(lessons) }
    val counts = remember(lessons) { lessons.filter { it.status == LessonStatus.FINISHED }.groupingBy { it.studentId }.eachCount() }
    var editorOpen by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<UserEntity?>(null) } // null in an open editor = new student
    fun openEditor(st: UserEntity?) { editTarget = st; editorOpen = true }
    if (editorOpen) StudentEditorDialog(container, editTarget, onSaved = { editorOpen = false }, onClose = { editorOpen = false })
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Students", subtitle = "${students.size} assigned to you") {
            BigButton("Add student", icon = Icons.Outlined.PersonAdd) { openEditor(null) }
        }
        if (students.isEmpty()) {
            EmptyState(Icons.Outlined.Groups, "No students yet", "Add a student yourself — only the name is needed — or ask the administrator.")
            return@Column
        }
        LazyVerticalGrid(
            GridCells.Adaptive(300.dp), Modifier.fillMaxSize().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 8.dp, end = 8.dp, bottom = 24.dp),
        ) {
            items(students, key = { it.id }) { s ->
                val l = last[s.id]
                val n = counts[s.id] ?: 0
                Row(
                    Modifier.fillMaxWidth().background(C.Surface, RoundedCornerShape(20.dp)).clickable { nav.navigate("progress/${s.id}") }.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Avatar(s.displayName, 52.dp)
                    Column(Modifier.weight(1f)) {
                        Text(s.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            (if (n == 1) "1 lesson" else "$n lessons") + (l?.let { " · ${shortDate.format(Date(it.startMs))}" } ?: ""),
                            style = MaterialTheme.typography.bodyMedium, color = C.Muted, maxLines = 1,
                        )
                    }
                    ScoreBadge(l?.overallScore)
                    androidx.compose.material3.IconButton(onClick = { openEditor(s) }, modifier = Modifier.size(48.dp)) { EditIcon() }
                }
            }
        }
    }
}
