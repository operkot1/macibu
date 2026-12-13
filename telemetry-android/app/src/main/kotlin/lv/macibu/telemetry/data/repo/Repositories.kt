package lv.macibu.telemetry.data.repo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import lv.macibu.telemetry.core.analysis.LessonComparator
import lv.macibu.telemetry.core.analysis.TripAnalyzer
import lv.macibu.telemetry.core.auth.AccessPolicy
import lv.macibu.telemetry.core.auth.PasswordHasher
import lv.macibu.telemetry.core.auth.Permission
import lv.macibu.telemetry.core.auth.Role
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.model.TelemetrySample
import lv.macibu.telemetry.core.model.TripReport
import lv.macibu.telemetry.core.progress.LessonSummary
import lv.macibu.telemetry.data.db.AppDatabase
import lv.macibu.telemetry.data.db.CarEntity
import lv.macibu.telemetry.data.db.EventReviewEntity
import lv.macibu.telemetry.data.db.LessonEntity
import lv.macibu.telemetry.data.db.LessonStatus
import lv.macibu.telemetry.data.db.SampleEntity
import lv.macibu.telemetry.data.db.UserEntity
import java.util.UUID

val AppJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; allowSpecialFloatingPointValues = true }

class AccessDenied(msg: String) : SecurityException(msg)

/** Logged-in user. Permission checks go through [require] so every repository call is guarded. */
data class Session(val userId: String, val role: Role, val displayName: String) {
    fun require(p: Permission) { if (!AccessPolicy.has(role, p)) throw AccessDenied("No permission: $p") }
}

/**
 * Signed-in user of this device. Takes the database lazily ([dbProvider]) so that observing [session]
 * during the first composition does not open the encrypted database on the main thread; every DB access
 * below runs on [Dispatchers.IO].
 */
class SessionManager(
    private val dbProvider: () -> AppDatabase,
    private val lockout: LockoutStore = LockoutStore.InMemory(),
) {
    constructor(db: AppDatabase) : this({ db })

    private val db get() = dbProvider()
    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session

    suspend fun needsSetup(): Boolean = withContext(Dispatchers.IO) { db.users().adminCount() == 0 }

    /** First launch: creates the school administrator. Only allowed while no admin exists. */
    suspend fun createFirstAdmin(login: String, name: String, password: String): String? = withContext(Dispatchers.IO) {
        if (!needsSetup()) return@withContext "Administrator already exists"
        PasswordHasher.policyError(password)?.let { return@withContext it }
        val now = System.currentTimeMillis()
        val u = UserEntity(UUID.randomUUID().toString(), login.trim().lowercase(), name.trim(), Role.ADMIN.name,
            PasswordHasher.hash(password.toCharArray()), createdAtMs = now, updatedAtMs = now)
        db.users().upsert(u)
        startSession(u)
        null
    }

    suspend fun login(login: String, password: String): String? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val lockedUntil = lockout.lockedUntilMs
        if (now < lockedUntil) return@withContext "Too many attempts. Wait ${(lockedUntil - now + 999) / 1000} s and try again"
        val u = db.users().byLogin(login.trim().lowercase())
        if (u == null || !u.active || !PasswordHasher.verify(password.toCharArray(), u.passwordHash)) {
            val failed = lockout.failedAttempts + 1
            if (failed >= MAX_FAILED_LOGINS) {
                lockout.lockedUntilMs = now + LOCKOUT_MS
                lockout.failedAttempts = 0
            } else {
                lockout.failedAttempts = failed
            }
            return@withContext "Wrong login or password"
        }
        lockout.failedAttempts = 0
        startSession(u)
        null
    }

    private fun startSession(u: UserEntity) {
        lastInteractionMs = System.currentTimeMillis()
        _session.value = Session(u.id, Role.valueOf(u.role), u.displayName)
    }

    fun logout() { _session.value = null }

    fun current(): Session = _session.value ?: throw AccessDenied("Not signed in")

    @Volatile private var lastInteractionMs = System.currentTimeMillis()

    /** Call on every user touch (Activity.onUserInteraction). */
    fun onUserInteraction() { lastInteractionMs = System.currentTimeMillis() }

    /**
     * Signs the user out after [idleMs] without touches, unless a lesson is being recorded. The screen is
     * kept on, so on a shared head unit an instructor or admin left signed in could otherwise be used by
     * anyone in the car. Returns true when it signed someone out (the caller navigates to login).
     */
    fun signOutIfIdle(isRecording: Boolean, now: Long = System.currentTimeMillis(), idleMs: Long = IDLE_LOGOUT_MS): Boolean {
        if (_session.value == null) return false
        if (isRecording) { lastInteractionMs = now; return false }
        if (now - lastInteractionMs < idleMs) return false
        _session.value = null
        return true
    }

    companion object {
        const val MAX_FAILED_LOGINS = 5
        const val LOCKOUT_MS = 30_000L
        const val IDLE_LOGOUT_MS = 20 * 60_000L
    }
}

/** Where the login lockout counters live. The app persists them in [Settings]; tests use memory. */
interface LockoutStore {
    var failedAttempts: Int
    var lockedUntilMs: Long

    class InMemory : LockoutStore {
        override var failedAttempts = 0
        override var lockedUntilMs = 0L
    }

    class Persistent(private val settings: Settings) : LockoutStore {
        override var failedAttempts: Int
            get() = settings.failedLogins
            set(v) { settings.failedLogins = v }
        override var lockedUntilMs: Long
            get() = settings.loginLockedUntilMs
            set(v) { settings.loginLockedUntilMs = v }
    }
}

class UserRepository(private val db: AppDatabase, private val sessions: SessionManager) {
    fun observeRole(role: Role): Flow<List<UserEntity>> = db.users().observeByRole(role.name)
    fun observeAll(): Flow<List<UserEntity>> = db.users().observeAll()
    fun observeMyStudents(): Flow<List<UserEntity>> {
        val s = sessions.current()
        return if (s.role == Role.INSTRUCTOR) db.users().observeStudentsOf(s.userId) else db.users().observeActiveStudents()
    }
    suspend fun byId(id: String) = db.users().byId(id)

    /** Admin creates/edits users. Returns an error text or null. */
    suspend fun save(
        id: String?, login: String, name: String, role: Role, password: String?, instructorId: String?, phone: String?, active: Boolean,
    ): String? = withContext(Dispatchers.IO) {
        sessions.current().require(Permission.MANAGE_USERS)
        if (login.isBlank() || name.isBlank()) return@withContext "Enter login and name"
        val existing = id?.let { db.users().byId(it) }
        val other = db.users().byLogin(login.trim().lowercase())
        if (other != null && other.id != existing?.id) return@withContext "Login already taken"
        val hash = when {
            !password.isNullOrBlank() -> { PasswordHasher.policyError(password)?.let { return@withContext it }; PasswordHasher.hash(password.toCharArray()) }
            existing != null -> existing.passwordHash
            else -> return@withContext "Set a password"
        }
        val now = System.currentTimeMillis()
        db.users().upsert(
            UserEntity(existing?.id ?: UUID.randomUUID().toString(), login.trim().lowercase(), name.trim(), role.name, hash,
                instructorId.takeIf { role == Role.STUDENT }, phone?.trim()?.ifBlank { null }, active,
                existing?.createdAtMs ?: now, now, dirty = true),
        )
        null
    }

    /**
     * Instructor adds a student or edits one of their own (no administrator at hand, e.g. a walk-in before an exam).
     * The role is always STUDENT and the student is always assigned to the instructor; login and password are
     * optional: without a password the student simply cannot sign in on this unit (the lesson still records).
     * Returns the student's id, or an error text.
     */
    suspend fun saveOwnStudent(id: String?, name: String, phone: String?, login: String?, password: String?): Result<String> = withContext(Dispatchers.IO) {
        val s = sessions.current()
        s.require(Permission.ADD_OWN_STUDENTS)
        fun fail(msg: String) = Result.failure<String>(IllegalArgumentException(msg))
        if (name.isBlank()) return@withContext fail("Enter the student's name")
        val existing = id?.let { db.users().byId(it) }
        if (id != null && existing == null) return@withContext fail("Student not found")
        if (existing != null && !AccessPolicy.canEditOwnStudent(s.role, s.userId, Role.valueOf(existing.role), existing.instructorId)) {
            throw AccessDenied("You can only edit students assigned to you")
        }
        val wanted = login?.trim()?.lowercase()?.ifBlank { null }
        if (wanted != null && !LOGIN.matches(wanted)) return@withContext fail("Login: 3–32 letters, digits, dot, dash or underscore")
        val finalLogin = when {
            wanted != null -> {
                val other = db.users().byLogin(wanted)
                if (other != null && other.id != existing?.id) return@withContext fail("Login already taken")
                wanted
            }
            existing != null -> existing.login
            else -> generateLogin()
        }
        val hash = when {
            !password.isNullOrBlank() -> { PasswordHasher.policyError(password)?.let { return@withContext fail(it) }; PasswordHasher.hash(password.toCharArray()) }
            existing != null -> existing.passwordHash
            // Nobody knows this password: the account exists for lessons, sign-in needs a password set later.
            else -> PasswordHasher.hash(UUID.randomUUID().toString().toCharArray())
        }
        val now = System.currentTimeMillis()
        val e = UserEntity(existing?.id ?: UUID.randomUUID().toString(), finalLogin, name.trim(), Role.STUDENT.name, hash,
            s.userId, phone?.trim()?.ifBlank { null }, existing?.active ?: true, existing?.createdAtMs ?: now, now, dirty = true)
        db.users().upsert(e)
        Result.success(e.id)
    }

    private suspend fun generateLogin(): String {
        repeat(20) {
            val l = "student" + (1000 + rnd.nextInt(9000))
            if (db.users().byLogin(l) == null) return l
        }
        return "student-" + UUID.randomUUID().toString().take(8)
    }

    private companion object {
        val LOGIN = Regex("[a-z0-9._-]{3,32}")
        val rnd = java.security.SecureRandom()
    }
}

class CarRepository(private val db: AppDatabase, private val sessions: SessionManager) {
    fun observeAll() = db.cars().observeAll()
    suspend fun save(id: String?, plate: String, model: String, transmission: String, active: Boolean): String? = withContext(Dispatchers.IO) {
        sessions.current().require(Permission.MANAGE_CARS)
        if (plate.isBlank()) return@withContext "Enter the plate"
        db.cars().upsert(CarEntity(id ?: UUID.randomUUID().toString(), plate.trim().uppercase(), model.trim(), transmission, active, System.currentTimeMillis()))
        null
    }
}

data class LessonDetails(
    val lesson: LessonEntity,
    val report: TripReport?,
    val samples: List<TelemetrySample>,
    val studentName: String,
    val instructorName: String,
    val carPlate: String?,
    val comparison: List<lv.macibu.telemetry.core.analysis.Comparison>,
    val canEdit: Boolean,
) {
    /**
     * Raw samples are on this device (it recorded the lesson). Lessons received through sync have only the stored
     * report: no map, charts or moment inspection, and event reviews cannot be changed (the score could not be
     * recomputed, so reviews and score would disagree).
     */
    val hasRawData: Boolean get() = samples.size >= 2
}

const val NO_RAW_DATA_REVIEW = "Event marks can only be changed on the device that recorded the lesson: raw data for re-scoring is not here"

class LessonRepository(private val db: AppDatabase, private val sessions: SessionManager) {
    private val analyzer = TripAnalyzer()

    fun observeVisible(): Flow<List<lv.macibu.telemetry.data.db.LessonRow>> {
        val s = sessions.current()
        return when (s.role) {
            Role.ADMIN -> db.lessons().observeAll()
            Role.INSTRUCTOR -> db.lessons().observeForInstructor(s.userId)
            Role.STUDENT -> db.lessons().observeForStudent(s.userId)
        }
    }

    fun observeForStudent(studentId: String) = db.lessons().observeForStudent(studentId)
    fun observeFinishedForStudent(studentId: String) = db.lessons().observeFinishedForStudent(studentId)
    fun observeAllFinished() = db.lessons().observeFinished()
    fun observe(id: String) = db.lessons().observe(id)

    suspend fun checkCanView(l: LessonEntity) {
        val s = sessions.current()
        val assigned = if (s.role == Role.INSTRUCTOR) db.users().byId(l.studentId)?.instructorId?.let { if (it == s.userId) setOf(l.studentId) else emptySet() } ?: emptySet() else emptySet()
        if (!AccessPolicy.canViewLesson(s.role, s.userId, l.studentId, l.instructorId, assigned)) throw AccessDenied("No access to this lesson")
    }

    /** Lesson row and stored report only: no samples, so the post-drive summary opens instantly. */
    suspend fun summary(id: String): Pair<LessonEntity, TripReport?>? = withContext(Dispatchers.IO) {
        val l = db.lessons().byId(id) ?: return@withContext null
        checkCanView(l)
        l to l.reportJson?.let { AppJson.decodeFromString<TripReport>(it) }
    }

    suspend fun details(id: String): LessonDetails? = withContext(Dispatchers.IO) {
        val l = db.lessons().byId(id) ?: return@withContext null
        checkCanView(l)
        val samples = db.samples().forLesson(id).map { it.toModel() }
        var report = l.reportJson?.let { AppJson.decodeFromString<TripReport>(it) }
        val s = sessions.current()
        val canEdit = AccessPolicy.canEditLesson(s.role, s.userId, l.instructorId)
        var lesson = l
        // Report from an older analysis and the raw data is still here: recompute (instructor reviews are kept).
        // Only the lesson's instructor stores (and syncs) the new report; anyone else sees it recomputed in memory.
        if (report != null && report.analyzerVersion < TripAnalyzer.VERSION && samples.size >= 2 && l.status == LessonStatus.FINISHED) {
            if (canEdit) {
                report = analyze(id) ?: report
                lesson = db.lessons().byId(id) ?: l
            } else {
                val reviews = db.reviews().forLesson(id).associate { it.eventId to ReviewStatus.valueOf(it.status) }
                report = analyzer.analyze(samples, reviews)
            }
        }
        val history = db.lessons().finishedBefore(l.studentId, l.startMs).mapNotNull { h -> h.reportJson?.let { AppJson.decodeFromString<TripReport>(it) } }
        LessonDetails(
            lesson, report, samples,
            db.users().byId(l.studentId)?.displayName ?: "—",
            db.users().byId(l.instructorId)?.displayName ?: "—",
            l.carId?.let { db.cars().byId(it)?.plate },
            report?.let { LessonComparator.compare(it, history) } ?: emptyList(),
            canEdit,
        )
    }

    /**
     * Re-reads the lesson row, report and comparison after an edit (review, grade), reusing the samples
     * already loaded in [d]: re-reading and decrypting every sample of a long lesson takes about a second.
     */
    suspend fun refreshDetails(d: LessonDetails): LessonDetails = withContext(Dispatchers.IO) {
        val l = db.lessons().byId(d.lesson.id) ?: return@withContext d
        checkCanView(l)
        val report = l.reportJson?.let { AppJson.decodeFromString<TripReport>(it) }
        val history = db.lessons().finishedBefore(l.studentId, l.startMs).mapNotNull { h -> h.reportJson?.let { AppJson.decodeFromString<TripReport>(it) } }
        d.copy(lesson = l, report = report, comparison = report?.let { LessonComparator.compare(it, history) } ?: emptyList())
    }

    /**
     * Recomputes the signed-in instructor's lessons whose report came from an older analyzer and whose raw samples are
     * still on this device (reviews are kept). Runs in the background after sign-in, so a fix in the analysis reaches
     * old lessons without anyone opening them one by one. Returns how many were recomputed.
     */
    suspend fun reanalyzeOutdated(): Int = withContext(Dispatchers.IO) {
        val s = sessions.session.value ?: return@withContext 0
        if (s.role != Role.INSTRUCTOR || db.lessons().activeRecording() != null) return@withContext 0
        var n = 0
        for (id in db.lessons().withOutdatedReport(s.userId, "%\"analyzerVersion\":${TripAnalyzer.VERSION}%")) {
            if (db.lessons().activeRecording() != null) break // a lesson started: leave the CPU to the recording
            if (db.samples().count(id) >= 2 && analyze(id) != null) n++
        }
        n
    }

    /** Re-runs the analysis on stored samples with instructor reviews and stores the report. */
    suspend fun analyze(lessonId: String): TripReport? = withContext(Dispatchers.Default) {
        val l = db.lessons().byId(lessonId) ?: return@withContext null
        val samples = db.samples().forLesson(lessonId).map { it.toModel() }
        if (samples.size < 2) {
            db.lessons().upsert(l.copy(status = LessonStatus.FINISHED, updatedAtMs = System.currentTimeMillis(), dirty = true))
            return@withContext null
        }
        val reviews = db.reviews().forLesson(lessonId).associate { it.eventId to ReviewStatus.valueOf(it.status) }
        val report = analyzer.analyze(samples, reviews)
        val summary = LessonSummary(
            l.id, l.startMs, report.stats.distanceM, report.stats.durationS, report.overallScore,
            report.categories.associate { it.category to it.score }, report.eventCounts, report.events.size,
        )
        db.lessons().upsert(
            l.copy(
                status = LessonStatus.FINISHED,
                endMs = l.endMs ?: samples.last().tMs,
                overallScore = report.overallScore,
                distanceM = report.stats.distanceM,
                durationS = report.stats.durationS,
                totalEvents = report.events.size,
                reportJson = AppJson.encodeToString(TripReport.serializer(), report),
                summaryJson = AppJson.encodeToString(LessonSummary.serializer(), summary),
                updatedAtMs = System.currentTimeMillis(),
                dirty = true,
            ),
        )
        report
    }

    suspend fun setReview(lessonId: String, eventId: String, status: ReviewStatus) = withContext(Dispatchers.IO) {
        val l = db.lessons().byId(lessonId) ?: return@withContext
        val s = sessions.current()
        s.require(Permission.REVIEW_EVENTS)
        if (!AccessPolicy.canEditLesson(s.role, s.userId, l.instructorId)) throw AccessDenied("Only the lesson's instructor can do this")
        if (db.samples().count(lessonId) < 2) throw AccessDenied(NO_RAW_DATA_REVIEW)
        if (status == ReviewStatus.AUTO) db.reviews().delete(lessonId, eventId)
        else db.reviews().put(EventReviewEntity(lessonId, eventId, status.name, System.currentTimeMillis()))
        analyze(lessonId)
    }

    suspend fun setGradeAndComment(lessonId: String, grade: Int?, comment: String?) = withContext(Dispatchers.IO) {
        val l = db.lessons().byId(lessonId) ?: return@withContext
        val s = sessions.current()
        s.require(Permission.COMMENT_AND_GRADE)
        if (!AccessPolicy.canEditLesson(s.role, s.userId, l.instructorId)) throw AccessDenied("Only the lesson's instructor can do this")
        db.lessons().upsert(l.copy(instructorGrade = grade?.coerceIn(0, 100), instructorComment = comment?.trim()?.ifBlank { null },
            updatedAtMs = System.currentTimeMillis(), dirty = true))
    }

    /**
     * The wrong student was picked for a lesson: move it to [studentId]. Only the lesson's instructor, only a
     * finished lesson, only to a student assigned to them (AccessPolicy.canChangeLessonStudent; the server checks
     * the same). The report stays as it is: it describes the drive, not the student; progress comparisons are
     * computed when viewed, against the new student's history.
     */
    suspend fun changeStudent(lessonId: String, studentId: String) = withContext(Dispatchers.IO) {
        val l = db.lessons().byId(lessonId) ?: throw AccessDenied("Lesson not found")
        val s = sessions.current()
        val target = db.users().byId(studentId) ?: throw AccessDenied("Student not found")
        if (!AccessPolicy.canChangeLessonStudent(s.role, s.userId, l.instructorId, Role.valueOf(target.role), target.instructorId)) {
            throw AccessDenied("Only the lesson's instructor can move it, and only to one of their own students")
        }
        if (l.status == LessonStatus.RECORDING) throw AccessDenied("Finish the lesson first")
        if (l.studentId == studentId) return@withContext
        db.lessons().upsert(l.copy(studentId = studentId, updatedAtMs = System.currentTimeMillis(), dirty = true))
    }

    // --- Recording support (used by RecordingService) ---
    suspend fun startLesson(studentId: String, instructorId: String, carId: String?, isDemo: Boolean, startMs: Long): LessonEntity {
        val l = LessonEntity(UUID.randomUUID().toString(), studentId, instructorId, carId, startMs, isDemo = isDemo, updatedAtMs = startMs)
        db.lessons().upsert(l)
        return l
    }

    suspend fun appendSamples(lessonId: String, samples: List<TelemetrySample>) {
        if (samples.isNotEmpty()) db.samples().insertAll(samples.map { SampleEntity.from(lessonId, it) })
    }

    suspend fun activeRecording() = db.lessons().activeRecording()

    suspend fun markRecovered(l: LessonEntity) = db.lessons().upsert(l.copy(recoveries = l.recoveries + 1, updatedAtMs = System.currentTimeMillis()))

    suspend fun finish(lessonId: String, endMs: Long): TripReport? {
        // Mark the lesson finished first: if analysis then fails (or the process dies), a restart must
        // never resume a lesson the instructor already ended. The samples stay, so the report can be
        // rebuilt later.
        db.lessons().byId(lessonId)?.let {
            db.lessons().upsert(it.copy(endMs = endMs, status = LessonStatus.FINISHED, updatedAtMs = endMs, dirty = true))
        }
        return try {
            analyze(lessonId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    suspend fun lastSampleT(lessonId: String) = db.samples().lastT(lessonId)

    suspend fun storedSamples(lessonId: String) = withContext(Dispatchers.IO) { db.samples().forLesson(lessonId).map { it.toModel() } }

    suspend fun deleteDemo() = withContext(Dispatchers.IO) { db.samples().deleteDemo(); db.lessons().deleteDemo() }
}
