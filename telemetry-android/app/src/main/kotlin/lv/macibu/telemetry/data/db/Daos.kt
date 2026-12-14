package lv.macibu.telemetry.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface UserDao {
    @Query("SELECT COUNT(*) FROM users WHERE role = 'ADMIN' AND active = 1") suspend fun adminCount(): Int
    @Query("SELECT * FROM users WHERE login = :login LIMIT 1") suspend fun byLogin(login: String): UserEntity?
    @Query("SELECT * FROM users WHERE id = :id") suspend fun byId(id: String): UserEntity?
    @Query("SELECT * FROM users WHERE role = :role ORDER BY active DESC, displayName") fun observeByRole(role: String): Flow<List<UserEntity>>
    @Query("SELECT * FROM users WHERE role = 'STUDENT' AND instructorId = :instructorId AND active = 1 ORDER BY displayName")
    fun observeStudentsOf(instructorId: String): Flow<List<UserEntity>>
    @Query("SELECT * FROM users WHERE role = 'STUDENT' AND active = 1 ORDER BY displayName") fun observeActiveStudents(): Flow<List<UserEntity>>
    @Query("SELECT * FROM users") fun observeAll(): Flow<List<UserEntity>>
    @Query("SELECT * FROM users WHERE dirty = 1") suspend fun dirty(): List<UserEntity>
    /** Only if not edited since it was read for the push ([updatedAtMs] unchanged): a later edit stays dirty. */
    @Query("UPDATE users SET dirty = 0 WHERE id = :id AND updatedAtMs = :updatedAtMs") suspend fun markClean(id: String, updatedAtMs: Long)
    @Upsert suspend fun upsert(u: UserEntity)
}

@Dao
interface CarDao {
    @Query("SELECT * FROM cars ORDER BY active DESC, plate") fun observeAll(): Flow<List<CarEntity>>
    @Query("SELECT * FROM cars WHERE id = :id") suspend fun byId(id: String): CarEntity?
    @Query("SELECT * FROM cars WHERE dirty = 1") suspend fun dirty(): List<CarEntity>
    @Query("UPDATE cars SET dirty = 0 WHERE id = :id AND updatedAtMs = :updatedAtMs") suspend fun markClean(id: String, updatedAtMs: Long)
    @Upsert suspend fun upsert(c: CarEntity)
}

private const val ROW = """SELECT l.id, l.studentId, l.instructorId, l.carId, l.startMs, l.endMs, l.status, l.isDemo, l.overallScore,
    l.distanceM, l.durationS, l.totalEvents, l.instructorGrade, s.displayName AS studentName, i.displayName AS instructorName,
    c.plate AS carPlate FROM lessons l LEFT JOIN users s ON s.id = l.studentId LEFT JOIN users i ON i.id = l.instructorId
    LEFT JOIN cars c ON c.id = l.carId"""

data class LessonRow(
    val id: String, val studentId: String, val instructorId: String, val carId: String?, val startMs: Long, val endMs: Long?,
    val status: String, val isDemo: Boolean, val overallScore: Int?, val distanceM: Double, val durationS: Long,
    val totalEvents: Int, val instructorGrade: Int?, val studentName: String?, val instructorName: String?, val carPlate: String?,
)

@Dao
interface LessonDao {
    @Query("$ROW ORDER BY l.startMs DESC") fun observeAll(): Flow<List<LessonRow>>
    @Query("$ROW WHERE l.studentId = :studentId ORDER BY l.startMs DESC") fun observeForStudent(studentId: String): Flow<List<LessonRow>>
    @Query("$ROW WHERE l.instructorId = :instructorId OR l.studentId IN (SELECT id FROM users WHERE instructorId = :instructorId) ORDER BY l.startMs DESC")
    fun observeForInstructor(instructorId: String): Flow<List<LessonRow>>
    @Query("SELECT * FROM lessons WHERE id = :id") suspend fun byId(id: String): LessonEntity?
    @Query("SELECT * FROM lessons WHERE id = :id") fun observe(id: String): Flow<LessonEntity?>
    @Query("SELECT * FROM lessons WHERE status = 'RECORDING' ORDER BY startMs DESC LIMIT 1") suspend fun activeRecording(): LessonEntity?
    @Query("SELECT * FROM lessons WHERE studentId = :studentId AND status = 'FINISHED' AND startMs < :beforeMs ORDER BY startMs")
    suspend fun finishedBefore(studentId: String, beforeMs: Long): List<LessonEntity>
    @Query("SELECT * FROM lessons WHERE studentId = :studentId AND status = 'FINISHED' ORDER BY startMs") fun observeFinishedForStudent(studentId: String): Flow<List<LessonEntity>>
    @Query("SELECT * FROM lessons WHERE status = 'FINISHED'") fun observeFinished(): Flow<List<LessonEntity>>
    @Query("SELECT * FROM lessons WHERE dirty = 1 AND status = 'FINISHED'") suspend fun dirtyFinished(): List<LessonEntity>
    @Query("UPDATE lessons SET dirty = 0 WHERE id = :id AND updatedAtMs = :updatedAtMs") suspend fun markClean(id: String, updatedAtMs: Long)
    @Upsert suspend fun upsert(l: LessonEntity)
    @Query("DELETE FROM lessons WHERE isDemo = 1") suspend fun deleteDemo()
    /** Finished lessons of an instructor whose stored report does not carry [versionMarker] (an older analysis). */
    @Query("SELECT id FROM lessons WHERE instructorId = :instructorId AND status = 'FINISHED' AND reportJson IS NOT NULL AND reportJson NOT LIKE :versionMarker ORDER BY startMs DESC")
    suspend fun withOutdatedReport(instructorId: String, versionMarker: String): List<String>
}

@Dao
interface SampleDao {
    @Insert suspend fun insertAll(s: List<SampleEntity>)
    @Query("SELECT * FROM samples WHERE lessonId = :lessonId ORDER BY tMs") suspend fun forLesson(lessonId: String): List<SampleEntity>
    @Query("SELECT MAX(tMs) FROM samples WHERE lessonId = :lessonId") suspend fun lastT(lessonId: String): Long?
    @Query("SELECT COUNT(*) FROM samples WHERE lessonId = :lessonId") suspend fun count(lessonId: String): Int
    @Query("SELECT * FROM samples WHERE lessonId = :lessonId AND synced = 0 ORDER BY tMs LIMIT :limit") suspend fun unsynced(lessonId: String, limit: Int): List<SampleEntity>
    @Query("UPDATE samples SET synced = 1 WHERE rowId IN (:ids)") suspend fun markSynced(ids: List<Long>)
    @Query("DELETE FROM samples WHERE lessonId IN (SELECT id FROM lessons WHERE isDemo = 1)") suspend fun deleteDemo()

    /**
     * Raw-data retention: deletes samples of real lessons that finished before [cutoffMs], whose lesson row is
     * synced (dirty = 0) and none of whose samples are still waiting to be sent. Recording, unsynced and demo
     * lessons are never touched. Returns the number of deleted rows.
     */
    @Query(
        """DELETE FROM samples WHERE lessonId IN (
            SELECT l.id FROM lessons l
            WHERE l.status = '${LessonStatus.FINISHED}' AND l.dirty = 0 AND l.isDemo = 0 AND l.endMs IS NOT NULL AND l.endMs < :cutoffMs
              AND NOT EXISTS (SELECT 1 FROM samples s WHERE s.lessonId = l.id AND s.synced = 0)
        )""",
    )
    suspend fun deleteSyncedOlderThan(cutoffMs: Long): Int
}

@Dao
interface ReviewDao {
    @Query("SELECT * FROM event_reviews WHERE lessonId = :lessonId") suspend fun forLesson(lessonId: String): List<EventReviewEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(r: EventReviewEntity)
    @Query("DELETE FROM event_reviews WHERE lessonId = :lessonId AND eventId = :eventId") suspend fun delete(lessonId: String, eventId: String)
    @Query("DELETE FROM event_reviews WHERE lessonId = :lessonId") suspend fun deleteForLesson(lessonId: String)
}

@Dao
interface CalibrationDao {
    @Query("SELECT * FROM calibrations WHERE carKey = :key") suspend fun get(key: String): CalibrationEntity?
    @Upsert suspend fun put(c: CalibrationEntity)
    @Query("DELETE FROM calibrations WHERE carKey = :key") suspend fun delete(key: String)
    @Query("DELETE FROM calibrations") suspend fun clear()
}
