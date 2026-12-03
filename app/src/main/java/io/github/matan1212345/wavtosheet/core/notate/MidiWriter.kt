package io.github.matan1212345.wavtosheet.core.notate

import java.io.ByteArrayOutputStream
import kotlin.math.roundToLong

/**
 * Standard MIDI file, format 1, 480 ticks per quarter (a 16th is 120 ticks). Track 1 holds the
 * tempo of every bar (from the recording's beat times) and the time signatures; one track per part.
 */
object MidiWriter {
    private const val PPQ = 480
    private const val TICKS_PER_UNIT = PPQ / 4

    private class TrackBuilder {
        private class Ev(val tick: Long, val order: Int, val bytes: ByteArray)
        private val events = ArrayList<Ev>()
        private var seq = 0

        fun add(tick: Long, bytes: ByteArray, priority: Int = 1) {
            events.add(Ev(tick, priority * 1_000_000 + seq++, bytes))
        }

        fun meta(tick: Long, type: Int, data: ByteArray) {
            val out = ByteArrayOutputStream()
            out.write(0xFF)
            out.write(type)
            writeVlq(out, data.size.toLong())
            out.write(data)
            add(tick, out.toByteArray(), 0)
        }

        fun build(): ByteArray {
            val sorted = events.sortedWith(compareBy<Ev> { it.tick }.thenBy { it.order })
            val body = ByteArrayOutputStream()
            var last = 0L
            for (e in sorted) {
                writeVlq(body, e.tick - last)
                body.write(e.bytes)
                last = e.tick
            }
            writeVlq(body, 0)
            body.write(byteArrayOf(0xFF.toByte(), 0x2F, 0x00))
            val data = body.toByteArray()
            val out = ByteArrayOutputStream()
            out.write("MTrk".toByteArray(Charsets.US_ASCII))
            writeInt(out, data.size)
            out.write(data)
            return out.toByteArray()
        }
    }

    fun write(score: Score, parts: List<Part>): ByteArray {
        val grid = score.grid
        val conductor = TrackBuilder()
        conductor.meta(0, 0x03, score.title.toByteArray(Charsets.UTF_8))
        var prevNum = -1
        var prevDen = -1
        for ((b, bar) in grid.bars.withIndex()) {
            val tick = grid.offsets[b].toLong() * TICKS_PER_UNIT
            val quarters = bar.units / 4.0
            val usPerQuarter = ((bar.end - bar.start) / quarters * 1_000_000).roundToLong().coerceIn(60_000L, 4_000_000L)
            conductor.meta(tick, 0x51, byteArrayOf((usPerQuarter shr 16).toByte(), (usPerQuarter shr 8).toByte(), usPerQuarter.toByte()))
            if (bar.num != prevNum || bar.den != prevDen) {
                val dd = Integer.numberOfTrailingZeros(bar.den)
                conductor.meta(tick, 0x58, byteArrayOf(bar.num.toByte(), dd.toByte(), 24, 8))
                prevNum = bar.num
                prevDen = bar.den
            }
        }
        val tracks = ArrayList<ByteArray>()
        tracks.add(conductor.build())
        for (p in parts) {
            val t = TrackBuilder()
            t.meta(0, 0x03, p.name.toByteArray(Charsets.UTF_8))
            val ch = p.channel and 0x0F
            if (p.kind == PartKind.PITCHED) t.add(0, byteArrayOf((0xC0 or ch).toByte(), p.program.toByte()), 0)
            for (e in p.events) {
                val on = e.start.toLong() * TICKS_PER_UNIT
                val off = if (p.kind == PartKind.DRUMS) on + TICKS_PER_UNIT else e.end.toLong() * TICKS_PER_UNIT
                for (pitch in e.pitches) {
                    val key = pitch.coerceIn(0, 127).toByte()
                    t.add(off, byteArrayOf((0x80 or ch).toByte(), key, 0), 1)
                    t.add(on, byteArrayOf((0x90 or ch).toByte(), key, e.velocity.coerceIn(1, 127).toByte()), 2)
                }
            }
            tracks.add(t.build())
        }
        val out = ByteArrayOutputStream()
        out.write("MThd".toByteArray(Charsets.US_ASCII))
        writeInt(out, 6)
        writeShort(out, 1)
        writeShort(out, tracks.size)
        writeShort(out, PPQ)
        for (tr in tracks) out.write(tr)
        return out.toByteArray()
    }

    private fun writeVlq(out: ByteArrayOutputStream, value: Long) {
        var v = value
        val stack = IntArray(5)
        var n = 0
        stack[n++] = (v and 0x7F).toInt()
        v = v shr 7
        while (v > 0) {
            stack[n++] = ((v and 0x7F) or 0x80).toInt()
            v = v shr 7
        }
        for (i in n - 1 downTo 0) out.write(stack[i])
    }

    private fun writeInt(out: ByteArrayOutputStream, v: Int) {
        out.write(v ushr 24 and 0xFF)
        out.write(v ushr 16 and 0xFF)
        out.write(v ushr 8 and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeShort(out: ByteArrayOutputStream, v: Int) {
        out.write(v ushr 8 and 0xFF)
        out.write(v and 0xFF)
    }
}
