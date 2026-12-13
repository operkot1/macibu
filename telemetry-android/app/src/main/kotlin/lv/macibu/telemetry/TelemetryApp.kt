package lv.macibu.telemetry

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.flow.MutableStateFlow
import lv.macibu.telemetry.data.db.AppDatabase
import lv.macibu.telemetry.data.repo.CarRepository
import lv.macibu.telemetry.data.repo.LessonRepository
import lv.macibu.telemetry.data.repo.SessionManager
import lv.macibu.telemetry.data.repo.Settings
import lv.macibu.telemetry.data.repo.UserRepository
import lv.macibu.telemetry.data.security.DbKeyManager
import lv.macibu.telemetry.recording.DeviceCapabilities
import lv.macibu.telemetry.sync.SyncWorker
import org.osmdroid.config.Configuration as OsmConfig
import java.util.concurrent.TimeUnit

/** Manual dependency container — small app, no DI framework needed. */
class AppContainer(private val context: Context) {
    val settings = Settings(context)
    val db: AppDatabase by lazy { AppDatabase.create(context, DbKeyManager(context).passphrase()) }
    val sessions by lazy { SessionManager(db) }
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
            "sync-now", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(netConstraint).build(),
        )
    }

    fun schedulePeriodicSync() {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "sync-periodic", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES).setConstraints(netConstraint).build(),
        )
    }
}

class TelemetryApp : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        OsmConfig.getInstance().apply {
            userAgentValue = "DrivingSchoolTelemetry/0.1"
            osmdroidBasePath = cacheDir.resolve("osm")
            osmdroidTileCache = cacheDir.resolve("osm/tiles")
        }
        container.schedulePeriodicSync()
    }

    override val workManagerConfiguration: Configuration get() = Configuration.Builder().build()
}
