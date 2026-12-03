package io.github.matan1212345.wavtosheet.core.dsp

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object Peaks {
    /**
     * librosa.util.peak_pick: n is a peak when x[n] is the maximum of x[n-preMax .. n+postMax],
     * at least the mean of x[n-preAvg .. n+postAvg] plus [delta], and [wait] frames after the last peak.
     */
    fun pick(
        x: FloatArray,
        preMax: Int,
        postMax: Int,
        preAvg: Int,
        postAvg: Int,
        delta: Float,
        wait: Int,
    ): IntArray {
        val out = ArrayList<Int>()
        var last = -wait - 1
        for (n in x.indices) {
            val a = max(0, n - preMax)
            val b = min(x.size - 1, n + postMax)
            var isMax = true
            for (i in a..b) if (x[i] > x[n]) { isMax = false; break }
            if (!isMax) continue
            val c = max(0, n - preAvg)
            val d = min(x.size - 1, n + postAvg)
            var s = 0.0
            for (i in c..d) s += x[i]
            val mean = s / (d - c + 1)
            if (x[n] >= mean + delta && n - last > wait) {
                out.add(n)
                last = n
            }
        }
        return out.toIntArray()
    }

    /** Scales [x] so that its 99th percentile is 1 (robust to a few huge spikes). */
    fun normalize(x: FloatArray): FloatArray {
        if (x.isEmpty()) return x
        val ref = percentile(x, 99.0)
        if (ref <= 0f) return x.copyOf()
        return FloatArray(x.size) { x[it] / ref }
    }

    fun percentile(x: FloatArray, p: Double): Float {
        if (x.isEmpty()) return 0f
        val s = x.copyOf()
        s.sort()
        val i = ((p / 100.0) * (s.size - 1)).toInt().coerceIn(0, s.size - 1)
        return s[i]
    }

    fun median(values: DoubleArray): Double {
        if (values.isEmpty()) return 0.0
        val s = values.copyOf()
        s.sort()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else 0.5 * (s[m - 1] + s[m])
    }

    /** Peaks above a moving median plus k × median absolute deviation (for drum hits). */
    fun adaptive(x: FloatArray, window: Int, k: Double, minGap: Int, floor: Double): IntArray {
        val out = ArrayList<Int>()
        var last = -minGap - 1
        val half = window / 2
        val buf = DoubleArray(window + 1)
        val dev = DoubleArray(window + 1)
        for (n in x.indices) {
            if (n > 0 && x[n] < x[n - 1]) continue
            if (n + 1 < x.size && x[n] < x[n + 1]) continue
            val a = max(0, n - half)
            val b = min(x.size - 1, n + half)
            val len = b - a + 1
            for (i in 0 until len) buf[i] = x[a + i].toDouble()
            val med = median(buf.copyOf(len))
            for (i in 0 until len) dev[i] = abs(buf[i] - med)
            val mad = median(dev.copyOf(len))
            val threshold = max(floor, med + k * mad)
            if (x[n] > threshold && n - last > minGap) {
                out.add(n)
                last = n
            }
        }
        return out.toIntArray()
    }
}
