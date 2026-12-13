package lv.macibu.telemetry.server

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.serialization.json.Json
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.sync.CarDto
import lv.macibu.telemetry.core.sync.LessonDto
import lv.macibu.telemetry.core.sync.SampleBatchDto
import lv.macibu.telemetry.core.sync.UserDto
import java.sql.Connection
import java.sql.ResultSet
import java.sql.Types
import java.util.concurrent.ConcurrentHashMap
import javax.sql.DataSource

data class StoredUser(
    val id: String, val schoolId: String, val role: String, val login: String, val passwordHash: String?, val active: Boolean,
    val instructorId: String? = null,
)

/** Persistence port. [PostgresStore] in production, [InMemoryStore] in route tests. */
interface Store {
    fun ensureSchool(id: String, name: String)
    fun userByLogin(login: String): StoredUser?
    fun userById(id: String): StoredUser?
    fun createUser(u: UserDto, passwordHash: String?)
    /** Upserts users pushed from a device. Never touches password hashes. Last-writer-wins by updatedAtMs. */
    fun upsertUsers(schoolId: String, users: List<UserDto>)
    fun upsertCars(schoolId: String, cars: List<CarDto>)
    fun upsertLesson(schoolId: String, l: LessonDto)
    fun insertSamples(batch: SampleBatchDto): Int
    /**
     * Changes after [cursor] (a server change number), from one consistent snapshot. Students pass [studentId] and
     * get only their own lessons and no directory; instructors pass [instructorId].
     */
    fun changes(schoolId: String, cursor: Long, limit: Int, studentId: String?, instructorId: String?, includeDirectory: Boolean): ChangePage
    fun lessonOwner(lessonId: String): Pair<String, String>? // schoolId, instructorId
    fun lessonStudentId(lessonId: String): String?
    fun sampleCount(lessonId: String): Int
    fun audit(userId: String?, action: String, details: String)
}

private val reviewsSer = kotlinx.serialization.serializer<Map<String, ReviewStatus>>()

class PostgresStore(private val ds: DataSource) : Store {
    companion object {
        fun connect(url: String, user: String?, password: String?): PostgresStore {
            val cfg = HikariConfig().apply {
                jdbcUrl = url; username = user; this.password = password
                maximumPoolSize = 10
            }
            return PostgresStore(HikariDataSource(cfg)).also { it.migrate() }
        }
    }

    fun migrate() = tx { c ->
        val sql = PostgresStore::class.java.getResource("/schema.sql")!!.readText()
        c.createStatement().use { st -> sql.split(";").map { it.trim() }.filter { it.isNotEmpty() && !it.lines().all { l -> l.startsWith("--") } }.forEach { st.execute(it) } }
    }

    private fun <T> tx(isolation: Int? = null, block: (Connection) -> T): T = ds.connection.use { c ->
        c.autoCommit = false
        val oldIsolation = c.transactionIsolation
        if (isolation != null) c.transactionIsolation = isolation
        try { block(c).also { c.commit() } } catch (e: Exception) { c.rollback(); throw e } finally { if (isolation != null) c.transactionIsolation = oldIsolation }
    }

    /**
     * Writes that assign change numbers are serialized, so change numbers become visible in commit order and a
     * reader can never see rev N+1 before rev N. Write volume (a few devices per school) makes this cheap.
     */
    private fun <T> writeTx(block: (Connection) -> T): T = tx { c ->
        c.createStatement().use { it.execute("SELECT pg_advisory_xact_lock(731601)") }
        block(c)
    }

    override fun ensureSchool(id: String, name: String) = tx { c ->
        c.prepareStatement("INSERT INTO schools(id, name) VALUES (?, ?) ON CONFLICT (id) DO NOTHING").use { it.setString(1, id); it.setString(2, name); it.executeUpdate() }
        Unit
    }

    override fun userByLogin(login: String): StoredUser? = userWhere("login = ?", login.lowercase())
    override fun userById(id: String): StoredUser? = userWhere("id = ?", id)

    private fun userWhere(cond: String, arg: String): StoredUser? = tx { c ->
        c.prepareStatement("SELECT id, school_id, role, login, password_hash, active, instructor_id FROM users WHERE $cond").use { ps ->
            ps.setString(1, arg)
            ps.executeQuery().use { rs ->
                if (rs.next()) StoredUser(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getBoolean(6), rs.getString(7)) else null
            }
        }
    }

    override fun createUser(u: UserDto, passwordHash: String?) = writeTx { c ->
        c.prepareStatement(
            """INSERT INTO users(id, school_id, role, login, display_name, password_hash, instructor_id, active, updated_at_ms)
               VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT (id) DO UPDATE SET password_hash = COALESCE(EXCLUDED.password_hash, users.password_hash),
               rev = nextval('change_seq')""",
        ).use { ps ->
            ps.setString(1, u.id); ps.setString(2, u.schoolId); ps.setString(3, u.role); ps.setString(4, u.login.lowercase())
            ps.setString(5, u.displayName); ps.setString(6, passwordHash); ps.setString(7, u.instructorId); ps.setBoolean(8, u.active); ps.setLong(9, u.updatedAtMs)
            ps.executeUpdate()
        }
        Unit
    }

    override fun upsertUsers(schoolId: String, users: List<UserDto>) = writeTx { c ->
        c.prepareStatement(
            """INSERT INTO users(id, school_id, role, login, display_name, instructor_id, active, updated_at_ms) VALUES (?,?,?,?,?,?,?,?)
               ON CONFLICT (id) DO UPDATE SET role = EXCLUDED.role, login = EXCLUDED.login, display_name = EXCLUDED.display_name,
               instructor_id = EXCLUDED.instructor_id, active = EXCLUDED.active, updated_at_ms = EXCLUDED.updated_at_ms, rev = nextval('change_seq')
               WHERE users.updated_at_ms < EXCLUDED.updated_at_ms AND users.school_id = EXCLUDED.school_id""",
        ).use { ps ->
            for (u in users) {
                ps.setString(1, u.id); ps.setString(2, schoolId); ps.setString(3, u.role); ps.setString(4, u.login.lowercase())
                ps.setString(5, u.displayName); ps.setString(6, u.instructorId); ps.setBoolean(7, u.active); ps.setLong(8, u.updatedAtMs)
                ps.addBatch()
            }
            ps.executeBatch()
        }
        Unit
    }

    override fun upsertCars(schoolId: String, cars: List<CarDto>) = writeTx { c ->
        c.prepareStatement(
            """INSERT INTO cars(id, school_id, plate, model, transmission, updated_at_ms) VALUES (?,?,?,?,?,?)
               ON CONFLICT (id) DO UPDATE SET plate = EXCLUDED.plate, model = EXCLUDED.model, transmission = EXCLUDED.transmission,
               updated_at_ms = EXCLUDED.updated_at_ms, rev = nextval('change_seq') WHERE cars.updated_at_ms < EXCLUDED.updated_at_ms AND cars.school_id = EXCLUDED.school_id""",
        ).use { ps ->
            for (x in cars) { ps.setString(1, x.id); ps.setString(2, schoolId); ps.setString(3, x.plate); ps.setString(4, x.model); ps.setString(5, x.transmission); ps.setLong(6, x.updatedAtMs); ps.addBatch() }
            ps.executeBatch()
        }
        Unit
    }

    override fun upsertLesson(schoolId: String, l: LessonDto) = writeTx { c ->
        c.prepareStatement(
            """INSERT INTO lessons(id, school_id, student_id, instructor_id, car_id, start_ms, end_ms, is_demo, overall_score, instructor_grade,
               instructor_comment, report, reviews, updated_at_ms) VALUES (?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?)
               ON CONFLICT (id) DO UPDATE SET student_id = EXCLUDED.student_id, end_ms = EXCLUDED.end_ms, overall_score = EXCLUDED.overall_score, instructor_grade = EXCLUDED.instructor_grade,
               instructor_comment = EXCLUDED.instructor_comment, report = EXCLUDED.report, reviews = EXCLUDED.reviews, updated_at_ms = EXCLUDED.updated_at_ms,
               received_at = now(), rev = nextval('change_seq') WHERE lessons.updated_at_ms <= EXCLUDED.updated_at_ms AND lessons.school_id = EXCLUDED.school_id""",
        ).use { ps ->
            ps.setString(1, l.id); ps.setString(2, schoolId); ps.setString(3, l.studentId); ps.setString(4, l.instructorId); ps.setString(5, l.carId)
            ps.setLong(6, l.startMs); if (l.endMs != null) ps.setLong(7, l.endMs!!) else ps.setNull(7, Types.BIGINT)
            ps.setBoolean(8, l.isDemo); setInt(ps, 9, l.overallScore); setInt(ps, 10, l.instructorGrade); ps.setString(11, l.instructorComment)
            ps.setString(12, l.reportJson); ps.setString(13, Json.encodeToString(reviewsSer, l.reviews)); ps.setLong(14, l.updatedAtMs)
            ps.executeUpdate()
        }
        Unit
    }

    private fun setInt(ps: java.sql.PreparedStatement, i: Int, v: Int?) = if (v != null) ps.setInt(i, v) else ps.setNull(i, Types.INTEGER)
    private fun setFloat(ps: java.sql.PreparedStatement, i: Int, v: Float?) = if (v != null) ps.setFloat(i, v) else ps.setNull(i, Types.REAL)
    private fun setDouble(ps: java.sql.PreparedStatement, i: Int, v: Double?) = if (v != null) ps.setDouble(i, v) else ps.setNull(i, Types.DOUBLE)

    override fun insertSamples(batch: SampleBatchDto): Int = tx { c ->
        c.prepareStatement(
            """INSERT INTO samples(lesson_id, t_ms, lat, lon, gps_accuracy_m, speed_mps, speed_source, long_acc, accel_source, lat_acc, yaw_rate,
               rpm, throttle_pct, coolant_c, speed_limit_kmh) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING""",
        ).use { ps ->
            for (s in batch.samples) {
                ps.setString(1, batch.lessonId); ps.setLong(2, s.tMs); setDouble(ps, 3, s.lat); setDouble(ps, 4, s.lon); setFloat(ps, 5, s.gpsAccuracyM)
                setFloat(ps, 6, s.speedMps); ps.setString(7, s.speedSource.name); setFloat(ps, 8, s.longAccMps2); ps.setString(9, s.accelSource.name)
                setFloat(ps, 10, s.latAccMps2); setFloat(ps, 11, s.yawRateRadS); setInt(ps, 12, s.rpm); setFloat(ps, 13, s.throttlePct)
                setInt(ps, 14, s.coolantC); setInt(ps, 15, s.speedLimitKmh)
                ps.addBatch()
            }
            ps.executeBatch().count { it > 0 }
        }
    }

    private fun lesson(rs: ResultSet) = LessonDto(
        rs.getString("id"), rs.getString("school_id"), rs.getString("student_id"), rs.getString("instructor_id"), rs.getString("car_id"),
        rs.getLong("start_ms"), rs.getLong("end_ms").takeIf { !rs.wasNull() }, rs.getBoolean("is_demo"),
        rs.getInt("overall_score").takeIf { !rs.wasNull() }, rs.getInt("instructor_grade").takeIf { !rs.wasNull() }, rs.getString("instructor_comment"),
        rs.getString("report"), Json.decodeFromString(reviewsSer, rs.getString("reviews")), rs.getLong("updated_at_ms"),
    )

    override fun changes(schoolId: String, cursor: Long, limit: Int, studentId: String?, instructorId: String?, includeDirectory: Boolean): ChangePage =
        // One snapshot for all three reads: otherwise a commit between them could make the cursor jump over a row.
        tx(Connection.TRANSACTION_REPEATABLE_READ) { c ->
            val filter = when {
                studentId != null -> " AND student_id = ?"
                instructorId != null -> " AND (instructor_id = ? OR student_id IN (SELECT id FROM users WHERE instructor_id = ?))"
                else -> ""
            }
            val lessons = c.prepareStatement("SELECT * FROM lessons WHERE school_id = ? AND rev > ?$filter ORDER BY rev LIMIT ?").use { ps ->
                ps.setString(1, schoolId); ps.setLong(2, cursor)
                var i = 3
                if (studentId != null) ps.setString(i++, studentId)
                else if (instructorId != null) { ps.setString(i++, instructorId); ps.setString(i++, instructorId) }
                ps.setInt(i, limit)
                ps.executeQuery().use { rs -> generateSequence { if (rs.next()) Rev(rs.getLong("rev"), lesson(rs)) else null }.toList() }
            }
            val users = if (!includeDirectory) emptyList() else
                c.prepareStatement("SELECT id, school_id, role, login, display_name, instructor_id, active, updated_at_ms, rev FROM users WHERE school_id = ? AND rev > ? ORDER BY rev LIMIT ?").use { ps ->
                    ps.setString(1, schoolId); ps.setLong(2, cursor); ps.setInt(3, limit)
                    ps.executeQuery().use { rs -> generateSequence { if (rs.next()) Rev(rs.getLong(9), UserDto(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getBoolean(7), rs.getLong(8))) else null }.toList() }
                }
            val cars = if (!includeDirectory) emptyList() else
                c.prepareStatement("SELECT id, school_id, plate, model, transmission, updated_at_ms, rev FROM cars WHERE school_id = ? AND rev > ? ORDER BY rev LIMIT ?").use { ps ->
                    ps.setString(1, schoolId); ps.setLong(2, cursor); ps.setInt(3, limit)
                    ps.executeQuery().use { rs -> generateSequence { if (rs.next()) Rev(rs.getLong(7), CarDto(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getLong(6))) else null }.toList() }
                }
            mergeChangePage(cursor, limit, lessons, users, cars)
        }

    override fun lessonOwner(lessonId: String): Pair<String, String>? = tx { c ->
        c.prepareStatement("SELECT school_id, instructor_id FROM lessons WHERE id = ?").use { ps ->
            ps.setString(1, lessonId); ps.executeQuery().use { rs -> if (rs.next()) rs.getString(1) to rs.getString(2) else null }
        }
    }

    override fun lessonStudentId(lessonId: String): String? = tx { c ->
        c.prepareStatement("SELECT student_id FROM lessons WHERE id = ?").use { ps ->
            ps.setString(1, lessonId); ps.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
    }

    override fun sampleCount(lessonId: String): Int = tx { c ->
        c.prepareStatement("SELECT COUNT(*) FROM samples WHERE lesson_id = ?").use { ps -> ps.setString(1, lessonId); ps.executeQuery().use { rs -> rs.next(); rs.getInt(1) } }
    }

    override fun audit(userId: String?, action: String, details: String) = tx { c ->
        c.prepareStatement("INSERT INTO audit_log(user_id, action, details) VALUES (?,?,?)").use { it.setString(1, userId); it.setString(2, action); it.setString(3, details); it.executeUpdate() }
        Unit
    }
}

/** Thread-safe in-memory implementation with the same semantics, for tests and local demos. */
class InMemoryStore : Store {
    private val schools = ConcurrentHashMap<String, String>()
    private val users = ConcurrentHashMap<String, Pair<UserDto, String?>>()
    private val cars = ConcurrentHashMap<String, CarDto>()
    private val lessons = ConcurrentHashMap<String, LessonDto>()
    private val samples = ConcurrentHashMap<String, MutableSet<Long>>()
    private val revs = ConcurrentHashMap<String, Long>() // "u:id", "c:id", "l:id" -> change number
    private var seq = 0L
    private val lock = Any()
    val auditLog = mutableListOf<String>()

    private fun bump(key: String) { revs[key] = ++seq }

    override fun ensureSchool(id: String, name: String) { schools.putIfAbsent(id, name) }
    override fun userByLogin(login: String) = users.values.firstOrNull { it.first.login == login.lowercase() }?.let { stored(it) }
    override fun userById(id: String) = users[id]?.let { stored(it) }
    private fun stored(p: Pair<UserDto, String?>) = p.let { (u, h) -> StoredUser(u.id, u.schoolId, u.role, u.login, h, u.active, u.instructorId) }
    override fun createUser(u: UserDto, passwordHash: String?) = synchronized(lock) {
        users[u.id] = u.copy(login = u.login.lowercase()) to (passwordHash ?: users[u.id]?.second); bump("u:${u.id}")
    }
    override fun upsertUsers(schoolId: String, users: List<UserDto>) = synchronized(lock) {
        users.forEach { u ->
            val cur = this.users[u.id]
            if (cur == null || (cur.first.schoolId == schoolId && cur.first.updatedAtMs < u.updatedAtMs)) {
                this.users[u.id] = u.copy(schoolId = schoolId, login = u.login.lowercase()) to cur?.second; bump("u:${u.id}")
            }
        }
    }
    override fun upsertCars(schoolId: String, cars: List<CarDto>) = synchronized(lock) {
        cars.forEach { x ->
            val cur = this.cars[x.id]
            if (cur == null || (cur.schoolId == schoolId && cur.updatedAtMs < x.updatedAtMs)) { this.cars[x.id] = x.copy(schoolId = schoolId); bump("c:${x.id}") }
        }
    }
    override fun upsertLesson(schoolId: String, l: LessonDto) = synchronized(lock) {
        val cur = lessons[l.id]
        if (cur == null || (cur.schoolId == schoolId && cur.updatedAtMs <= l.updatedAtMs)) { lessons[l.id] = l.copy(schoolId = schoolId); bump("l:${l.id}") }
    }
    override fun insertSamples(batch: SampleBatchDto): Int {
        val set = samples.getOrPut(batch.lessonId) { ConcurrentHashMap.newKeySet() }
        return batch.samples.count { set.add(it.tMs) }
    }
    override fun changes(schoolId: String, cursor: Long, limit: Int, studentId: String?, instructorId: String?, includeDirectory: Boolean) = synchronized(lock) {
        fun <T> pick(prefix: String, items: Collection<T>, id: (T) -> String, ok: (T) -> Boolean) = items.filter(ok)
            .map { Rev(revs.getValue(prefix + id(it)), it) }.filter { it.rev > cursor }.sortedBy { it.rev }.take(limit)
        val l = pick("l:", lessons.values, { it.id }) {
            it.schoolId == schoolId && (studentId == null || it.studentId == studentId) &&
                (instructorId == null || it.instructorId == instructorId || users[it.studentId]?.first?.instructorId == instructorId)
        }
        val u = if (includeDirectory) pick("u:", users.values.map { it.first }, { it.id }) { it.schoolId == schoolId } else emptyList()
        val c = if (includeDirectory) pick("c:", cars.values, { it.id }) { it.schoolId == schoolId } else emptyList()
        mergeChangePage(cursor, limit, l, u, c)
    }
    override fun lessonOwner(lessonId: String) = lessons[lessonId]?.let { it.schoolId to it.instructorId }
    override fun lessonStudentId(lessonId: String) = lessons[lessonId]?.studentId
    override fun sampleCount(lessonId: String) = samples[lessonId]?.size ?: 0
    override fun audit(userId: String?, action: String, details: String) { synchronized(auditLog) { auditLog += "$userId $action $details" } }
}
