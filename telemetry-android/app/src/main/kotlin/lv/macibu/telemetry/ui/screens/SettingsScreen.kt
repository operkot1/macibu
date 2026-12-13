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
    val syncStatus by container.settings.lastSyncStatus.collectAsState()
    val btLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        devices = if (ok) ObdManager.bondedDevices(ctx) else emptyList()
        if (!ok) message = "Нет разрешения Bluetooth"
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Настройки", onBack) { SecondaryButton("Выйти") { onLogout() } }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            message?.let { Text(it, color = C.Warn) }
            Card(Modifier.fillMaxWidth()) {
                Text("Диагностика устройства", style = MaterialTheme.typography.titleLarge)
                Text("${caps.manufacturer} ${caps.model}, Android ${caps.release} (API ${caps.sdkInt})")
                Text("Режим работы: ${caps.mode}", color = C.Accent)
                Text("Акселерометр: ${caps.accelerometer ?: "НЕТ"}${caps.accelMaxHz?.let { ", до $it Гц" } ?: ""}")
                Text("Гироскоп: ${caps.gyroscope ?: "НЕТ"}${caps.gyroMaxHz?.let { ", до $it Гц" } ?: ""}")
                Text("GPS: ${if (caps.gpsProvider) "есть" else "НЕТ"} · Bluetooth: ${if (caps.bluetooth) "есть" else "НЕТ"}")
                Text("Калибровка выполняется автоматически при первой остановке в каждой машине и сохраняется. Если магнитолу переустановили — нажмите «Сбросить калибровку».", color = C.Muted)
                SecondaryButton("Сбросить калибровку всех машин") {
                    scope.launch { container.db.calibrations().run { delete("default") }; message = "Калибровка будет выполнена заново при следующем занятии" }
                }
            }
            if (container.sessions.current().let { lv.macibu.telemetry.core.auth.AccessPolicy.has(it.role, Permission.CONFIGURE_DEVICE) }) {
                Card(Modifier.fillMaxWidth()) {
                    Text("OBD2-адаптер (ELM327, Bluetooth)", style = MaterialTheme.typography.titleLarge)
                    Text("Сначала создайте пару с адаптером в настройках Bluetooth Android (PIN обычно 1234 или 0000).", color = C.Muted)
                    Text("Выбран: ${obdName ?: "нет (режим без OBD2)"}")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SecondaryButton("Выбрать из сопряжённых") {
                            if (Build.VERSION.SDK_INT >= 31) btLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) else devices = ObdManager.bondedDevices(ctx)
                        }
                        SecondaryButton("Работать без OBD2") { container.settings.obdAddress = null; container.settings.obdName = null; obdName = null }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        devices.forEach { (name, addr) ->
                            FilterChip(false, { container.settings.obdAddress = addr; container.settings.obdName = name; obdName = name; devices = emptyList() }, label = { Text("$name ($addr)") })
                        }
                    }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Text("Облачная синхронизация", style = MaterialTheme.typography.titleLarge)
                Text("Все данные сначала сохраняются на устройстве. При появлении интернета они отправляются на сервер автошколы.", color = C.Muted)
                Field(server, "Адрес сервера (https://…)", { server = it })
                Field(srvLogin, "Логин на сервере", { srvLogin = it })
                Field(srvPass, "Пароль на сервере", { srvPass = it }, password = true)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(if (busy) "Подключение…" else "Подключить", enabled = !busy) {
                        if (!server.startsWith("https://")) { message = "Адрес должен начинаться с https://"; return@SecondaryButton }
                        busy = true
                        scope.launch {
                            message = runCatching {
                                val r = SyncWorker.login(server.trim().trimEnd('/'), srvLogin, srvPass, container.settings.deviceId)
                                container.settings.serverUrl = server
                                container.settings.syncToken = r.token
                                container.settings.pullCursor = 0 // another server or account: start the pull feed over
                                container.requestSync()
                                "Сервер подключён, синхронизация запущена"
                            }.getOrElse { "Ошибка подключения: ${it.message}" }
                            srvPass = ""
                            busy = false
                        }
                    }
                    SecondaryButton("Синхронизировать сейчас") { container.requestSync(); message = "Синхронизация поставлена в очередь" }
                }
                Text("Статус: ${syncStatus ?: "ещё не выполнялась"}", color = C.Muted)
            }
            Card(Modifier.fillMaxWidth()) {
                Text("Тестирование без автомобиля", style = MaterialTheme.typography.titleLarge)
                Text("Демо-данные генерируются физической моделью поездки и проходят через те же калибровку, анализ и отчёты. Все такие записи помечены «ДЕМО».", color = C.Muted)
                Text("Скорость воспроизведения демо-поездки:")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 2, 4, 8).forEach { f -> FilterChip(demoSpeed == f, { demoSpeed = f; container.demoSpeedFactor = f }, label = { Text("×$f") }) }
                }
                if (session.role != lv.macibu.telemetry.core.auth.Role.STUDENT) {
                    BigButton(if (busy) "Создание…" else "Создать демо-историю (8 занятий)", Modifier.fillMaxWidth(), enabled = !busy) {
                        busy = true
                        scope.launch { message = runCatching { DemoSeeder.seed(container) }.getOrElse { "Ошибка: ${it.message}" }; busy = false }
                    }
                    SecondaryButton("Удалить все демо-данные") { scope.launch { container.lessons.deleteDemo(); message = "Демо-занятия удалены" } }
                }
            }
        }
    }
}
