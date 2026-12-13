package lv.macibu.telemetry.core.analysis

import lv.macibu.telemetry.core.model.TelemetrySample

/** Index range [from, to] (inclusive) of samples. */
data class Segment(val from: Int, val to: Int)

internal object Segments {
    /**
     * Contiguous runs where [predicate] holds; runs are split at time gaps > [maxGapMs] so that a
     * GPS/sensor dropout never glues two unrelated manoeuvres together.
     */
    fun runs(samples: List<TelemetrySample>, maxGapMs: Long, predicate: (TelemetrySample) -> Boolean): List<Segment> =
        runsIndexed(samples, maxGapMs) { predicate(samples[it]) }

    fun runsIndexed(samples: List<TelemetrySample>, maxGapMs: Long, predicate: (Int) -> Boolean): List<Segment> {
        val out = mutableListOf<Segment>()
        var start = -1
        for (i in samples.indices) {
            val ok = predicate(i)
            val gap = i > 0 && samples[i].tMs - samples[i - 1].tMs > maxGapMs
            if (start >= 0 && (!ok || gap)) {
                out += Segment(start, i - 1)
                start = -1
            }
            if (ok && start < 0) start = i
        }
        if (start >= 0) out += Segment(start, samples.lastIndex)
        return out
    }

    fun durationS(samples: List<TelemetrySample>, s: Segment): Float =
        (samples[s.to].tMs - samples[s.from].tMs) / 1000f
}
