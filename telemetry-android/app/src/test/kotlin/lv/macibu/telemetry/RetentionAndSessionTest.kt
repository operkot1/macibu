package lv.macibu.telemetry

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import lv.macibu.telemetry.data.db.AppDatabase
import lv.macibu.telemetry.data.db.LessonEntity
import lv.macibu.telemetry.data.db.LessonStatus
import lv.macibu.telemetry.data.db.SampleEntity
import lv.macibu.telemetry.data.repo.LockoutStore
import lv.macibu.telemetry.data.repo.RawDataRetention
import lv.macibu.telemetry.data.repo.SessionManager
import lv.macibu.telemetry.data.repo.Settings
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class RetentionAndSessionTest {
    private lateinit var db: AppDatabase
    private lateinit var settings: Settings
    private val now = 1_800_000_000_000L
    private val day = TimeUnit.DAYS.toMillis(1)

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        db = AppDatabase.createInMemoryForTests(ctx)
        settings = Settings(ctx)
    }

    @After fun tearDown() = db.close()

    private suspend fun lesson(id: String, endDaysAgo: Long?, dirty: Boolean = false, status: String = LessonStatus.FINISHED,
                               demo: Boolean = false, samplesSynced: Boolean = true) {
        val end = endDaysAgo?.let { now - it * day }
        db.lessons().upsert(LessonEntity(id, "s", "i", null, (end ?: now) - 60_000, end, status, demo, reportJson = "{}", updatedAtMs = now, dirty = dirty))
        db.samples().insertAll((0 until 3).map {
            SampleEntity(lessonId = id, tMs = it * 200L, lat = null, lon = null, gpsAccuracyM = null, speedMps = 1f, speedSource = "GPS",
                longAccMps2 = null, accelSource = "NONE", latAccMps2 = null, yawRateRadS = null, rpm = null, throttlePct = null,
                coolantC = null, speedLimitKmh = null, synced = samplesSynced)
        })
    }

    @Test fun retentionDeletesOnlyOldFullySyncedFinishedLessons() = runTest {
        lesson("old-synced", endDaysAgo = 100)
        lesson("recent", endDaysAgo = 10)
        lesson("old-dirty", endDaysAgo = 100, dirty = true)
        lesson("old-unsent-samples", endDaysAgo = 100, samplesSynced = false)
        lesson("old-demo", endDaysAgo = 100, demo = true)
        lesson("recording", endDaysAgo = null, status = LessonStatus.RECORDING)

        settings.rawRetentionDays = 90
        val deleted = RawDataRetention(db, settings).purge(now)

        assertEquals(3, deleted)
        assertEquals(0, db.samples().count("old-synced"))
        for (keep in listOf("recent", "old-dirty", "old-unsent-samples", "old-demo", "recording")) assertEquals(3, db.samples().count(keep), keep)
        assertNotNull(db.lessons().byId("old-synced")?.reportJson, "the report stays")
    }

    @Test fun retentionForeverKeepsEverything() = runTest {
        lesson("old-synced", endDaysAgo = 1000)
        settings.rawRetentionDays = 0
        assertEquals(0, RawDataRetention(db, settings).purge(now))
        assertEquals(3, db.samples().count("old-synced"))
    }

    @Test fun lockoutSurvivesRestartAndIdleSignOut() = runTest {
        val s1 = SessionManager({ db }, LockoutStore.Persistent(settings))
        assertNull(s1.createFirstAdmin("admin", "Admin", "admin1234"))
        s1.logout()
        repeat(5) { s1.login("admin", "bad") }
        // A new SessionManager (app restart) still sees the lockout.
        val s2 = SessionManager({ db }, LockoutStore.Persistent(settings))
        val msg = s2.login("admin", "admin1234")
        assertTrue(msg != null && msg.startsWith("Too many attempts. Wait"), "locked: $msg")

        settings.loginLockedUntilMs = 0
        assertNull(s2.login("admin", "admin1234"))
        val t = System.currentTimeMillis()
        assertFalse(s2.signOutIfIdle(isRecording = false, now = t + SessionManager.IDLE_LOGOUT_MS - 1_000))
        assertFalse(s2.signOutIfIdle(isRecording = true, now = t + 2 * SessionManager.IDLE_LOGOUT_MS), "never during a lesson")
        assertNotNull(s2.session.value)
        assertTrue(s2.signOutIfIdle(isRecording = false, now = t + 4 * SessionManager.IDLE_LOGOUT_MS))
        assertNull(s2.session.value)
    }
}
