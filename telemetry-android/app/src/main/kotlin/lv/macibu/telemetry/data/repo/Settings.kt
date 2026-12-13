package lv.macibu.telemetry.data.repo

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/** Device-level settings (not personal data). */
class Settings(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val deviceId: String = p.getString("device_id", null) ?: UUID.randomUUID().toString().also { p.edit().putString("device_id", it).apply() }

    var serverUrl: String
        get() = p.getString("server_url", "") ?: ""
        set(v) = p.edit().putString("server_url", v.trim().trimEnd('/')).apply()

    var obdAddress: String?
        get() = p.getString("obd_address", null)
        set(v) = p.edit().putString("obd_address", v).apply()

    var obdName: String?
        get() = p.getString("obd_name", null)
        set(v) = p.edit().putString("obd_name", v).apply()

    var syncToken: String?
        get() = p.getString("sync_token", null)
        set(v) = p.edit().putString("sync_token", v).apply()

    /** Server change number of the last applied pull page (0 = pull everything). Reset when the server account changes. */
    var pullCursor: Long
        get() = p.getLong("pull_cursor", 0)
        set(v) = p.edit().putLong("pull_cursor", v).apply()

    /**
     * Days to keep raw samples of finished lessons that are fully synced (0 = keep forever). The report,
     * score and summary stay; only the map, charts and moment inspection of old lessons go away.
     */
    var rawRetentionDays: Int
        get() = p.getInt("raw_retention_days", DEFAULT_RAW_RETENTION_DAYS)
        set(v) = p.edit().putInt("raw_retention_days", v).apply()

    /** Light theme (dark is the default: the app is used in a car). */
    var lightTheme: Boolean
        get() = p.getBoolean("light_theme", false)
        set(v) = p.edit().putBoolean("light_theme", v).apply()

    /** Local login lockout, persisted so restarting the app does not reset it. */
    var failedLogins: Int
        get() = p.getInt("failed_logins", 0)
        set(v) = p.edit().putInt("failed_logins", v).apply()
    var loginLockedUntilMs: Long
        get() = p.getLong("login_locked_until", 0)
        set(v) = p.edit().putLong("login_locked_until", v).apply()

    private val _lastSync = MutableStateFlow(p.getString("last_sync_status", null))
    val lastSyncStatus: StateFlow<String?> = _lastSync
    fun setSyncStatus(s: String) { p.edit().putString("last_sync_status", s).apply(); _lastSync.value = s }

    companion object {
        const val DEFAULT_RAW_RETENTION_DAYS = 90
        val RAW_RETENTION_CHOICES = listOf(30, 90, 365, 0)
    }
}
