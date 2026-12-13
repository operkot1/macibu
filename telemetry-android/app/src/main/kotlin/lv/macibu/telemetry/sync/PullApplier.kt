package lv.macibu.telemetry.sync

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import lv.macibu.telemetry.core.model.TripReport
import lv.macibu.telemetry.core.progress.LessonSummary
import lv.macibu.telemetry.core.sync.CarDto
import lv.macibu.telemetry.core.sync.LessonDto
import lv.macibu.telemetry.core.sync.PullResponse
import lv.macibu.telemetry.core.sync.UserDto
import lv.macibu.telemetry.data.db.AppDatabase
import lv.macibu.telemetry.data.db.CarEntity
import lv.macibu.telemetry.data.db.EventReviewEntity
import lv.macibu.telemetry.data.db.LessonEntity
import lv.macibu.telemetry.data.db.LessonStatus
import lv.macibu.telemetry.data.db.UserEntity
import lv.macibu.telemetry.data.repo.AppJson

data class PullResult(val lessons: Int = 0, val users: Int = 0, val cars: Int = 0, val skippedLocalNewer: Int = 0, val loginConflicts: Int = 0) {
    operator fun plus(o: PullResult) = PullResult(lessons + o.lessons, users + o.users, cars + o.cars, skippedLocalNewer + o.skippedLocalNewer, loginConflicts + o.loginConflicts)
}

/**
 * Applies one pull page to the local database.
 *
 * Rules (the device never loses its own work):
 * - a local row with unsent changes (dirty) is kept; it goes to the server on the next push, where
 *   last-writer-wins decides;
 * - otherwise the server version replaces the local one only if it is newer (updatedAtMs);
 * - a lesson that is still being recorded on this device is never touched;
 * - password hashes never come from the server: a user first seen through sync cannot log in on this
 *   device until an administrator sets a password here;
 * - raw samples are not pulled (they stay on the recording device and the server), so a pulled lesson
 *   shows the stored report, without map and charts.
 */
class PullApplier(private val db: AppDatabase) {
    suspend fun apply(page: PullResponse): PullResult = db.withTransaction {
        var r = PullResult()
        for (u in page.users) r += user(u)
        for (c in page.cars) r += car(c)
        for (l in page.lessons) r += lesson(l)
        r
    }

    private suspend fun user(u: UserDto): PullResult {
        val local = db.users().byId(u.id)
        if (local != null && (local.dirty || local.updatedAtMs >= u.updatedAtMs)) return PullResult(skippedLocalNewer = 1)
        val sameLogin = db.users().byLogin(u.login.lowercase())
        if (sameLogin != null && sameLogin.id != u.id) return PullResult(loginConflicts = 1)
        val e = UserEntity(
            id = u.id, login = u.login.lowercase(), displayName = u.displayName, role = u.role,
            passwordHash = local?.passwordHash ?: "", instructorId = u.instructorId, phone = local?.phone, active = u.active,
            createdAtMs = local?.createdAtMs ?: u.updatedAtMs, updatedAtMs = u.updatedAtMs, dirty = false,
        )
        return try { db.users().upsert(e); PullResult(users = 1) } catch (_: SQLiteConstraintException) { PullResult(loginConflicts = 1) }
    }

    private suspend fun car(c: CarDto): PullResult {
        val local = db.cars().byId(c.id)
        if (local != null && (local.dirty || local.updatedAtMs >= c.updatedAtMs)) return PullResult(skippedLocalNewer = 1)
        db.cars().upsert(CarEntity(c.id, c.plate, c.model, c.transmission, local?.active ?: true, c.updatedAtMs, dirty = false))
        return PullResult(cars = 1)
    }

    private suspend fun lesson(l: LessonDto): PullResult {
        val local = db.lessons().byId(l.id)
        if (local != null && (local.dirty || local.status == LessonStatus.RECORDING || local.updatedAtMs >= l.updatedAtMs)) return PullResult(skippedLocalNewer = 1)
        val report = l.reportJson?.let { runCatching { AppJson.decodeFromString(TripReport.serializer(), it) }.getOrNull() }
        val summary = report?.let {
            LessonSummary(l.id, l.startMs, it.stats.distanceM, it.stats.durationS, it.overallScore,
                it.categories.associate { c -> c.category to c.score }, it.eventCounts, it.events.size)
        }
        db.lessons().upsert(
            LessonEntity(
                id = l.id, studentId = l.studentId, instructorId = l.instructorId, carId = l.carId, startMs = l.startMs, endMs = l.endMs,
                status = LessonStatus.FINISHED, isDemo = l.isDemo, overallScore = l.overallScore,
                distanceM = report?.stats?.distanceM ?: local?.distanceM ?: 0.0,
                durationS = report?.stats?.durationS ?: local?.durationS ?: 0,
                totalEvents = report?.events?.size ?: local?.totalEvents ?: 0,
                reportJson = l.reportJson ?: local?.reportJson,
                summaryJson = summary?.let { AppJson.encodeToString(LessonSummary.serializer(), it) } ?: local?.summaryJson,
                instructorGrade = l.instructorGrade, instructorComment = l.instructorComment,
                recoveries = local?.recoveries ?: 0, updatedAtMs = l.updatedAtMs, dirty = false,
            ),
        )
        db.reviews().deleteForLesson(l.id)
        for ((eventId, status) in l.reviews) db.reviews().put(EventReviewEntity(l.id, eventId, status.name, l.updatedAtMs))
        return PullResult(lessons = 1)
    }
}
