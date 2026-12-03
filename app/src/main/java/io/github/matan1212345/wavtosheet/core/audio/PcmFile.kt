package io.github.matan1212345.wavtosheet.core.audio

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt

/** Raw 16-bit little-endian PCM with interleaved channels: the app's intermediate audio format. */
class PcmWriter(file: File, val channels: Int) : AutoCloseable {
    private val out = BufferedOutputStream(FileOutputStream(file), 1 shl 16)
    private val bytes = ByteBuffer.allocate(BLOCK * 2 * channels).order(ByteOrder.LITTLE_ENDIAN)
    var frames = 0L
        private set

    fun write(data: Array<FloatArray>, offset: Int, count: Int) {
        var i = 0
        while (i < count) {
            val n = min(BLOCK, count - i)
            bytes.clear()
            for (k in 0 until n) for (c in 0 until channels) bytes.putShort(toShort(data[c][offset + i + k]))
            out.write(bytes.array(), 0, bytes.position())
            i += n
        }
        frames += count
    }

    override fun close() = out.close()

    companion object {
        private const val BLOCK = 8192
        fun toShort(v: Float): Short = (v * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
    }
}

class PcmReader(file: File, val channels: Int) : AutoCloseable {
    private val raf = RandomAccessFile(file, "r")
    val frames: Long = raf.length() / (2L * channels)
    private val bytes = ByteArray(BLOCK * 2 * channels)

    /** Reads [count] frames from [start] into [out] (one array per channel); zeros outside the file. */
    fun read(start: Long, count: Int, out: Array<FloatArray>) {
        for (c in 0 until channels) java.util.Arrays.fill(out[c], 0, count, 0f)
        val from = maxOf(0L, start)
        val to = minOf(frames, start + count)
        if (to <= from) return
        raf.seek(from * 2 * channels)
        var pos = from
        while (pos < to) {
            val n = min(BLOCK.toLong(), to - pos).toInt()
            raf.readFully(bytes, 0, n * 2 * channels)
            var p = 0
            val base = (pos - start).toInt()
            for (k in 0 until n) for (c in 0 until channels) {
                val v = ((bytes[p].toInt() and 0xFF) or (bytes[p + 1].toInt() shl 8)).toShort()
                out[c][base + k] = v / 32768f
                p += 2
            }
            pos += n
        }
    }

    /** The whole file as one mono array (channels are averaged). */
    fun readAllMono(): FloatArray {
        require(frames <= Int.MAX_VALUE) { "File too long" }
        val n = frames.toInt()
        val result = FloatArray(n)
        val buf = Array(channels) { FloatArray(BLOCK) }
        var pos = 0
        while (pos < n) {
            val k = min(BLOCK, n - pos)
            read(pos.toLong(), k, buf)
            for (i in 0 until k) {
                var s = 0f
                for (c in 0 until channels) s += buf[c][i]
                result[pos + i] = s / channels
            }
            pos += k
        }
        return result
    }

    override fun close() = raf.close()

    private companion object {
        const val BLOCK = 16384
    }
}
