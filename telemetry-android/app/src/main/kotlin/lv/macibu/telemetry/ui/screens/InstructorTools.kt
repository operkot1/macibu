package lv.macibu.telemetry.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.data.db.UserEntity
import lv.macibu.telemetry.ui.components.Avatar
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.ListRow
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.components.SecondaryButton
import lv.macibu.telemetry.ui.theme.C

/**
 * Instructor adds a student (assigned to themselves) or edits one of their own. Only the name is required: a walk-in
 * can be entered in seconds before the lesson; login and password are needed only if the student will sign in here.
 * [onSaved] gets the student's id.
 */
@Composable
fun StudentEditorDialog(container: AppContainer, student: UserEntity?, onSaved: (String) -> Unit, onClose: () -> Unit) {
    // Stored as one display name "First Last"; split on the first space for editing.
    var first by remember { mutableStateOf(student?.displayName?.substringBefore(' ') ?: "") }
    var last by remember { mutableStateOf(student?.displayName?.substringAfter(' ', "") ?: "") }
    var phone by remember { mutableStateOf(student?.phone ?: "") }
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    EditorDialog(
        title = if (student == null) "New student" else "Edit student",
        subtitle = if (student == null) "Added to the school's student list and assigned to you. You can start the lesson right away." else "Login: ${student.login}",
        error = error, saveLabel = "Save",
        onSave = {
            if (saving) return@EditorDialog
            saving = true
            scope.launch {
                val name = listOf(first.trim(), last.trim()).filter { it.isNotEmpty() }.joinToString(" ")
                val r = if (first.isBlank() || last.isBlank()) Result.failure(IllegalArgumentException("Enter first and last name"))
                    else runCatching { container.users.saveOwnStudent(student?.id, name, phone, login, password) }.getOrElse { Result.failure(it) }
                saving = false
                r.onSuccess { id -> container.requestSync(); onSaved(id) }.onFailure { error = it.message ?: "Could not save" }
            }
        },
        onClose = onClose,
    ) {
        FieldPair({ m -> Field(first, "First name", { first = it; error = null }, modifier = m) }, { m -> Field(last, "Last name", { last = it; error = null }, modifier = m) })
        Field(phone, "Phone (optional)", { phone = it })
        Text(
            if (student == null) "Sign-in on this unit (optional): leave empty if the student only drives. A login is generated automatically."
            else "Change sign-in on this unit (optional): leave empty to keep the current login and password.",
            style = MaterialTheme.typography.bodyMedium, color = C.Muted,
        )
        FieldPair(
            { m -> Field(login, if (student == null) "Login (optional)" else "New login", { login = it; error = null }, modifier = m) },
            { m -> Field(password, if (student == null) "Password (optional)" else "New password", { password = it; error = null }, password = true, modifier = m) },
        )
    }
}

/**
 * "Wrong student": pick who this lesson really was with — one of the instructor's students, or a new one added
 * right here. [onPicked] gets the chosen student's id.
 */
@Composable
fun ChangeStudentDialog(container: AppContainer, currentStudentId: String, onPicked: (String) -> Unit, onClose: () -> Unit) {
    val students by remember { container.users.observeMyStudents() }.collectAsState(emptyList())
    var query by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    if (adding) {
        StudentEditorDialog(container, null, onSaved = { id -> adding = false; onPicked(id) }, onClose = { adding = false })
        return
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(24.dp).widthIn(max = 600.dp).fillMaxWidth().background(C.Surface, RoundedCornerShape(24.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column {
                Text("Change student", style = MaterialTheme.typography.headlineSmall)
                Text("Who was this lesson really with? The drive and its analysis stay the same.", style = MaterialTheme.typography.bodyMedium, color = C.Muted)
            }
            if (students.size > 5) Field(query, "Search", { query = it })
            val shown = students.filter { query.isBlank() || it.displayName.contains(query.trim(), ignoreCase = true) }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.forEach { s ->
                    val current = s.id == currentStudentId
                    ListRow(
                        s.displayName, subtitle = if (current) "Currently recorded" else s.phone, selected = current,
                        leading = { Avatar(s.displayName) },
                        onClick = if (current) null else ({ onPicked(s.id) }),
                    )
                }
                if (shown.isEmpty()) Text("Nobody matches", color = C.Muted, modifier = Modifier.padding(8.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                SecondaryButton("Cancel", onClick = onClose)
                BigButton("New student", icon = Icons.Outlined.PersonAdd, onClick = { adding = true })
            }
        }
    }
}

private data class GuideSection(val icon: ImageVector, val title: String, val steps: List<String>)

private val guide = listOf(
    GuideSection(
        Icons.Outlined.PlayCircle, "Start a lesson",
        listOf(
            "Open \"New lesson\", pick the student and, if you like, the car.",
            "Tap \"Start lesson\". Allow precise location the first time — without it speed and route are rough.",
            "\"Demo drive\" plays a recorded drive: use it to show the app without driving.",
        ),
    ),
    GuideSection(
        Icons.Outlined.PersonAdd, "A student who is not in the list",
        listOf(
            "No administrator needed: tap \"New student\" on the \"New lesson\" screen (or \"Add student\" in \"Students\"), enter first and last name.",
            "The new student is selected at once — tap \"Start lesson\". They are assigned to you and appear in the school's list of all students.",
            "Login and password are optional: set them only if the student should sign in on this unit to see their lessons.",
        ),
    ),
    GuideSection(
        Icons.Outlined.Speed, "During the drive",
        listOf(
            "The screen shows speed and the g-force bubble. Harsh accelerations and brakings appear in the lanes at the bottom.",
            "Tap the lanes to open trip details: there you can set the speed limit by hand.",
            "To finish, press and hold \"Finish\" for 1.5 seconds — a short tap does nothing, so it cannot be ended by accident.",
        ),
    ),
    GuideSection(
        Icons.Outlined.SwapHoriz, "Recorded the wrong student?",
        listOf(
            "Right after the lesson, tap the student's name at the bottom of the summary and choose the right one.",
            "Later: open the lesson report and tap \"Change student\" at the top.",
            "You can move only your own lessons, and only to your own students. A walk-in can be added right in that list.",
        ),
    ),
    GuideSection(
        Icons.Outlined.Checklist, "After the lesson",
        listOf(
            "\"Detailed analytics\" opens the map, charts and every event.",
            "Mark an event \"Justified\" when the maneuver was correct (for example an emergency stop): points come back.",
            "Enter your own grade and a comment — the automatic score does not replace your judgement.",
            "\"PDF\" makes a report to send; \"Raw CSV\" exports all sensor data if something looks wrong.",
        ),
    ),
    GuideSection(
        Icons.Outlined.CloudSync, "Sync and data",
        listOf(
            "Lessons are stored on this unit first and are sent to the school server when there is internet.",
            "Settings → Cloud sync shows the last sync and any problems; \"Sync now\" sends right away. Nothing is lost offline.",
            "If the app ever closes unexpectedly, the next start offers the error text: copy it and send it to support.",
        ),
    ),
)

/** Short in-app guide for instructors: what to do in the car, step by step. */
@Composable
fun InstructorGuideScreen() {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Guide", subtitle = "How to work with the app in the car")
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (wide) {
                    guide.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            pair.forEach { GuideCard(it, Modifier.weight(1f)) }
                            if (pair.size == 1) Box(Modifier.weight(1f))
                        }
                    }
                } else guide.forEach { GuideCard(it, Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
private fun GuideCard(s: GuideSection, modifier: Modifier) {
    Card(modifier, padding = 18.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).background(C.AccentSoft, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                Icon(s.icon, null, tint = C.Accent, modifier = Modifier.size(22.dp))
            }
            Text(s.title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            s.steps.forEachIndexed { i, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${i + 1}", color = C.Accent, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.widthIn(min = 16.dp))
                    Text(step, fontSize = 16.sp, color = C.Text)
                }
            }
        }
    }
}

/** Small "edit" affordance for a student card. */
@Composable
internal fun EditIcon() = Icon(Icons.Outlined.Edit, "Edit", tint = C.Muted, modifier = Modifier.size(22.dp))
