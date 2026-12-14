package lv.macibu.telemetry.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.TabletAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.auth.AccessPolicy
import lv.macibu.telemetry.core.auth.Permission
import lv.macibu.telemetry.core.auth.Role
import lv.macibu.telemetry.data.repo.Settings
import lv.macibu.telemetry.demo.DemoSeeder
import lv.macibu.telemetry.recording.ObdManager
import lv.macibu.telemetry.sync.SyncWorker
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.ListRow
import lv.macibu.telemetry.ui.components.ScreenHeader
import lv.macibu.telemetry.ui.components.SecondaryButton
import lv.macibu.telemetry.ui.theme.C
import lv.macibu.telemetry.ui.theme.ThemeState

/**
 * Settings as grouped sections (two columns on wide screens). [onBack] is null inside the signed-in
 * frame (navigation rail) and non-null when opened as a standalone screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(container: AppContainer, onBack: (() -> Unit)?, onLogout: () -> Unit) {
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
    var light by remember { mutableStateOf(container.settings.lightTheme) }
    val syncStatus by container.settings.lastSyncStatus.collectAsState()
    val btLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        devices = if (ok) ObdManager.bondedDevices(ctx) else emptyList()
        if (!ok) message = "No Bluetooth permission"
    }
    val canConfigure = AccessPolicy.has(session.role, Permission.CONFIGURE_DEVICE)

    // ----- Sections (each is a self-contained card) -----
    val appearance: @Composable () -> Unit = {
        Section(Icons.Outlined.Palette, "Appearance", "Dark is easier on the eyes at night; light reads better in direct sun.") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ThemeOption("Dark", Icons.Outlined.DarkMode, selected = !light, modifier = Modifier.weight(1f)) {
                    light = false; container.settings.lightTheme = false; ThemeState.light = false
                }
                ThemeOption("Light", Icons.Outlined.LightMode, selected = light, modifier = Modifier.weight(1f)) {
                    light = true; container.settings.lightTheme = true; ThemeState.light = true
                }
            }
        }
    }
    val diagnostics: @Composable () -> Unit = {
        Section(Icons.Outlined.TabletAndroid, "Device diagnostics", "${caps.manufacturer} ${caps.model} · Android ${caps.release} (API ${caps.sdkInt})") {
            InfoLine("Mode", caps.mode.toString(), C.Accent)
            InfoLine("Accelerometer", caps.accelerometer?.let { a -> a + (caps.accelMaxHz?.let { ", up to $it Hz" } ?: "") }, null)
            InfoLine("Gyroscope", caps.gyroscope?.let { g -> g + (caps.gyroMaxHz?.let { ", up to $it Hz" } ?: "") }, null)
            InfoLine("GPS", if (caps.gpsProvider) "yes" else null, null)
            InfoLine("Bluetooth", if (caps.bluetooth) "yes" else null, null)
            Hint("Calibration runs automatically and is checked again at every stop: a device that was moved or lies differently is noticed and recalibrated. A tablet must lie firmly; one that slides gives false events.")
            SecondaryButton("Reset calibration for all cars") {
                scope.launch { container.db.calibrations().clear(); message = "Calibration will run again during the next lesson" }
            }
        }
    }
    val obd: @Composable () -> Unit = {
        Section(Icons.Outlined.Bluetooth, "OBD2 adapter", "ELM327 over Bluetooth. Pair it first in Android Bluetooth settings (PIN usually 1234 or 0000).") {
            InfoLine("Selected", obdName ?: "none — recording without OBD2", if (obdName != null) C.Accent else C.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Choose from paired", icon = Icons.Outlined.Bluetooth) {
                    if (Build.VERSION.SDK_INT >= 31) btLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) else devices = ObdManager.bondedDevices(ctx)
                }
                SecondaryButton("Work without OBD2") { container.settings.obdAddress = null; container.settings.obdName = null; obdName = null }
            }
            devices.forEach { (name, addr) ->
                ListRow(name, subtitle = addr, onClick = { container.settings.obdAddress = addr; container.settings.obdName = name; obdName = name; devices = emptyList() })
            }
        }
    }
    val sync: @Composable () -> Unit = {
        Section(Icons.Outlined.CloudSync, "Cloud sync", "Data is saved on the device first and sent to the school server when internet is available.") {
            Field(server, "Server address (https://…)", { server = it })
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Field(srvLogin, "Server login", { srvLogin = it }, modifier = Modifier.weight(1f))
                Field(srvPass, "Server password", { srvPass = it }, password = true, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton(if (busy) "Connecting…" else "Connect", enabled = !busy) {
                    if (!server.startsWith("https://")) { message = "Address must start with https://"; return@BigButton }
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
                SecondaryButton("Sync now", icon = Icons.Outlined.CloudSync) { container.requestSync(); message = "Sync queued" }
            }
            InfoLine("Status", syncStatus ?: "never synced", C.Muted)
        }
    }
    val storage: @Composable () -> Unit = {
        Section(Icons.Outlined.Storage, "Raw data storage", "Raw sensor data takes about 5 MB per lesson hour.") {
            Hint(
                "After a lesson has been sent to the server, its raw data is kept on this device for the chosen period and then deleted. " +
                    "Reports and scores stay; old lessons then show no map, charts or event re-marking. Lessons not yet sent are never deleted.",
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Settings.RAW_RETENTION_CHOICES.forEach { d ->
                    Segment(if (d == 0) "Keep forever" else "$d days", retention == d) {
                        retention = d
                        container.settings.rawRetentionDays = d
                        scope.launch { val n = container.retention.purge(); if (n > 0) message = "Deleted $n old raw samples" }
                    }
                }
            }
        }
    }
    val demo: @Composable () -> Unit = {
        Section(Icons.Outlined.Science, "Testing without a car", "Demo data comes from a physical drive model and goes through the same calibration, analysis and reports. It is always marked \"DEMO\".") {
            Text("Demo drive playback speed", style = MaterialTheme.typography.titleSmall, color = C.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 4, 8).forEach { f -> Segment("×$f", demoSpeed == f) { demoSpeed = f; container.demoSpeedFactor = f } }
            }
            if (session.role != Role.STUDENT) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(if (busy) "Creating…" else "Create demo history (8 lessons)", enabled = !busy, icon = Icons.Outlined.Science) {
                        busy = true
                        scope.launch { message = runCatching { DemoSeeder.seed(container) }.getOrElse { "Error: ${it.message}" }; busy = false }
                    }
                    SecondaryButton("Delete demo data", tint = C.Danger) { scope.launch { container.lessons.deleteDemo(); message = "Demo lessons deleted" } }
                }
            }
        }
    }
    val account: @Composable () -> Unit = {
        Card(Modifier.fillMaxWidth(), padding = 8.dp) {
            ListRow(
                "Sign out", subtitle = "${session.displayName} · ${session.role.title}",
                leading = { IconBubble(Icons.AutoMirrored.Outlined.Logout, C.Danger) },
                onClick = onLogout,
            )
        }
    }

    val left = buildList<@Composable () -> Unit> {
        add(sync); if (canConfigure) add(obd); if (session.role == Role.ADMIN) add(storage)
    }
    val right = listOf(appearance, diagnostics, demo)

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Settings", onBack, subtitle = "This head unit and your account")
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 840.dp
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                message?.let { Banner(it) { message = null } }
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { left.forEach { it() } }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { right.forEach { it() } }
                    }
                } else {
                    Column(Modifier.widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        (listOf(appearance) + left + listOf(diagnostics, demo)).forEach { it() }
                    }
                }
                account()
            }
        }
    }
}

/** Card with an icon bubble, title, one-line description and content. */
@Composable
private fun Section(icon: ImageVector, title: String, description: String?, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconBubble(icon, C.Accent)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                if (description != null) Text(description, style = MaterialTheme.typography.bodyMedium, color = C.Muted)
            }
        }
        Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun IconBubble(icon: ImageVector, tint: Color) {
    Box(Modifier.size(40.dp).background(C.Surface2, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

/** Label on the left, value on the right; null value = "none" in muted red. */
@Composable
private fun InfoLine(label: String, value: String?, color: Color?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = C.Muted, modifier = Modifier.weight(0.4f))
        Text(
            value ?: "none", style = MaterialTheme.typography.bodyLarge, color = color ?: if (value == null) C.Danger else C.Text,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.6f),
        )
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = C.Faint)

/** Segmented choice: soft tint + hairline when selected. */
@Composable
private fun Segment(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.background(if (selected) C.AccentSoft else C.Surface2, shape)
            .then(if (selected) Modifier.border(1.dp, C.Accent, shape) else Modifier)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (selected) Icon(Icons.Outlined.Check, null, tint = C.Accent, modifier = Modifier.size(16.dp))
        Text(label, style = MaterialTheme.typography.titleSmall, color = if (selected) C.Text else C.Muted)
    }
}

@Composable
private fun ThemeOption(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.background(if (selected) C.AccentSoft else C.Surface2, shape)
            .then(if (selected) Modifier.border(1.dp, C.Accent, shape) else Modifier)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, tint = if (selected) C.Accent else C.Muted)
        Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Outlined.Check, null, tint = C.Accent, modifier = Modifier.size(18.dp))
    }
}

/** Dismissible status message at the top of the page. */
@Composable
private fun Banner(text: String, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(C.Surface2, RoundedCornerShape(14.dp)).clickable(onClick = onDismiss).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Outlined.Info, null, tint = C.Warn, modifier = Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text("Dismiss", style = MaterialTheme.typography.labelMedium, color = C.Muted)
    }
}
