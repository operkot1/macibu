package lv.macibu.telemetry

import lv.macibu.telemetry.ui.components.ChartSeries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Downsampling for report charts: bounded size, peaks preserved, recording gaps kept as breaks. */
class ChartSeriesTest {
    private data class P(val t: Long, val v: Float?)

    @Test fun hourLongLessonIsBoundedAndKeepsTheBrakingSpike() {
        // 1 h at 5 Hz, flat 0.5 m/s² with one 0.4 s spike of −6.5 m/s² in the middle.
        val pts = (0 until 18_000).map { i -> P(i * 200L, if (i in 9_000..9_001) -6.5f else 0.5f) }
        val s = ChartSeries.of(pts, buckets = 600, time = { it.t }) { it.v }
        assertTrue("bounded: ${s.size}", s.size <= 1_200)
        assertEquals(-6.5f, s.minV, 0f)
        assertEquals(0.5f, s.maxV, 0f)
        assertTrue("time order", (1 until s.size).all { s.t[it] > s.t[it - 1] })
        assertFalse("no false breaks in continuous data", s.breakBefore.any { it })
    }

    @Test fun gapsSurviveDownsamplingAsBreaks() {
        // Two 20-minute stretches with a 2-minute recording gap between them; nulls are skipped.
        val a = (0 until 6_000).map { P(it * 200L, 1f) }
        val b = (0 until 6_000).map { P(1_320_000L + it * 200L, if (it % 7 == 0) null else 2f) }
        val s = ChartSeries.of(a + b, buckets = 300, time = { it.t }) { it.v }
        assertEquals(1, s.breakBefore.count { it })
        val i = s.breakBefore.indexOfFirst { it }
        assertEquals(1f, s.v[i - 1], 0f)
        assertEquals(2f, s.v[i], 0f)
    }

    @Test fun shortSeriesIsKeptAsIs() {
        val pts = listOf(P(0, 1f), P(200, null), P(400, 3f), P(5_000, 2f))
        val s = ChartSeries.of(pts, time = { it.t }) { it.v }
        assertEquals(3, s.size)
        assertTrue(s.breakBefore[2]) // 4.6 s gap
    }
}
