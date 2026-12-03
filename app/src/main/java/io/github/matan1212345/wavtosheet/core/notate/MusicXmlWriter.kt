package io.github.matan1212345.wavtosheet.core.notate

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Writes a [Score] as MusicXML 4.0 (partwise, divisions = 4, so one division is a 16th note).
 * Pitches are written as sounding pitch; octave-transposing clefs (treble 8vb, bass 8vb) carry
 * the octave, as in MusicXML's vocal tenor clef.
 */
class MusicXmlWriter(private val score: Score) {
    private val grid = score.grid
    private val sb = StringBuilder()

    /** A note whose tie continues into a later piece: its spelling (so a key change can't respell it mid-tie). */
    private class Held(val spelled: Spelling.Spelled, val barHadAccidental: Boolean)
    private val tied = HashMap<Int, Held>()

    fun write(parts: List<Part>): String {
        sb.setLength(0)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<score-partwise version=\"4.0\">\n")
        sb.append("<work><work-title>").append(esc(score.title)).append("</work-title></work>\n")
        sb.append("<identification><encoding><software>wavToSheet</software></encoding></identification>\n")
        sb.append("<part-list>\n")
        for ((i, p) in parts.withIndex()) {
            val id = "P${i + 1}"
            sb.append("<score-part id=\"").append(id).append("\"><part-name>").append(esc(p.name)).append("</part-name>")
            if (p.kind == PartKind.DRUMS) {
                for (k in DRUM_KEYS) {
                    sb.append("<score-instrument id=\"").append(id).append("-I").append(k).append("\"><instrument-name>")
                        .append(drumName(k)).append("</instrument-name></score-instrument>")
                }
                for (k in DRUM_KEYS) {
                    sb.append("<midi-instrument id=\"").append(id).append("-I").append(k).append("\"><midi-channel>10</midi-channel>")
                        .append("<midi-unpitched>").append(k + 1).append("</midi-unpitched></midi-instrument>")
                }
            } else {
                sb.append("<midi-instrument id=\"").append(id).append("-I1\"><midi-channel>").append(p.channel + 1)
                    .append("</midi-channel><midi-program>").append(p.program + 1).append("</midi-program></midi-instrument>")
            }
            sb.append("</score-part>\n")
        }
        sb.append("</part-list>\n")
        for ((i, p) in parts.withIndex()) writePart("P${i + 1}", p)
        sb.append("</score-partwise>\n")
        return sb.toString()
    }

    private class Segment(val start: Int, val end: Int, val pitches: IntArray, val tieIn: Boolean, val tieOut: Boolean)

    private fun writePart(id: String, part: Part) {
        sb.append("<part id=\"").append(id).append("\">\n")
        tied.clear()
        val bars = grid.bars
        // Events and harmonies per bar.
        val perBar = Array(bars.size) { ArrayList<Segment>() }
        for (ev in part.events) {
            var b = grid.barAt(ev.start)
            while (b < bars.size && grid.offsets[b] < ev.end) {
                val s = maxOf(ev.start, grid.offsets[b]) - grid.offsets[b]
                val e = minOf(ev.end, grid.offsets[b + 1]) - grid.offsets[b]
                if (e > s) perBar[b].add(Segment(s, e, ev.pitches, ev.start < grid.offsets[b], ev.end > grid.offsets[b + 1]))
                b++
            }
        }
        val harmonies = Array(bars.size) { ArrayList<Harmony>() }
        for (h in part.harmonies) {
            val b = grid.barAt(h.unit)
            if (b in bars.indices) harmonies[b].add(h)
        }
        // Runs of empty bars become multi-bar rests, broken at sections and meter or key changes.
        val restRun = IntArray(bars.size)
        var i = 0
        while (i < bars.size) {
            if (perBar[i].isNotEmpty()) { i++; continue }
            var e = i
            while (e + 1 < bars.size && perBar[e + 1].isEmpty() && !breaksRest(e + 1)) e++
            if (e > i) restRun[i] = e - i + 1
            i = e + 1
        }
        var prevNum = -1
        var prevDen = -1
        var prevKey = Int.MIN_VALUE
        var shownBpm = -1.0
        for ((b, bar) in bars.withIndex()) {
            val section = grid.sections[bar.section]
            sb.append("<measure number=\"").append(b + 1).append("\">\n")
            val keyFifths = section.keyFifths
            val needKey = part.kind == PartKind.PITCHED && keyFifths != prevKey
            val needTime = bar.num != prevNum || bar.den != prevDen
            if (b == 0 || needKey || needTime || restRun[b] > 1) {
                sb.append("<attributes>")
                if (b == 0) sb.append("<divisions>4</divisions>")
                if (b == 0 || needKey) {
                    val fifths = if (part.kind == PartKind.DRUMS) 0 else keyFifths
                    sb.append("<key><fifths>").append(fifths).append("</fifths>")
                    if (part.kind == PartKind.PITCHED) sb.append("<mode>").append(if (section.keyMinor) "minor" else "major").append("</mode>")
                    sb.append("</key>")
                    prevKey = keyFifths
                }
                if (needTime) {
                    sb.append("<time><beats>").append(bar.num).append("</beats><beat-type>").append(bar.den).append("</beat-type></time>")
                    prevNum = bar.num
                    prevDen = bar.den
                }
                if (b == 0) {
                    val c = part.clef
                    sb.append("<clef><sign>").append(c.sign).append("</sign>")
                    if (c != Clef.PERCUSSION) sb.append("<line>").append(c.line).append("</line>")
                    if (c.octaveChange != 0) sb.append("<clef-octave-change>").append(c.octaveChange).append("</clef-octave-change>")
                    sb.append("</clef>")
                }
                if (restRun[b] > 1) sb.append("<measure-style><multiple-rest>").append(restRun[b]).append("</multiple-rest></measure-style>")
                sb.append("</attributes>\n")
            }
            if (section.firstBar == b) {
                sb.append("<direction placement=\"above\"><direction-type><rehearsal>").append(esc(section.mark))
                    .append("</rehearsal></direction-type><direction-type><words>")
                    .append(esc(timeLabel(section.startSec) + if (section.label.isNotBlank()) "  " + section.label else ""))
                    .append("</words></direction-type></direction>\n")
                if (shownBpm < 0 || abs(section.bpm - shownBpm) / shownBpm >= 0.03) {
                    val quarter = section.bpm * 4.0 / section.beatUnit
                    sb.append("<direction placement=\"above\"><direction-type><metronome><beat-unit>")
                        .append(if (section.beatUnit == 8) "eighth" else "quarter")
                        .append("</beat-unit><per-minute>").append(section.bpm.roundToInt())
                        .append("</per-minute></metronome></direction-type><sound tempo=\"")
                        .append(quarter.roundToInt()).append("\"/></direction>\n")
                    shownBpm = section.bpm
                }
            }
            writeBarContent(part, id, bar, perBar[b], if (perBar[b].isEmpty()) emptyList() else harmonies[b], grid.offsets[b], keyFifths, section.keyMinor)
            sb.append("</measure>\n")
        }
        sb.append("</part>\n")
    }

    private fun breaksRest(b: Int): Boolean {
        val bar = grid.bars[b]
        val prev = grid.bars[b - 1]
        val section = grid.sections[bar.section]
        return section.firstBar == b || bar.num != prev.num || bar.den != prev.den ||
            section.keyFifths != grid.sections[prev.section].keyFifths
    }

    private class Piece(val pos: Int, val len: Int, val pitches: IntArray?, val tieStop: Boolean, val tieStart: Boolean)

    private fun writeBarContent(
        part: Part, partId: String, bar: Bar, segments: List<Segment>, harmonies: List<Harmony>, offset: Int,
        fifths: Int, minor: Boolean,
    ) {
        if (segments.isEmpty() && harmonies.isEmpty()) {
            sb.append("<note><rest measure=\"yes\"/><duration>").append(bar.units).append("</duration><voice>1</voice></note>\n")
            return
        }
        val pieces = ArrayList<Piece>()
        var pos = 0
        fun rest(from: Int, to: Int) {
            for (p in Durations.split(from, to - from, bar.num, bar.den, rest = true)) pieces.add(Piece(p[0], p[1], null, false, false))
        }
        for (s in segments.sortedBy { it.start }) {
            if (s.start < pos) continue
            if (s.start > pos) rest(pos, s.start)
            val split = Durations.split(s.start, s.end - s.start, bar.num, bar.den, rest = false)
            for ((k, p) in split.withIndex()) {
                pieces.add(Piece(p[0], p[1], s.pitches, k > 0 || s.tieIn, k < split.size - 1 || s.tieOut))
            }
            pos = s.end
        }
        if (pos < bar.units) rest(pos, bar.units)
        val beams = Durations.beams(
            IntArray(pieces.size) { pieces[it].pos }, IntArray(pieces.size) { pieces[it].len },
            BooleanArray(pieces.size) { pieces[it].pitches == null }, bar.num, bar.den,
        )
        val keyAlters = Spelling.keyAlters(fifths)
        val state = HashMap<Int, Int>()
        val stepLast = HashMap<Int, Int>()
        var h = 0
        val sortedHarmonies = harmonies.sortedBy { it.unit }
        for ((k, piece) in pieces.withIndex()) {
            while (h < sortedHarmonies.size && sortedHarmonies[h].unit - offset < piece.pos + piece.len) {
                writeHarmony(sortedHarmonies[h], maxOf(0, sortedHarmonies[h].unit - offset - piece.pos), fifths, minor)
                h++
            }
            val (type, dots) = Durations.type(piece.len)
            val pitches = piece.pitches
            if (pitches == null) {
                sb.append("<note><rest/><duration>").append(piece.len).append("</duration><voice>1</voice><type>")
                    .append(type).append("</type>")
                repeat(dots) { sb.append("<dot/>") }
                sb.append("</note>\n")
                continue
            }
            for ((j, midi) in pitches.withIndex()) {
                sb.append("<note>")
                if (j > 0) sb.append("<chord/>")
                val held = if (piece.tieStop) tied[midi] else null
                val sp = if (part.kind == PartKind.DRUMS) null else held?.spelled ?: Spelling.spell(midi, fifths, minor)
                var accidental: String? = null
                if (sp != null) {
                    val key = sp.step * 16 + sp.octave
                    val current = state[key] ?: keyAlters[sp.step]
                    val otherOctave = stepLast[sp.step]
                    if (!piece.tieStop) {
                        // Cautionary too when another octave of this step was altered differently in the bar.
                        if (sp.alter != current || (otherOctave != null && otherOctave != sp.alter)) {
                            accidental = "<accidental>" + Spelling.accidentalName(sp.alter) + "</accidental>"
                        }
                    } else if (piece.pos == 0 && (sp.alter != keyAlters[sp.step] || held?.barHadAccidental == true)) {
                        // A tie from the previous bar: a courtesy accidental (Verovio also needs it to join the tie).
                        accidental = "<accidental parentheses=\"yes\">" + Spelling.accidentalName(sp.alter) + "</accidental>"
                    }
                    if (accidental != null) {
                        state[key] = sp.alter
                        stepLast[sp.step] = sp.alter
                    }
                    if (piece.tieStart) tied[midi] = Held(sp, stepLast.containsKey(sp.step)) else tied.remove(midi)
                }
                if (sp == null) {
                    val (step, oct) = drumPosition(midi)
                    sb.append("<unpitched><display-step>").append(step).append("</display-step><display-octave>")
                        .append(oct).append("</display-octave></unpitched>")
                } else {
                    sb.append("<pitch><step>").append(sp.stepName).append("</step>")
                    if (sp.alter != 0) sb.append("<alter>").append(sp.alter).append("</alter>")
                    sb.append("<octave>").append(sp.octave).append("</octave></pitch>")
                }
                sb.append("<duration>").append(piece.len).append("</duration>")
                if (piece.tieStop) sb.append("<tie type=\"stop\"/>")
                if (piece.tieStart) sb.append("<tie type=\"start\"/>")
                if (part.kind == PartKind.DRUMS) sb.append("<instrument id=\"").append(partId).append("-I").append(midi).append("\"/>")
                sb.append("<voice>1</voice><type>").append(type).append("</type>")
                repeat(dots) { sb.append("<dot/>") }
                if (sp != null) {
                    if (accidental != null) sb.append(accidental)
                } else {
                    sb.append("<stem>up</stem>")
                    if (midi == Notation.HIHAT || midi == Notation.CRASH) sb.append("<notehead>x</notehead>")
                }
                if (j == 0) {
                    val bm = beams[k]
                    if (bm[0] != null) sb.append("<beam number=\"1\">").append(bm[0]).append("</beam>")
                    if (bm[1] != null) sb.append("<beam number=\"2\">").append(bm[1]).append("</beam>")
                }
                if (piece.tieStop || piece.tieStart) {
                    sb.append("<notations>")
                    if (piece.tieStop) sb.append("<tied type=\"stop\"/>")
                    if (piece.tieStart) sb.append("<tied type=\"start\"/>")
                    sb.append("</notations>")
                }
                sb.append("</note>\n")
            }
        }
    }

    private fun writeHarmony(h: Harmony, offsetUnits: Int, fifths: Int, minor: Boolean) {
        val root = Spelling.spell(60 + h.root, fifths, minor)
        sb.append("<harmony><root><root-step>").append(root.stepName).append("</root-step>")
        if (root.alter != 0) sb.append("<root-alter>").append(root.alter).append("</root-alter>")
        sb.append("</root><kind text=\"").append(KIND_TEXT[h.kind] ?: "").append("\">").append(h.kind).append("</kind>")
        if (h.bass >= 0) {
            val bass = Spelling.spell(48 + h.bass, fifths, minor)
            sb.append("<bass><bass-step>").append(bass.stepName).append("</bass-step>")
            if (bass.alter != 0) sb.append("<bass-alter>").append(bass.alter).append("</bass-alter>")
            sb.append("</bass>")
        }
        if (offsetUnits > 0) sb.append("<offset>").append(offsetUnits).append("</offset>")
        sb.append("</harmony>\n")
    }

    companion object {
        private val DRUM_KEYS = intArrayOf(Notation.KICK, Notation.SNARE, Notation.HIHAT, Notation.CRASH)
        private val KIND_TEXT = mapOf(
            "major" to "", "minor" to "m", "dominant" to "7", "major-seventh" to "maj7",
            "minor-seventh" to "m7", "suspended-second" to "sus2", "suspended-fourth" to "sus4",
            "diminished" to "dim", "augmented" to "+", "power" to "5",
        )

        fun drumName(key: Int): String = when (key) {
            Notation.KICK -> "Bass drum"
            Notation.SNARE -> "Snare"
            Notation.HIHAT -> "Hi-hat"
            else -> "Crash cymbal"
        }

        /** Staff positions on a 5-line percussion staff. */
        fun drumPosition(key: Int): Pair<String, Int> = when (key) {
            Notation.KICK -> "F" to 4
            Notation.SNARE -> "C" to 5
            Notation.HIHAT -> "G" to 5
            else -> "A" to 5
        }

        fun timeLabel(sec: Double): String {
            val s = sec.roundToInt().coerceAtLeast(0)
            return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
        }

        fun esc(s: String): String = buildString {
            for (c in s) when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(c)
            }
        }
    }
}
