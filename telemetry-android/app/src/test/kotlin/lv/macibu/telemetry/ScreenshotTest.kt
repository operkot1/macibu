package lv.macibu.telemetry

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import lv.macibu.telemetry.core.analysis.LessonComparator
import lv.macibu.telemetry.core.analysis.TripAnalyzer
import lv.macibu.telemetry.core.demo.DemoPipeline
import lv.macibu.telemetry.core.demo.DemoTripGenerator
import lv.macibu.telemetry.core.live.LiveTelemetry
import lv.macibu.telemetry.core.obd.ObdState
import lv.macibu.telemetry.core.signal.CalibrationPhase
import lv.macibu.telemetry.data.db.LessonEntity
import lv.macibu.telemetry.data.db.LessonStatus
import lv.macibu.telemetry.data.repo.LessonDetails
import lv.macibu.telemetry.recording.LiveBus
import lv.macibu.telemetry.recording.LiveState
import lv.macibu.telemetry.recording.RecStatus
import lv.macibu.telemetry.ui.components.ProgressChart
import lv.macibu.telemetry.ui.screens.ReportBody
import lv.macibu.telemetry.ui.theme.C
import lv.macibu.telemetry.ui.theme.TelemetryTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders key screens with Robolectric native graphics and writes PNGs to build/screenshots —
 * a visual check of the UI without a device. Data comes from the demo pipeline (marked DEMO).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-mdpi", application = android.app.Application::class)
class ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun save(name: String) {
        val view = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Live state built from a real demo drive through the same core code the service uses. */
    private fun liveState(gpsOnly: Boolean, early: Boolean = false): LiveState {
        val trip = DemoTripGenerator(withObd = !gpsOnly, withGyro = !gpsOnly).generate()
        val all = DemoPipeline.run(trip, hasGyro = !gpsOnly, hasAccelerometer = !gpsOnly).samples
        // Moment: a braking phase in the middle of the drive.
        val cut = all.indices.filter { it > all.size / 3 }.first { (all[it].longAccMps2 ?: 0f) < -2.5f } + 2
        val samples = if (early) all.take(all.indices.first { (all[it].speedMps ?: 0f) > 8f }) else all.take(cut)
        val live = LiveTelemetry()
        samples.forEach { s -> live.add(s); if (s.lat != null) live.onGpsFix(s.tMs) }
        // GPS fixes arrive at 1 Hz in the demo, not with every 5 Hz sample.
        val fixes = LiveTelemetry().also { t -> samples.filter { it.tMs % 1000 == 0L }.forEach { t.onGpsFix(it.tMs) } }
        val snap = live.snapshot().let { it.copy(quality = it.quality.copy(gpsHz = fixes.snapshot().quality.gpsHz)) }
        val last = samples.last()
        return LiveState(
            status = RecStatus.RECORDING, lessonId = "x", isDemo = !gpsOnly, startedAtMs = samples.first().tMs,
            elapsedS = (last.tMs - samples.first().tMs) / 1000, distanceM = snap.distanceM,
            speedKmh = last.speedMps?.times(3.6f), rpm = last.rpm, longAcc = last.longAccMps2, latAcc = last.latAccMps2,
            gpsFixAgeS = 0, gpsAccuracyM = last.gpsAccuracyM, satellitesUsed = 9,
            obd = if (gpsOnly) ObdState.DISCONNECTED else ObdState.READY, obdConfigured = !gpsOnly,
            calibration = if (gpsOnly) CalibrationPhase.NO_ACCELEROMETER else CalibrationPhase.COMPLETE, speedLimitKmh = 50,
            live = snap,
            studentName = "Anna Bērziņa", instructorName = "Ivan Petrov", carPlate = "AB-1234",
            hasAccelerometer = !gpsOnly, hasGyroscope = !gpsOnly,
        )
    }

    private fun dashboard(name: String, gpsOnly: Boolean, early: Boolean = false, light: Boolean = false, parkedS: Long = 0) {
        LiveBus.state.value = liveState(gpsOnly, early).let { if (parkedS > 0) it.copy(parkedS = parkedS, speedKmh = 0f, longAcc = 0f, latAcc = 0f) else it }
        lv.macibu.telemetry.ui.theme.ThemeState.light = light
        compose.setContent {
            TelemetryTheme {
                Box(Modifier.fillMaxSize().background(C.Bg)) {
                    lv.macibu.telemetry.ui.screens.DriveScreen(container = null) {}
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        save(name)
        lv.macibu.telemetry.ui.theme.ThemeState.light = false
    }

    /** Left running while parked: a calm hint for the instructor, no pop-up. */
    @Test @Config(qualifiers = "w1024dp-h600dp-land-mdpi")
    fun driveParkedHint() {
        dashboard("01g-drive-parked-1024x600", gpsOnly = true, parkedS = 12 * 60 + 20)
        compose.onNodeWithText("Parked 12 min", substring = true).assertExists()
    }

    /** Start of the drive: no harsh maneuvers yet (empty state). */
    @Test fun driveEmpty() = dashboard("01b-drive-no-events", gpsOnly = false, early = true)

    @Test fun driveLight() = dashboard("01c-drive-light", gpsOnly = false, light = true)

    @Test fun driveDashboard() = dashboard("01-drive", gpsOnly = false)

    /** Typical 9–10" head unit: 1024×600. */
    @Test @Config(qualifiers = "w1024dp-h600dp-land-mdpi")
    fun driveDashboard1024() = dashboard("01e-drive-1024x600", gpsOnly = false)

    /** The tested head unit (Unisoc UMS512): no accelerometer, no gyroscope, no OBD2. 1280×720 @ 1.5 = 853×480 dp. */
    @Test @Config(qualifiers = "w853dp-h480dp-land-hdpi")
    fun driveDashboardGpsOnlySmall() = dashboard("01f-drive-gps-only-853x480", gpsOnly = true)

    @Test @Config(qualifiers = "w1280dp-h3000dp-mdpi")
    fun report() {
        val samples = DemoPipeline.run(DemoTripGenerator().generate()).samples
        val r = TripAnalyzer().analyze(samples)
        val l = LessonEntity("demo", "s", "i", null, samples.first().tMs, samples.last().tMs, LessonStatus.FINISHED, isDemo = true,
            overallScore = r.overallScore, distanceM = r.stats.distanceM, durationS = r.stats.durationS, updatedAtMs = 0)
        val d = LessonDetails(l, r, samples, "Anna Bērziņa", "Ivan Petrov", "AB-1234", LessonComparator.compare(r, emptyList()), canEdit = true)
        compose.setContent {
            TelemetryTheme { Box(Modifier.fillMaxSize().background(C.Bg)) { ReportBody(d, samples[samples.size / 3].tMs, {}, { _, _ -> }, { _, _ -> }, showMap = false) } }
        }
        compose.waitForIdle()
        save("02-report")
    }

    @Test fun progressChart() {
        compose.setContent {
            TelemetryTheme {
                Box(Modifier.fillMaxSize().background(C.Bg)) {
                    ProgressChart(listOf("01.11" to 58.0, "04.11" to 63.0, "08.11" to null, "11.11" to 71.0, "15.11" to 76.0, "18.11" to 82.0))
                }
            }
        }
        compose.waitForIdle()
        save("03-progress-chart")
    }
}
