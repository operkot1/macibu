package lv.macibu.telemetry.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.navigation.NavController
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.auth.Role
import lv.macibu.telemetry.ui.components.AppShell
import lv.macibu.telemetry.ui.components.NavItem

/**
 * Signed-in home: one frame (rail on tablets/head units, bottom bar on phones) with role-specific
 * sections. Detail screens (drive, report, progress of another student) open full screen on top.
 */
@Composable
fun SignedInHome(container: AppContainer, nav: NavController, onLogout: () -> Unit, initialTab: String? = null) {
    val session by container.sessions.session.collectAsState()
    val s = session ?: return
    val items = when (s.role) {
        Role.INSTRUCTOR -> listOf(
            NavItem("start", "New lesson", Icons.Outlined.PlayCircle),
            NavItem("lessons", "Lessons", Icons.Outlined.History),
            NavItem("students", "Students", Icons.Outlined.Groups),
            NavItem("guide", "Guide", Icons.AutoMirrored.Outlined.HelpOutline),
            NavItem("settings", "Settings", Icons.Outlined.Settings),
        )
        Role.ADMIN -> listOf(
            NavItem("students", "Students", Icons.Outlined.School),
            NavItem("instructors", "Instructors", Icons.Outlined.Groups),
            NavItem("cars", "Cars", Icons.Outlined.DirectionsCar),
            NavItem("lessons", "Lessons", Icons.Outlined.History),
            NavItem("stats", "Statistics", Icons.Outlined.BarChart),
            NavItem("settings", "Settings", Icons.Outlined.Settings),
        )
        Role.STUDENT -> listOf(
            NavItem("lessons", "My lessons", Icons.Outlined.History),
            NavItem("progress", "Progress", Icons.AutoMirrored.Outlined.ShowChart),
        )
    }
    var tab by rememberSaveable(s.userId) { mutableStateOf(initialTab?.takeIf { t -> items.any { it.key == t } } ?: items.first().key) }
    AppShell(items, tab, { tab = it }, s.displayName, s.role.title, onLogout) {
        when (s.role) {
            Role.INSTRUCTOR -> when (tab) {
                "start" -> InstructorStartTab(container, nav)
                "lessons" -> LessonsTab(container, nav, title = "Lessons")
                "students" -> InstructorStudentsTab(container, nav)
                "guide" -> InstructorGuideScreen()
                else -> SettingsScreen(container, onBack = null, onLogout = onLogout)
            }
            Role.ADMIN -> when (tab) {
                "students" -> AdminUsersTab(container, Role.STUDENT, nav)
                "instructors" -> AdminUsersTab(container, Role.INSTRUCTOR, nav)
                "cars" -> AdminCarsTab(container)
                "lessons" -> LessonsTab(container, nav, title = "All lessons")
                "stats" -> AdminStatsTab(container)
                else -> SettingsScreen(container, onBack = null, onLogout = onLogout)
            }
            Role.STUDENT -> when (tab) {
                "progress" -> ProgressScreen(container, s.userId, onBack = null, onLesson = { id -> nav.navigate("report/$id") })
                else -> StudentLessonsTab(container, nav)
            }
        }
    }
}
