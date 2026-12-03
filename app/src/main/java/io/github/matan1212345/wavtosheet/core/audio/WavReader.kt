package io.github.matan1212345.wavtosheet.core.audio

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

class WavFormat(
    val channels: Int,
    val sampleRate: Int,
    val bitsPerSample: Int,
    val isFloat: Boolean,
    /** Bytes of sample data, or -1 when the header doesn't say (streamed files). */
    val dataBytes: Long,
) {
    val bytesPerFrame: Int get() = channels * (bitsPerSample / 8)
    val frames: Long get() = if (dataBytes < 0) -1 else dataBytes / bytesPerFrame
}

class UnsupportedAudioException(message: String) : IOException(message)

/** Streams the samples of a RIFF/WAVE file: PCM 8/16/24/32-bit, IEEE float 32/64, and WAVE_FORMAT_EXTENSIBLE. */
object WavReader {
    private const val PCM = 1
    private const val FLOAT = 3
    private const val EXTENSIBLE = 0xFFFE

    fun looksLikeWav(header: ByteArray): Boolean =
        header.size >= 12 && String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(header, 8, 4, Charsets.US_ASCII) == "WAVE"

    /**
     * Reads [input] to the end. [onFormat] is called once before any data; [onData] gets blocks of
     * up to [blockFrames] frames, one FloatArray per channel, samples in -1..1.
     */
    fun read(
        input: InputStream,
        onFormat: (WavFormat) -> Unit,
        onData: (Array<FloatArray>, Int) -> Unit,
        blockFrames: Int = 8192,
    ) {
        val head = ByteArray(12)
        readFully(input, head, 12)
        if (!looksLikeWav(head)) throw UnsupportedAudioException("Not a WAV file")
        var format: WavFormat? = null
        val chunkHeader = ByteArray(8)
        while (true) {
            val got = readUpTo(input, chunkHeader, 8)
            if (got < 8) throw UnsupportedAudioException("The WAV file has no audio data")
            val id = String(chunkHeader, 0, 4, Charsets.US_ASCII)
            val size = le32(chunkHeader, 4).toLong() and 0xFFFFFFFFL
            when (id) {
                "fmt " -> {
                    val body = ByteArray(size.toInt())
                    readFully(input, body, body.size)
                    format = parseFormat(body)
                    if (size % 2 == 1L) skip(input, 1)
                }
                "data" -> {
                    val fmt = format ?: throw UnsupportedAudioException("The WAV file has data before its format")
                    val streamed = size == 0L || size == 0xFFFFFFFFL
                    val result = WavFormat(fmt.channels, fmt.sampleRate, fmt.bitsPerSample, fmt.isFloat,
                        if (streamed) -1 else size)
                    onFormat(result)
                    readData(input, result, if (streamed) Long.MAX_VALUE else size, onData, blockFrames)
                    return
                }
                else -> skip(input, size + (size and 1L))
            }
        }
    }

    private fun parseFormat(b: ByteArray): WavFormat {
        if (b.size < 16) throw UnsupportedAudioException("Broken WAV format chunk")
        var tag = le16(b, 0)
        val channels = le16(b, 2)
        val rate = le32(b, 4)
        val bits = le16(b, 14)
        if (tag == EXTENSIBLE && b.size >= 26) tag = le16(b, 24)
        val isFloat = when (tag) {
            PCM -> false
            FLOAT -> true
            else -> throw UnsupportedAudioException("WAV encoding $tag isn't supported (only PCM and float)")
        }
        if (channels < 1) throw UnsupportedAudioException("The WAV file has no channels")
        val ok = if (isFloat) bits == 32 || bits == 64 else bits == 8 || bits == 16 || bits == 24 || bits == 32
        if (!ok) throw UnsupportedAudioException("$bits-bit WAV isn't supported")
        if (rate < 1000) throw UnsupportedAudioException("Sample rate $rate Hz isn't supported")
        return WavFormat(channels, rate, bits, isFloat, -1)
    }

    private fun readData(
        input: InputStream,
        fmt: WavFormat,
        bytes: Long,
        onData: (Array<FloatArray>, Int) -> Unit,
        blockFrames: Int,
    ) {
        val bpf = fmt.bytesPerFrame
        val raw = ByteArray(blockFrames * bpf)
        val out = Array(fmt.channels) { FloatArray(blockFrames) }
        var remaining = bytes
        val sampleBytes = fmt.bitsPerSample / 8
        while (remaining > 0) {
            val want = minOf(raw.size.toLong(), remaining - remaining % bpf).toInt()
            if (want <= 0) break
            val got = readUpTo(input, raw, want)
            val frames = got / bpf
            if (frames == 0) break
            var p = 0
            for (i in 0 until frames) {
                for (c in 0 until fmt.channels) {
                    out[c][i] = decode(raw, p, fmt.bitsPerSample, fmt.isFloat)
                    p += sampleBytes
                }
            }
            onData(out, frames)
            remaining -= frames.toLong() * bpf
            if (got < want) break
        }
    }

    private fun decode(b: ByteArray, p: Int, bits: Int, isFloat: Boolean): Float = if (isFloat) {
        if (bits == 32) java.lang.Float.intBitsToFloat(le32(b, p))
        else java.lang.Double.longBitsToDouble(le64(b, p)).toFloat()
    } else when (bits) {
        8 -> ((b[p].toInt() and 0xFF) - 128) / 128f
        16 -> (((b[p].toInt() and 0xFF) or (b[p + 1].toInt() shl 8)).toShort()) / 32768f
        24 -> {
            val v = (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8) or (b[p + 2].toInt() shl 16)
            v / 8388608f
        }
        else -> (le32(b, p) / 2147483648.0).toFloat()
    }

    private fun le16(b: ByteArray, p: Int): Int = (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8)

    private fun le32(b: ByteArray, p: Int): Int =
        (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8) or
            ((b[p + 2].toInt() and 0xFF) shl 16) or (b[p + 3].toInt() shl 24)

    private fun le64(b: ByteArray, p: Int): Long =
        (le32(b, p).toLong() and 0xFFFFFFFFL) or (le32(b, p + 4).toLong() shl 32)

    private fun readUpTo(input: InputStream, b: ByteArray, n: Int): Int {
        var off = 0
        while (off < n) {
            val r = input.read(b, off, n - off)
            if (r < 0) break
            off += r
        }
        return off
    }

    private fun readFully(input: InputStream, b: ByteArray, n: Int) {
        if (readUpTo(input, b, n) < n) throw EOFException("The file ended early")
    }

    private fun skip(input: InputStream, n: Long) {
        var left = n
        val scratch = ByteArray(8192)
        while (left > 0) {
            val r = input.read(scratch, 0, minOf(scratch.size.toLong(), left).toInt())
            if (r < 0) return
            left -= r
        }
    }
}
