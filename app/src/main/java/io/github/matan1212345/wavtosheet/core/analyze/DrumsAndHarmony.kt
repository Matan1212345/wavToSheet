package io.github.matan1212345.wavtosheet.core.analyze

import io.github.matan1212345.wavtosheet.core.dsp.Features
import io.github.matan1212345.wavtosheet.core.dsp.Peaks
import io.github.matan1212345.wavtosheet.core.model.ChordData
import io.github.matan1212345.wavtosheet.core.model.DrumHit
import io.github.matan1212345.wavtosheet.core.model.NoteData
import kotlin.math.roundToInt
import kotlin.math.sqrt

object DrumTracker {
    fun hits(drums: FloatArray, sampleRate: Int): List<DrumHit> {
        val bands = listOf(40.0 to 120.0, 150.0 to 1000.0, 6000.0 to 10500.0)
        val curves = Features.bandOnsets(drums, sampleRate, bands)
        val level = Features.bandLevels(drums, sampleRate, 4000.0, 10500.0)
        val fps = sampleRate / 256.0
        val out = ArrayList<DrumHit>()
        val kinds = listOf("kick", "snare", "hihat")
        for ((b, curve) in curves.withIndex()) {
            val env = Peaks.normalize(curve)
            val peaks = Peaks.adaptive(env, (fps * 1.0).roundToInt(), 3.0, (0.06 * fps).roundToInt(), 0.12)
            for (p in peaks) {
                var kind = kinds[b]
                if (kind == "hihat") {
                    val later = (p + (0.3 * fps).roundToInt()).coerceAtMost(level.size - 1)
                    if (level[later] > level[p] - 6f && level[p] > -40f) kind = "crash"
                }
                val v = (40 + 80 * env[p]).roundToInt().coerceIn(30, 127)
                out.add(DrumHit(p / fps, kind, v))
            }
        }
        out.sortBy { it.t }
        return out
    }
}

/** Chord symbols per beat and key signatures (Krumhansl–Schmuckler). */
object Harmony {
    private val KINDS: List<Pair<String, IntArray>> = listOf(
        "major" to intArrayOf(0, 4, 7),
        "minor" to intArrayOf(0, 3, 7),
        "dominant" to intArrayOf(0, 4, 7, 10),
        "major-seventh" to intArrayOf(0, 4, 7, 11),
        "minor-seventh" to intArrayOf(0, 3, 7, 10),
        "suspended-second" to intArrayOf(0, 2, 7),
        "suspended-fourth" to intArrayOf(0, 5, 7),
        "diminished" to intArrayOf(0, 3, 6),
        "augmented" to intArrayOf(0, 4, 8),
        "power" to intArrayOf(0, 7),
    )
    private val BONUS = mapOf("major" to 0.02, "minor" to 0.02, "power" to -0.03)

    private class Template(val root: Int, val kind: String, val tones: IntArray, val v: DoubleArray)

    private val TEMPLATES: List<Template> = buildList {
        for (root in 0 until 12) for ((kind, iv) in KINDS) {
            val v = DoubleArray(12)
            for (i in iv) v[(root + i) % 12] = 1.0
            v[root] = 1.5
            val n = sqrt(v.sumOf { it * it })
            for (i in 0 until 12) v[i] /= n
            add(Template(root, kind, iv.map { (root + it) % 12 }.toIntArray(), v))
        }
    }

    /** Pitch class of the bass note sounding at [t], or -1. */
    fun bassAt(bass: List<NoteData>, t: Double): Int {
        var lo = 0
        var hi = bass.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (bass[mid].t <= t) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        if (found >= 0 && bass[found].t + bass[found].d >= t) return bass[found].m % 12
        return -1
    }

    /**
     * Chord changes, one decision per beat. [chroma] is 12 × frames at [fps]; [gate] is the minimum
     * chroma energy per frame for a chord to be named.
     */
    fun chords(chroma: Array<FloatArray>, fps: Double, beats: List<Double>, bass: List<NoteData>, gate: Double): List<ChordData> {
        if (chroma.isEmpty() || beats.size < 2) return emptyList()
        val frames = chroma[0].size
        val out = ArrayList<ChordData>()
        var current: Template? = null
        val v = DoubleArray(12)
        for (i in 0 until beats.size - 1) {
            val a = (beats[i] * fps).toInt().coerceIn(0, frames - 1)
            val b = (beats[i + 1] * fps).toInt().coerceIn(a + 1, frames)
            java.util.Arrays.fill(v, 0.0)
            for (t in a until b) for (p in 0 until 12) v[p] += chroma[p][t].toDouble()
            val energy = v.sum() / (b - a)
            if (energy < gate) {
                current = null
                continue
            }
            val n = sqrt(v.sumOf { it * it })
            for (p in 0 until 12) v[p] /= n
            val bassPc = bassAt(bass, beats[i] + 0.05)
            fun score(tp: Template): Double {
                var s = 0.0
                for (p in 0 until 12) s += tp.v[p] * v[p]
                s += BONUS[tp.kind] ?: 0.0
                if (bassPc == tp.root) s += 0.05
                return s
            }
            var best = TEMPLATES[0]
            var bestScore = Double.NEGATIVE_INFINITY
            for (tp in TEMPLATES) {
                val s = score(tp)
                if (s > bestScore) { bestScore = s; best = tp }
            }
            val cur = current
            if (cur != null && score(cur) + 0.03 >= bestScore) continue
            current = best
            val slash = if (bassPc >= 0 && bassPc != best.root && bassPc in best.tones) bassPc else -1
            out.add(ChordData(beats[i], best.root, best.kind, slash))
        }
        return out
    }

    private val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)
    private val MAJOR_FIFTHS = intArrayOf(0, -5, 2, -3, 4, -1, 6, 1, -4, 3, -2, 5)

    class Key(val tonic: Int, val minor: Boolean, val score: Double) {
        val fifths: Int get() = MAJOR_FIFTHS[if (minor) (tonic + 3) % 12 else tonic]
    }

    /** Best key for a 12-bin chroma sum, by correlation with the Krumhansl profiles. */
    fun key(chromaSum: DoubleArray): Key {
        var best = Key(0, false, Double.NEGATIVE_INFINITY)
        for (tonic in 0 until 12) for (minor in listOf(false, true)) {
            val prof = if (minor) MINOR else MAJOR
            val s = correlation(DoubleArray(12) { prof[(it - tonic).mod(12)] }, chromaSum)
            if (s > best.score) best = Key(tonic, minor, s)
        }
        return best
    }

    fun keyScore(chromaSum: DoubleArray, tonic: Int, minor: Boolean): Double {
        val prof = if (minor) MINOR else MAJOR
        return correlation(DoubleArray(12) { prof[(it - tonic).mod(12)] }, chromaSum)
    }

    private fun correlation(a: DoubleArray, b: DoubleArray): Double {
        val ma = a.average()
        val mb = b.average()
        var sab = 0.0
        var sa = 0.0
        var sb = 0.0
        for (i in a.indices) {
            sab += (a[i] - ma) * (b[i] - mb)
            sa += (a[i] - ma) * (a[i] - ma)
            sb += (b[i] - mb) * (b[i] - mb)
        }
        val d = sqrt(sa * sb)
        return if (d > 1e-12) sab / d else 0.0
    }
}
