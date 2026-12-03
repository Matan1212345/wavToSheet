package io.github.matan1212345.wavtosheet.core.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** In-place radix-2 complex FFT of one power-of-two size. Unscaled in both directions. */
class ComplexFft(val n: Int) {
    private val cosTable: DoubleArray
    private val sinTable: DoubleArray
    private val reversed: IntArray

    init {
        require(n >= 1 && (n and (n - 1)) == 0) { "FFT size must be a power of two: $n" }
        cosTable = DoubleArray(maxOf(1, n / 2)) { cos(2.0 * PI * it / n) }
        sinTable = DoubleArray(maxOf(1, n / 2)) { sin(2.0 * PI * it / n) }
        var bits = 0
        while ((1 shl bits) < n) bits++
        reversed = IntArray(n) { i ->
            var r = 0
            var x = i
            repeat(bits) {
                r = (r shl 1) or (x and 1)
                x = x shr 1
            }
            r
        }
    }

    /** Forward transform uses e^(-i·2πkn/N); the inverse uses e^(+i·2πkn/N) and is not divided by N. */
    fun transform(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        for (i in 0 until n) {
            val j = reversed[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var start = 0
            while (start < n) {
                var k = 0
                for (j in start until start + half) {
                    val wr = cosTable[k]
                    val wi = if (inverse) sinTable[k] else -sinTable[k]
                    val l = j + half
                    val tr = wr * re[l] - wi * im[l]
                    val ti = wr * im[l] + wi * re[l]
                    re[l] = re[j] - tr
                    im[l] = im[j] - ti
                    re[j] += tr
                    im[j] += ti
                    k += step
                }
                start += size
            }
            size *= 2
        }
    }
}

/**
 * FFT of real signals of size n (a power of two, at least 2), through a complex FFT of size n/2.
 * Matches numpy.fft.rfft / irfft: forward is unscaled, inverse divides by n.
 * One instance holds scratch buffers, so use one per thread.
 */
class RealFft(val n: Int) {
    private val half = n / 2
    private val fft = ComplexFft(half)
    private val zr = DoubleArray(half)
    private val zi = DoubleArray(half)
    private val wr = DoubleArray(half + 1) { cos(2.0 * PI * it / n) }
    private val wi = DoubleArray(half + 1) { -sin(2.0 * PI * it / n) }

    init {
        require(n >= 2 && (n and (n - 1)) == 0) { "FFT size must be a power of two: $n" }
    }

    /** x: n samples → re, im: n/2 + 1 bins. */
    fun forward(x: DoubleArray, re: DoubleArray, im: DoubleArray) {
        for (k in 0 until half) {
            zr[k] = x[2 * k]
            zi[k] = x[2 * k + 1]
        }
        fft.transform(zr, zi, false)
        for (k in 0..half) {
            val a = k % half
            val b = (half - k) % half
            val zkr = zr[a]
            val zki = zi[a]
            val zcr = zr[b]
            val zci = -zi[b]
            val evenRe = 0.5 * (zkr + zcr)
            val evenIm = 0.5 * (zki + zci)
            val oddRe = 0.5 * (zki - zci)
            val oddIm = -0.5 * (zkr - zcr)
            re[k] = evenRe + wr[k] * oddRe - wi[k] * oddIm
            im[k] = evenIm + wr[k] * oddIm + wi[k] * oddRe
        }
    }

    /** re, im: n/2 + 1 bins → x: n samples. The imaginary parts of DC and Nyquist are ignored. */
    fun inverse(re: DoubleArray, im: DoubleArray, x: DoubleArray) {
        for (k in 0 until half) {
            val xr = re[k]
            val xi = if (k == 0) 0.0 else im[k]
            val cr = re[half - k]
            val ci = if (k == 0) 0.0 else -im[half - k]
            val evenRe = 0.5 * (xr + cr)
            val evenIm = 0.5 * (xi + ci)
            val dr = 0.5 * (xr - cr)
            val di = 0.5 * (xi - ci)
            // Multiply by e^(+i·2πk/n).
            val cwr = wr[k]
            val cwi = -wi[k]
            val oddRe = dr * cwr - di * cwi
            val oddIm = dr * cwi + di * cwr
            zr[k] = evenRe - oddIm
            zi[k] = evenIm + oddRe
        }
        fft.transform(zr, zi, true)
        val scale = 1.0 / half
        for (k in 0 until half) {
            x[2 * k] = zr[k] * scale
            x[2 * k + 1] = zi[k] * scale
        }
    }
}

/** Periodic Hann window, like torch.hann_window(n) and scipy's hann(n, sym=False). */
fun hannPeriodic(n: Int): DoubleArray = DoubleArray(n) { 0.5 - 0.5 * cos(2.0 * PI * it / n) }

fun nextPowerOfTwo(n: Int): Int {
    var p = 1
    while (p < n) p = p shl 1
    return p
}
