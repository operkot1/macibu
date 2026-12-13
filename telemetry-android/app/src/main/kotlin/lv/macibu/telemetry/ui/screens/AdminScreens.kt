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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.auth.Role
import lv.macibu.telemetry.core.model.ScoreCategory
import lv.macibu.telemetry.core.progress.LessonSummary
import lv.macibu.telemetry.data.db.CarEntity
import lv.macibu.telemetry.data.db.UserEntity
import lv.macibu.telemetry.data.repo.AppJson
import lv.macibu.telemetry.ui.components.Avatar
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.EmptyState
import lv.macibu.telemetry.ui.components.KpiTile
import lv.macibu.telemetry.ui.components.ListRow
import lv.macibu.telemetry.ui.components.Pill
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.components.SecondaryButton
import lv.macibu.telemetry.ui.components.SectionHeader
import lv.macibu.telemetry.ui.components.fmtKm
import lv.macibu.telemetry.ui.theme.C
import java.util.Locale

// ---------------------------------------------------------------- Users

/** Students or instructors of the school: search, list (2 columns on wide screens), add / edit dialog. */
@Composable
fun AdminUsersTab(container: AppContainer, role: Role, nav: NavController) {
    val users by remember(role) { container.users.observeRole(role) }.collectAsState(emptyList())
    val instructors by remember { container.users.observeRole(Role.INSTRUCTOR) }.collectAsState(emptyList())
    var editing by remember { mutableStateOf<UserEntity?>(null) }
    var creating by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val isStudent = role == Role.STUDENT
    val noun = if (isStudent) "student" else "instructor"
    val filtered = users.filter { q -> query.isBlank() || q.displayName.contains(query, true) || q.login.contains(query, true) || (q.phone ?: "").contains(query) }
    val activeCount = users.count { it.active }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            if (isStudent) "Students" else "Instructors",
            subtitle = "$activeCount active" + if (users.size != activeCount) " · ${users.size - activeCount} disabled" else "",
        ) { BigButton("Add $noun", icon = Icons.Outlined.PersonAdd) { creating = true } }
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            val columns = if (maxWidth >= 840.dp) 2 else 1
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (users.isNotEmpty()) SearchField(query, "Search by name, login or phone") { query = it }
                when {
                    users.isEmpty() -> EmptyState(
                        if (isStudent) Icons.Outlined.School else Icons.Outlined.Groups,
                        if (isStudent) "No students yet" else "No instructors yet",
                        if (isStudent) "Add students and assign each one to an instructor. Instructors see their students on the head unit."
                        else "Add instructors so they can sign in on the head unit and record lessons.",
                    ) { BigButton("Add $noun", icon = Icons.Outlined.PersonAdd) { creating = true } }
                    filtered.isEmpty() -> EmptyState(Icons.Outlined.Search, "Nothing found", "No $noun matches \"$query\".")
                    else -> LazyVerticalGrid(
                        GridCells.Fixed(columns), Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        items(filtered, key = { it.id }) { u ->
                            val instructorName = u.instructorId?.let { iid -> instructors.firstOrNull { it.id == iid }?.displayName }
                            val subtitle = listOfNotNull(
                                u.login,
                                if (isStudent) (instructorName?.let { "instructor $it" } ?: "no instructor") else null,
                                u.phone?.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            ListRow(
                                u.displayName, subtitle = subtitle,
                                leading = { Avatar(u.displayName) },
                                trailing = {
                                    if (!u.active) Pill("Disabled", C.Faint)
                                    else if (isStudent && u.instructorId == null) Pill("Unassigned", C.Warn)
                                    if (isStudent) SecondaryButton("Progress") { nav.navigate("progress/${u.id}") }
                                },
                                onClick = { editing = u },
                            )
                        }
                    }
                }
            }
        }
    }
    if (creating || editing != null) {
        UserDialog(container, role, editing, instructors) { creating = false; editing = null }
    }
}

@Composable
private fun SearchField(value: String, placeholder: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, singleLine = true, modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
        placeholder = { Text(placeholder, color = C.Faint) },
        leadingIcon = { Icon(Icons.Outlined.Search, null, tint = C.Muted) },
        shape = RoundedCornerShape(14.dp), textStyle = MaterialTheme.typography.bodyLarge,
    )
}

/** Wide dialog shell shared by the user and car editors: title, scrollable body, Save / Cancel. */
@Composable
internal fun EditorDialog(
    title: String, subtitle: String?, error: String?, saveLabel: String = "Save",
    onSave: () -> Unit, onClose: () -> Unit, content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(24.dp).widthIn(max = 600.dp).fillMaxWidth().background(C.Surface, RoundedCornerShape(24.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = C.Muted)
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                content()
            }
            if (error != null) Text(error, color = C.Danger, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                SecondaryButton("Cancel", onClick = onClose)
                BigButton(saveLabel, icon = Icons.Outlined.Check, onClick = onSave)
            }
        }
    }
}

/** Two fields side by side when the dialog is wide enough, stacked otherwise. */
@Composable
internal fun FieldPair(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 460.dp) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            first(Modifier.weight(1f)); second(Modifier.weight(1f))
        } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            first(Modifier.fillMaxWidth()); second(Modifier.fillMaxWidth())
        }
    }
}

/** Labelled on/off row (replaces bare checkboxes). */
@Composable
private fun ToggleRow(title: String, description: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(C.Surface2, RoundedCornerShape(14.dp)).clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (description != null) Text(description, style = MaterialTheme.typography.bodySmall, color = C.Muted)
        }
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = C.Accent, checkedThumbColor = C.AccentInk))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserDialog(container: AppContainer, role: Role, user: UserEntity?, instructors: List<UserEntity>, onClose: () -> Unit) {
    var name by remember { mutableStateOf(user?.displayName ?: "") }
    var login by remember { mutableStateOf(user?.login ?: "") }
    var phone by remember { mutableStateOf(user?.phone ?: "") }
    var password by remember { mutableStateOf("") }
    var instructorId by remember { mutableStateOf(user?.instructorId) }
    var active by remember { mutableStateOf(user?.active ?: true) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    EditorDialog(
        title = if (user == null) "New ${role.title.lowercase()}" else user.displayName,
        subtitle = if (user == null) "Login and password are used to sign in on the head unit" else "Login ${user.login}",
        error = error,
        onSave = {
            scope.launch {
                error = container.users.save(user?.id, login, name, role, password.ifBlank { null }, instructorId, phone, active)
                if (error == null) onClose()
            }
        },
        onClose = onClose,
    ) {
        Field(name, "Full name", { name = it })
        FieldPair({ m -> Field(login, "Login", { login = it }, modifier = m) }, { m -> Field(phone, "Phone (optional)", { phone = it }, modifier = m) })
        Field(password, if (user == null) "Password (≥ 8 characters, letters and digits)" else "New password (empty — keep current)", { password = it }, password = true)
        if (role == Role.STUDENT) {
            Text("Instructor", style = MaterialTheme.typography.titleSmall, color = C.Muted)
            val active = instructors.filter { it.active }
            if (active.isEmpty()) Text("No active instructors yet — add one on the Instructors page.", color = C.Warn, style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                active.forEach { i -> ChoiceChip(i.displayName, selected = instructorId == i.id, avatar = true) { instructorId = i.id } }
            }
        }
        ToggleRow("Active", "Disabled accounts cannot sign in; their lessons stay", active) { active = it }
    }
}

/** Selectable chip with optional avatar; selected = accent outline + tint. */
@Composable
private fun ChoiceChip(label: String, selected: Boolean, avatar: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.background(if (selected) C.AccentSoft else C.Surface2, shape)
            .then(if (selected) Modifier.border(1.dp, C.Accent, shape) else Modifier)
            .clickable(onClick = onClick).padding(start = if (avatar) 6.dp else 14.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (avatar) Avatar(label, 30.dp)
        Text(label, style = MaterialTheme.typography.titleSmall, color = if (selected) C.Text else C.Muted)
        if (selected) Icon(Icons.Outlined.Check, null, tint = C.Accent, modifier = Modifier.size(18.dp))
    }
}

// ---------------------------------------------------------------- Cars

/** School fleet as a grid of plate cards; tap to edit. */
@Composable
fun AdminCarsTab(container: AppContainer) {
    val cars by remember { container.cars.observeAll() }.collectAsState(emptyList())
    var editing by remember { mutableStateOf<CarEntity?>(null) }
    var creating by remember { mutableStateOf(false) }
    val inUse = cars.count { it.active }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Cars", subtitle = "$inUse in use" + if (cars.size != inUse) " · ${cars.size - inUse} retired" else "") {
            BigButton("Add car", icon = Icons.Outlined.Add) { creating = true }
        }
        if (cars.isEmpty()) {
            EmptyState(Icons.Outlined.DirectionsCar, "No cars yet", "Add the school's cars. Sensor calibration and lesson statistics are kept per car.") {
                BigButton("Add car", icon = Icons.Outlined.Add) { creating = true }
            }
        } else {
            LazyVerticalGrid(
                GridCells.Adaptive(260.dp), Modifier.fillMaxSize().padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(cars, key = { it.id }) { c -> CarCard(c) { editing = c } }
            }
        }
    }
    if (creating || editing != null) CarDialog(container, editing) { creating = false; editing = null }
}

@Composable
private fun CarCard(c: CarEntity, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(C.Surface, RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(C.Surface2, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.DirectionsCar, null, tint = if (c.active) C.Accent else C.Faint)
            }
            Spacer(Modifier.weight(1f))
            Pill(if (c.active) "In use" else "Retired", if (c.active) C.Accent else C.Faint)
        }
        // Plate styled like a number plate: the thing instructors recognise the car by.
        Text(
            c.plate.uppercase(Locale.ROOT), fontSize = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp, maxLines = 1,
            color = if (c.active) C.Text else C.Muted,
            modifier = Modifier.background(C.Surface2, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 4.dp),
        )
        Column {
            Text(c.model.ifBlank { "Model not set" }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (c.transmission == "auto") "Automatic transmission" else "Manual transmission", style = MaterialTheme.typography.bodyMedium, color = C.Muted)
        }
    }
}

@Composable
private fun CarDialog(container: AppContainer, c: CarEntity?, onClose: () -> Unit) {
    var plate by remember { mutableStateOf(c?.plate ?: "") }
    var model by remember { mutableStateOf(c?.model ?: "") }
    var auto by remember { mutableStateOf(c?.transmission == "auto") }
    var active by remember { mutableStateOf(c?.active ?: true) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    EditorDialog(
        title = if (c == null) "New car" else c.plate,
        subtitle = if (c == null) "The plate is shown to instructors when they start a lesson" else c.model,
        error = error,
        onSave = { scope.launch { error = container.cars.save(c?.id, plate, model, if (auto) "auto" else "manual", active); if (error == null) onClose() } },
        onClose = onClose,
    ) {
        FieldPair({ m -> Field(plate, "Plate", { plate = it }, modifier = m) }, { m -> Field(model, "Model", { model = it }, modifier = m) })
        Text("Transmission", style = MaterialTheme.typography.titleSmall, color = C.Muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceChip("Manual", selected = !auto) { auto = false }
            ChoiceChip("Automatic", selected = auto) { auto = true }
        }
        ToggleRow("In use", "Retired cars are hidden when starting a lesson; their history stays", active) { active = it }
    }
}

// ---------------------------------------------------------------- Statistics

/** School-wide statistics; also the base for instructor analytics and fleet statistics. */
@Composable
fun AdminStatsTab(container: AppContainer) {
    val lessons by remember { container.lessons.observeAllFinished() }.collectAsState(emptyList())
    val users by remember { container.users.observeAll() }.collectAsState(emptyList())
    val cars by remember { container.cars.observeAll() }.collectAsState(emptyList())
    val real = lessons.filter { !it.isDemo }
    var includeDemo by remember { mutableStateOf(false) }
    val set = if (includeDemo) lessons else real
    val summaries = set.mapNotNull { l -> l.summaryJson?.let { AppJson.decodeFromString<LessonSummary>(it) }?.let { l to it } }
    val avgScore = summaries.mapNotNull { it.second.overallScore }.takeIf { it.isNotEmpty() }?.average()
    val km = set.sumOf { it.distanceM }
    val mistakesPer10 = km.takeIf { it > 500 }?.let { set.sumOf { l -> l.totalEvents } / (it / 10_000) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Statistics", subtitle = "${set.size} finished lessons" + if (includeDemo) " (including demo)" else "") {
            Row(
                Modifier.background(C.Surface2, RoundedCornerShape(50)).clickable { includeDemo = !includeDemo }.padding(start = 4.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { Checkbox(includeDemo, { includeDemo = it }); Text("Include demo data", style = MaterialTheme.typography.titleSmall) }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 840.dp
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val tiles: List<@Composable (Modifier) -> Unit> = listOf(
                    { m -> KpiTile("Lessons", set.size.toString(), m, icon = Icons.Outlined.Route) },
                    { m -> KpiTile("Distance", "%.0f".format(Locale.US, km / 1000), m, unit = "km", icon = Icons.Outlined.Speed) },
                    { m -> KpiTile("Driving hours", "%.1f".format(Locale.US, set.sumOf { it.durationS } / 3600.0), m, unit = "h", icon = Icons.Outlined.Timer) },
                    { m -> KpiTile("Average score", avgScore?.let { "%.0f".format(Locale.US, it) } ?: "—", m, valueColor = C.score(avgScore?.toInt()), icon = Icons.Outlined.BarChart) },
                    { m -> KpiTile("Mistakes / 10 km", mistakesPer10?.let { "%.1f".format(Locale.US, it) } ?: "—", m, hint = "lower is better", icon = Icons.Outlined.WarningAmber) },
                    { m -> KpiTile("Active students", users.count { it.role == Role.STUDENT.name && it.active }.toString(), m, icon = Icons.Outlined.School) },
                )
                val perRow = if (wide) 6 else 3
                tiles.chunked(perRow).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { it(Modifier.weight(1f)) }
                        repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                if (set.isEmpty()) {
                    Card(Modifier.fillMaxWidth()) {
                        EmptyState(Icons.Outlined.BarChart, "No finished lessons yet", "Statistics appear after the first lessons. Tick \"Include demo data\" to preview with demo lessons.")
                    }
                    return@Column
                }
                val instructorsCard: @Composable (Modifier) -> Unit = { m ->
                    val groups = set.groupBy { it.instructorId }.entries.sortedByDescending { it.value.size }
                    val maxN = groups.maxOfOrNull { it.value.size } ?: 1
                    Card(m) {
                        SectionHeader("Instructors", subtitle = "Lessons and average student score")
                        Spacer(Modifier.height(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            groups.forEach { (iid, ls) ->
                                val avg = ls.mapNotNull { it.overallScore }.takeIf { it.isNotEmpty() }?.average()
                                val name = users.firstOrNull { it.id == iid }?.displayName ?: "—"
                                BarRow(
                                    leading = { Avatar(name, 36.dp) }, title = name,
                                    detail = "${ls.size} lessons · ${fmtKm(ls.sumOf { it.distanceM })}",
                                    fraction = ls.size / maxN.toFloat(), barColor = C.Blue,
                                    value = avg?.let { "%.0f".format(Locale.US, it) } ?: "—", valueColor = C.score(avg?.toInt()),
                                )
                            }
                        }
                    }
                }
                val fleetCard: @Composable (Modifier) -> Unit = { m ->
                    val groups = set.groupBy { it.carId }.entries.sortedByDescending { it.value.sumOf { l -> l.distanceM } }
                    val maxKm = groups.maxOfOrNull { it.value.sumOf { l -> l.distanceM } }?.takeIf { it > 0 } ?: 1.0
                    Card(m) {
                        SectionHeader("Fleet", subtitle = "Distance and hours per car")
                        Spacer(Modifier.height(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            groups.forEach { (cid, ls) ->
                                val dist = ls.sumOf { it.distanceM }
                                BarRow(
                                    leading = {
                                        Box(Modifier.size(36.dp).background(C.Surface2, CircleShape), contentAlignment = Alignment.Center) {
                                            Icon(Icons.Outlined.DirectionsCar, null, tint = C.Muted, modifier = Modifier.size(20.dp))
                                        }
                                    },
                                    title = cars.firstOrNull { it.id == cid }?.plate ?: "No car",
                                    detail = "${ls.size} lessons · ${"%.1f".format(Locale.US, ls.sumOf { it.durationS } / 3600.0)} h",
                                    fraction = (dist / maxKm).toFloat(), barColor = C.Accent, value = fmtKm(dist), valueColor = C.Text,
                                )
                            }
                        }
                    }
                }
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { instructorsCard(Modifier.weight(1f)); fleetCard(Modifier.weight(1f)) }
                else { instructorsCard(Modifier.fillMaxWidth()); fleetCard(Modifier.fillMaxWidth()) }

                Card(Modifier.fillMaxWidth()) {
                    SectionHeader("School-wide skills", subtitle = "Average category score — the weakest skills need more practice")
                    Spacer(Modifier.height(12.dp))
                    val rows = ScoreCategory.entries.map { c -> c to summaries.mapNotNull { it.second.categoryScores[c] } }
                        .sortedBy { (_, v) -> if (v.isEmpty()) Double.MAX_VALUE else v.average() }
                    val half = (rows.size + 1) / 2
                    val cols = if (wide) listOf(rows.take(half), rows.drop(half)) else listOf(rows)
                    Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                        cols.forEach { col ->
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                col.forEach { (c, vals) ->
                                    val avg = vals.takeIf { it.isNotEmpty() }?.average()
                                    BarRow(
                                        leading = null, title = c.title,
                                        detail = if (vals.isEmpty()) "no data" else "${vals.size} lessons",
                                        fraction = ((avg ?: 0.0) / 100).toFloat(), barColor = C.score(avg?.toInt()),
                                        value = avg?.let { "%.0f".format(Locale.US, it) } ?: "—", valueColor = C.score(avg?.toInt()),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Name + detail, horizontal bar, value on the right. */
@Composable
private fun BarRow(
    leading: (@Composable () -> Unit)?, title: String, detail: String, fraction: Float, barColor: Color, value: String, valueColor: Color,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        leading?.invoke()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                Text(detail, style = MaterialTheme.typography.bodySmall, color = C.Faint, maxLines = 1)
            }
            Box(Modifier.fillMaxWidth().height(8.dp).background(C.Surface2, RoundedCornerShape(50))) {
                Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(8.dp).background(barColor, RoundedCornerShape(50)))
            }
        }
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = valueColor, modifier = Modifier.widthIn(min = 44.dp))
    }
}
