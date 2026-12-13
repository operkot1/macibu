package lv.macibu.telemetry.data.repo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import lv.macibu.telemetry.data.db.AppDatabase
import java.util.concurrent.TimeUnit

/**
 * Raw samples are ~5 MB per lesson hour, so a head unit used all day would fill up within months. Once a
 * lesson is finished and fully synced to the server, its raw samples are kept for [Settings.rawRetentionDays]
 * days and then deleted. The lesson, its report, score and summary stay; the report then behaves like a
 * lesson received through sync (no map, charts or event re-marking — see LessonDetails.hasRawData).
 */
class RawDataRetention(private val db: AppDatabase, private val settings: Settings) {
    /** Returns the number of deleted samples (0 when retention is "forever"). */
    suspend fun purge(now: Long = System.currentTimeMillis()): Int = withContext(Dispatchers.IO) {
        val days = settings.rawRetentionDays
        if (days <= 0) return@withContext 0
        db.samples().deleteSyncedOlderThan(now - TimeUnit.DAYS.toMillis(days.toLong()))
    }
}
