package io.github.matan1212345.wavtosheet.core.analyze

import io.github.matan1212345.wavtosheet.core.dsp.Features
import io.github.matan1212345.wavtosheet.core.dsp.Peaks
import io.github.matan1212345.wavtosheet.core.dsp.PitchTrack
import io.github.matan1212345.wavtosheet.core.dsp.Yin
import io.github.matan1212345.wavtosheet.core.model.Analysis
import io.github.matan1212345.wavtosheet.core.model.ChordData
import io.github.matan1212345.wavtosheet.core.model.DrumHit
import io.github.matan1212345.wavtosheet.core.model.NoteData
import io.github.matan1212345.wavtosheet.core.model.SectionData
import io.github.matan1212345.wavtosheet.core.separate.CancelledException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Pitch range per stem (Hz) for YIN. */
private val PITCH_RANGES = mapOf(
    "bass" to (30.0 to 400.0),
    "vocals" to (70.0 to 1100.0),
    "guitar" to (75.0 to 1400.0),
    "piano" to (50.0 to 2000.0),
    "other" to (70.0 to 1800.0),
)

/** Sections shorter than this always join a neighbor. */
private const val MIN_SECTION_SEC = 16.0

/** Neighbors whose tempos (or double/half) differ by less than this (log ratio, ~4.5%) can merge. */
private val TEMPO_MERGE_TOLERANCE = ln(1.045)

/** Boundaries at least this strong (relative novelty) are never merged on tempo alone. */
private const val STRONG_BOUNDARY = 0.75

private class SpanRhythm(val bpm: Double, val beats: List<Double>, val meter: Rhythm.Meter, val downbeat: Int)

/** Distance between two tempos in log ratio, allowing double or half time. */
private fun tempoDistance(a: Double, b: Double): Double {
    val r = ln(b / a)
    return minOf(abs(r), abs(r - ln(2.0)), abs(r + ln(2.0)))
}

private fun fmt(sec: Double): String {
    val s = sec.roundToInt()
    return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}

/**
 * The whole analysis: features per stem (one stem in memory at a time), sections, beats and
 * meter per section, notes, drum hits, chords and keys.
 */
class Analyzer(
    private val sampleRate: Int = 22050,
    private val appVersion: String = "",
    private val log: (String) -> Unit = {},
) {

    private class Pitched(val track: PitchTrack, val onset: FloatArray, val rms: FloatArray)

    fun analyze(
        loadMix: () -> FloatArray,
        loadStem: (String) -> FloatArray?,
        stems: List<String>,
        onProgress: (Double) -> Unit,
        isCancelled: () -> Boolean,
    ): Analysis {
        fun check() { if (isCancelled()) throw CancelledException() }
        val mix = loadMix()
        val duration = mix.size.toDouble() / sampleRate
        val mixFeatures = Features.frames(mix, sampleRate, chroma = true, timbre = true)
        val fps = mixFeatures.fps
        onProgress(0.08)
        check()

        val levels = LinkedHashMap<String, Double>()
        val pitched = LinkedHashMap<String, Pitched>()
        var drumHits: List<DrumHit> = emptyList()
        var drumOnset: FloatArray? = null
        var kick512: FloatArray? = null
        var bassOnset: FloatArray? = null
        val harmonicChroma = Array(12) { FloatArray(mixFeatures.onset.size) }
        var harmonicCount = 0

        for ((i, name) in stems.withIndex()) {
            check()
            val x = loadStem(name) ?: continue
            val level = rmsDb(x)
            levels[name] = level
            val active = level > -50.0
            if (name == "drums") {
                if (active) {
                    drumHits = DrumTracker.hits(x, sampleRate)
                    drumOnset = Features.frames(x, sampleRate, chroma = false, timbre = false).onset
                    val kick = Features.bandOnsets(x, sampleRate, listOf(40.0 to 120.0))[0]
                    kick512 = FloatArray(mixFeatures.onset.size) { t ->
                        max(kick.getOrElse(2 * t) { 0f }, kick.getOrElse(2 * t + 1) { 0f })
                    }
                }
            } else {
                val wantChroma = name in setOf("bass", "other", "guitar", "piano")
                val ff = if (wantChroma || name == "bass") Features.frames(x, sampleRate, chroma = wantChroma, timbre = false) else null
                if (name == "bass" && ff != null) bassOnset = ff.onset
                if (ff != null && wantChroma && active) {
                    val w = if (name == "bass") 0.5f else 1f
                    for (p in 0 until 12) {
                        val src = ff.chroma[p]
                        val dst = harmonicChroma[p]
                        for (t in 0 until min(src.size, dst.size)) dst[t] += w * src[t]
                    }
                    harmonicCount++
                }
                val range = PITCH_RANGES[name]
                if (range != null && active) {
                    val rms = Features.rmsDb(x, 1024, 256)
                    val gate = Peaks.percentile(rms, 95.0) - 35f
                    val track = Yin(sampleRate, range.first, range.second).track(x, max(gate, -60f))
                    val onset = Features.bandOnsets(x, sampleRate, null)[0]
                    pitched[name] = Pitched(track, onset, rms)
                }
            }
            onProgress(0.08 + 0.62 * (i + 1) / stems.size)
        }
        check()

        val tuning = NoteTracker.tuning(pitched.values.map { it.track })
        val notes = LinkedHashMap<String, List<NoteData>>()
        for ((name, p) in pitched) notes[name] = NoteTracker.notes(p.track, p.onset, p.rms, tuning)
        onProgress(0.75)

        // Rhythm curves: the mix for beats; bass and drums (or the mix), weighed equally, for the bar cycle.
        val beatEnv = Peaks.normalize(mixFeatures.onset)
        val cycleEnvs = listOfNotNull(bassOnset, drumOnset)
            .map { src -> FloatArray(beatEnv.size) { t -> src.getOrElse(t) { 0f } } }
            .filter { env -> env.any { it != 0f } }
            .ifEmpty { listOf(beatEnv) }
        val accentCurve = FloatArray(beatEnv.size) { t ->
            val b = bassOnset?.getOrElse(t) { 0f } ?: 0f
            val k = kick512?.getOrElse(t) { 0f } ?: 0f
            b + k
        }.let { Peaks.normalize(it) }

        val boundaries = Sections.starts(mixFeatures, duration)
        val songChroma = chromaSum(if (harmonicCount > 0) harmonicChroma else mixFeatures.chroma, 0, beatEnv.size)
        val songKey = Harmony.key(songChroma)

        class Span(val start: Double, val end: Double, val strength: Double, val rhythm: SpanRhythm)
        fun rhythmOf(s: Double, e: Double): SpanRhythm {
            check()
            val a = (s * fps).toInt().coerceIn(0, beatEnv.size - 1)
            val b = (e * fps).toInt().coerceIn(a + 1, beatEnv.size)
            var bpm = Rhythm.tempo(beatEnv, a, b, fps)
            val period = 60.0 / bpm
            var beats = Rhythm.beats(beatEnv, a, b, fps, bpm).map { it / fps }
            beats = Rhythm.regularize(beats, period)
            beats = Rhythm.extend(beats, s, e, period).filter { it < e - 0.25 * period }
            if (beats.isEmpty()) beats = listOf(s)
            // The bar cycle is searched on the beat-warped curves, in seconds at the nominal tempo.
            val perBeat = 12
            val warped = cycleEnvs.map { Rhythm.warp(it, beats, fps, perBeat) }
            val wn = warped.first().size
            val wfps = perBeat / period
            val (cycleSec, cycleAc) = Rhythm.cycle(warped, 0, wn, wfps,
                minSec = max(0.9, 1.5 * period), maxSec = min(8.0, 16.5 * period))
            val halfAc = if (cycleSec > 0) Rhythm.acAt(warped, 0, wn, wfps, cycleSec / 2) else 0.0
            val doubleAc = if (cycleSec > 0) Rhythm.acAt(warped, 0, wn, wfps, cycleSec * 2) else 0.0
            var meter = Rhythm.meter(cycleSec, period, halfAc, cycleAc, doubleAc)
            if (meter.pulseDivision > 1) {
                bpm *= meter.pulseDivision
                beats = Rhythm.subdivide(beats, meter.pulseDivision)
                meter = Rhythm.Meter(meter.beatsPerBar, 8)
            }
            val accent = DoubleArray(beats.size) { j ->
                val f = (beats[j] * fps).roundToInt()
                var m = 0f
                for (d in -2..2) m = max(m, accentCurve.getOrElse(f + d) { 0f })
                m.toDouble()
            }
            return SpanRhythm(bpm, beats, meter, Rhythm.downbeat(accent, meter.beatsPerBar))
        }

        val spans = ArrayList<Span>()
        for ((k, bd) in boundaries.withIndex()) {
            val e = if (k + 1 < boundaries.size) boundaries[k + 1].time else duration
            spans.add(Span(bd.time, e, bd.strength, rhythmOf(bd.time, e)))
        }
        onProgress(0.8)
        // Neighbors with the same pulse (or double/half of it) across a weak boundary are one section;
        // very short sections join the neighbor they're least distinct from. Each merge is re-analyzed,
        // so the meter is found over the longer span.
        while (spans.size > 1) {
            var best = -1
            var bestCost = Double.POSITIVE_INFINITY
            for (i in 0 until spans.size - 1) {
                val l = spans[i]
                val r = spans[i + 1]
                val short = min(l.end - l.start, r.end - r.start) < MIN_SECTION_SEC
                val tempoGap = tempoDistance(l.rhythm.bpm, r.rhythm.bpm)
                val mergeable = short || (tempoGap < TEMPO_MERGE_TOLERANCE && r.strength < STRONG_BOUNDARY)
                if (!mergeable) continue
                val cost = r.strength + tempoGap - (if (short) 10.0 else 0.0)
                if (cost < bestCost) { bestCost = cost; best = i }
            }
            if (best < 0) break
            val l = spans[best]
            val r = spans[best + 1]
            log("merge ${fmt(l.start)}-${fmt(l.end)} (${l.rhythm.bpm.roundToInt()} bpm) + " +
                "${fmt(r.start)}-${fmt(r.end)} (${r.rhythm.bpm.roundToInt()} bpm, boundary ${String.format(Locale.ROOT, "%.2f", r.strength)})")
            spans[best] = Span(l.start, r.end, l.strength, rhythmOf(l.start, r.end))
            spans.removeAt(best + 1)
        }

        val sections = ArrayList<SectionData>()
        for ((k, sp) in spans.withIndex()) {
            val a = (sp.start * fps).toInt().coerceIn(0, beatEnv.size - 1)
            val b = (sp.end * fps).toInt().coerceIn(a + 1, beatEnv.size)
            val chroma = chromaSum(if (harmonicCount > 0) harmonicChroma else mixFeatures.chroma, a, b)
            val own = Harmony.key(chroma)
            val keepSong = (sp.end - sp.start) < 30.0 ||
                own.score < Harmony.keyScore(chroma, songKey.tonic, songKey.minor) + 0.1
            val key = if (keepSong) songKey else own
            val rh = sp.rhythm
            sections.add(SectionData(
                start = rh.beats.first(), end = sp.end, mark = mark(k), bpm = rh.bpm, beats = rh.beats,
                beatsPerBar = rh.meter.beatsPerBar, beatUnit = rh.meter.beatUnit, downbeat = rh.downbeat,
                keyFifths = key.fifths, keyMinor = key.minor,
            ))
        }
        // Each section ends where the next one's first beat is.
        for (k in 0 until sections.size - 1) {
            sections[k] = sections[k].copy(end = sections[k + 1].start)
        }
        onProgress(0.85)

        val allBeats = sections.flatMap { it.beats } + listOf(duration)
        val chordGate = gateFor(if (harmonicCount > 0) harmonicChroma else mixFeatures.chroma)
        val chords: List<ChordData> = Harmony.chords(
            if (harmonicCount > 0) harmonicChroma else mixFeatures.chroma, fps, allBeats,
            notes["bass"] ?: emptyList(), chordGate,
        )
        onProgress(1.0)
        return Analysis(
            appVersion = appVersion,
            durationSec = duration,
            tuning = tuning,
            sections = sections,
            notes = notes,
            drums = drumHits,
            chords = chords,
            stemLevels = levels,
        )
    }

    private fun mark(i: Int): String {
        val letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        return if (i < 26) letters[i].toString() else letters[i / 26 - 1].toString() + letters[i % 26]
    }

    private fun rmsDb(x: FloatArray): Double {
        var e = 0.0
        for (v in x) e += v.toDouble() * v
        return 20 * log10(sqrt(e / max(1, x.size)) + 1e-9)
    }

    private fun chromaSum(chroma: Array<FloatArray>, from: Int, to: Int): DoubleArray {
        val out = DoubleArray(12)
        for (p in 0 until 12) {
            val c = chroma[p]
            for (t in from until min(to, c.size)) out[p] += c[t].toDouble()
        }
        return out
    }

    /** A chord is named only where the harmonic energy is above 10% of its 90th percentile. */
    private fun gateFor(chroma: Array<FloatArray>): Double {
        if (chroma.isEmpty()) return 0.0
        val frames = chroma[0].size
        val total = FloatArray(frames) { t -> var s = 0f; for (p in 0 until 12) s += chroma[p][t]; s }
        return 0.1 * Peaks.percentile(total, 90.0)
    }
}
