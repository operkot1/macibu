package lv.macibu.telemetry

import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import lv.macibu.telemetry.ui.screens.ReportScreen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Scrolling the report with a finger, all the way down and over the charts, must not crash. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-mdpi", application = android.app.Application::class)
class ReportGesturesTest : DesignScreensBase() {
    @Test fun scrollReportUpAndDown() {
        val id = firstLessonId()
        shot("gestures-before", "instructor Ivan") { ReportScreen(c, id, onBack = {}, onProgress = {}, showMap = false) }
        repeat(8) { compose.onRoot().performTouchInput { swipeUp() }; compose.waitForIdle() }
        repeat(3) { compose.onRoot().performTouchInput { swipeDown(startY = centerY, endY = bottom) }; compose.waitForIdle() }
        repeat(3) { compose.onRoot().performTouchInput { swipeUp(startY = bottom - 10f, endY = centerY) }; compose.waitForIdle() }
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.waitForIdle()
    }

    /** With the real osmdroid map: it leaves and re-enters the lazy list while scrolling. */
    @Test @Config(qualifiers = "w800dp-h600dp-land-mdpi")
    fun scrollReportWithMap() {
        val id = firstLessonId()
        shot("gestures-map", "instructor Ivan") { ReportScreen(c, id, onBack = {}, onProgress = {}, showMap = true) }
        repeat(2) {
            repeat(10) { compose.onRoot().performTouchInput { swipeUp() }; compose.waitForIdle() }
            repeat(10) { compose.onRoot().performTouchInput { swipeDown() }; compose.waitForIdle() }
        }
        repeat(6) { compose.onRoot().performTouchInput { swipeUp() }; compose.waitForIdle() }
        repeat(4) { compose.onRoot().performTouchInput { swipeLeft(); swipeRight() }; compose.waitForIdle() }
        repeat(10) { compose.onRoot().performTouchInput { swipeDown() }; compose.waitForIdle() }
    }

    @Test fun scrollProgressUpAndDown() {
        val sid = kotlinx.coroutines.runBlocking { db.users().byLogin(lv.macibu.telemetry.demo.DemoSeeder.DEMO_STUDENT_LOGIN)!!.id }
        shot("gestures-progress", "Demo student") { lv.macibu.telemetry.ui.screens.ProgressScreen(c, sid, onBack = {}, onLesson = {}) }
        repeat(8) { compose.onRoot().performTouchInput { swipeUp() }; compose.waitForIdle() }
        repeat(3) { compose.onRoot().performTouchInput { swipeDown(startY = centerY, endY = bottom) }; compose.waitForIdle() }
        repeat(3) { compose.onRoot().performTouchInput { swipeUp(startY = bottom - 10f, endY = centerY) }; compose.waitForIdle() }
        compose.onRoot().performTouchInput { swipeLeft(); swipeLeft(startX = centerX, endX = left) }
        compose.waitForIdle()
    }
}
