package lv.macibu.telemetry

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import lv.macibu.telemetry.recording.LiveBus
import lv.macibu.telemetry.recording.RecStatus
import lv.macibu.telemetry.recording.RecordingService
import lv.macibu.telemetry.ui.screens.DriveScreen
import lv.macibu.telemetry.ui.screens.TripSummaryScreen
import lv.macibu.telemetry.ui.screens.LoginScreen
import lv.macibu.telemetry.ui.screens.ProgressScreen
import lv.macibu.telemetry.ui.screens.ReportScreen
import lv.macibu.telemetry.ui.screens.SetupScreen
import lv.macibu.telemetry.ui.screens.SignedInHome
import lv.macibu.telemetry.ui.theme.C
import lv.macibu.telemetry.ui.theme.TelemetryTheme

class MainActivity : ComponentActivity() {
    private val container get() = (application as TelemetryApp).container

    /** Any touch counts as activity for the idle sign-out (the screen itself never sleeps). */
    override fun onUserInteraction() {
        super.onUserInteraction()
        container.sessions.onUserInteraction()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A dashboard must not go dark mid-lesson.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // If a lesson was interrupted (crash, power loss), the service resumes or closes it.
        runCatching { RecordingService.resume(this) }
        val container = container
        lv.macibu.telemetry.ui.theme.ThemeState.light = container.settings.lightTheme
        setContent {
            TelemetryTheme {
                Box(Modifier.fillMaxSize().background(C.Bg).safeDrawingPadding()) { AppNav(container) }
            }
        }
    }
}

@Composable
fun AppNav(container: AppContainer) {
    val nav = rememberNavController()
    val session by container.sessions.session.collectAsState()
    // Only the status matters here; collecting the whole LiveState would recompose the app root at 5 Hz.
    val liveStatus by remember { LiveBus.readOnly.map { it.status }.distinctUntilChanged() }.collectAsState(RecStatus.IDLE)
    var start by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { start = if (container.sessions.needsSetup()) "setup" else "login" }
    val startDest = start ?: return

    // Recording in progress → keep the instructor on the dashboard.
    LaunchedEffect(liveStatus, session) {
        if (session != null && liveStatus == RecStatus.RECORDING && nav.currentDestination?.route != "drive") nav.navigate("drive")
    }

    // Shared head unit: sign out after 20 min without touches, never during a recording.
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(60_000)
            container.sessions.signOutIfIdle(liveStatus == RecStatus.RECORDING)
        }
    }
    // Session gone (idle sign-out, logout) → back to the login screen from wherever we are.
    LaunchedEffect(session) {
        val route = nav.currentDestination?.route
        if (session == null && route != null && route != "login" && route != "setup") nav.navigate("login") { popUpTo(0) }
    }

    NavHost(nav, startDestination = startDest) {
        composable("setup") { SetupScreen(container) { nav.navigate("home") { popUpTo(0) } } }
        composable("login") { LoginScreen(container) { nav.navigate("home") { popUpTo(0) } } }
        composable("home") {
            if (session == null) LaunchedEffect(Unit) { nav.navigate("login") { popUpTo(0) } }
            else SignedInHome(container, nav, onLogout = { container.sessions.logout(); nav.navigate("login") { popUpTo(0) } })
        }
        composable("drive") { DriveScreen(container) { lessonId -> nav.navigate("summary/$lessonId") { popUpTo("home") } } }
        composable("summary/{id}", listOf(navArgument("id") { type = NavType.StringType })) {
            val id = it.arguments!!.getString("id")!!
            TripSummaryScreen(
                container, id,
                onDetails = { nav.navigate("report/$id") { popUpTo("home") } },
                onNewTrip = { nav.navigate("home") { popUpTo("home") { inclusive = true } } },
            )
        }
        composable("report/{id}", listOf(navArgument("id") { type = NavType.StringType })) {
            ReportScreen(container, it.arguments!!.getString("id")!!, onBack = { nav.popBackStack() }, onProgress = { sid -> nav.navigate("progress/$sid") })
        }
        composable("progress/{sid}", listOf(navArgument("sid") { type = NavType.StringType })) {
            ProgressScreen(container, it.arguments!!.getString("sid")!!, onBack = { nav.popBackStack() }, onLesson = { id -> nav.navigate("report/$id") })
        }
    }
}
