package io.github.matan1212345.wavtosheet.core.analyze

import io.github.matan1212345.wavtosheet.core.dsp.Peaks
import io.github.matan1212345.wavtosheet.core.dsp.PitchTrack
import io.github.matan1212345.wavtosheet.core.model.NoteData
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Turns a pitch track into notes: onsets and stable pitch changes cut it into segments. */
object NoteTracker {

    /** Circular mean of how far voiced frames sit from the nearest semitone, in semitones (−0.5..0.5). */
    fun tuning(tracks: List<PitchTrack>): Double {
        var c = 0.0
        var s = 0.0
        var n = 0
        for (tr in tracks) for (t in tr.midi.indices) {
            val m = tr.midi[t]
            if (m.isNaN() || tr.confidence[t] < 0.7f) continue
            val dev = m - m.roundToInt()
            c += cos(2 * PI * dev)
            s += sin(2 * PI * dev)
            n++
        }
        if (n < 50) return 0.0
        return atan2(s, c) / (2 * PI)
    }

    fun notes(track: PitchTrack, onset: FloatArray, rmsDb: FloatArray, tuning: Double): List<NoteData> {
        val n = track.midi.size
        val fps = track.fps
        val raw = FloatArray(n) { val m = track.midi[it]; if (m.isNaN()) Float.NaN else (m - tuning).toFloat() }
        // Median over 5 frames among voiced neighbours.
        val smooth = FloatArray(n) { Float.NaN }
        val window = FloatArray(5)
        for (t in 0 until n) {
            if (raw[t].isNaN()) continue
            var k = 0
            for (j in t - 2..t + 2) if (j in 0 until n && !raw[j].isNaN()) window[k++] = raw[j]
            if (k >= 3) {
                val w = window.copyOf(k)
                w.sort()
                smooth[t] = w[k / 2]
            } else smooth[t] = raw[t]
        }
        val rounded = IntArray(n) { t ->
            if (smooth[t].isNaN() || track.confidence[t] < 0.5f) -1 else smooth[t].roundToInt()
        }
        // Octave-jump repair: a short run an octave away from both neighbours is folded back.
        var t = 0
        while (t < n) {
            if (rounded[t] < 0) { t++; continue }
            var e = t
            while (e + 1 < n && rounded[e + 1] == rounded[t]) e++
            val len = e - t + 1
            if (len < (0.08 * fps).toInt()) {
                val before = if (t > 0) rounded[t - 1] else -1
                val after = if (e + 1 < n) rounded[e + 1] else -1
                val p = rounded[t]
                val ref = if (before > 0) before else after
                if (ref > 0 && (p - ref == 12 || p - ref == -12) && (after < 0 || after == ref || before < 0)) {
                    for (j in t..e) rounded[j] = ref
                }
            }
            t = e + 1
        }

        val env = Peaks.normalize(onset)
        val onsets = Peaks.pick(env, 3, 3, 10, 3, 0.07f, 5)
        val stable = max(3, (0.06 * fps).roundToInt())
        val cuts = java.util.TreeSet<Int>()
        for (o in onsets) cuts.add(o)
        for (i in 1 until n) {
            val p = rounded[i]
            if (p < 0 || p == rounded[i - 1]) continue
            var ok = true
            for (j in i until min(n, i + stable)) if (rounded[j] != p) { ok = false; break }
            if (ok) cuts.add(i)
        }
        val merged = ArrayList<Int>()
        val minGap = (0.06 * fps).roundToInt()
        for (c in cuts) if (merged.isEmpty() || c - merged.last() >= minGap) merged.add(c)

        val notes = ArrayList<NoteData>()
        val minFrames = max(2, (0.04 * fps).roundToInt())
        for ((i, c) in merged.withIndex()) {
            val end = if (i + 1 < merged.size) merged[i + 1] else n
            val counts = HashMap<Int, Int>()
            for (j in c until end) if (rounded[j] > 0) counts[rounded[j]] = (counts[rounded[j]] ?: 0) + 1
            val best = counts.maxByOrNull { it.value } ?: continue
            if (best.value < minFrames) continue
            val pitch = best.key
            var first = c
            while (first < end && rounded[first] != pitch) first++
            // Keep the attack (onset to the first stable frame) when it's short.
            if (first - c <= (0.1 * fps).roundToInt()) first = c
            var last = end - 1
            while (last > first && rounded[last] != pitch) last--
            var db = 0.0
            for (j in first..last) db += rmsDb.getOrElse(j) { -60f }
            db /= (last - first + 1)
            val velocity = (20 + (db + 60) / 60 * 100).roundToInt().coerceIn(20, 127)
            val start = first / fps
            val dur = (last + 1 - first) / fps
            if (dur >= 0.05) notes.add(NoteData(start, dur, pitch, velocity))
        }
        // Drop scoops: a short note just before one 1–2 semitones higher.
        val out = ArrayList<NoteData>()
        for ((i, nt) in notes.withIndex()) {
            val next = notes.getOrNull(i + 1)
            if (next != null && nt.d < 0.16 && next.t - nt.t < 0.2 && next.m - nt.m in 1..2) continue
            out.add(nt)
        }
        return out
    }
}
