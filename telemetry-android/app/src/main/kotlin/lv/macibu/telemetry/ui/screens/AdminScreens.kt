package lv.macibu.telemetry.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.auth.Role
import lv.macibu.telemetry.core.model.ScoreCategory
import lv.macibu.telemetry.core.progress.LessonSummary
import lv.macibu.telemetry.data.db.CarEntity
import lv.macibu.telemetry.data.db.UserEntity
import lv.macibu.telemetry.data.repo.AppJson
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.components.SecondaryButton
import lv.macibu.telemetry.ui.components.Stat
import lv.macibu.telemetry.ui.components.fmtKm
import lv.macibu.telemetry.ui.theme.C

@Composable
fun AdminHome(container: AppContainer, nav: NavController) {
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Ученики", "Инструкторы", "Автомобили", "Статистика", "Занятия")
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Администратор: ${container.sessions.current().displayName}") { SecondaryButton("Настройки") { nav.navigate("settings") } }
        TabRow(selectedTabIndex = tab) {
            tabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t, fontSize = 18.sp) }) }
        }
        Column(Modifier.padding(16.dp)) {
            when (tab) {
                0 -> UsersTab(container, Role.STUDENT, nav)
                1 -> UsersTab(container, Role.INSTRUCTOR, nav)
                2 -> CarsTab(container)
                3 -> StatsTab(container)
                4 -> {
                    val lessons by remember { container.lessons.observeVisible() }.collectAsState(emptyList())
                    if (lessons.isEmpty()) EmptyHint("Занятий пока нет")
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(lessons, key = { it.id }) { l -> LessonRowCard(l) { nav.navigate("report/${l.id}") } }
                    }
                }
            }
        }
    }
}

@Composable
private fun UsersTab(container: AppContainer, role: Role, nav: NavController) {
    val users by remember(role) { container.users.observeRole(role) }.collectAsState(emptyList())
    val instructors by remember { container.users.observeRole(Role.INSTRUCTOR) }.collectAsState(emptyList())
    var editing by remember { mutableStateOf<UserEntity?>(null) }
    var creating by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BigButton(if (role == Role.STUDENT) "Добавить ученика" else "Добавить инструктора", Modifier.fillMaxWidth()) { creating = true }
        if (users.isEmpty()) EmptyHint("Список пуст")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(users, key = { it.id }) { u ->
                Card(Modifier.fillMaxWidth().clickable { editing = u }, padding = 14.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(u.displayName + if (!u.active) " (отключён)" else "", fontSize = 20.sp, color = if (u.active) C.Text else C.Muted)
                            Text("логин: ${u.login}" + (u.instructorId?.let { iid -> " · инструктор: ${instructors.firstOrNull { it.id == iid }?.displayName ?: "—"}" } ?: ""), color = C.Muted)
                        }
                        if (role == Role.STUDENT) SecondaryButton("Прогресс") { nav.navigate("progress/${u.id}") }
                    }
                }
            }
        }
    }
    if (creating || editing != null) {
        UserDialog(container, role, editing, instructors) { creating = false; editing = null }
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
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (user == null) "Новый: ${role.titleRu.lowercase()}" else user.displayName) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(name, "Имя и фамилия", { name = it })
                Field(login, "Логин", { login = it })
                Field(phone, "Телефон (необязательно)", { phone = it })
                Field(password, if (user == null) "Пароль" else "Новый пароль (пусто — не менять)", { password = it }, password = true)
                if (role == Role.STUDENT) {
                    Text("Инструктор:")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        instructors.filter { it.active }.forEach { i -> FilterChip(instructorId == i.id, { instructorId = i.id }, label = { Text(i.displayName) }) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(active, { active = it }); Text("Активен") }
                error?.let { Text(it, color = C.Danger) }
            }
        },
        confirmButton = {
            TextButton({
                scope.launch {
                    error = container.users.save(user?.id, login, name, role, password.ifBlank { null }, instructorId, phone, active)
                    if (error == null) onClose()
                }
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClose) { Text("Отмена") } },
    )
}

@Composable
private fun CarsTab(container: AppContainer) {
    val cars by remember { container.cars.observeAll() }.collectAsState(emptyList())
    var editing by remember { mutableStateOf<CarEntity?>(null) }
    var creating by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BigButton("Добавить автомобиль", Modifier.fillMaxWidth()) { creating = true }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(cars, key = { it.id }) { c ->
                Card(Modifier.fillMaxWidth().clickable { editing = c }, padding = 14.dp) {
                    Text("${c.plate} · ${c.model}" + if (!c.active) " (не используется)" else "", fontSize = 20.sp)
                    Text(if (c.transmission == "auto") "Автомат" else "Механика", color = C.Muted)
                }
            }
        }
    }
    if (creating || editing != null) {
        val c = editing
        var plate by remember { mutableStateOf(c?.plate ?: "") }
        var model by remember { mutableStateOf(c?.model ?: "") }
        var auto by remember { mutableStateOf(c?.transmission == "auto") }
        var active by remember { mutableStateOf(c?.active ?: true) }
        var error by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        val close = { creating = false; editing = null }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(if (c == null) "Новый автомобиль" else c.plate) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(plate, "Госномер", { plate = it })
                    Field(model, "Модель", { model = it })
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(auto, { auto = it }); Text("Автоматическая КПП") }
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(active, { active = it }); Text("Используется") }
                    error?.let { Text(it, color = C.Danger) }
                }
            },
            confirmButton = { TextButton({ scope.launch { error = container.cars.save(c?.id, plate, model, if (auto) "auto" else "manual", active); if (error == null) close() } }) { Text("Сохранить") } },
            dismissButton = { TextButton(close) { Text("Отмена") } },
        )
    }
}

/** School-wide statistics; also the base for instructor analytics and fleet statistics. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatsTab(container: AppContainer) {
    val lessons by remember { container.lessons.observeAllFinished() }.collectAsState(emptyList())
    val users by remember { container.users.observeAll() }.collectAsState(emptyList())
    val cars by remember { container.cars.observeAll() }.collectAsState(emptyList())
    val real = lessons.filter { !it.isDemo }
    var includeDemo by remember { mutableStateOf(false) }
    val set = if (includeDemo) lessons else real
    val summaries = set.mapNotNull { l -> l.summaryJson?.let { AppJson.decodeFromString<LessonSummary>(it) }?.let { l to it } }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(includeDemo, { includeDemo = it }); Text("Учитывать демо-данные") }
        Card(Modifier.fillMaxWidth()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                Stat("Занятий", set.size.toString())
                Stat("Пройдено", fmtKm(set.sumOf { it.distanceM }))
                Stat("Часов вождения", "%.1f".format(set.sumOf { it.durationS } / 3600.0))
                Stat("Средняя оценка", summaries.mapNotNull { it.second.overallScore }.takeIf { it.isNotEmpty() }?.average()?.let { "%.0f".format(it) } ?: "—")
                Stat("Ошибок на 10 км", set.sumOf { it.distanceM }.takeIf { it > 500 }?.let { "%.1f".format(set.sumOf { l -> l.totalEvents } / (it / 10_000)) } ?: "—")
                Stat("Учеников", users.count { it.role == Role.STUDENT.name && it.active }.toString())
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Text("Инструкторы", style = MaterialTheme.typography.titleLarge)
            set.groupBy { it.instructorId }.forEach { (iid, ls) ->
                val avg = ls.mapNotNull { it.overallScore }.takeIf { it.isNotEmpty() }?.average()
                Text("${users.firstOrNull { it.id == iid }?.displayName ?: "—"}: занятий ${ls.size}, ${fmtKm(ls.sumOf { it.distanceM })}, средняя оценка учеников ${avg?.let { "%.0f".format(it) } ?: "—"}")
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Text("Автопарк", style = MaterialTheme.typography.titleLarge)
            set.groupBy { it.carId }.forEach { (cid, ls) ->
                Text("${cars.firstOrNull { it.id == cid }?.plate ?: "без авто"}: занятий ${ls.size}, ${fmtKm(ls.sumOf { it.distanceM })}, ${"%.1f".format(ls.sumOf { it.durationS } / 3600.0)} ч")
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Text("Проблемные навыки по школе (средняя оценка категории)", style = MaterialTheme.typography.titleLarge)
            ScoreCategory.entries.forEach { c ->
                val vals = summaries.mapNotNull { it.second.categoryScores[c] }
                Text("${c.titleRu}: ${if (vals.isEmpty()) "нет данных" else "%.0f (по %d занятиям)".format(vals.average(), vals.size)}")
            }
        }
    }
}
