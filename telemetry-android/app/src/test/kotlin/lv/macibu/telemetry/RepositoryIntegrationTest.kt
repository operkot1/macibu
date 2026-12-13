package lv.macibu.telemetry

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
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
        assertTrue(msg != null && msg.contains("Подождите"), "locked: $msg")
    }
}
