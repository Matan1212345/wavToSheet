package io.github.matan1212345.wavtosheet

import io.github.matan1212345.wavtosheet.core.analyze.Rhythm
import io.github.matan1212345.wavtosheet.core.audio.WavReader
import io.github.matan1212345.wavtosheet.core.model.Analysis
import io.github.matan1212345.wavtosheet.core.model.ChordData
import io.github.matan1212345.wavtosheet.core.model.DrumHit
import io.github.matan1212345.wavtosheet.core.model.Edits
import io.github.matan1212345.wavtosheet.core.model.NoteData
import io.github.matan1212345.wavtosheet.core.model.SectionData
import io.github.matan1212345.wavtosheet.core.model.SectionEdit
import io.github.matan1212345.wavtosheet.core.notate.Durations
import io.github.matan1212345.wavtosheet.core.notate.Notation
import io.github.matan1212345.wavtosheet.core.notate.Spelling
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs

class RhythmTest {
    private val fps = 22050.0 / 512

    /** An onset curve with a hit on every beat and accents every [bar] beats. */
    private fun clicks(bpm: Double, bar: Int, seconds: Double): FloatArray {
        val n = (seconds * fps).toInt()
        val env = FloatArray(n) { 0.02f }
        var b = 0
        var t = 1.0
        // Smooth bumps like a real onset envelope; single-frame clicks alias with the frame grid.
        while (t * fps < n) {
            val c = t * fps
            val peak = if (b % bar == 0) 1f else 0.35f
            for (i in (c - 4).toInt()..(c + 4).toInt()) {
                if (i !in 0 until n) continue
                val d = (i - c) / 1.2
                env[i] = maxOf(env[i], peak * kotlin.math.exp(-0.5 * d * d).toFloat())
            }
            t += 60.0 / bpm
            b++
        }
        return env
    }

    @Test
    fun tempoAndBeatsOfAClickTrack() {
        val env = clicks(120.0, 4, 40.0)
        val bpm = Rhythm.tempo(env, 0, env.size, fps)
        assertEquals(120.0, bpm, 3.0)
        val beats = Rhythm.beats(env, 0, env.size, fps, bpm)
        assertTrue(beats.size > 60)
        val gaps = (1 until beats.size).map { (beats[it] - beats[it - 1]) / fps }
        for (g in gaps) assertEquals(0.5, g, 0.05)
    }

    @Test
    fun meterFromTheBarCycle() {
        for ((bpm, bar) in listOf(112.0 to 13, 120.0 to 4, 90.0 to 3)) {
            val env = clicks(bpm, bar, 70.0)
            val (cycle, ac) = Rhythm.cycle(env, 0, env.size, fps, maxSec = 8.0)
            val half = Rhythm.acAt(env, 0, env.size, fps, cycle / 2)
            val m = Rhythm.meter(cycle, 60.0 / bpm, half, ac)
            assertEquals("beats per bar at $bpm bpm", bar, m.beatsPerBar)
        }
        // 13/8 tracked at quarter speed: the cycle holds 13 half-beats.
        val m = Rhythm.meter(2.59, 0.398, 0.1, 0.8)
        assertEquals(2, m.pulseDivision)
        assertEquals(13, m.beatsPerBar)
        assertEquals(8, m.beatUnit)
        // 13/8 tracked at dotted quarters (3 eighths): the cycle holds 13 third-beats.
        val d = Rhythm.meter(2.6, 0.6, 0.1, 0.8)
        assertEquals(3, d.pulseDivision)
        assertEquals(13, d.beatsPerBar)
        assertEquals(8, d.beatUnit)
    }

    @Test
    fun downbeatPicksTheAccentedPhase() {
        val accent = DoubleArray(26) { if (it % 13 == 4) 1.0 else 0.1 }
        assertEquals(4, Rhythm.downbeat(accent, 13))
    }
}

class WavReaderTest {
    private fun wav(fmtTag: Int, channels: Int, rate: Int, bits: Int, data: ByteArray, extensible: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        fun le(v: Int, n: Int) { for (i in 0 until n) out.write((v shr (8 * i)) and 0xFF) }
        val fmtSize = if (extensible) 40 else 16
        out.write("RIFF".toByteArray()); le(4 + 8 + fmtSize + 8 + 12 + 8 + data.size, 4); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); le(fmtSize, 4)
        le(if (extensible) 0xFFFE else fmtTag, 2); le(channels, 2); le(rate, 4)
        le(rate * channels * bits / 8, 4); le(channels * bits / 8, 2); le(bits, 2)
        if (extensible) { le(22, 2); le(bits, 2); le(3, 4); le(fmtTag, 2); out.write(ByteArray(14)) }
        out.write("LIST".toByteArray()); le(4, 4); out.write("INFO".toByteArray())
        out.write("data".toByteArray()); le(data.size, 4); out.write(data)
        return out.toByteArray()
    }

    private fun decode(bytes: ByteArray): Pair<Int, List<FloatArray>> {
        var rate = 0
        val chans = ArrayList<ArrayList<Float>>()
        WavReader.read(ByteArrayInputStream(bytes), { f -> rate = f.sampleRate; repeat(f.channels) { chans.add(ArrayList()) } },
            { d, n -> for (c in d.indices) for (i in 0 until n) chans[c].add(d[c][i]) })
        return rate to chans.map { it.toFloatArray() }
    }

    @Test
    fun readsPcm16StereoWithExtraChunks() {
        val data = byteArrayOf(0x00, 0x40, 0x00, 0xC0.toByte(), 0xFF.toByte(), 0x7F, 0x00, 0x80.toByte())
        val (rate, ch) = decode(wav(1, 2, 48000, 16, data))
        assertEquals(48000, rate)
        assertArrayEquals(floatArrayOf(0.5f, 32767 / 32768f), ch[0], 1e-6f)
        assertArrayEquals(floatArrayOf(-0.5f, -1f), ch[1], 1e-6f)
    }

    @Test
    fun readsPcm24AndFloatExtensible() {
        val d24 = byteArrayOf(0x00, 0x00, 0x40, 0x00, 0x00, 0xC0.toByte())
        assertArrayEquals(floatArrayOf(0.5f, -0.5f), decode(wav(1, 1, 44100, 24, d24)).second[0], 1e-6f)
        val f = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putFloat(0.25f).putFloat(-0.75f).array()
        assertArrayEquals(floatArrayOf(0.25f, -0.75f), decode(wav(3, 1, 44100, 32, f, extensible = true)).second[0], 1e-6f)
    }
}

class NotationTest {
    @Test
    fun splitsDurationsAtBeatsAndGroups() {
        fun s(pos: Int, len: Int, num: Int, den: Int, rest: Boolean = false) =
            Durations.split(pos, len, num, den, rest).map { it[0] to it[1] }
        assertEquals(listOf(0 to 16), s(0, 16, 4, 4))
        assertEquals(listOf(0 to 12), s(0, 12, 4, 4))
        assertEquals(listOf(4 to 4, 8 to 4), s(4, 8, 4, 4))
        assertEquals(listOf(2 to 2, 4 to 2), s(2, 4, 4, 4))
        assertEquals(listOf(0 to 8, 8 to 8), s(0, 16, 4, 4, rest = true))
        assertArrayEquals(intArrayOf(0, 6, 12, 18, 26), Durations.groups(13, 8))
        assertArrayEquals(intArrayOf(0, 6, 14), Durations.groups(7, 8))
        assertEquals(listOf(0 to 6, 6 to 6, 12 to 6, 18 to 8), s(0, 26, 13, 8))
        assertEquals(listOf(0 to 16, 16 to 16, 32 to 16, 48 to 4), s(0, 52, 13, 4))
    }

    @Test
    fun beamsSixteenthsAndEighths() {
        val b = Durations.beams(intArrayOf(0, 1, 2, 3, 4, 6), intArrayOf(1, 1, 1, 1, 2, 2),
            BooleanArray(6), 4, 4)
        assertEquals(listOf("begin", "continue", "continue", "end", "begin", "end"), b.map { it[0] })
        assertEquals(listOf("begin", "continue", "continue", "end", null, null), b.map { it[1] })
        val dotted = Durations.beams(intArrayOf(0, 3), intArrayOf(3, 1), BooleanArray(2), 4, 4)
        assertEquals("backward hook", dotted[1][1])
    }

    @Test
    fun spellsInKey() {
        fun name(midi: Int, fifths: Int, minor: Boolean): String {
            val s = Spelling.spell(midi, fifths, minor)
            return s.stepName + when (s.alter) { 1 -> "#"; -1 -> "b"; else -> "" } + s.octave
        }
        assertEquals("F#4", name(66, -2, true)) // G minor: raised 7th
        assertEquals("Bb4", name(70, -2, true))
        assertEquals("Eb4", name(63, -2, true))
        assertEquals("F#4", name(66, 2, false))
        assertEquals("F4", name(65, 2, false))
        assertEquals("C4", name(60, 0, false))
        assertEquals("Ab3", name(56, -3, true)) // C minor
        assertEquals("B3", name(59, -3, true)) // C minor leading tone
    }

    private fun analysis(): Analysis {
        val beatsA = (0 until 17).map { 0.5 + it * 0.5 } // 4/4 at 120 with a 1-beat pickup
        val beatsB = (0 until 26).map { 9.0 + it * 0.2 } // 13/8
        return Analysis(
            durationSec = 14.4,
            sections = listOf(
                SectionData(0.5, 9.0, "A", 120.0, beatsA, 4, 4, 1, -2, true),
                SectionData(9.0, 14.4, "B", 300.0, beatsB, 13, 8, 0, -3, true),
            ),
            notes = mapOf(
                "bass" to listOf(NoteData(1.0, 2.0, 43, 90), NoteData(3.1, 0.2, 46, 90), NoteData(9.0, 0.6, 36, 90),
                    NoteData(9.65, 0.1, 34, 90)),
                "guitar" to listOf(NoteData(1.0, 0.25, 70, 90), NoteData(1.25, 0.125, 69, 80), NoteData(1.375, 0.125, 67, 80)),
            ),
            drums = listOf(DrumHit(1.0, "kick", 100), DrumHit(1.0, "hihat", 80), DrumHit(1.5, "snare", 100), DrumHit(9.2, "crash", 110)),
            chords = listOf(ChordData(1.0, 7, "minor", -1), ChordData(3.0, 3, "major-seventh", 7), ChordData(9.0, 0, "minor", -1)),
            stemLevels = mapOf("bass" to -10.0),
        )
    }

    @Test
    fun musicXmlMeasuresAddUp() {
        val score = Notation.score("Test & song", analysis(), Edits())
        val xml = Notation.musicXml(score)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
        val parts = doc.getElementsByTagName("part")
        assertEquals(score.parts.size, parts.length)
        for (p in 0 until parts.length) {
            val measures = (parts.item(p) as Element).getElementsByTagName("measure")
            assertEquals(score.grid.bars.size, measures.length)
            for (m in 0 until measures.length) {
                val notes = (measures.item(m) as Element).getElementsByTagName("note")
                var sum = 0
                for (k in 0 until notes.length) {
                    val n = notes.item(k) as Element
                    if (n.getElementsByTagName("chord").length > 0) continue
                    sum += n.getElementsByTagName("duration").item(0).textContent.toInt()
                }
                assertEquals("part $p measure ${m + 1}", score.grid.bars[m].units, sum)
            }
        }
        assertEquals(2, doc.getElementsByTagName("rehearsal").length / score.parts.size)
        assertTrue(xml.contains("<beats>1</beats><beat-type>4</beat-type>")) // pickup bar
        assertTrue(xml.contains("<beats>13</beats><beat-type>8</beat-type>"))
        assertTrue(xml.contains("Test &amp; song"))
        val midi = Notation.midi(score)
        assertEquals("MThd", String(midi, 0, 4))
        assertEquals(score.parts.size + 1, ((midi[10].toInt() and 0xFF) shl 8) or (midi[11].toInt() and 0xFF))
    }

    @Test
    fun aTieIntoANewKeyKeepsItsSpelling() {
        val a = analysis().let { base ->
            base.copy(
                sections = listOf(base.sections[0].copy(keyFifths = 1, keyMinor = false), base.sections[1].copy(keyFifths = -2)),
                notes = mapOf("bass" to listOf(NoteData(8.0, 1.6, 51, 90))), // D#3 held across the key change
            )
        }
        val xml = Notation.musicXml(Notation.score("t", a, Edits()), listOf("bass"))
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
        val notes = doc.getElementsByTagName("note")
        val pitched = (0 until notes.length).map { notes.item(it) as Element }.filter { it.getElementsByTagName("pitch").length > 0 }
        val stops = pitched.filter { n -> (0 until n.getElementsByTagName("tie").length).any { (n.getElementsByTagName("tie").item(it) as Element).getAttribute("type") == "stop" } }
        assertTrue(stops.isNotEmpty())
        for (n in pitched) {
            assertEquals("D", n.getElementsByTagName("step").item(0).textContent)
            assertEquals("1", n.getElementsByTagName("alter").item(0).textContent)
        }
        // The first note after the barline restates the sharp in parentheses.
        val crossing = stops.first { s -> s.getElementsByTagName("accidental").length > 0 }
        assertEquals("yes", (crossing.getElementsByTagName("accidental").item(0) as Element).getAttribute("parentheses"))
    }

    @Test
    fun sectionEditsChangeTheBars() {
        val a = analysis()
        val base = Notation.score("t", a, Edits()).grid
        val edited = Notation.score("t", a, Edits(sections = mapOf("0" to SectionEdit(beatsPerBar = 2, downbeatShift = -1)))).grid
        assertEquals(2, edited.bars.first().num)
        assertTrue(edited.bars.size > base.bars.size)
        val doubled = Notation.score("t", a, Edits(sections = mapOf("1" to SectionEdit(tempoFactor = 0.5)))).grid
        val b = doubled.sections[1]
        assertEquals(150.0, b.bpm, 1e-9)
        assertTrue(abs(doubled.bars[b.firstBar].start - 9.0) < 1e-9)
    }
}

/** The core package runs on any JVM (and in tools/cli), so it must not use Android APIs. */
class CorePurityTest {
    @Test
    fun coreHasNoAndroidImports() {
        val dir = listOf("src/main/java/io/github/matan1212345/wavtosheet/core", "app/src/main/java/io/github/matan1212345/wavtosheet/core")
            .map { File(it) }.first { it.exists() }
        val offenders = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filter { f -> f.readLines().any { it.startsWith("import android.") || it.startsWith("import androidx.") } }
            .map { it.name }.toList()
        assertEquals(emptyList<String>(), offenders)
    }
}
