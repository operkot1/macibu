package lv.macibu.telemetry

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import lv.macibu.telemetry.core.auth.Role
import lv.macibu.telemetry.data.db.AppDatabase
import lv.macibu.telemetry.demo.DemoSeeder
import lv.macibu.telemetry.ui.screens.LoginScreen
import lv.macibu.telemetry.ui.screens.ReportScreen
import lv.macibu.telemetry.ui.screens.TripSummaryScreen
import lv.macibu.telemetry.ui.screens.ProgressScreen
import lv.macibu.telemetry.ui.screens.SignedInHome
import lv.macibu.telemetry.ui.theme.C
import lv.macibu.telemetry.ui.theme.TelemetryTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Shared setup for the design screenshots. Split into several small classes on purpose: every test
 * seeds a database with demo lessons, and a Robolectric JVM never gives that memory back (~0.5 GB per
 * test); Gradle starts a fresh JVM per class (forkEvery = 1).
 *
 * Every main screen on real (in-memory) data at tablet / head-unit sizes, for design review.
 * Output: app/build/screenshots/design-*.png. No assertions beyond "renders without crashing".
 */
abstract class DesignScreensBase {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    protected lateinit var db: AppDatabase
    protected lateinit var c: AppContainer

    @Before fun setUp() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        db = AppDatabase.createInMemoryForTests(ctx)
        c = AppContainer(ctx, db)
        c.sessions.createFirstAdmin("admin", "Laura Kalniņa", "admin1234")
        c.users.save(null, "ivan", "Ivan Petrov", Role.INSTRUCTOR, "pass12345", null, "+371 2000 0000", true)
        val ivan = db.users().byLogin("ivan")!!
        listOf("Anna Bērziņa", "Mārtiņš Ozols", "Elīna Liepa", "Jānis Kalējs").forEachIndexed { i, n ->
            c.users.save(null, "s$i", n, Role.STUDENT, "pass12345", ivan.id, null, true)
        }
        c.cars.save(null, "LV-4821", "Škoda Octavia", "manual", true)
        c.cars.save(null, "LV-1907", "Toyota Corolla", "automatic", true)
        c.sessions.logout()
        c.sessions.login("ivan", "pass12345")
        DemoSeeder.seed(c)
        Unit
    }

    // No db.close(): screens still collecting a Room flow on Dispatchers.IO then fail with "connection pool has been
    // closed" (a flaky race seen in DesignAuthHomeTest and DesignAdminTest). The in-memory database goes away with
    // the test JVM, which Gradle starts fresh for every class (forkEvery = 1).
    @After fun tearDown() = Unit

    protected fun shot(name: String, waitForText: String? = null, content: @Composable () -> Unit) {
        compose.setContent { TelemetryTheme { Box(Modifier.fillMaxSize().background(C.Bg)) { content() } } }
        compose.waitForIdle()
        // Screens that load on Dispatchers.IO: wait for the real content, not the spinner.
        if (waitForText != null) runCatching { compose.waitUntil(10_000) {
            compose.onAllNodesWithText(waitForText, substring = true).fetchSemanticsNodes().isNotEmpty()
        } }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "design-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    protected fun asRole(login: String, pass: String) = runBlocking { c.sessions.logout(); c.sessions.login(login, pass) }
    /** The earliest demo lesson: it has the most events, so the report shows every section. */
    protected fun firstLessonId() = runBlocking { db.lessons().observeAll().first().last { it.overallScore != null }.id }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi", application = android.app.Application::class)
class DesignAuthHomeTest : DesignScreensBase() {
    @Test fun login() { c.sessions.logout(); shot("login") { LoginScreen(c) {} } }

    @Test @Config(qualifiers = "w1024dp-h600dp-land-mdpi")
    fun loginHeadUnit() { c.sessions.logout(); shot("login-1024x600") { LoginScreen(c) {} } }

    @Test fun instructorHome() = shot("instructor-home") { SignedInHome(c, rememberNavController(), onLogout = {}) }

    @Test @Config(qualifiers = "w1024dp-h600dp-land-mdpi")
    fun instructorHomeHeadUnit() = shot("instructor-home-1024x600") { SignedInHome(c, rememberNavController(), onLogout = {}) }

    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi")
    fun instructorHomePortrait() = shot("instructor-home-portrait") { SignedInHome(c, rememberNavController(), onLogout = {}) }

    @Test fun instructorLessons() = shot("instructor-lessons") { SignedInHome(c, rememberNavController(), onLogout = {}, initialTab = "lessons") }

    @Test fun studentHome() { asRole(DemoSeeder.DEMO_STUDENT_LOGIN, DemoSeeder.DEMO_STUDENT_PASSWORD); shot("student-home") { SignedInHome(c, rememberNavController(), onLogout = {}) } }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi", application = android.app.Application::class)
class DesignAdminTest : DesignScreensBase() {
    @Test fun adminStudents() { asRole("admin", "admin1234"); shot("admin-students") { SignedInHome(c, rememberNavController(), onLogout = {}) } }

    @Test fun adminCars() { asRole("admin", "admin1234"); shot("admin-cars") { SignedInHome(c, rememberNavController(), onLogout = {}, initialTab = "cars") } }

    @Test fun adminStats() { asRole("admin", "admin1234"); shot("admin-stats") { SignedInHome(c, rememberNavController(), onLogout = {}, initialTab = "stats") } }

    @Test fun settings() { asRole("admin", "admin1234"); shot("settings") { SignedInHome(c, rememberNavController(), onLogout = {}, initialTab = "settings") } }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi", application = android.app.Application::class)
class DesignReportTest : DesignScreensBase() {
    @Test @Config(qualifiers = "w1280dp-h1600dp-land-mdpi")
    fun report() { val id = firstLessonId(); shot("report", "instructor Ivan") { ReportScreen(c, id, onBack = {}, onProgress = {}, showMap = false) } }

    @Test @Config(qualifiers = "w1024dp-h600dp-land-mdpi")
    fun reportHeadUnit() { val id = firstLessonId(); shot("report-1024x600", "instructor Ivan") { ReportScreen(c, id, onBack = {}, onProgress = {}, showMap = false) } }

    @Test fun progress() {
        val sid = runBlocking { db.users().byLogin(DemoSeeder.DEMO_STUDENT_LOGIN)!!.id }
        shot("progress", "Demo student") { ProgressScreen(c, sid, onBack = {}, onLesson = {}) }
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi", application = android.app.Application::class)
class DesignTripTest : DesignScreensBase() {
    @Test fun tripSummary() { val id = firstLessonId(); shot("trip-summary", "Trip complete") { TripSummaryScreen(c, id, onDetails = {}, onNewTrip = {}) } }

    @Test @Config(qualifiers = "w1024dp-h600dp-land-mdpi")
    fun tripSummaryHeadUnit() { val id = firstLessonId(); shot("trip-summary-1024x600", "Trip complete") { TripSummaryScreen(c, id, onDetails = {}, onNewTrip = {}) } }

    @Test @Config(qualifiers = "w853dp-h480dp-land-hdpi")
    fun tripSummarySmall() { val id = firstLessonId(); shot("trip-summary-853x480", "Trip complete") { TripSummaryScreen(c, id, onDetails = {}, onNewTrip = {}) } }
}
