package lv.macibu.telemetry.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.auth.Permission
import lv.macibu.telemetry.data.repo.Settings
import lv.macibu.telemetry.demo.DemoSeeder
import lv.macibu.telemetry.recording.ObdManager
import lv.macibu.telemetry.sync.SyncWorker
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.components.SecondaryButton
import lv.macibu.telemetry.ui.theme.C

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(container: AppContainer, onBack: () -> Unit, onLogout: () -> Unit) {
    val ctx = LocalContext.current
    val session = container.sessions.current()
    val caps = container.capabilities
    val scope = rememberCoroutineScope()
    var obdName by remember { mutableStateOf(container.settings.obdName) }
    var devices by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var server by remember { mutableStateOf(container.settings.serverUrl) }
    var srvLogin by remember { mutableStateOf("") }
    var srvPass by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var demoSpeed by remember { mutableStateOf(container.demoSpeedFactor) }
    var retention by remember { mutableStateOf(container.settings.rawRetentionDays) }
    val syncStatus by container.settings.lastSyncStatus.collectAsState()
    val btLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        devices = if (ok) ObdManager.bondedDevices(ctx) else emptyList()
        if (!ok) message = "No Bluetooth permission"
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Settings", onBack) { SecondaryButton("Sign out") { onLogout() } }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            message?.let { Text(it, color = C.Warn) }
            Card(Modifier.fillMaxWidth()) {
                Text("Device diagnostics", style = MaterialTheme.typography.titleLarge)
                Text("${caps.manufacturer} ${caps.model}, Android ${caps.release} (API ${caps.sdkInt})")
                Text("Mode: ${caps.mode}", color = C.Accent)
                Text("Accelerometer: ${caps.accelerometer ?: "NONE"}${caps.accelMaxHz?.let { ", up to $it Hz" } ?: ""}")
                Text("Gyroscope: ${caps.gyroscope ?: "NONE"}${caps.gyroMaxHz?.let { ", up to $it Hz" } ?: ""}")
                Text("GPS: ${if (caps.gpsProvider) "yes" else "NONE"} · Bluetooth: ${if (caps.bluetooth) "yes" else "NONE"}")
                Text("Calibration runs automatically at the first stop in each car and is saved. If the head unit was remounted, tap \"Reset calibration\".", color = C.Muted)
                SecondaryButton("Reset calibration for all cars") {
                    scope.launch { container.db.calibrations().run { delete("default") }; message = "Calibration will run again during the next lesson" }
                }
            }
            if (container.sessions.current().let { lv.macibu.telemetry.core.auth.AccessPolicy.has(it.role, Permission.CONFIGURE_DEVICE) }) {
                Card(Modifier.fillMaxWidth()) {
                    Text("OBD2 adapter (ELM327, Bluetooth)", style = MaterialTheme.typography.titleLarge)
                    Text("First pair the adapter in Android Bluetooth settings (PIN is usually 1234 or 0000).", color = C.Muted)
                    Text("Selected: ${obdName ?: "none (no OBD2 mode)"}")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SecondaryButton("Choose from paired") {
                            if (Build.VERSION.SDK_INT >= 31) btLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) else devices = ObdManager.bondedDevices(ctx)
                        }
                        SecondaryButton("Work without OBD2") { container.settings.obdAddress = null; container.settings.obdName = null; obdName = null }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        devices.forEach { (name, addr) ->
                            FilterChip(false, { container.settings.obdAddress = addr; container.settings.obdName = name; obdName = name; devices = emptyList() }, label = { Text("$name ($addr)") })
                        }
                    }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Text("Cloud sync", style = MaterialTheme.typography.titleLarge)
                Text("All data is saved on the device first and sent to the driving school server when internet is available.", color = C.Muted)
                Field(server, "Server address (https://…)", { server = it })
                Field(srvLogin, "Server login", { srvLogin = it })
                Field(srvPass, "Server password", { srvPass = it }, password = true)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(if (busy) "Connecting…" else "Connect", enabled = !busy) {
                        if (!server.startsWith("https://")) { message = "Address must start with https://"; return@SecondaryButton }
                        busy = true
                        scope.launch {
                            message = runCatching {
                                val r = SyncWorker.login(server.trim().trimEnd('/'), srvLogin, srvPass, container.settings.deviceId)
                                container.settings.serverUrl = server
                                container.settings.syncToken = r.token
                                container.settings.pullCursor = 0 // another server or account: start the pull feed over
                                container.requestSync()
                                "Server connected, sync started"
                            }.getOrElse { "Connection error: ${it.message}" }
                            srvPass = ""
                            busy = false
                        }
                    }
                    SecondaryButton("Sync now") { container.requestSync(); message = "Sync queued" }
                }
                Text("Status: ${syncStatus ?: "never synced"}", color = C.Muted)
            }
            if (session.role == lv.macibu.telemetry.core.auth.Role.ADMIN) {
                Card(Modifier.fillMaxWidth()) {
                    Text("Raw data storage", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Raw sensor data takes about 5 MB per lesson hour. After a lesson has been sent to the server, its raw data " +
                            "is kept on this device for the chosen period and then deleted. Reports and scores stay; old lessons then " +
                            "show no map, charts or event re-marking. Lessons not yet sent are never deleted.",
                        color = C.Muted,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Settings.RAW_RETENTION_CHOICES.forEach { d ->
                            FilterChip(
                                retention == d,
                                {
                                    retention = d
                                    container.settings.rawRetentionDays = d
                                    scope.launch { val n = container.retention.purge(); if (n > 0) message = "Deleted $n old raw samples" }
                                },
                                label = { Text(if (d == 0) "Keep forever" else "$d days") },
                            )
                        }
                    }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Text("Testing without a car", style = MaterialTheme.typography.titleLarge)
                Text("Demo data comes from a physical drive model and goes through the same calibration, analysis and reports. All such records are marked \"DEMO\".", color = C.Muted)
                Text("Demo drive playback speed:")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 2, 4, 8).forEach { f -> FilterChip(demoSpeed == f, { demoSpeed = f; container.demoSpeedFactor = f }, label = { Text("×$f") }) }
                }
                if (session.role != lv.macibu.telemetry.core.auth.Role.STUDENT) {
                    BigButton(if (busy) "Creating…" else "Create demo history (8 lessons)", Modifier.fillMaxWidth(), enabled = !busy) {
                        busy = true
                        scope.launch { message = runCatching { DemoSeeder.seed(container) }.getOrElse { "Error: ${it.message}" }; busy = false }
                    }
                    SecondaryButton("Delete all demo data") { scope.launch { container.lessons.deleteDemo(); message = "Demo lessons deleted" } }
                }
            }
        }
    }
}
