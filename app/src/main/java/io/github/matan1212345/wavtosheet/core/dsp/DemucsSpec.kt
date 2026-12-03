package io.github.matan1212345.wavtosheet.core.dsp

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The spectrogram conventions of Demucs' HTDemucs (`_spec` and `_ispec`), for one channel.
 * Layout of re/im arrays: index f * frames + t, for f < BINS and t < frames.
 * tools/models/demucs_ref.py is the NumPy copy of this code, checked against PyTorch.
 */
class DemucsSpec {
    companion object {
        const val NFFT = 4096
        const val HOP = 1024
        const val BINS = NFFT / 2
        private const val PAD = HOP / 2 * 3

        fun frames(length: Int): Int = (length + HOP - 1) / HOP

        /** Reflect padding like numpy's mode="reflect" (the edge sample isn't repeated). */
        fun reflectPad(x: FloatArray, left: Int, right: Int): FloatArray {
            val n = x.size
            require(left < n && right < n) { "Signal too short to pad: $n" }
            val out = FloatArray(n + left + right)
            for (i in 0 until left) out[i] = x[left - i]
            System.arraycopy(x, 0, out, left, n)
            for (i in 0 until right) out[left + n + i] = x[n - 2 - i]
            return out
        }
    }

    private val window = hannPeriodic(NFFT)
    private val fft = RealFft(NFFT)
    private val frame = DoubleArray(NFFT)
    private val binRe = DoubleArray(NFFT / 2 + 1)
    private val binIm = DoubleArray(NFFT / 2 + 1)

    /** HTDemucs._spec: x → re, im with frames(x.size) frames. */
    fun spec(x: FloatArray, re: FloatArray, im: FloatArray) {
        val frames = frames(x.size)
        val padded = reflectPad(reflectPad(x, PAD, PAD + frames * HOP - x.size), NFFT / 2, NFFT / 2)
        val scale = 1.0 / sqrt(NFFT.toDouble())
        for (t in 0 until frames) {
            val start = (t + 2) * HOP
            for (i in 0 until NFFT) frame[i] = padded[start + i] * window[i]
            fft.forward(frame, binRe, binIm)
            for (f in 0 until BINS) {
                re[f * frames + t] = (binRe[f] * scale).toFloat()
                im[f * frames + t] = (binIm[f] * scale).toFloat()
            }
        }
    }

    /** HTDemucs._ispec: re, im with [frames] frames → adds [length] samples into [out]. */
    fun ispecAdd(re: FloatArray, im: FloatArray, frames: Int, length: Int, out: FloatArray) {
        val origin = NFFT / 2 + PAD
        // Frames t' = 0, 1 and frames + 2, frames + 3 are the zero padding frames of _ispec.
        val acc = DoubleArray((frames + 1) * HOP + NFFT)
        val scale = sqrt(NFFT.toDouble())
        for (t in 0 until frames) {
            for (f in 0 until BINS) {
                binRe[f] = re[f * frames + t] * scale
                binIm[f] = im[f * frames + t] * scale
            }
            binRe[BINS] = 0.0
            binIm[BINS] = 0.0
            fft.inverse(binRe, binIm, frame)
            val start = (t + 2) * HOP
            for (i in 0 until NFFT) acc[start + i] += frame[i] * window[i]
        }
        val lastFrame = frames + 3
        for (j in 0 until length) {
            val b = origin + j
            val lo = max(0, (b - NFFT) / HOP)
            val hi = min(lastFrame, b / HOP)
            var env = 0.0
            for (tp in lo..hi) {
                val k = b - tp * HOP
                if (k in 0 until NFFT) env += window[k] * window[k]
            }
            out[j] += (acc[b] / (if (env > 1e-11) env else 1.0)).toFloat()
        }
    }
}
