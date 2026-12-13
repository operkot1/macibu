package lv.macibu.telemetry.core

import kotlinx.coroutines.test.runTest
import lv.macibu.telemetry.core.obd.Elm327Client
import lv.macibu.telemetry.core.obd.ObdParser
import lv.macibu.telemetry.core.obd.ObdTransport
import lv.macibu.telemetry.core.obd.Pid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ObdTest {
    @Test
    fun parsesStandardResponses() {
        assertEquals(1726, ObdParser.rpm(ObdParser.dataBytes("41 0C 1A F8\r", Pid.RPM)!!))
        assertEquals(60, ObdParser.speedKmh(ObdParser.dataBytes("410D3C", Pid.SPEED)!!))
        assertEquals(50, ObdParser.coolantC(ObdParser.dataBytes("SEARCHING...\r41 05 5A", Pid.COOLANT_TEMP)!!))
        assertNull(ObdParser.dataBytes("NO DATA", Pid.SPEED))
        assertNull(ObdParser.dataBytes("?", Pid.SPEED))
        assertNull(ObdParser.dataBytes("41 0C 1A F8", Pid.SPEED), "wrong PID must not be accepted")
    }

    @Test
    fun parsesElm327CloneQuirks() {
        // Headers left on despite ATH0: 11-bit CAN, spaced and unspaced; 29-bit CAN.
        assertEquals(50, ObdParser.speedKmh(ObdParser.dataBytes("7E8 03 41 0D 32", Pid.SPEED)!!))
        assertEquals(50, ObdParser.speedKmh(ObdParser.dataBytes("7E803410D32", Pid.SPEED)!!))
        assertEquals(50, ObdParser.speedKmh(ObdParser.dataBytes("18DAF110 03 41 0D 32", Pid.SPEED)!!))
        assertEquals(1000, ObdParser.rpm(ObdParser.dataBytes("7E8 04 41 0C 0F A0", Pid.RPM)!!))
        // Several ECUs answer: the first valid answer wins.
        assertEquals(50, ObdParser.speedKmh(ObdParser.dataBytes("7E8 03 41 0D 32\r7E9 03 41 0D 33", Pid.SPEED)!!))
        // Protocol search / bus init lines before the data.
        assertEquals(50, ObdParser.speedKmh(ObdParser.dataBytes("SEARCHING...\r41 0D 32", Pid.SPEED)!!))
        assertEquals(50, ObdParser.speedKmh(ObdParser.dataBytes("BUS INIT: ...OK\r41 0D 32", Pid.SPEED)!!))
        // Errors give no value (never a zero).
        for (err in listOf("STOPPED", "CAN ERROR", "BUS INIT: ...ERROR", "?", "NO DATA", "UNABLE TO CONNECT", "BUFFER FULL", "")) {
            assertNull(ObdParser.dataBytes(err, Pid.SPEED), "\"$err\" must not give a value")
        }
        // Marker must sit on a byte boundary: "x4 10 D3 2y" is not a speed answer.
        assertNull(ObdParser.dataBytes("04 10 D3 20", Pid.SPEED))
        // Supported PIDs with headers and two ECUs: union of both bitmaps.
        val s = ObdParser.supportedPids("7E8 06 41 00 80 00 00 00\r7E9 06 41 00 40 00 00 00", 0)
        assertEquals(setOf(0x01, 0x02), s)
    }

    @Test
    fun cloneWithoutElmBannerStillInitialises() = runTest {
        val c = Elm327Client(FakeElm(mapOf("ATZ" to "OBDII v2.1", "ATAT1" to "?", "0100" to "SEARCHING...\r7E8 06 41 00 18 18 80 00")))
        assertTrue(c.initialize())
        assertNull(c.adapterVersion)
        assertTrue(0x0D in c.supported)
    }

    @Test
    fun supportedPidsBitmap() {
        // BE 3E B8 13: classic example → 01,03,04,05,06,07,0B,0C,0D,0E,0F,10,11,13,15,1C,1F,20
        val s = ObdParser.supportedPids("41 00 BE 3E B8 13", 0)
        assertTrue(0x0C in s && 0x0D in s && 0x11 in s && 0x05 in s && 0x20 in s)
        assertTrue(0x02 !in s)
    }

    private class FakeElm(private val answers: Map<String, String>) : ObdTransport {
        val sent = mutableListOf<String>()
        private var last = ""
        override suspend fun write(command: String) { last = command.trim(); sent += last }
        override suspend fun readUntilPrompt(timeoutMs: Long) = answers[last] ?: "OK"
        override fun close() {}
    }

    @Test
    fun clientInitialisesAndPollsOnlySupportedPids() = runTest {
        val t = FakeElm(
            mapOf(
                "ATZ" to "\rELM327 v1.5", "0100" to "SEARCHING...\r41 00 18 18 80 00", // 04,05,0C,0D,11
                "010D" to "41 0D 32", "010C" to "41 0C 0F A0", "0111" to "41 11 40", "0105" to "41 05 7B", "0104" to "41 04 33",
            ),
        )
        val c = Elm327Client(t)
        assertTrue(c.initialize())
        assertEquals("ELM327 v1.5", c.adapterVersion)
        val r = c.poll(1000)
        assertEquals(50, r.speedKmh)
        assertEquals(1000, r.rpm)
        assertEquals(83, r.coolantC)
        assertTrue(r.throttlePct!! in 25f..25.2f)
        assertTrue("0120" !in t.sent, "0x20 not supported → 0120 must not be asked")
    }

    @Test
    fun noEcuReturnsFalse() = runTest {
        val c = Elm327Client(FakeElm(mapOf("0100" to "UNABLE TO CONNECT")))
        assertTrue(!c.initialize())
    }
}
