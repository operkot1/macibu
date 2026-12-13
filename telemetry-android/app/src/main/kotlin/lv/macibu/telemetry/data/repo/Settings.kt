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

    var lastPullMs: Long
        get() = p.getLong("last_pull", 0)
        set(v) = p.edit().putLong("last_pull", v).apply()

    private val _lastSync = MutableStateFlow(p.getString("last_sync_status", null))
    val lastSyncStatus: StateFlow<String?> = _lastSync
    fun setSyncStatus(s: String) { p.edit().putString("last_sync_status", s).apply(); _lastSync.value = s }
}
