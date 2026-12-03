package io.github.matan1212345.wavtosheet.core.notate

import io.github.matan1212345.wavtosheet.core.model.Analysis
import io.github.matan1212345.wavtosheet.core.model.Edits
import kotlin.math.max

/**
 * One bar: its beat start times and end time. Positions inside a bar are in 16th notes
 * ("units"): a quarter-note beat is 4 units, an eighth-note beat 2.
 */
class Bar(
    val index: Int,
    val section: Int,
    val num: Int,
    val den: Int,
    val beats: DoubleArray,
    val end: Double,
) {
    val unitsPerBeat: Int get() = 16 / den
    val units: Int get() = num * unitsPerBeat
    val start: Double get() = beats[0]

    /** Fractional units at time [t], clamped to the bar. Time is interpolated between beats. */
    fun unitsAt(t: Double): Double {
        if (t <= beats[0]) return 0.0
        var j = beats.size - 1
        while (j > 0 && beats[j] > t) j--
        val next = if (j + 1 < beats.size) beats[j + 1] else end
        val span = next - beats[j]
        val frac = if (span > 1e-9) ((t - beats[j]) / span).coerceIn(0.0, 1.0) else 0.0
        return (j + frac) * unitsPerBeat
    }

    fun timeAt(units: Double): Double {
        val b = (units / unitsPerBeat).coerceIn(0.0, num.toDouble())
        val j = b.toInt().coerceAtMost(beats.size - 1)
        val next = if (j + 1 < beats.size) beats[j + 1] else end
        return beats[j] + (b - j) * (next - beats[j])
    }
}

class SectionLayout(
    val index: Int,
    val mark: String,
    val label: String,
    val firstBar: Int,
    val barCount: Int,
    /** Tempo of the written beat (quarter or eighth) in beats per minute. */
    val bpm: Double,
    val beatUnit: Int,
    val beatsPerBar: Int,
    val keyFifths: Int,
    val keyMinor: Boolean,
    val startSec: Double,
)

/** All bars of the song with their global positions in units. */
class Grid(val bars: List<Bar>, val sections: List<SectionLayout>) {
    val offsets: IntArray = IntArray(bars.size + 1).also { o ->
        for (i in bars.indices) o[i + 1] = o[i] + bars[i].units
    }
    val totalUnits: Int get() = offsets[bars.size]

    /** Fractional global units at time [t]. */
    fun unitsAt(t: Double): Double {
        if (bars.isEmpty()) return 0.0
        var lo = 0
        var hi = bars.size - 1
        var found = 0
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (bars[mid].start <= t) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        val bar = bars[found]
        if (t >= bar.end && found == bars.size - 1) return totalUnits.toDouble()
        return offsets[found] + bar.unitsAt(t)
    }

    /** The bar containing global unit [u]. */
    fun barAt(u: Int): Int {
        var lo = 0
        var hi = bars.size - 1
        var found = 0
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (offsets[mid] <= u) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        return found
    }

    fun sectionStartingAt(bar: Int): SectionLayout? = sections.firstOrNull { it.firstBar == bar }
}

object GridBuilder {
    fun build(a: Analysis, edits: Edits): Grid {
        val bars = ArrayList<Bar>()
        val layouts = ArrayList<SectionLayout>()
        for ((k, s) in a.sections.withIndex()) {
            val e = edits.sections[k.toString()]
            val factor = e?.tempoFactor ?: 1.0
            var beats = s.beats.toDoubleArray()
            var bpb = s.beatsPerBar
            var db = s.downbeat
            var bpm = s.bpm
            if (factor >= 1.5 && beats.size >= 2) {
                val out = DoubleArray(beats.size * 2)
                for (j in beats.indices) {
                    val next = if (j + 1 < beats.size) beats[j + 1] else beats[j] + (beats[j] - beats[j - 1])
                    out[2 * j] = beats[j]
                    out[2 * j + 1] = 0.5 * (beats[j] + next)
                }
                beats = out
                bpb *= 2
                db *= 2
                bpm *= 2
            } else if (factor <= 0.75 && beats.size >= 4) {
                val first = db % 2
                beats = beats.filterIndexed { j, _ -> j >= first && (j - first) % 2 == 0 }.toDoubleArray()
                bpb = max(1, (bpb + 1) / 2)
                db = (db - first) / 2
                bpm /= 2
            }
            val perBar = (e?.beatsPerBar ?: bpb).coerceIn(1, 32)
            val unit = e?.beatUnit ?: s.beatUnit
            val downbeat = ((db + (e?.downbeatShift ?: 0)) % perBar + perBar) % perBar
            val sectionEnd = if (k + 1 < a.sections.size) a.sections[k + 1].start
            else max(a.durationSec, beats.last() + 0.5 * (60.0 / bpm))
            val firstBar = bars.size
            var j = 0
            fun addBar(count: Int) {
                val bBeats = beats.copyOfRange(j, j + count)
                j += count
                val end = if (j < beats.size) beats[j] else sectionEnd
                bars.add(Bar(bars.size, k, count, unit, bBeats, max(end, bBeats.last() + 1e-3)))
            }
            if (downbeat in 1 until beats.size) addBar(downbeat)
            while (j < beats.size) addBar(minOf(perBar, beats.size - j))
            layouts.add(SectionLayout(
                index = k, mark = s.mark, label = e?.label ?: "", firstBar = firstBar,
                barCount = bars.size - firstBar, bpm = bpm, beatUnit = unit, beatsPerBar = perBar,
                keyFifths = s.keyFifths, keyMinor = s.keyMinor, startSec = beats.first(),
            ))
        }
        return Grid(bars, layouts)
    }
}
