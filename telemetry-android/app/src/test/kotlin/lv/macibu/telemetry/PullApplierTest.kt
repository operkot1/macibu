package lv.macibu.telemetry

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import lv.macibu.telemetry.core.analysis.TripAnalyzer
import lv.macibu.telemetry.core.auth.Role
import lv.macibu.telemetry.core.demo.DemoPipeline
import lv.macibu.telemetry.core.demo.DemoTripGenerator
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.model.TripReport
import lv.macibu.telemetry.core.sync.CarDto
import lv.macibu.telemetry.core.sync.LessonDto
import lv.macibu.telemetry.core.sync.PullResponse
import lv.macibu.telemetry.core.sync.UserDto
import lv.macibu.telemetry.data.db.AppDatabase
import lv.macibu.telemetry.data.repo.AccessDenied
import lv.macibu.telemetry.data.repo.AppJson
import lv.macibu.telemetry.data.repo.LessonRepository
import lv.macibu.telemetry.data.repo.SessionManager
import lv.macibu.telemetry.data.repo.UserRepository
import lv.macibu.telemetry.sync.PullApplier
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Applying server pull pages to the real Room database (Robolectric). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class PullApplierTest {
    private lateinit var db: AppDatabase
    private lateinit var sessions: SessionManager
    private lateinit var users: UserRepository
    private lateinit var lessons: LessonRepository
    private lateinit var applier: PullApplier

    @Before fun setUp() {
        db = AppDatabase.createInMemoryForTests(ApplicationProvider.getApplicationContext())
        sessions = SessionManager(db); users = UserRepository(db, sessions); lessons = LessonRepository(db, sessions); applier = PullApplier(db)
    }

    @After fun tearDown() = db.close()

    private fun page(lessons: List<LessonDto> = emptyList(), users: List<UserDto> = emptyList(), cars: List<CarDto> = emptyList()) =
        PullResponse(lessons, users, cars, serverTimeMs = 0, cursor = 1, hasMore = false)

    @Test fun pulledDataIsMergedWithoutLosingLocalWork() = runTest {
        assertNull(sessions.createFirstAdmin("admin", "Админ", "admin1234"))
        assertNull(users.save(null, "ivan", "Иван", Role.INSTRUCTOR, "pass12345", null, null, true))
        val ivan = db.users().byLogin("ivan")!!
        assertNull(users.save(null, "anna", "Анна", Role.STUDENT, "pass12345", ivan.id, null, true))
        val anna = db.users().byLogin("anna")!!

        // A lesson recorded on THIS device (raw samples here, not yet pushed = dirty).
        sessions.logout(); assertNull(sessions.login("ivan", "pass12345"))
        val trip = DemoTripGenerator(startMs = 1_700_000_000_000).generate()
        val samples = DemoPipeline.run(trip).samples
        val local = lessons.startLesson(anna.id, ivan.id, null, isDemo = true, startMs = trip.startMs)
        lessons.appendSamples(local.id, samples)
        lessons.finish(local.id, samples.last().tMs)
        val localAfter = db.lessons().byId(local.id)!!
        assertTrue(localAfter.dirty)

        // Server page: a lesson recorded on another head unit, new users (one clashing by login), a car,
        // and a version of our own unsent lesson.
        val report = TripAnalyzer().analyze(samples)
        val firstEvent = report.events.first().id
        val remote = LessonDto("remote-1", "s", anna.id, ivan.id, "car-1", trip.startMs - 86_400_000, samples.last().tMs - 86_400_000, false,
            report.overallScore, 70, "с другого устройства", AppJson.encodeToString(TripReport.serializer(), report),
            mapOf(firstEvent to ReviewStatus.JUSTIFIED), updatedAtMs = 500)
        val result = applier.apply(
            page(
                lessons = listOf(remote, remote.copy(id = local.id, instructorGrade = 1, updatedAtMs = Long.MAX_VALUE / 2)),
                users = listOf(
                    UserDto("olga-id", "s", "INSTRUCTOR", "olga", "Ольга", updatedAtMs = 10),
                    UserDto("other-id", "s", "STUDENT", "anna", "Другая Анна", updatedAtMs = 10),
                ),
                cars = listOf(CarDto("car-1", "s", "AB-1234", "Skoda", "MANUAL", 10)),
            ),
        )
        assertEquals(1, result.lessons); assertEquals(1, result.users); assertEquals(1, result.cars)
        assertEquals(1, result.loginConflicts, "a different account with an existing login is not merged")
        assertEquals(1, result.skippedLocalNewer, "unsent local lesson is kept")
        assertEquals(localAfter.instructorGrade, db.lessons().byId(local.id)!!.instructorGrade)
        assertEquals("Анна", db.users().byLogin("anna")!!.displayName)

        // The pulled lesson: report, progress summary and reviews are there; no raw data, so reviews are locked.
        val d = assertNotNull(lessons.details("remote-1"))
        assertFalse(d.hasRawData); assertNotNull(d.report); assertEquals("AB-1234", d.carPlate)
        assertNotNull(db.lessons().byId("remote-1")!!.summaryJson)
        assertFalse(db.lessons().byId("remote-1")!!.dirty, "pulled data is not pushed back")
        assertEquals(ReviewStatus.JUSTIFIED.name, db.reviews().forLesson("remote-1").single().status)
        assertFailsWith<AccessDenied> { lessons.setReview("remote-1", firstEvent, ReviewStatus.CONFIRMED) }
        lessons.setGradeAndComment("remote-1", 85, "проверено")
        assertTrue(db.lessons().byId("remote-1")!!.dirty, "grade/comment still sync back")
        assertTrue(lessons.details(local.id)!!.hasRawData)

        // An account first seen through sync has no password on this device until an admin sets one.
        sessions.logout()
        assertNotNull(sessions.login("olga", ""))
        assertNull(sessions.login("admin", "admin1234"))
        val olga = db.users().byId("olga-id")!!
        assertNull(users.save(olga.id, olga.login, olga.displayName, Role.INSTRUCTOR, "olga12345", null, null, true))
        sessions.logout(); assertNull(sessions.login("olga", "olga12345"))

        // Once our lesson is pushed (clean), a newer server version replaces it; an older one does not.
        db.lessons().markClean(local.id, db.lessons().byId(local.id)!!.updatedAtMs)
        val cleanAt = db.lessons().byId(local.id)!!.updatedAtMs
        applier.apply(page(lessons = listOf(remote.copy(id = local.id, instructorGrade = 2, updatedAtMs = cleanAt - 1))))
        assertEquals(localAfter.instructorGrade, db.lessons().byId(local.id)!!.instructorGrade)
        applier.apply(page(lessons = listOf(remote.copy(id = local.id, instructorGrade = 90, updatedAtMs = cleanAt + 1))))
        assertEquals(90, db.lessons().byId(local.id)!!.instructorGrade)
        assertEquals(samples.size, db.samples().count(local.id), "raw samples of our own lesson stay")
    }
}
