package io.github.matan1212345.wavtosheet.core.analyze

import io.github.matan1212345.wavtosheet.core.dsp.FrameFeatures
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Splits a song into sections from changes in harmony, timbre and loudness. */
object Sections {
    /** A section start in seconds; [strength] is its novelty relative to the song's strongest (loudness jumps score above 1). */
    data class Boundary(val time: Double, val strength: Double)

    /**
     * Section starts (the first is 0 with strength infinity). Uses 1-second blocks of chroma,
     * timbre and loudness, a checkerboard novelty on their self-similarity, and sudden loudness changes.
     */
    fun starts(f: FrameFeatures, durationSec: Double, minGapSec: Int = 12): List<Boundary> {
        val perBlock = f.fps
        val blocks = (f.onset.size / perBlock).toInt()
        if (blocks < 3 * minGapSec) return listOf(Boundary(0.0, Double.POSITIVE_INFINITY))
        val dims = 12 + 12 + 1 + TEMPO_BINS
        val feat = Array(blocks) { DoubleArray(dims) }
        val rms = DoubleArray(blocks)
        val tempogram = tempogram(f.onset, f.fps, blocks)
        for (b in 0 until blocks) {
            val a = (b * perBlock).toInt()
            val e = min(f.onset.size, ((b + 1) * perBlock).toInt())
            val n = max(1, e - a)
            var chromaSum = 0.0
            for (p in 0 until 12) {
                var s = 0.0
                for (t in a until e) s += f.chroma[p][t]
                feat[b][p] = s / n
                chromaSum += feat[b][p]
            }
            if (chromaSum > 0) for (p in 0 until 12) feat[b][p] /= chromaSum
            for (g in 0 until 12) {
                var s = 0.0
                for (t in a until e) s += f.timbre[g][t]
                feat[b][12 + g] = s / n
            }
            var r = 0.0
            for (t in a until e) r += f.rmsDb[t]
            rms[b] = r / n
            feat[b][24] = rms[b]
            for (q in 0 until TEMPO_BINS) feat[b][25 + q] = tempogram[b][q]
        }
        // z-score every dimension over the song; the tempo bins together weigh about as much as chroma.
        for (d in 0 until dims) {
            var mean = 0.0
            for (b in 0 until blocks) mean += feat[b][d]
            mean /= blocks
            var v = 0.0
            for (b in 0 until blocks) v += (feat[b][d] - mean) * (feat[b][d] - mean)
            val sd = sqrt(v / blocks).let { if (it > 1e-9) it else 1.0 }
            val weight = if (d >= 25) TEMPO_WEIGHT else 1.0
            for (b in 0 until blocks) feat[b][d] = weight * (feat[b][d] - mean) / sd
        }
        val norms = DoubleArray(blocks) { b -> sqrt(feat[b].sumOf { it * it }).let { if (it > 1e-9) it else 1.0 } }
        fun sim(i: Int, j: Int): Double {
            var s = 0.0
            for (d in 0 until dims) s += feat[i][d] * feat[j][d]
            return s / (norms[i] * norms[j])
        }
        val k = 8
        val sigma = k / 2.0
        val novelty = DoubleArray(blocks)
        for (i in 0 until blocks) {
            var s = 0.0
            for (a in -k until k) for (b in -k until k) {
                val x = i + a
                val y = i + b
                if (x !in 0 until blocks || y !in 0 until blocks) continue
                val sa = if (a < 0) -1 else 1
                val sb = if (b < 0) -1 else 1
                val ga = a + 0.5
                val gb = b + 0.5
                val g = exp(-(ga * ga + gb * gb) / (2 * sigma * sigma))
                s += sa * sb * g * sim(x, y)
            }
            novelty[i] = s
        }
        val mean = novelty.average()
        val sd = sqrt(novelty.sumOf { (it - mean) * (it - mean) } / blocks)
        val peak = novelty.maxOrNull()?.takeIf { it > 0 } ?: 1.0
        data class Candidate(val block: Int, val score: Double)
        val candidates = ArrayList<Candidate>()
        val half = minGapSec / 2
        for (i in 1 until blocks - 1) {
            var isMax = true
            for (j in max(0, i - half)..min(blocks - 1, i + half)) if (novelty[j] > novelty[i]) { isMax = false; break }
            if (isMax && novelty[i] > mean + 0.5 * sd) candidates.add(Candidate(i, novelty[i] / peak))
        }
        for (i in 3 until blocks - 3) {
            var before = 0.0
            var after = 0.0
            for (j in 1..3) { before += rms[i - j]; after += rms[i + j - 1] }
            val jump = abs(after - before) / 3
            if (jump >= 8.0) candidates.add(Candidate(i, 1.0 + jump / 20.0))
        }
        candidates.sortByDescending { it.score }
        val cap = max(1, (durationSec / 20).toInt())
        val accepted = ArrayList<Candidate>()
        for (c in candidates) {
            if (accepted.size >= cap) break
            if (c.block < minGapSec / 2 || c.block > blocks - minGapSec / 2) continue
            if (accepted.any { abs(it.block - c.block) < minGapSec }) continue
            accepted.add(c)
        }
        accepted.sortBy { it.block }
        return listOf(Boundary(0.0, Double.POSITIVE_INFINITY)) + accepted.map { Boundary(it.block.toDouble(), it.score) }
    }

    private const val TEMPO_BINS = 24
    private val TEMPO_WEIGHT = sqrt(12.0 / TEMPO_BINS)

    /**
     * Per 1-second block, the onset curve's normalized autocorrelation over an 8-second window at
     * [TEMPO_BINS] log-spaced tempos from 40 to 320 bpm: changes of tempo or groove show up here
     * even when harmony and timbre stay the same.
     */
    private fun tempogram(onset: FloatArray, fps: Double, blocks: Int): Array<DoubleArray> {
        val half = (4 * fps).toInt()
        val lags = IntArray(TEMPO_BINS) { q ->
            val bpm = 40.0 * Math.pow(8.0, q / (TEMPO_BINS - 1.0))
            max(1, Math.round(60 * fps / bpm).toInt())
        }
        return Array(blocks) { b ->
            val c = ((b + 0.5) * fps).toInt()
            val a = max(0, c - half)
            val e = min(onset.size, c + half)
            var mean = 0.0
            for (t in a until e) mean += onset[t]
            mean /= max(1, e - a)
            var zero = 0.0
            for (t in a until e) zero += (onset[t] - mean) * (onset[t] - mean)
            DoubleArray(TEMPO_BINS) { q ->
                val l = lags[q]
                var s = 0.0
                for (t in a until e - l) s += (onset[t] - mean) * (onset[t + l] - mean)
                if (zero > 1e-12) s / zero else 0.0
            }
        }
    }
}
