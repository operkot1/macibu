package lv.macibu.telemetry

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import lv.macibu.telemetry.data.db.AppDatabase
import lv.macibu.telemetry.data.repo.CarRepository
import lv.macibu.telemetry.data.repo.LessonRepository
import lv.macibu.telemetry.data.repo.LockoutStore
import lv.macibu.telemetry.data.repo.RawDataRetention
import lv.macibu.telemetry.data.repo.SessionManager
import lv.macibu.telemetry.data.repo.Settings
import lv.macibu.telemetry.data.repo.UserRepository
import lv.macibu.telemetry.data.security.DbKeyManager
import lv.macibu.telemetry.recording.DeviceCapabilities
import lv.macibu.telemetry.sync.SyncWorker
import org.osmdroid.config.Configuration as OsmConfig
import java.util.concurrent.TimeUnit

/** Manual dependency container — small app, no DI framework needed. */
class AppContainer(private val context: Context, private val dbOverride: AppDatabase? = null) {
    val settings = Settings(context)
    /** Opening the encrypted DB (Keystore decrypt + native SQLCipher load) is slow: [warmUp] starts it on IO at app start. */
    val db: AppDatabase by lazy { dbOverride ?: AppDatabase.create(context, DbKeyManager(context).passphrase()) }
    val sessions by lazy { SessionManager({ db }, LockoutStore.Persistent(settings)) }
    val retention by lazy { RawDataRetention(db, settings) }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Opens the database in the background and applies the raw-data retention policy. */
    fun warmUp() {
        appScope.launch {
            runCatching { db }
            runCatching { retention.purge() }
        }
        // When an instructor signs in, bring their old reports up to the current analysis (raw data permitting).
        appScope.launch {
            sessions.session.collect { s -> if (s != null) runCatching { if (lessons.reanalyzeOutdated() > 0) requestSync() } }
        }
    }
    val users by lazy { UserRepository(db, sessions) }
    val cars by lazy { CarRepository(db, sessions) }
    val lessons by lazy { LessonRepository(db, sessions) }
    val capabilities by lazy { DeviceCapabilities.detect(context) }
    /** Demo replay speed: 1 = real time; higher values speed up testing on the bench. */
    @Volatile var demoSpeedFactor: Int = 1
    val recordingChanged = MutableStateFlow(0L)

    fun notifyRecordingChanged() { recordingChanged.value = System.nanoTime() }

    private val netConstraint = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun requestSync() {
        if (settings.serverUrl.isBlank()) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            // APPEND_OR_REPLACE: a sync already running is not cancelled; the new one runs after it.
            "sync-now", ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(netConstraint)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build(),
        )
    }

    fun schedulePeriodicSync() {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "sync-periodic", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES).setConstraints(netConstraint)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build(),
        )
    }
}

class TelemetryApp : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        container = AppContainer(this)
        container.warmUp()
        OsmConfig.getInstance().apply {
            userAgentValue = "DrivingSchoolTelemetry/0.1"
            osmdroidBasePath = cacheDir.resolve("osm")
            osmdroidTileCache = cacheDir.resolve("osm/tiles")
        }
        container.schedulePeriodicSync()
    }

    override val workManagerConfiguration: Configuration get() = Configuration.Builder().build()
}
