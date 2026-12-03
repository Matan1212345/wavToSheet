package io.github.matan1212345.wavtosheet.core.dsp

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A pitch track: per frame, MIDI pitch (NaN when unvoiced) and confidence 0..1. */
class PitchTrack(val fps: Double, val midi: FloatArray, val confidence: FloatArray)

/**
 * YIN pitch tracking (de Cheveigné & Kawahara 2002): cumulative mean normalized difference,
 * absolute threshold, parabolic refinement. The difference function is computed with FFTs.
 * Frames are centered: frame t covers samples around t × hop.
 */
class Yin(
    private val sampleRate: Int,
    fmin: Double,
    fmax: Double,
    private val frameLength: Int = 2048,
    private val hop: Int = 256,
    private val threshold: Double = 0.15,
) {
    private val tauMax = min(ceil(sampleRate / fmin).toInt(), frameLength / 2)
    private val tauMin = max(2, floor(sampleRate / fmax).toInt())
    private val width = frameLength - tauMax
    private val fftSize = nextPowerOfTwo(2 * width + tauMax)
    private val fft = RealFft(fftSize)

    /** [gateDb]: frames quieter than this (RMS dB) are unvoiced without computing YIN. */
    fun track(x: FloatArray, gateDb: Float): PitchTrack {
        val count = 1 + x.size / hop
        val midi = FloatArray(count) { Float.NaN }
        val conf = FloatArray(count)
        val frame = DoubleArray(frameLength)
        val prefix = DoubleArray(frameLength + 1)
        val a = DoubleArray(fftSize)
        val b = DoubleArray(fftSize)
        val are = DoubleArray(fftSize / 2 + 1)
        val aim = DoubleArray(fftSize / 2 + 1)
        val bre = DoubleArray(fftSize / 2 + 1)
        val bim = DoubleArray(fftSize / 2 + 1)
        val corr = DoubleArray(fftSize)
        val d = DoubleArray(tauMax + 2)
        val gate = Math.pow(10.0, gateDb / 20.0)
        for (t in 0 until count) {
            val start = t * hop - frameLength / 2
            var energy = 0.0
            for (i in 0 until frameLength) {
                val j = start + i
                val v = if (j in x.indices) x[j].toDouble() else 0.0
                frame[i] = v
                energy += v * v
            }
            if (sqrt(energy / frameLength) < gate) continue
            prefix[0] = 0.0
            for (i in 0 until frameLength) prefix[i + 1] = prefix[i] + frame[i] * frame[i]
            java.util.Arrays.fill(a, 0.0)
            java.util.Arrays.fill(b, 0.0)
            for (i in 0 until width) a[i] = frame[i]
            for (i in 0 until width + tauMax) b[i] = frame[i]
            fft.forward(a, are, aim)
            fft.forward(b, bre, bim)
            for (k in are.indices) {
                // conj(A) * B
                val r = are[k] * bre[k] + aim[k] * bim[k]
                val i = are[k] * bim[k] - aim[k] * bre[k]
                are[k] = r
                aim[k] = i
            }
            fft.inverse(are, aim, corr)
            val e1 = prefix[width]
            for (tau in 0..tauMax) {
                val e2 = prefix[tau + width] - prefix[tau]
                d[tau] = max(0.0, e1 + e2 - 2 * corr[tau])
            }
            // Cumulative mean normalized difference, in place from tau = 1.
            var running = 0.0
            d[0] = 1.0
            for (tau in 1..tauMax) {
                running += d[tau]
                d[tau] = if (running > 0) d[tau] * tau / running else 1.0
            }
            var best = -1
            var tau = tauMin
            while (tau <= tauMax) {
                if (d[tau] < threshold) {
                    while (tau + 1 <= tauMax && d[tau + 1] < d[tau]) tau++
                    best = tau
                    break
                }
                tau++
            }
            if (best < 0) {
                var minVal = Double.MAX_VALUE
                for (k in tauMin..tauMax) if (d[k] < minVal) { minVal = d[k]; best = k }
                if (minVal > 0.35) continue
            }
            var refined = best.toDouble()
            if (best in (tauMin + 1) until tauMax) {
                val l = d[best - 1]
                val c = d[best]
                val r = d[best + 1]
                val den = l - 2 * c + r
                if (den > 1e-12) refined = best + 0.5 * (l - r) / den
            }
            val f0 = sampleRate / refined
            midi[t] = (69.0 + 12.0 * log2(f0 / 440.0)).toFloat()
            conf[t] = (1.0 - d[best]).coerceIn(0.0, 1.0).toFloat()
        }
        return PitchTrack(sampleRate.toDouble() / hop, midi, conf)
    }
}
