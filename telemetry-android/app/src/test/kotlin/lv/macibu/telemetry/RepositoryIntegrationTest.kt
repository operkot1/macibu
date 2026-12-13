package lv.macibu.telemetry

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import lv.macibu.telemetry.core.auth.Role
import lv.macibu.telemetry.core.demo.DemoPipeline
import lv.macibu.telemetry.core.demo.DemoTripGenerator
import lv.macibu.telemetry.core.model.EventType
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.model.ScoreCategory
import lv.macibu.telemetry.data.db.AppDatabase
import lv.macibu.telemetry.data.repo.AccessDenied
import lv.macibu.telemetry.data.repo.CarRepository
import lv.macibu.telemetry.data.repo.LessonRepository
import lv.macibu.telemetry.data.repo.SessionManager
import lv.macibu.telemetry.data.repo.UserRepository
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Real Room DAOs + repositories + analysis, on Robolectric (JVM). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class RepositoryIntegrationTest {
    private lateinit var db: AppDatabase
    private lateinit var sessions: SessionManager
    private lateinit var users: UserRepository
    private lateinit var cars: CarRepository
    private lateinit var lessons: LessonRepository

    @Before fun setUp() {
        db = AppDatabase.createInMemoryForTests(ApplicationProvider.getApplicationContext())
        sessions = SessionManager(db); users = UserRepository(db, sessions); cars = CarRepository(db, sessions); lessons = LessonRepository(db, sessions)
    }

    @After fun tearDown() = db.close()

    @Test fun fullLessonFlowWithRolesAndReviews() = runTest {
        assertTrue(sessions.needsSetup())
        assertNull(sessions.createFirstAdmin("admin", "Админ", "admin1234"))
        assertNotNull(sessions.createFirstAdmin("admin2", "X", "admin1234"), "second first-admin must be refused")
        assertNull(users.save(null, "ivan", "Иван Инструктор", Role.INSTRUCTOR, "pass12345", null, null, true))
        val instructor = db.users().byLogin("ivan")!!
        assertNull(users.save(null, "anna", "Анна Ученица", Role.STUDENT, "pass12345", instructor.id, null, true))
        assertNull(users.save(null, "petr", "Пётр Ученик", Role.STUDENT, "pass12345", null, null, true))
        assertNotNull(users.save(null, "anna", "Дубль", Role.STUDENT, "pass12345", null, null, true), "duplicate login")
        assertNotNull(users.save(null, "weak", "Слабый", Role.STUDENT, "123", null, null, true), "weak password")
        assertNull(cars.save(null, "ab-1234", "Skoda Octavia", "manual", true))
        val anna = db.users().byLogin("anna")!!

        // Instructor: sees only assigned students; cannot manage users.
        sessions.logout()
        assertNotNull(sessions.login("ivan", "wrong"))
        assertNull(sessions.login("IVAN", "pass12345"))
        assertEquals(listOf("Анна Ученица"), users.observeMyStudents().first().map { it.displayName })
        assertFailsWith<AccessDenied> { users.save(null, "x", "x", Role.STUDENT, "pass12345", null, null, true) }

        // Record a (demo) lesson through the repository exactly like the service does.
        val trip = DemoTripGenerator(startMs = System.currentTimeMillis()).generate()
        val samples = DemoPipeline.run(trip).samples
        val l = lessons.startLesson(anna.id, instructor.id, null, isDemo = true, startMs = trip.startMs)
        assertEquals(l.id, lessons.activeRecording()?.id)
        samples.chunked(5).forEach { lessons.appendSamples(l.id, it) } // 1-second flushes
        val report = assertNotNull(lessons.finish(l.id, trip.endMs))
        assertNull(lessons.activeRecording())
        val d = assertNotNull(lessons.details(l.id))
        assertEquals(samples.size, d.samples.size)
        assertEquals(report.overallScore, d.lesson.overallScore)
        assertTrue(d.canEdit)

        // Instructor justifies the harsh braking → braking score goes up and is persisted.
        val harsh = report.events.first { it.type == EventType.HARSH_BRAKING }
        val before = report.categories.first { it.category == ScoreCategory.BRAKING }.score!!
        lessons.setReview(l.id, harsh.id, ReviewStatus.JUSTIFIED)
        val after = lessons.details(l.id)!!.report!!.categories.first { it.category == ScoreCategory.BRAKING }.score!!
        assertTrue(after > before, "$after > $before")
        lessons.setGradeAndComment(l.id, 78, "Хорошо, но тормозить раньше")
        assertEquals(78, db.lessons().byId(l.id)!!.instructorGrade)

        // Student: sees own lesson, cannot edit; another student cannot open it.
        sessions.logout(); assertNull(sessions.login("anna", "pass12345"))
        assertEquals(1, lessons.observeVisible().first().size)
        val asStudent = lessons.details(l.id)!!
        assertTrue(!asStudent.canEdit)
        assertFailsWith<AccessDenied> { lessons.setGradeAndComment(l.id, 100, "сам себе") }
        sessions.logout(); assertNull(sessions.login("petr", "pass12345"))
        assertFailsWith<AccessDenied> { lessons.details(l.id) }
        assertEquals(0, lessons.observeVisible().first().size)
    }

    @Test fun loginLockoutAfterFiveFailures() = runTest {
        sessions.createFirstAdmin("admin", "Админ", "admin1234"); sessions.logout()
        repeat(5) { sessions.login("admin", "bad") }
        val msg = sessions.login("admin", "admin1234")
        assertTrue(msg != null && msg.contains("Wait"), "locked: $msg")
    }

    @Test fun instructorAddsWalkInStudentAndMovesWrongLesson() = runTest {
        assertNull(sessions.createFirstAdmin("admin", "Admin", "admin1234"))
        assertNull(users.save(null, "ivan", "Ivan", Role.INSTRUCTOR, "pass12345", null, null, true))
        assertNull(users.save(null, "petr", "Petr", Role.INSTRUCTOR, "pass12345", null, null, true))
        val ivan = db.users().byLogin("ivan")!!; val petr = db.users().byLogin("petr")!!
        assertNull(users.save(null, "anna", "Anna", Role.STUDENT, "pass12345", ivan.id, null, true))
        assertNull(users.save(null, "olga", "Olga", Role.STUDENT, "pass12345", petr.id, null, true))
        val anna = db.users().byLogin("anna")!!; val olga = db.users().byLogin("olga")!!
        sessions.logout(); assertNull(sessions.login("ivan", "pass12345"))

        // Walk-in: name only. Assigned to Ivan, a login is generated, nobody can sign in without a password.
        val walkId = users.saveOwnStudent(null, " Walk In ", "+371 2000", null, null).getOrThrow()
        val walk = db.users().byId(walkId)!!
        assertEquals("Walk In", walk.displayName); assertEquals("STUDENT", walk.role); assertEquals(ivan.id, walk.instructorId)
        assertTrue(walk.login.startsWith("student")); assertTrue(walk.dirty, "goes to the server on the next sync")
        assertTrue(users.saveOwnStudent(null, "  ", null, null, null).isFailure, "name is required")
        assertTrue(users.saveOwnStudent(null, "Dup", null, "anna", null).isFailure, "login taken")
        assertTrue(users.saveOwnStudent(null, "Weak", null, null, "123").isFailure, "password policy")
        // Edit own student, optionally with a password for signing in on this unit.
        assertTrue(users.saveOwnStudent(walkId, "Walk In Jr", null, "walkin", "walk12345").isSuccess)
        assertEquals("walkin", db.users().byId(walkId)!!.login)
        // Someone else's student cannot be edited.
        assertFailsWith<AccessDenied> { users.saveOwnStudent(olga.id, "Hacked", null, null, null) }
        assertEquals("Olga", db.users().byId(olga.id)!!.displayName)
        assertTrue(users.observeMyStudents().first().any { it.id == walkId })

        // Lesson recorded for the wrong student (Anna), moved to the walk-in.
        val trip = DemoTripGenerator(startMs = System.currentTimeMillis()).generate()
        val l = lessons.startLesson(anna.id, ivan.id, null, isDemo = true, startMs = trip.startMs)
        assertFailsWith<AccessDenied>("still recording") { lessons.changeStudent(l.id, walkId) }
        DemoPipeline.run(trip).samples.chunked(50).forEach { lessons.appendSamples(l.id, it) }
        lessons.finish(l.id, trip.endMs)
        val scoreBefore = db.lessons().byId(l.id)!!.overallScore
        assertFailsWith<AccessDenied>("not Ivan's student") { lessons.changeStudent(l.id, olga.id) }
        assertFailsWith<AccessDenied>("not a student") { lessons.changeStudent(l.id, petr.id) }
        lessons.changeStudent(l.id, walkId)
        val moved = db.lessons().byId(l.id)!!
        assertEquals(walkId, moved.studentId); assertTrue(moved.dirty); assertEquals(scoreBefore, moved.overallScore, "the drive's analysis is unchanged")
        assertEquals("Walk In Jr", lessons.details(l.id)!!.studentName)

        // Another instructor cannot move Ivan's lesson, even to their own student.
        sessions.logout(); assertNull(sessions.login("petr", "pass12345"))
        assertFailsWith<AccessDenied> { lessons.changeStudent(l.id, olga.id) }
        // The walk-in can sign in with the password the instructor set and sees the lesson.
        sessions.logout(); assertNull(sessions.login("walkin", "walk12345"))
        assertEquals(listOf(l.id), lessons.observeVisible().first().map { it.id })
    }

    @Test fun reportFromOlderAnalyzerIsRecomputedWhenOpened() = runTest {
        assertNull(sessions.createFirstAdmin("admin", "Admin", "admin1234"))
        assertNull(users.save(null, "ivan", "Ivan", Role.INSTRUCTOR, "pass12345", null, null, true))
        val ivan = db.users().byLogin("ivan")!!
        assertNull(users.save(null, "anna", "Anna", Role.STUDENT, "pass12345", ivan.id, null, true))
        val anna = db.users().byLogin("anna")!!
        sessions.logout(); assertNull(sessions.login("ivan", "pass12345"))
        val trip = DemoTripGenerator(startMs = System.currentTimeMillis()).generate()
        val l = lessons.startLesson(anna.id, ivan.id, null, isDemo = true, startMs = trip.startMs)
        DemoPipeline.run(trip).samples.chunked(50).forEach { lessons.appendSamples(l.id, it) }
        val fresh = assertNotNull(lessons.finish(l.id, trip.endMs))
        assertEquals(lv.macibu.telemetry.core.analysis.TripAnalyzer.VERSION, fresh.analyzerVersion)

        // Pretend the stored report came from the previous analyzer (no version field, a different score).
        fun storeOld() = runBlocking {
            val e = db.lessons().byId(l.id)!!
            val old = lv.macibu.telemetry.data.repo.AppJson.encodeToString(lv.macibu.telemetry.core.model.TripReport.serializer(), fresh.copy(overallScore = 1))
                .replace(",\"analyzerVersion\":${fresh.analyzerVersion}", "")
            db.lessons().upsert(e.copy(reportJson = old, overallScore = 1, dirty = false))
        }
        storeOld()
        // A student opening it sees the recomputed report, but nothing is written (students cannot sync lessons).
        sessions.logout(); assertNull(sessions.login("anna", "pass12345"))
        assertEquals(fresh.overallScore, lessons.details(l.id)!!.report!!.overallScore)
        assertEquals(1, db.lessons().byId(l.id)!!.overallScore)
        // The lesson's instructor opening it stores the new report and queues it for sync.
        sessions.logout(); assertNull(sessions.login("ivan", "pass12345"))
        val d = lessons.details(l.id)!!
        assertEquals(fresh.overallScore, d.report!!.overallScore)
        val stored = db.lessons().byId(l.id)!!
        assertEquals(fresh.overallScore, stored.overallScore); assertTrue(stored.dirty)
        assertTrue("\"analyzerVersion\":${fresh.analyzerVersion}" in stored.reportJson!!)

        // Background pass after sign-in: outdated lessons are recomputed without opening them; up-to-date ones are left alone.
        assertEquals(0, lessons.reanalyzeOutdated())
        storeOld()
        assertEquals(1, lessons.reanalyzeOutdated())
        assertEquals(fresh.overallScore, db.lessons().byId(l.id)!!.overallScore)
        assertEquals(0, lessons.reanalyzeOutdated())
        // Not for students or admins (they cannot push lessons), and never during a recording.
        storeOld()
        sessions.logout(); assertNull(sessions.login("anna", "pass12345"))
        assertEquals(0, lessons.reanalyzeOutdated())
        assertEquals(1, db.lessons().byId(l.id)!!.overallScore)
    }

    @Test fun parkedMinutesOnlyWhenWorthTelling() {
        assertNull(lv.macibu.telemetry.ui.components.parkedMinutes(447, 419), "a normal lesson")
        assertNull(lv.macibu.telemetry.ui.components.parkedMinutes(3600, 3200), "6 min of lights in an hour")
        assertEquals(59, lv.macibu.telemetry.ui.components.parkedMinutes(4164, 581), "the real 69 min lesson with under 10 min of driving")
    }

    @Test fun userEditedDuringPushStaysDirty() = runTest {
        assertNull(sessions.createFirstAdmin("admin", "Admin", "admin1234"))
        assertNull(users.save(null, "anna", "Anna", Role.STUDENT, "pass12345", null, null, true))
        val read = db.users().dirty().first { it.login == "anna" } // what the sync read and is sending
        Thread.sleep(5)
        assertNull(users.save(read.id, "anna", "Anna B.", Role.STUDENT, null, null, null, true)) // edited meanwhile
        db.users().markClean(read.id, read.updatedAtMs)
        assertTrue(db.users().byId(read.id)!!.dirty, "the later edit would never be sent")
        val again = db.users().byId(read.id)!!
        db.users().markClean(again.id, again.updatedAtMs)
        assertTrue(!db.users().byId(read.id)!!.dirty)
    }
}
