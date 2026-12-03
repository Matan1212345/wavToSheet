package io.github.matan1212345.wavtosheet.core.analyze

import io.github.matan1212345.wavtosheet.core.dsp.Peaks
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Tempo, beats, bar cycle and downbeats from onset-strength curves. */
object Rhythm {

    /** Beats per minute from the autocorrelation of [env] in [from, to), with a log-normal prior. */
    fun tempo(env: FloatArray, from: Int, to: Int, fps: Double, prior: Double = 110.0,
              minBpm: Double = 40.0, maxBpm: Double = 240.0): Double {
        val n = to - from
        if (n < fps * 4) return prior
        val x = centered(env, from, to)
        val lagMin = max(1, floor(60 * fps / maxBpm).toInt())
        val lagMax = min(n - 2, ceil(60 * fps / minBpm).toInt())
        if (lagMax <= lagMin + 1) return prior
        val ac = DoubleArray(lagMax + 2)
        for (l in lagMin - 1..lagMax + 1) if (l >= 0) ac[l] = autocorr(x, l)
        var best = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (l in lagMin..lagMax) {
            val bpm = 60 * fps / l
            val w = exp(-0.5 * log2(bpm / prior).let { it * it })
            val s = ac[l] * w
            if (s > bestScore) { bestScore = s; best = l }
        }
        if (best < 0) return prior
        return 60 * fps / refine(ac, best)
    }

    /**
     * Beat positions (frame indices) in [from, to): Ellis' dynamic programming, as in
     * librosa.beat.beat_track. [tightness] trades onset alignment for a steady pulse.
     */
    fun beats(env: FloatArray, from: Int, to: Int, fps: Double, bpm: Double, tightness: Double = 300.0): IntArray {
        val n = to - from
        if (n <= 2) return IntArray(0)
        val period = 60.0 * fps / bpm
        var mean = 0.0
        for (i in from until to) mean += env[i]
        mean /= n
        var v = 0.0
        for (i in from until to) v += (env[i] - mean) * (env[i] - mean)
        val std = sqrt(v / max(1, n - 1)).let { if (it > 1e-9) it else 1.0 }
        val half = period.roundToInt().coerceAtLeast(1)
        val win = DoubleArray(2 * half + 1) { val k = (it - half) * 32.0 / period; exp(-0.5 * k * k) }
        val local = DoubleArray(n)
        for (i in 0 until n) {
            var s = 0.0
            for (k in win.indices) {
                val j = i + k - half
                if (j in 0 until n) s += win[k] * env[from + j] / std
            }
            local[i] = s
        }
        val localMax = local.maxOrNull() ?: 0.0
        val cum = DoubleArray(n)
        val back = IntArray(n) { -1 }
        val lo = -(2 * period).roundToInt()
        val hi = -(period / 2).roundToInt()
        var first = true
        for (i in 0 until n) {
            var best = Double.NEGATIVE_INFINITY
            var bestJ = -1
            for (off in lo..hi) {
                if (off == 0) continue
                val j = i + off
                val tx = -tightness * ln(-off / period).let { it * it }
                val c = tx + (if (j >= 0) cum[j] else 0.0)
                if (c > best) { best = c; bestJ = j }
            }
            cum[i] = local[i] + best
            if (first && local[i] < 0.01 * localMax) {
                back[i] = -1
            } else {
                back[i] = bestJ
                first = false
            }
        }
        // Last beat: the last local maximum of the cumulative score above half the median maximum.
        val maxima = ArrayList<Int>()
        for (i in 0 until n) {
            val l = if (i > 0) cum[i - 1] else Double.NEGATIVE_INFINITY
            val r = if (i + 1 < n) cum[i + 1] else Double.NEGATIVE_INFINITY
            if (cum[i] > l && cum[i] >= r) maxima.add(i)
        }
        if (maxima.isEmpty()) return IntArray(0)
        val med = Peaks.median(DoubleArray(maxima.size) { cum[maxima[it]] })
        var last = maxima.last()
        for (i in maxima.indices.reversed()) if (cum[maxima[i]] * 2 > med) { last = maxima[i]; break }
        val out = ArrayList<Int>()
        var i = last
        while (i >= 0) {
            out.add(i)
            i = back[i]
        }
        out.reverse()
        // Trim weak beats at the edges (librosa's trim=True).
        if (out.size > 4) {
            val hann = doubleArrayOf(0.0, 0.5, 1.0, 0.5, 0.0)
            val smooth = DoubleArray(out.size) { b ->
                var s = 0.0
                for (k in hann.indices) {
                    val j = b + k - 2
                    if (j in out.indices) s += hann[k] * local[out[j]]
                }
                s
            }
            var sq = 0.0
            for (s in smooth) sq += s * s
            val threshold = 0.5 * sqrt(sq / smooth.size)
            val valid = smooth.indices.filter { smooth[it] > threshold }
            if (valid.isNotEmpty()) {
                val kept = out.subList(valid.first(), valid.last() + 1).toList()
                out.clear()
                out.addAll(kept)
            }
        }
        return IntArray(out.size) { out[it] + from }
    }

    /** Fills gaps (> 1.5 periods) by interpolation and drops beats closer than half a period. */
    fun regularize(beats: List<Double>, period: Double): List<Double> {
        if (beats.size < 2) return beats
        val out = ArrayList<Double>()
        for (b in beats) {
            if (out.isNotEmpty()) {
                val gap = b - out.last()
                if (gap < 0.5 * period) continue
                if (gap > 1.5 * period) {
                    val k = (gap / period).roundToInt()
                    val step = gap / k
                    for (j in 1 until k) out.add(out.last() + step)
                }
            }
            out.add(b)
        }
        return out
    }

    /** Extends a beat list backwards to [start] and forwards to [end] with the median period. */
    fun extend(beats: List<Double>, start: Double, end: Double, period: Double): List<Double> {
        val p = if (beats.size >= 2) {
            Peaks.median(DoubleArray(beats.size - 1) { beats[it + 1] - beats[it] })
        } else period
        if (beats.isEmpty()) {
            val out = ArrayList<Double>()
            var t = start
            while (t < end - 0.25 * p) { out.add(t); t += p }
            return out
        }
        val head = ArrayList<Double>()
        var t = beats.first() - p
        while (t >= start - 0.5 * p) { head.add(t); t -= p }
        head.reverse()
        val out = ArrayList<Double>(head)
        out.addAll(beats)
        t = out.last() + p
        while (t < end - 0.5 * p) { out.add(t); t += p }
        return out.map { max(0.0, it) }.distinct()
    }

    /**
     * The repeat cycle of [env] in seconds (typically one bar), from the strongest autocorrelation
     * peak between [minSec] and [maxSec], replaced by a sub-multiple whose peak is nearly as strong.
     * Returns (seconds, normalized strength).
     */
    fun cycle(env: FloatArray, from: Int, to: Int, fps: Double, minSec: Double = 0.9, maxSec: Double = 8.0): Pair<Double, Double> =
        cycle(listOf(env), from, to, fps, minSec, maxSec)

    /** [cycle] over the average of several curves' normalized autocorrelations, so each weighs the same. */
    fun cycle(envs: List<FloatArray>, from: Int, to: Int, fps: Double, minSec: Double = 0.9, maxSec: Double = 8.0): Pair<Double, Double> {
        val n = to - from
        val minLag = (minSec * fps).roundToInt()
        val maxLag = min((maxSec * fps).roundToInt(), n / 2)
        if (maxLag <= minLag + 2) return 0.0 to 0.0
        val ac = DoubleArray(maxLag + 2)
        var used = 0
        for (env in envs) {
            val x = centered(env, from, to)
            val zero = autocorr(x, 0)
            if (zero <= 1e-12) continue
            for (l in minLag / 2 until ac.size) ac[l] += autocorr(x, l) / zero
            used++
        }
        if (used == 0) return 0.0 to 0.0
        for (l in ac.indices) ac[l] /= used
        var best = minLag
        for (l in minLag..maxLag) if (ac[l] > ac[best]) best = l
        var changed = true
        while (changed) {
            changed = false
            for (div in intArrayOf(2, 3)) {
                val c = best.toDouble() / div
                if (c < minLag) continue
                val a = max(minLag, floor(c * 0.96).toInt())
                val b = min(maxLag, ceil(c * 1.04).toInt())
                var cand = a
                for (l in a..b) if (ac[l] > ac[cand]) cand = l
                if (ac[cand] >= 0.8 * ac[best] && isLocalMax(ac, cand)) {
                    best = cand
                    changed = true
                    break
                }
            }
        }
        return refine(ac, best) / fps to ac[best]
    }

    /**
     * [beatsPerBar]/[beatUnit] and how the tracked beat must be divided to reach the bar's pulse:
     * 2 when the cycle holds an odd number of half-beats (13/8 tracked at quarter speed), 3 when it
     * holds a whole number of third-beats (13/8 tracked at dotted quarters).
     */
    class Meter(val beatsPerBar: Int, val beatUnit: Int, val pulseDivision: Int = 1)

    /** Beats per bar from the bar cycle and the beat period. */
    fun meter(cycleSec: Double, beatSec: Double, acAtHalfCycle: Double, acAtCycle: Double,
              acAtDoubleCycle: Double = 0.0): Meter {
        val fastUnit = if (beatSec < 0.27) 8 else 4
        if (cycleSec <= 0 || beatSec <= 0) return Meter(4, fastUnit)
        val ratio = cycleSec / beatSec
        val n = ratio.roundToInt()
        if (abs(ratio - n) <= 0.15 && n in 2..16) {
            var beats = n
            if (beats >= 8 && beats % 2 == 0 && acAtHalfCycle >= 0.6 * acAtCycle) beats /= 2
            // A two-beat cycle that repeats nearly as strongly at four beats is read as 4/4.
            if (beats == 2 && acAtDoubleCycle >= 0.8 * acAtCycle) beats = 4
            return Meter(beats, fastUnit)
        }
        val ratio2 = cycleSec / (beatSec / 2)
        val m = ratio2.roundToInt()
        if (abs(ratio2 - m) <= 0.2 && m % 2 == 1 && m in 3..17) return Meter(m, 8, 2)
        val ratio3 = cycleSec / (beatSec / 3)
        val m3 = ratio3.roundToInt()
        if (abs(ratio3 - m3) <= 0.25 && m3 % 2 == 1 && m3 % 3 != 0 && m3 in 5..17) return Meter(m3, 8, 3)
        return Meter(4, fastUnit)
    }

    /** Normalized autocorrelation of env at [lagSec]. */
    fun acAt(env: FloatArray, from: Int, to: Int, fps: Double, lagSec: Double): Double {
        val x = centered(env, from, to)
        val zero = autocorr(x, 0).let { if (it > 1e-12) it else 1.0 }
        val l = (lagSec * fps).roundToInt()
        if (l <= 0 || l + 1 >= x.size) return 0.0
        return max(autocorr(x, l - 1), max(autocorr(x, l), autocorr(x, l + 1))) / zero
    }

    /** [acAt] averaged over the curves that aren't silent. */
    fun acAt(envs: List<FloatArray>, from: Int, to: Int, fps: Double, lagSec: Double): Double {
        val live = envs.filter { e -> (from until min(to, e.size)).any { e[it] != e[from] } }
        if (live.isEmpty()) return 0.0
        return live.sumOf { acAt(it, from, to, fps, lagSec) } / live.size
    }

    /**
     * Resamples [env] (frames at [fps]) so that every beat interval spans exactly [perBeat] samples,
     * which removes tempo drift before looking for the bar cycle. Each sample is the envelope's
     * maximum over the sample's own stretch of frames, so short onsets aren't skipped.
     */
    fun warp(env: FloatArray, beats: List<Double>, fps: Double, perBeat: Int): FloatArray {
        if (beats.size < 2) return FloatArray(0)
        val out = FloatArray((beats.size - 1) * perBeat)
        for (j in 0 until beats.size - 1) {
            val a = beats[j] * fps
            val step = (beats[j + 1] - beats[j]) * fps / perBeat
            for (q in 0 until perBeat) {
                val lo = (a + q * step).roundToInt()
                val hi = max(lo, (a + (q + 1) * step).roundToInt() - 1)
                var m = 0f
                for (f in lo..hi) if (f in env.indices) m = max(m, env[f])
                out[j * perBeat + q] = m
            }
        }
        return out
    }

    /** Splits every beat interval into [division] equal parts (for meters counted in faster pulses). */
    fun subdivide(beats: List<Double>, division: Int): List<Double> {
        if (division <= 1 || beats.size < 2) return beats
        val out = ArrayList<Double>(beats.size * division)
        for (j in 0 until beats.size - 1) {
            val step = (beats[j + 1] - beats[j]) / division
            for (q in 0 until division) out.add(beats[j] + q * step)
        }
        out.add(beats.last())
        return out
    }

    /** The bar phase (0 until beatsPerBar) whose beats have the highest accent. */
    fun downbeat(accent: DoubleArray, beatsPerBar: Int): Int {
        if (beatsPerBar <= 1 || accent.isEmpty()) return 0
        var best = 0
        var bestScore = Double.NEGATIVE_INFINITY
        for (p in 0 until beatsPerBar) {
            var s = 0.0
            var c = 0
            var i = p
            while (i < accent.size) { s += accent[i]; c++; i += beatsPerBar }
            val mean = if (c > 0) s / c else 0.0
            if (mean > bestScore + 1e-9) { bestScore = mean; best = p }
        }
        return best
    }

    private fun centered(env: FloatArray, from: Int, to: Int): DoubleArray {
        val n = max(0, to - from)
        var mean = 0.0
        for (i in from until to) mean += env[i]
        if (n > 0) mean /= n
        return DoubleArray(n) { env[from + it] - mean }
    }

    private fun autocorr(x: DoubleArray, lag: Int): Double {
        if (lag >= x.size) return 0.0
        var s = 0.0
        for (i in 0 until x.size - lag) s += x[i] * x[i + lag]
        return s / (x.size - lag)
    }

    private fun isLocalMax(a: DoubleArray, i: Int): Boolean =
        i > 0 && i + 1 < a.size && a[i] >= a[i - 1] && a[i] >= a[i + 1]

    private fun refine(a: DoubleArray, i: Int): Double {
        if (i <= 0 || i + 1 >= a.size) return i.toDouble()
        val l = a[i - 1]
        val c = a[i]
        val r = a[i + 1]
        val den = l - 2 * c + r
        if (abs(den) < 1e-12) return i.toDouble()
        val d = 0.5 * (l - r) / den
        return if (abs(d) <= 1) i + d else i.toDouble()
    }
}
