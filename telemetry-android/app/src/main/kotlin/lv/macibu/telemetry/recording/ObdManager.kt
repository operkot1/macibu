package lv.macibu.telemetry.recording

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lv.macibu.telemetry.core.model.ObdReading
import lv.macibu.telemetry.core.obd.Elm327Client
import lv.macibu.telemetry.core.obd.ObdState
import lv.macibu.telemetry.core.obd.ObdTransport
import java.io.IOException
import java.util.UUID

/** ELM327 over Bluetooth Classic SPP (RFCOMM). */
class BluetoothObdTransport(private val socket: BluetoothSocket) : ObdTransport {
    private val input = socket.inputStream
    private val output = socket.outputStream

    override suspend fun write(command: String) = withContext(Dispatchers.IO) {
        while (input.available() > 0) input.read() // drop stale bytes
        output.write(command.toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    override suspend fun readUntilPrompt(timeoutMs: Long): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            if (input.available() > 0) {
                val b = input.read()
                if (b < 0) throw IOException("stream closed")
                if (b.toChar() == '>') break
                sb.append(b.toChar())
            } else {
                if (SystemClock.elapsedRealtime() > deadline) throw IOException("ELM timeout")
                delay(5)
            }
        }
        sb.toString()
    }

    override fun close() { runCatching { socket.close() } }
}

/**
 * Keeps an OBD2 connection alive for the duration of a lesson: connect → init → poll; on any
 * failure — close, back off and retry. Lesson recording never depends on OBD being up.
 */
class ObdManager(private val context: Context, private val onReading: (ObdReading) -> Unit, private val clock: () -> Long) {
    private val _state = MutableStateFlow(ObdState.DISCONNECTED)
    val state: StateFlow<ObdState> = _state
    private val _info = MutableStateFlow<String?>(null)
    val info: StateFlow<String?> = _info
    private var job: Job? = null

    fun start(scope: CoroutineScope, address: String) {
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            var backoff = 2_000L
            while (isActive) {
                var client: Elm327Client? = null
                try {
                    _state.value = ObdState.CONNECTING
                    val socket = connect(address)
                    client = Elm327Client(BluetoothObdTransport(socket))
                    _state.value = ObdState.INITIALIZING
                    if (!client.initialize()) {
                        _state.value = ObdState.NO_ECU
                        _info.value = "Адаптер ${client.adapterVersion ?: ""} не видит ЭБУ (зажигание выключено?)"
                        client.close()
                        delay(10_000)
                        continue
                    }
                    _info.value = "${client.adapterVersion ?: "ELM327"}, PID: ${client.supported.size}"
                    _state.value = ObdState.READY
                    backoff = 2_000L
                    while (isActive) onReading(client.poll(clock()))
                } catch (e: Exception) {
                    if (!isActive) break
                    _state.value = ObdState.ERROR
                    _info.value = e.message
                    client?.close()
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(30_000)
                }
            }
            _state.value = ObdState.DISCONNECTED
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        _state.value = ObdState.DISCONNECTED
    }

    @SuppressLint("MissingPermission") // BLUETOOTH_CONNECT is requested by the UI before pairing.
    private fun connect(address: String): BluetoothSocket {
        val adapter: BluetoothAdapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            ?: throw IOException("Bluetooth недоступен")
        if (!adapter.isEnabled) throw IOException("Bluetooth выключен")
        val device = adapter.getRemoteDevice(address)
        runCatching { adapter.cancelDiscovery() }
        val attempts = listOf<() -> BluetoothSocket>(
            { device.createRfcommSocketToServiceRecord(SPP) },
            { device.createInsecureRfcommSocketToServiceRecord(SPP) },
            // Many cheap ELM327 clones only accept a direct channel-1 connection.
            { device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(device, 1) as BluetoothSocket },
        )
        var last: Exception? = null
        for (make in attempts) {
            try {
                val s = make()
                s.connect()
                return s
            } catch (e: Exception) {
                last = e
            }
        }
        throw IOException("Не удалось подключиться к OBD2: ${last?.message}")
    }

    companion object {
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        @SuppressLint("MissingPermission")
        fun bondedDevices(context: Context): List<Pair<String, String>> = runCatching {
            (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.bondedDevices
                ?.map { (it.name ?: it.address) to it.address } ?: emptyList()
        }.getOrDefault(emptyList())
    }
}
