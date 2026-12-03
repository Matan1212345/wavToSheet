package io.github.matan1212345.wavtosheet.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Streaming sample-rate converter: windowed sinc (Kaiser, beta 8.6), polyphase table for the
 * rational ratio (at most 4096 phases), cutoff at 95% of the lower Nyquist frequency, and each
 * phase normalized to unity gain at DC. Deterministic: positions are exact integer fractions.
 */
class Resampler(
    val inRate: Int,
    val outRate: Int,
    val channels: Int,
    private val halfTaps: Int = 32,
) {
    private val up: Long
    private val down: Long
    private val phases: Int
    private val table: Array<FloatArray>
    private val passThrough = inRate == outRate

    private var buf: Array<FloatArray> = Array(channels) { FloatArray(1 shl 15) }
    private var bufStart = 0L
    private var bufLen = 0
    private var inTotal = 0L
    private var outIndex = 0L
    private val block = 4096
    private val out: Array<FloatArray> = Array(channels) { FloatArray(block) }

    init {
        require(inRate > 0 && outRate > 0 && channels > 0)
        val g = gcd(inRate.toLong(), outRate.toLong())
        up = outRate / g
        down = inRate / g
        phases = min(up, 4096L).toInt()
        val cutoff = 0.95 * min(1.0, outRate.toDouble() / inRate)
        val i0Beta = besselI0(BETA)
        table = Array(phases) { p ->
            val frac = p.toDouble() / phases
            val taps = FloatArray(2 * halfTaps)
            var sum = 0.0
            val tmp = DoubleArray(2 * halfTaps)
            for (j in 0 until 2 * halfTaps) {
                val k = j - halfTaps + 1
                val d = k - frac
                val u = d / halfTaps
                val w = if (abs(u) >= 1.0) 0.0 else besselI0(BETA * sqrt(1.0 - u * u)) / i0Beta
                val h = cutoff * sinc(cutoff * d) * w
                tmp[j] = h
                sum += h
            }
            for (j in taps.indices) taps[j] = (tmp[j] / sum).toFloat()
            taps
        }
    }

    /** Feeds [count] frames; calls [emit] with blocks of output frames. */
    fun process(input: Array<FloatArray>, offset: Int, count: Int, emit: (Array<FloatArray>, Int) -> Unit) {
        if (passThrough) {
            var i = 0
            while (i < count) {
                val n = min(block, count - i)
                for (c in 0 until channels) System.arraycopy(input[c], offset + i, out[c], 0, n)
                emit(out, n)
                i += n
            }
            inTotal += count
            outIndex += count
            return
        }
        append(input, offset, count)
        produce(flush = false, emit = emit)
    }

    /** Emits the remaining output, treating samples after the end as silence. */
    fun flush(emit: (Array<FloatArray>, Int) -> Unit) {
        if (passThrough) return
        produce(flush = true, emit = emit)
    }

    /** Output frames for [inFrames] input frames. */
    fun outputLength(inFrames: Long): Long =
        if (passThrough) inFrames else (inFrames * up + down - 1) / down

    private fun append(input: Array<FloatArray>, offset: Int, count: Int) {
        if (bufLen + count > buf[0].size) {
            val size = maxOf(buf[0].size * 2, bufLen + count)
            buf = Array(channels) { c -> buf[c].copyOf(size) }
        }
        for (c in 0 until channels) System.arraycopy(input[c], offset, buf[c], bufLen, count)
        bufLen += count
        inTotal += count
    }

    private fun sample(c: Int, index: Long): Float {
        if (index < 0 || index >= inTotal) return 0f
        val i = (index - bufStart).toInt()
        return if (i in 0 until bufLen) buf[c][i] else 0f
    }

    private fun produce(flush: Boolean, emit: (Array<FloatArray>, Int) -> Unit) {
        val totalOut = outputLength(inTotal)
        var n = 0
        while (true) {
            val pos = outIndex * down
            val centre = pos / up
            if (flush) {
                if (outIndex >= totalOut) break
            } else if (centre + halfTaps >= inTotal) {
                break
            }
            val phaseExact = pos % up
            val phase = if (phases.toLong() == up) phaseExact.toInt()
            else min(phases - 1L, (phaseExact * phases + up / 2) / up).toInt()
            val taps = table[phase]
            val first = centre - halfTaps + 1
            val fastStart = (first - bufStart).toInt()
            val fast = first >= 0 && first + 2 * halfTaps <= inTotal && fastStart >= 0 &&
                fastStart + 2 * halfTaps <= bufLen
            for (c in 0 until channels) {
                var acc = 0.0
                if (fast) {
                    val b = buf[c]
                    for (j in 0 until 2 * halfTaps) acc += b[fastStart + j] * taps[j]
                } else {
                    for (j in 0 until 2 * halfTaps) acc += sample(c, first + j) * taps[j]
                }
                out[c][n] = acc.toFloat()
            }
            n++
            outIndex++
            if (n == block) {
                emit(out, n)
                n = 0
            }
        }
        if (n > 0) emit(out, n)
        // Drop input that no future output needs.
        val nextFirst = (outIndex * down) / up - halfTaps + 1
        val drop = (nextFirst - bufStart).coerceIn(0L, bufLen.toLong()).toInt()
        if (drop > 0) {
            for (c in 0 until channels) System.arraycopy(buf[c], drop, buf[c], 0, bufLen - drop)
            bufLen -= drop
            bufStart += drop
        }
    }

    private companion object {
        const val BETA = 8.6

        fun gcd(a: Long, b: Long): Long = if (b == 0L) a else gcd(b, a % b)

        fun sinc(x: Double): Double = if (abs(x) < 1e-12) 1.0 else sin(PI * x) / (PI * x)

        fun besselI0(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            val q = x * x / 4.0
            var k = 1
            while (k < 200) {
                term *= q / (k.toDouble() * k)
                sum += term
                if (term < sum * 1e-16) break
                k++
            }
            return sum
        }
    }
}
