package lv.macibu.telemetry

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import lv.macibu.telemetry.core.analysis.LessonComparator
import lv.macibu.telemetry.core.analysis.TripAnalyzer
import lv.macibu.telemetry.core.demo.DemoPipeline
import lv.macibu.telemetry.core.demo.DemoTripGenerator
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
 * a visual check of the UI without a device. Data comes from the demo pipeline (marked ДЕМО).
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

    @Test fun driveDashboard() {
        LiveBus.state.value = LiveState(
            status = RecStatus.RECORDING, lessonId = "x", isDemo = true, startedAtMs = 0, elapsedS = 1_234, distanceM = 8_420.0,
            speedKmh = 47f, rpm = 2150, longAcc = -2.8f, latAcc = 1.1f, gpsFixAgeS = 0, gpsAccuracyM = 4f, satellitesUsed = 11,
            obd = ObdState.READY, obdConfigured = true, calibration = CalibrationPhase.COMPLETE, speedLimitKmh = 50,
        )
        compose.setContent {
            TelemetryTheme {
                Box(Modifier.fillMaxSize().background(C.Bg)) {
                    lv.macibu.telemetry.ui.screens.DriveScreen(container = null) {}
                }
            }
        }
        compose.waitForIdle()
        save("01-drive")
    }

    @Test @Config(qualifiers = "w1280dp-h3000dp-mdpi")
    fun report() {
        val samples = DemoPipeline.run(DemoTripGenerator().generate()).samples
        val r = TripAnalyzer().analyze(samples)
        val l = LessonEntity("demo", "s", "i", null, samples.first().tMs, samples.last().tMs, LessonStatus.FINISHED, isDemo = true,
            overallScore = r.overallScore, distanceM = r.stats.distanceM, durationS = r.stats.durationS, updatedAtMs = 0)
        val d = LessonDetails(l, r, samples, "Анна Ученица", "Иван Инструктор", "AB-1234", LessonComparator.compare(r, emptyList()), canEdit = true)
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
