package lv.macibu.telemetry.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import lv.macibu.telemetry.TelemetryApp
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.sync.CarDto
import lv.macibu.telemetry.core.sync.LessonDto
import lv.macibu.telemetry.core.sync.LoginRequest
import lv.macibu.telemetry.core.sync.LoginResponse
import lv.macibu.telemetry.core.sync.PullResponse
import lv.macibu.telemetry.core.sync.PushRequest
import lv.macibu.telemetry.core.sync.PushResponse
import lv.macibu.telemetry.core.sync.SampleBatchDto
import lv.macibu.telemetry.core.sync.UserDto
import lv.macibu.telemetry.data.repo.AppJson
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPOutputStream

/** Minimal HTTPS JSON client (no extra dependencies). Only https:// is allowed (cleartext disabled). */
class SyncApi(private val baseUrl: String, private val token: String?) {
    fun <Req, Res> post(path: String, body: Req, reqSer: kotlinx.serialization.KSerializer<Req>, resSer: kotlinx.serialization.KSerializer<Res>): Res {
        val c = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 15_000; readTimeout = 60_000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Content-Encoding", "gzip")
            token?.let { setRequestProperty("Authorization", "Bearer $it") }
        }
        try {
            GZIPOutputStream(c.outputStream).use { it.write(AppJson.encodeToString(reqSer, body).toByteArray()) }
            if (c.responseCode == 401) throw AuthExpired()
            if (c.responseCode !in 200..299) throw HttpError(c.responseCode)
            return AppJson.decodeFromString(resSer, c.inputStream.bufferedReader().readText())
        } finally {
            c.disconnect()
        }
    }

    fun <Res> get(path: String, resSer: kotlinx.serialization.KSerializer<Res>): Res {
        val c = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; connectTimeout = 15_000; readTimeout = 60_000
            // HttpURLConnection adds Accept-Encoding: gzip and unzips transparently.
            token?.let { setRequestProperty("Authorization", "Bearer $it") }
        }
        try {
            if (c.responseCode == 401) throw AuthExpired()
            if (c.responseCode !in 200..299) throw HttpError(c.responseCode)
            return AppJson.decodeFromString(resSer, c.inputStream.bufferedReader().readText())
        } finally {
            c.disconnect()
        }
    }

    class AuthExpired : IOException("auth expired")

    /** Non-2xx answer. [permanent]: retrying the same request will not help (validation, ownership…). */
    class HttpError(val code: Int) : IOException("HTTP $code") {
        val permanent get() = code in 400..499 && code != 401 && code != 408 && code != 429
    }
}

/**
 * Offline-first sync: everything is written locally first and marked dirty; this worker pushes
 * dirty users/cars/lessons and unsynced sample batches when a network is available. Ids are UUIDs,
 * the server upserts by id, so retries after a dropped connection are safe.
 */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val c = (applicationContext as TelemetryApp).container
        val url = c.settings.serverUrl
        if (url.isBlank()) return@withContext Result.success()
        if (!url.startsWith("https://")) { c.settings.setSyncStatus("Error: server address must start with https://"); return@withContext Result.failure() }
        val token = c.settings.syncToken ?: run { c.settings.setSyncStatus("No server token — sign in under sync settings"); return@withContext Result.success() }
        val api = SyncApi(url, token)
        try {
            val db = c.db
            val users = db.users().dirty()
            val cars = db.cars().dirty()
            val lessons = db.lessons().dirtyFinished()
            var batches = 0
            val problems = mutableListOf<String>()
            // Nothing to send = no push call (a student account may only pull; the server answers 403 to a push).
            if (users.isNotEmpty() || cars.isNotEmpty()) try { api.post(
                "/api/v1/sync/push",
                PushRequest(
                    lessons = emptyList(), sampleBatches = emptyList(),
                    // Password hashes are never sent: the server keeps its own credentials.
                    users = users.map { UserDto(it.id, "", it.role, it.login, it.displayName, it.instructorId, it.active, it.updatedAtMs) },
                    cars = cars.map { CarDto(it.id, "", it.plate, it.model, it.transmission, it.updatedAtMs) },
                ),
                PushRequest.serializer(), PushResponse.serializer(),
            )
            users.forEach { db.users().markClean(it.id, it.updatedAtMs) }
            cars.forEach { db.cars().markClean(it.id, it.updatedAtMs) }
            } catch (e: Exception) {
                // A refused user/car change must not hold back the lessons: report it and go on.
                if (!isPermanent(e)) throw e
                problems += "users/cars refused (${e.message})"
            }
            var sent = 0
            for (l in lessons) try {
                // Samples first, in batches; the lesson is marked clean only after all batches are accepted.
                var seq = 0
                while (true) {
                    val chunk = db.samples().unsynced(l.id, 2_000)
                    if (chunk.isEmpty()) break
                    api.post("/api/v1/sync/push", PushRequest(emptyList(), listOf(SampleBatchDto(l.id, seq++, chunk.map { it.toModel() }))),
                        PushRequest.serializer(), PushResponse.serializer())
                    db.samples().markSynced(chunk.map { it.rowId })
                    batches++
                }
                val reviews = db.reviews().forLesson(l.id).associate { it.eventId to ReviewStatus.valueOf(it.status) }
                api.post(
                    "/api/v1/sync/push",
                    PushRequest(listOf(LessonDto(l.id, "", l.studentId, l.instructorId, l.carId, l.startMs, l.endMs, l.isDemo, l.overallScore,
                        l.instructorGrade, l.instructorComment, l.reportJson, reviews, l.updatedAtMs)), emptyList()),
                    PushRequest.serializer(), PushResponse.serializer(),
                )
                db.lessons().markClean(l.id, l.updatedAtMs)
                sent++
            } catch (e: Exception) {
                // One lesson the server refuses (e.g. 403: recorded under another instructor's account on a
                // shared head unit) is skipped; the others keep syncing. It stays local and is retried later.
                if (!isPermanent(e)) throw e
                problems += "lesson ${l.id.take(8)} refused (${e.message})"
            }
            // Pull after push: our own changes are on the server first, so they cannot be overwritten by older copies.
            val pulled = pullAll(api, c.settings, PullApplier(db))
            val conflicts = if (pulled.loginConflicts > 0) ", login conflicts: ${pulled.loginConflicts}" else ""
            c.settings.setSyncStatus(
                "OK ${SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date())}: sent $sent lessons in $batches batches; " +
                    "received ${pulled.lessons} lessons, ${pulled.users} users, ${pulled.cars} cars$conflicts" +
                    if (problems.isEmpty()) "" else ". Not accepted by the server: ${problems.joinToString("; ")}",
            )
            Result.success()
        } catch (e: SyncApi.AuthExpired) {
            c.settings.syncToken = null
            c.settings.setSyncStatus("Server session expired — sign in again")
            Result.failure()
        } catch (e: Exception) {
            if (isPermanent(e)) {
                c.settings.setSyncStatus("Server refused the request (${e.message}). Data is saved locally; check the server settings")
                Result.failure()
            } else {
                c.settings.setSyncStatus("No connection (${e.message}) — will retry later, data is saved locally")
                Result.retry()
            }
        }
    }

    /** Errors that the same request will hit again: 4xx (except auth/timeout/rate limit) and unreadable answers. */
    private fun isPermanent(e: Exception) =
        (e is SyncApi.HttpError && e.permanent) || e is kotlinx.serialization.SerializationException

    companion object {
        /** Pages through the server change feed; the cursor is saved after each applied page, so an interrupted pull resumes. */
        suspend fun pullAll(api: SyncApi, settings: lv.macibu.telemetry.data.repo.Settings, applier: PullApplier, maxPages: Int = 200): PullResult {
            var total = PullResult()
            repeat(maxPages) {
                val page = api.get("/api/v1/sync/pull?cursor=${settings.pullCursor}", PullResponse.serializer())
                total += applier.apply(page)
                settings.pullCursor = page.cursor
                if (!page.hasMore) return total
            }
            return total
        }

        suspend fun login(baseUrl: String, login: String, password: String, deviceId: String): LoginResponse = withContext(Dispatchers.IO) {
            SyncApi(baseUrl, null).post("/api/v1/auth/login", LoginRequest(login, password, deviceId), LoginRequest.serializer(), LoginResponse.serializer())
        }
    }
}

