package lv.macibu.telemetry.core.obd

import kotlinx.coroutines.delay
import lv.macibu.telemetry.core.model.ObdReading

/**
 * Byte transport to an ELM327-compatible adapter. The Android implementation wraps a Bluetooth
 * RFCOMM (SPP) socket; tests use a scripted fake.
 */
interface ObdTransport {
    suspend fun write(command: String)
    /** Reads until the ELM prompt '>' and returns everything before it. Throws on timeout/IO error. */
    suspend fun readUntilPrompt(timeoutMs: Long): String
    fun close()
}

/** Standard OBD2 mode 01 PIDs we poll. */
enum class Pid(val code: String, val bytes: Int) {
    ENGINE_LOAD("04", 1),
    COOLANT_TEMP("05", 1),
    RPM("0C", 2),
    SPEED("0D", 1),
    THROTTLE("11", 1),
}

object ObdParser {
    /**
     * Parses a mode-01 response such as "41 0C 1A F8" or "410C1AF8" (headers off, spaces on/off).
     * Returns the data bytes, or null for "NO DATA", "?", errors and mismatched PIDs.
     */
    fun dataBytes(response: String, pid: Pid): IntArray? {
        val lines = response.uppercase().split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        for (line in lines) {
            if (line.startsWith("SEARCHING") || line == pid.code || line.startsWith("01")) continue
            val hex = line.replace(" ", "")
            if (!hex.all { it in '0'..'9' || it in 'A'..'F' }) continue
            val marker = "41" + pid.code
            val pos = hex.indexOf(marker)
            if (pos < 0) continue
            val payload = hex.substring(pos + 4)
            if (payload.length < pid.bytes * 2) continue
            return IntArray(pid.bytes) { i -> payload.substring(i * 2, i * 2 + 2).toInt(16) }
        }
        return null
    }

    fun rpm(b: IntArray) = (b[0] * 256 + b[1]) / 4
    fun speedKmh(b: IntArray) = b[0]
    fun throttlePct(b: IntArray) = b[0] * 100f / 255f
    fun coolantC(b: IntArray) = b[0] - 40
    fun engineLoadPct(b: IntArray) = b[0] * 100f / 255f

    /** Parses the "0100"/"0120" supported-PIDs bitmap: returns supported PID numbers. */
    fun supportedPids(response: String, base: Int): Set<Int> {
        val hex = response.uppercase().replace(" ", "").replace("\r", "").replace("\n", "")
        val marker = "41" + "%02X".format(base)
        val pos = hex.indexOf(marker)
        if (pos < 0 || hex.length < pos + 12) return emptySet()
        val bits = hex.substring(pos + 4, pos + 12).toLong(16)
        return (1..32).filter { bits and (1L shl (32 - it)) != 0L }.map { base + it }.toSet()
    }
}

enum class ObdState { DISCONNECTED, CONNECTING, INITIALIZING, READY, NO_ECU, ERROR }

/**
 * ELM327 protocol driver: initialisation, supported-PID discovery and polling.
 * Unsupported PIDs are skipped instead of being reported as zeros.
 */
class Elm327Client(private val transport: ObdTransport, private val timeoutMs: Long = 2_500) {
    var supported: Set<Int> = emptySet()
        private set
    var adapterVersion: String? = null
        private set

    private suspend fun send(cmd: String, timeout: Long = timeoutMs): String {
        transport.write(cmd + "\r")
        return transport.readUntilPrompt(timeout)
    }

    /** Returns true if the ECU answered. Throws on transport failures. */
    suspend fun initialize(): Boolean {
        adapterVersion = send("ATZ", 4_000).lines().map { it.trim() }.firstOrNull { it.startsWith("ELM", true) }
        delay(300)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0")) send(c)
        // First request triggers protocol search, which can take several seconds.
        val r = send("0100", 10_000)
        val s = ObdParser.supportedPids(r, 0x00)
        if (s.isEmpty()) return false
        val all = s.toMutableSet()
        if (0x20 in s) all += ObdParser.supportedPids(send("0120"), 0x20)
        supported = all
        return true
    }

    private fun isSupported(p: Pid) = supported.isEmpty() || p.code.toInt(16) in supported

    private suspend fun query(p: Pid): IntArray? =
        if (!isSupported(p)) null else ObdParser.dataBytes(send("01" + p.code), p)

    /** One polling round. Fast-changing PIDs every call, slow ones every [slowEvery] calls. */
    private var round = 0
    suspend fun poll(nowMs: Long, slowEvery: Int = 10): ObdReading {
        val speed = query(Pid.SPEED)?.let(ObdParser::speedKmh)
        val rpm = query(Pid.RPM)?.let(ObdParser::rpm)
        val thr = query(Pid.THROTTLE)?.let(ObdParser::throttlePct)
        var coolant: Int? = null
        var load: Float? = null
        if (round++ % slowEvery == 0) {
            coolant = query(Pid.COOLANT_TEMP)?.let(ObdParser::coolantC)
            load = query(Pid.ENGINE_LOAD)?.let(ObdParser::engineLoadPct)
        }
        return ObdReading(nowMs, rpm = rpm, speedKmh = speed, throttlePct = thr, coolantC = coolant, engineLoadPct = load)
    }

    fun close() = transport.close()
}
