package io.github.matan1212345.wavtosheet.core.dsp

import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Short-time spectra of a mono signal, centered frames with reflect padding (like librosa). */
class SpectrumFrames(val nfft: Int, val hop: Int) {
    private val fft = RealFft(nfft)
    private val window = hannPeriodic(nfft)
    private val frame = DoubleArray(nfft)
    private val re = DoubleArray(nfft / 2 + 1)
    private val im = DoubleArray(nfft / 2 + 1)
    private val power = DoubleArray(nfft / 2 + 1)
    val bins = nfft / 2 + 1

    fun count(samples: Int): Int = 1 + samples / hop

    /** Calls [block] with the power spectrum and the unwindowed RMS of each frame. */
    fun forEach(x: FloatArray, block: (t: Int, power: DoubleArray, rms: Double) -> Unit) {
        val n = x.size
        val frames = count(n)
        for (t in 0 until frames) {
            val start = t * hop - nfft / 2
            var energy = 0.0
            for (i in 0 until nfft) {
                val v = sampleReflect(x, start + i).toDouble()
                energy += v * v
                frame[i] = v * window[i]
            }
            fft.forward(frame, re, im)
            for (k in 0 until bins) power[k] = re[k] * re[k] + im[k] * im[k]
            block(t, power, sqrt(energy / nfft))
        }
    }

    companion object {
        fun sampleReflect(x: FloatArray, i: Int): Float {
            val n = x.size
            if (n == 0) return 0f
            if (n == 1) return x[0]
            var j = i
            val period = 2 * (n - 1)
            j %= period
            if (j < 0) j += period
            if (j >= n) j = period - j
            return x[j]
        }
    }
}

/** Triangular mel filters (Slaney scale and area normalization, as librosa's defaults). */
class MelBank(sampleRate: Int, nfft: Int, val bands: Int, fmin: Double, fmax: Double) {
    val first = IntArray(bands)
    val weights: Array<DoubleArray>

    init {
        val lo = hzToMel(fmin)
        val hi = hzToMel(fmax)
        val points = DoubleArray(bands + 2) { melToHz(lo + (hi - lo) * it / (bands + 1)) }
        val binHz = sampleRate.toDouble() / nfft
        weights = Array(bands) { m ->
            val l = points[m]
            val c = points[m + 1]
            val u = points[m + 2]
            val from = max(0, (l / binHz).toInt())
            val to = min(nfft / 2, (u / binHz).toInt() + 1)
            first[m] = from
            val norm = 2.0 / (u - l)
            DoubleArray(to - from + 1) { j ->
                val f = (from + j) * binHz
                max(0.0, min((f - l) / (c - l), (u - f) / (u - c))) * norm
            }
        }
    }

    fun apply(power: DoubleArray, out: DoubleArray) {
        for (m in 0 until bands) {
            var s = 0.0
            val w = weights[m]
            val f0 = first[m]
            for (j in w.indices) {
                val k = f0 + j
                if (k < power.size) s += w[j] * power[k]
            }
            out[m] = s
        }
    }

    companion object {
        private const val F_SP = 200.0 / 3
        private const val MIN_LOG_HZ = 1000.0
        private const val MIN_LOG_MEL = MIN_LOG_HZ / F_SP
        private val LOG_STEP = ln(6.4) / 27.0

        fun hzToMel(f: Double): Double =
            if (f < MIN_LOG_HZ) f / F_SP else MIN_LOG_MEL + ln(f / MIN_LOG_HZ) / LOG_STEP

        fun melToHz(m: Double): Double =
            if (m < MIN_LOG_MEL) m * F_SP else MIN_LOG_HZ * kotlin.math.exp(LOG_STEP * (m - MIN_LOG_MEL))
    }
}

/** Frame-level features at hop 512 (22.05 kHz → 43 frames per second). */
class FrameFeatures(
    val fps: Double,
    /** Log-mel spectral flux, averaged over bands (librosa.onset.onset_strength). */
    val onset: FloatArray,
    val rmsDb: FloatArray,
    /** 12 × frames, raw energy per pitch class (A = 9), or empty. */
    val chroma: Array<FloatArray>,
    /** 12 × frames, mean log-mel energy of 12 band groups (dB), or empty. */
    val timbre: Array<FloatArray>,
)

object Features {
    const val HOP = 512
    const val NFFT = 2048
    private const val MEL_BANDS = 60

    fun frames(x: FloatArray, sampleRate: Int, chroma: Boolean, timbre: Boolean): FrameFeatures {
        val sf = SpectrumFrames(NFFT, HOP)
        val count = sf.count(x.size)
        val mel = MelBank(sampleRate, NFFT, MEL_BANDS, 30.0, 8000.0)
        val melOut = DoubleArray(MEL_BANDS)
        val prev = DoubleArray(MEL_BANDS)
        val onset = FloatArray(count)
        val rmsDb = FloatArray(count)
        val chromaOut = if (chroma) Array(12) { FloatArray(count) } else emptyArray()
        val timbreOut = if (timbre) Array(12) { FloatArray(count) } else emptyArray()
        val pc = IntArray(sf.bins) { k ->
            val f = k.toDouble() * sampleRate / NFFT
            if (f < 80.0 || f > 5000.0) -1 else ((12 * log2(f / 440.0)).roundToInt() + 9).mod(12)
        }
        sf.forEach(x) { t, power, rms ->
            rmsDb[t] = (20 * log10(rms + 1e-9)).toFloat()
            mel.apply(power, melOut)
            var flux = 0.0
            for (m in 0 until MEL_BANDS) {
                val db = 10 * log10(max(melOut[m], 1e-8))
                if (t > 0) flux += max(0.0, db - prev[m])
                prev[m] = db
                melOut[m] = db
            }
            onset[t] = (flux / MEL_BANDS).toFloat()
            if (chroma) {
                for (k in power.indices) {
                    val p = pc[k]
                    if (p >= 0) chromaOut[p][t] += sqrt(power[k]).toFloat()
                }
            }
            if (timbre) {
                for (g in 0 until 12) {
                    var s = 0.0
                    for (m in g * 5 until g * 5 + 5) s += melOut[m]
                    timbreOut[g][t] = (s / 5).toFloat()
                }
            }
        }
        return FrameFeatures(sampleRate.toDouble() / HOP, onset, rmsDb, chromaOut, timbreOut)
    }

    /**
     * Fine-grained onset strength at hop 256: one curve per frequency band, from the positive
     * change of log band energy. [bands] are (low Hz, high Hz); null means one full-band curve
     * from log-magnitude flux, used for note onsets.
     */
    fun bandOnsets(x: FloatArray, sampleRate: Int, bands: List<Pair<Double, Double>>?): Array<FloatArray> {
        val sf = SpectrumFrames(1024, 256)
        val count = sf.count(x.size)
        val binHz = sampleRate.toDouble() / 1024
        if (bands == null) {
            val out = FloatArray(count)
            val prev = DoubleArray(sf.bins)
            sf.forEach(x) { t, power, _ ->
                var flux = 0.0
                for (k in 1 until sf.bins) {
                    val v = ln(1.0 + 10.0 * sqrt(power[k]))
                    if (t > 0) flux += max(0.0, v - prev[k])
                    prev[k] = v
                }
                out[t] = flux.toFloat()
            }
            return arrayOf(out)
        }
        val ranges = bands.map { (lo, hi) -> max(1, (lo / binHz).toInt()) to min(sf.bins - 1, (hi / binHz).toInt()) }
        val out = Array(bands.size) { FloatArray(count) }
        val prev = DoubleArray(bands.size)
        sf.forEach(x) { t, power, _ ->
            for ((b, r) in ranges.withIndex()) {
                var e = 0.0
                for (k in r.first..r.second) e += power[k]
                val db = 10 * log10(e + 1e-6)
                out[b][t] = if (t > 0) max(0.0, db - prev[b]).toFloat() else 0f
                prev[b] = db
            }
        }
        return out
    }

    /** Band energies in dB at hop 256 (for crash decay). */
    fun bandLevels(x: FloatArray, sampleRate: Int, lo: Double, hi: Double): FloatArray {
        val sf = SpectrumFrames(1024, 256)
        val binHz = sampleRate.toDouble() / 1024
        val a = max(1, (lo / binHz).toInt())
        val b = min(sf.bins - 1, (hi / binHz).toInt())
        val out = FloatArray(sf.count(x.size))
        sf.forEach(x) { t, power, _ ->
            var e = 0.0
            for (k in a..b) e += power[k]
            out[t] = (10 * log10(e + 1e-6)).toFloat()
        }
        return out
    }

    /** Frame RMS in dB with any hop, no FFT. */
    fun rmsDb(x: FloatArray, frame: Int, hop: Int): FloatArray {
        val count = 1 + x.size / hop
        return FloatArray(count) { t ->
            val start = t * hop - frame / 2
            var e = 0.0
            for (i in 0 until frame) {
                val v = SpectrumFrames.sampleReflect(x, start + i).toDouble()
                e += v * v
            }
            (20 * log10(sqrt(e / frame) + 1e-9)).toFloat()
        }
    }
}
