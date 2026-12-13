package lv.macibu.telemetry

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import lv.macibu.telemetry.ui.screens.ReportScreen
import lv.macibu.telemetry.ui.screens.SignedInHome
import lv.macibu.telemetry.ui.screens.TripSummaryScreen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** T-128: instructor adds a walk-in student, fixes the student of a recorded lesson, reads the guide. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi", application = android.app.Application::class)
class InstructorToolsTest : DesignScreensBase() {
    private fun waitText(t: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }

    /** Dialogs live in their own window: draw the activity, then the topmost dialog window over it with a scrim. */
    private fun dialogShot(name: String) = runCatching<Unit> {
        compose.mainClock.advanceTimeBy(500); compose.waitForIdle()
        val wmg = Class.forName("android.view.WindowManagerGlobal")
        val inst = wmg.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST") val views = wmg.getDeclaredField("mViews").apply { isAccessible = true }.get(inst) as List<android.view.View>
        val root = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        root.draw(canvas)
        canvas.drawColor(0x99000000.toInt())
        val dlg = views.last { it !== root }
        val loc = IntArray(2).also { dlg.getLocationOnScreen(it) }
        canvas.save(); canvas.translate(loc[0].toFloat() + (root.width - dlg.width) / 2f * (if (loc[0] == 0) 1 else 0), loc[1].toFloat() + (root.height - dlg.height) / 2f * (if (loc[1] == 0) 1 else 0))
        dlg.draw(canvas); canvas.restore()
        File(File("build/screenshots").apply { mkdirs() }, "design-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }.onFailure { println("dialog screenshot $name not captured: $it") }

    @Test fun guide() = shot("instructor-guide") { SignedInHome(c, rememberNavController(), onLogout = {}, initialTab = "guide") }

    @Test @Config(qualifiers = "w1024dp-h600dp-land-mdpi")
    fun guideHeadUnit() = shot("instructor-guide-1024x600") { SignedInHome(c, rememberNavController(), onLogout = {}, initialTab = "guide") }

    @Test fun studentsTabAddsWalkIn() {
        shot("instructor-students") { SignedInHome(c, rememberNavController(), onLogout = {}, initialTab = "students") }
        compose.onNodeWithText("Add student").performClick()
        compose.onNodeWithText("First name").performTextInput("Walk")
        compose.onNodeWithText("Last name").performTextInput("In")
        compose.waitForIdle()
        dialogShot("instructor-add-student")
        compose.onNodeWithText("Save").performClick()
        fun walkIn() = runBlocking { db.users().observeAll().first() }.firstOrNull { it.displayName == "Walk In" }
        compose.waitUntil(15_000) { compose.mainClock.advanceTimeBy(100); walkIn() != null }
        val w = assertNotNull(walkIn())
        assertEquals(runBlocking { db.users().byLogin("ivan")!!.id }, w.instructorId)
    }

    /** The user's flow: new student from the "New lesson" screen, selected at once, visible in the admin's list of all students. */
    @Test fun newStudentFromStartScreenIsSelectedAndInSchoolList() {
        shot("instructor-start-new-student") { SignedInHome(c, rememberNavController(), onLogout = {}) }
        compose.onNodeWithText("New student").performClick()
        compose.onNodeWithText("First name").performTextInput("Kristaps")
        compose.onNodeWithText("Last name").performTextInput("Zariņš")
        compose.waitForIdle()
        dialogShot("instructor-new-student-dialog")
        compose.onNodeWithText("Save").performClick()
        // Selected for the lesson at once: "Start lesson" is ready for the new student.
        compose.waitUntil(15_000) { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithText("Ready: Kristaps Zariņš").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Start lesson").assertIsEnabled()
        compose.mainClock.advanceTimeBy(500); compose.waitForIdle()
        val root = compose.activity.window.decorView
        Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(android.graphics.Canvas(it)) }
            .let { b -> File("build/screenshots/design-instructor-new-student-selected.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        // In the school's list of all students (what the administrator sees), assigned to the instructor.
        val ivan = runBlocking { db.users().byLogin("ivan")!! }
        asRole("admin", "admin1234")
        val all = runBlocking { c.users.observeRole(lv.macibu.telemetry.core.auth.Role.STUDENT).first() }
        assertEquals(ivan.id, all.single { it.displayName == "Kristaps Zariņš" }.instructorId)
    }

    @Test @Config(qualifiers = "w853dp-h480dp-land-hdpi")
    fun reportHeaderFitsSmallScreen() {
        val id = firstLessonId()
        shot("report-853x480", "instructor Ivan") { ReportScreen(c, id, onBack = {}, onProgress = {}, showMap = false) }
    }

    @Test fun changeStudentFromSummary() {
        val id = firstLessonId()
        val before = runBlocking { db.lessons().byId(id)!!.studentId }
        val target = runBlocking { db.users().byLogin("s2")!! }
        shot("trip-summary-student", "Trip complete") { TripSummaryScreen(c, id, onDetails = {}, onNewTrip = {}) }
        val name = runBlocking { db.users().byId(before)!!.displayName }
        compose.onNodeWithText(name, substring = true).performClick()
        waitText("Change student")
        compose.waitUntil(15_000) { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithText(target.displayName).fetchSemanticsNodes().isNotEmpty() }
        dialogShot("change-student")
        compose.onNodeWithText(target.displayName).performClick()
        compose.waitUntil(15_000) { compose.mainClock.advanceTimeBy(100); runBlocking { db.lessons().byId(id)!!.studentId } == target.id }
        waitText(target.displayName)
    }
}
