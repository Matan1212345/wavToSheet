package io.github.matan1212345.wavtosheet.core.notate

import io.github.matan1212345.wavtosheet.core.model.Analysis
import io.github.matan1212345.wavtosheet.core.model.ChordData
import io.github.matan1212345.wavtosheet.core.model.DrumHit
import io.github.matan1212345.wavtosheet.core.model.Edits
import io.github.matan1212345.wavtosheet.core.model.NoteData
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class Clef(val sign: String, val line: Int, val octaveChange: Int) {
    TREBLE("G", 2, 0),
    TREBLE_8VB("G", 2, -1),
    BASS("F", 4, 0),
    BASS_8VB("F", 4, -1),
    PERCUSSION("percussion", 2, 0),
}

enum class PartKind { PITCHED, DRUMS }

/** A note, chord or drum hit group, in global 16th units. Pitches are sounding MIDI numbers (or GM drum keys). */
class Event(val start: Int, val end: Int, val pitches: IntArray, val velocity: Int)

class Harmony(val unit: Int, val root: Int, val kind: String, val bass: Int)

class Part(
    val id: String,
    val name: String,
    val kind: PartKind,
    val clef: Clef,
    val program: Int,
    val channel: Int,
    val events: List<Event>,
    val harmonies: List<Harmony>,
) {
    val noteCount: Int get() = events.size
}

class Score(val title: String, val grid: Grid, val parts: List<Part>)

/** Builds a [Score] from an analysis and the user's edits: a pure, deterministic function. */
object Notation {
    /** Score order and defaults for each stem. */
    private class StemSpec(val stem: String, val name: String, val program: Int)

    private val ORDER = listOf(
        StemSpec("vocals", "Vocals", 53),
        StemSpec("guitar", "Guitar", 29),
        StemSpec("other", "Lead and other", 48),
        StemSpec("piano", "Keys", 0),
        StemSpec("bass", "Bass", 33),
        StemSpec("drums", "Drums", 0),
    )

    const val KICK = 36
    const val SNARE = 38
    const val HIHAT = 42
    const val CRASH = 49

    fun defaultName(stem: String): String = ORDER.firstOrNull { it.stem == stem }?.name ?: stem

    fun score(title: String, a: Analysis, edits: Edits, includeHidden: Boolean = false): Score {
        val grid = GridBuilder.build(a, edits)
        val parts = ArrayList<Part>()
        var channel = 0
        for (spec in ORDER) {
            val edit = edits.parts[spec.stem]
            if (edit?.hidden == true && !includeHidden) continue
            val name = edit?.name?.takeIf { it.isNotBlank() } ?: spec.name
            if (spec.stem == "drums") {
                if (a.drums.isEmpty()) continue
                parts.add(Part("drums", name, PartKind.DRUMS, Clef.PERCUSSION, 0, 9,
                    drums(grid, a.drums), emptyList()))
            } else {
                val notes = a.notes[spec.stem] ?: continue
                if (notes.isEmpty()) continue
                val events = monophonic(grid, notes)
                val harmonies = if (spec.stem == "vocals") emptyList() else chords(grid, a.chords)
                if (channel == 9) channel++
                parts.add(Part(spec.stem, name, PartKind.PITCHED, clefFor(spec.stem, notes), spec.program,
                    channel, events, harmonies))
                channel++
            }
        }
        return Score(title, grid, parts)
    }

    fun clefFor(stem: String, notes: List<NoteData>): Clef {
        val sorted = notes.map { it.m }.sorted()
        val median = sorted[sorted.size / 2]
        return when {
            stem == "bass" -> if (median < 50) Clef.BASS_8VB else Clef.BASS
            stem == "guitar" -> if (median >= 64) Clef.TREBLE else Clef.TREBLE_8VB
            median >= 60 -> Clef.TREBLE
            median >= 48 -> Clef.TREBLE_8VB
            median >= 40 -> Clef.BASS
            else -> Clef.BASS_8VB
        }
    }

    /** Quantizes notes to 16ths and makes them a single line: no overlaps, tiny gaps closed. */
    fun monophonic(grid: Grid, notes: List<NoteData>): List<Event> {
        val total = grid.totalUnits
        val raw = notes.map { n ->
            val s = grid.unitsAt(n.t).roundToInt().coerceIn(0, max(0, total - 1))
            var e = grid.unitsAt(n.t + n.d).roundToInt().coerceAtMost(total)
            if (e <= s) e = min(total, s + 1)
            Triple(s, e, n)
        }.filter { it.second > it.first }
            .sortedWith(compareBy<Triple<Int, Int, NoteData>> { it.first }.thenByDescending { it.second - it.first })
        val starts = ArrayList<Int>()
        val ends = ArrayList<Int>()
        val pitches = ArrayList<Int>()
        val velocities = ArrayList<Int>()
        for ((s, e, n) in raw) {
            if (starts.isNotEmpty() && starts.last() == s) continue
            if (ends.isNotEmpty() && ends.last() > s) ends[ends.size - 1] = s
            starts.add(s); ends.add(e); pitches.add(n.m); velocities.add(n.v)
        }
        for (i in 0 until starts.size - 1) {
            val gap = starts[i + 1] - ends[i]
            if (gap in 1..2 && gap < ends[i] - starts[i]) ends[i] = starts[i + 1]
        }
        return starts.indices.filter { ends[it] > starts[it] }
            .map { Event(starts[it], ends[it], intArrayOf(pitches[it]), velocities[it]) }
    }

    /** Groups drum hits on the same 16th; each group lasts until the next one (at most a quarter). */
    fun drums(grid: Grid, hits: List<DrumHit>): List<Event> {
        val total = grid.totalUnits
        val byUnit = java.util.TreeMap<Int, MutableSet<Int>>()
        val vel = HashMap<Int, Int>()
        for (h in hits) {
            val u = grid.unitsAt(h.t).roundToInt()
            if (u < 0 || u >= total) continue
            val key = when (h.k) { "kick" -> KICK; "snare" -> SNARE; "crash" -> CRASH; else -> HIHAT }
            byUnit.getOrPut(u) { java.util.TreeSet() }.add(key)
            vel[u] = max(vel[u] ?: 0, h.v)
        }
        val units = byUnit.keys.toList()
        val out = ArrayList<Event>()
        for ((i, u) in units.withIndex()) {
            val bar = grid.barAt(u)
            val barEnd = grid.offsets[bar + 1]
            val next = if (i + 1 < units.size) units[i + 1] else total
            val end = minOf(next, u + 4, barEnd)
            val set = byUnit.getValue(u)
            if (CRASH in set) set.remove(HIHAT)
            out.add(Event(u, max(end, u + 1), set.toIntArray(), vel[u] ?: 90))
        }
        return out
    }

    /** Chord changes moved to the nearest beat; repeats dropped. */
    fun chords(grid: Grid, chords: List<ChordData>): List<Harmony> {
        val out = ArrayList<Harmony>()
        for (c in chords) {
            val g = grid.unitsAt(c.t)
            val bar = grid.barAt(g.toInt())
            val b = grid.bars[bar]
            val inBar = g - grid.offsets[bar]
            val snapped = ((inBar / b.unitsPerBeat).roundToInt() * b.unitsPerBeat).coerceIn(0, b.units)
            val u = grid.offsets[bar] + snapped
            if (u >= grid.totalUnits) continue
            val last = out.lastOrNull()
            if (last != null && last.root == c.root && last.kind == c.kind && last.bass == c.bass) continue
            if (last != null && last.unit == u) out[out.size - 1] = Harmony(u, c.root, c.kind, c.bass)
            else out.add(Harmony(u, c.root, c.kind, c.bass))
        }
        return out
    }

    fun musicXml(score: Score, partIds: List<String>? = null): String =
        MusicXmlWriter(score).write(if (partIds == null) score.parts else score.parts.filter { it.id in partIds })

    fun midi(score: Score, partIds: List<String>? = null): ByteArray =
        MidiWriter.write(score, if (partIds == null) score.parts else score.parts.filter { it.id in partIds })
}
