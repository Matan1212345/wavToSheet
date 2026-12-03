package io.github.matan1212345.wavtosheet

import io.github.matan1212345.wavtosheet.core.audio.Resampler
import io.github.matan1212345.wavtosheet.core.dsp.ComplexFft
import io.github.matan1212345.wavtosheet.core.dsp.DemucsSpec
import io.github.matan1212345.wavtosheet.core.dsp.RealFft
import io.github.matan1212345.wavtosheet.core.dsp.Yin
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class DspTest {
    private fun naiveDft(x: DoubleArray): Pair<DoubleArray, DoubleArray> {
        val n = x.size
        val re = DoubleArray(n / 2 + 1)
        val im = DoubleArray(n / 2 + 1)
        for (k in 0..n / 2) for (t in 0 until n) {
            re[k] += x[t] * cos(2 * PI * k * t / n)
            im[k] -= x[t] * sin(2 * PI * k * t / n)
        }
        return re to im
    }

    @Test
    fun realFftMatchesNaiveDftAndInverts() {
        for (n in intArrayOf(2, 4, 16, 64, 256)) {
            val x = DoubleArray(n) { sin(it * 0.37) + 0.3 * cos(it * 1.9) + (it % 5) * 0.1 }
            val (wr, wi) = naiveDft(x)
            val re = DoubleArray(n / 2 + 1)
            val im = DoubleArray(n / 2 + 1)
            val fft = RealFft(n)
            fft.forward(x, re, im)
            for (k in re.indices) {
                assertEquals("re n=$n k=$k", wr[k], re[k], 1e-9)
                assertEquals("im n=$n k=$k", wi[k], im[k], 1e-9)
            }
            val back = DoubleArray(n)
            fft.inverse(re, im, back)
            for (t in 0 until n) assertEquals(x[t], back[t], 1e-9)
        }
    }

    @Test
    fun complexFftRoundTrip() {
        val n = 32
        val re = DoubleArray(n) { it.toDouble() }
        val im = DoubleArray(n) { (n - it) * 0.5 }
        val r0 = re.copyOf()
        val i0 = im.copyOf()
        val f = ComplexFft(n)
        f.transform(re, im, false)
        f.transform(re, im, true)
        for (k in 0 until n) {
            assertEquals(r0[k], re[k] / n, 1e-9)
            assertEquals(i0[k], im[k] / n, 1e-9)
        }
    }

    private fun fixture(): File {
        val a = File("src/test/resources/demucs_spec_fixture.json")
        return if (a.exists()) a else File("app/src/test/resources/demucs_spec_fixture.json")
    }

    /** Values computed by PyTorch with demucs' HTDemucs._spec / _ispec (tools/models). */
    @Test
    fun demucsSpecMatchesPyTorch() {
        val fx = Json.parseToJsonElement(fixture().readText()).jsonObject
        val n = fx["n"]!!.jsonPrimitive.int
        val frames = fx["frames"]!!.jsonPrimitive.int
        val x = FloatArray(n) { (0.5 * sin(2 * PI * 440 * it / 44100) + 0.25 * sin(2 * PI * 97 * it / 44100 + 1.0)).toFloat() }
        assertEquals(frames, DemucsSpec.frames(n))
        val re = FloatArray(DemucsSpec.BINS * frames)
        val im = FloatArray(DemucsSpec.BINS * frames)
        val spec = DemucsSpec()
        spec.spec(x, re, im)
        val bins = fx["bins"]!!.jsonArray.map { it.jsonPrimitive.int }
        val wantRe = fx["re"]!!.jsonArray
        val wantIm = fx["im"]!!.jsonArray
        for ((i, b) in bins.withIndex()) for (t in 0 until frames) {
            assertEquals("re bin $b frame $t", wantRe[i].jsonArray[t].jsonPrimitive.double, re[b * frames + t].toDouble(), 2e-4)
            assertEquals("im bin $b frame $t", wantIm[i].jsonArray[t].jsonPrimitive.double, im[b * frames + t].toDouble(), 2e-4)
        }
        val y = FloatArray(n)
        spec.ispecAdd(re, im, frames, n, y)
        val step = fx["ispecStep"]!!.jsonPrimitive.int
        for ((k, v) in fx["ispec"]!!.jsonArray.withIndex()) {
            assertEquals("ispec sample ${k * step}", v.jsonPrimitive.double, y[k * step].toDouble(), 2e-4)
        }
    }

    @Test
    fun resamplerKeepsFrequencyLengthAndLevel() {
        val inRate = 48000
        val outRate = 44100
        val n = inRate * 2
        val x = FloatArray(n) { (0.5 * sin(2 * PI * 1000 * it / inRate)).toFloat() }
        val r = Resampler(inRate, outRate, 1)
        val out = ArrayList<Float>()
        val emit: (Array<FloatArray>, Int) -> Unit = { b, c -> for (i in 0 until c) out.add(b[0][i]) }
        var i = 0
        while (i < n) {
            val c = minOf(7000, n - i)
            r.process(arrayOf(x.copyOfRange(i, i + c)), 0, c, emit)
            i += c
        }
        r.flush(emit)
        assertEquals(r.outputLength(n.toLong()).toInt(), out.size)
        // Compare the middle with an ideal 1 kHz sine at the new rate.
        var maxErr = 0.0
        for (k in 1000 until out.size - 1000) {
            val want = 0.5 * sin(2 * PI * 1000 * k / outRate)
            maxErr = maxOf(maxErr, abs(out[k] - want))
        }
        assertTrue("max error $maxErr", maxErr < 2e-3)
        val dc = Resampler(44100, 22050, 1)
        val dcOut = ArrayList<Float>()
        dc.process(arrayOf(FloatArray(10000) { 0.25f }), 0, 10000, { b, c -> for (k in 0 until c) dcOut.add(b[0][k]) })
        for (k in 100 until dcOut.size - 100) assertEquals(0.25, dcOut[k].toDouble(), 1e-4)
    }

    @Test
    fun yinFindsPitchOfSines() {
        val sr = 22050
        for ((hz, fmin) in listOf(440.0 to 70.0, 55.0 to 30.0, 196.0 to 70.0)) {
            val x = FloatArray(sr) { (0.4 * sin(2 * PI * hz * it / sr) + 0.1 * sin(4 * PI * hz * it / sr)).toFloat() }
            val tr = Yin(sr, fmin, 1500.0).track(x, -60f)
            val mid = tr.midi.copyOfRange(10, tr.midi.size - 10).filter { !it.isNaN() }
            assertTrue("voiced frames for $hz", mid.size > tr.midi.size / 2)
            val want = 69 + 12 * kotlin.math.log2(hz / 440.0)
            for (m in mid) assertEquals("pitch of $hz Hz", want, m.toDouble(), 0.1)
        }
    }
}
