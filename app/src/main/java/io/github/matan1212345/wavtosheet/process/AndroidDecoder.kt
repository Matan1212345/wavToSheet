package io.github.matan1212345.wavtosheet.process

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import io.github.matan1212345.wavtosheet.core.AudioSource
import io.github.matan1212345.wavtosheet.core.WavSource
import io.github.matan1212345.wavtosheet.core.audio.UnsupportedAudioException
import io.github.matan1212345.wavtosheet.core.audio.WavReader
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/** Opens a recording: WAV files with the app's own reader, anything else with the platform decoders. */
object AndroidDecoder {

    fun open(context: Context, uri: Uri): AudioSource {
        val duration = durationSeconds(context, uri)
        val head = ByteArray(12)
        val n = context.contentResolver.openInputStream(uri)?.use { input ->
            var got = 0
            while (got < head.size) {
                val r = input.read(head, got, head.size - got)
                if (r < 0) break
                got += r
            }
            got
        } ?: throw IOException("Can't open the file")
        if (n == head.size && WavReader.looksLikeWav(head)) {
            return WavSource(duration) {
                context.contentResolver.openInputStream(uri) ?: throw IOException("Can't open the file")
            }
        }
        return MediaCodecSource(context, uri, duration)
    }

    private fun durationSeconds(context: Context, uri: Uri): Double? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { it / 1000.0 }
        } finally {
            r.release()
        }
    }.getOrNull()

    /** The bundled model, memory-mapped from the APK (it's stored uncompressed). */
    fun mapModel(context: Context): MappedByteBuffer {
        context.assets.openFd(MODEL_ASSET).use { afd ->
            FileInputStream(afd.fileDescriptor).use { stream ->
                return stream.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
            }
        }
    }

    const val MODEL_ASSET = "models/htdemucs_6s.onnx"

    private class MediaCodecSource(
        private val context: Context,
        private val uri: Uri,
        override val durationHint: Double?,
    ) : AudioSource {
        override fun decode(onFormat: (Int, Int) -> Unit, onData: (Array<FloatArray>, Int) -> Unit) {
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                extractor.setDataSource(context, uri, null)
                val track = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: throw UnsupportedAudioException("The file has no audio track")
                extractor.selectTrack(track)
                val format = extractor.getTrackFormat(track)
                val mime = format.getString(MediaFormat.KEY_MIME)!!
                val c = try {
                    MediaCodec.createDecoderByType(mime)
                } catch (e: Exception) {
                    throw UnsupportedAudioException("This phone can't decode $mime")
                }
                codec = c
                c.configure(format, null, null, 0)
                c.start()
                decodeLoop(extractor, c, format, onFormat, onData)
            } finally {
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                extractor.release()
            }
        }

        private fun decodeLoop(
            extractor: MediaExtractor, codec: MediaCodec, inputFormat: MediaFormat,
            onFormat: (Int, Int) -> Unit, onData: (Array<FloatArray>, Int) -> Unit,
        ) {
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var rate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            var formatSent = false
            var planes = arrayOf(FloatArray(0))
            while (true) {
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val buffer = codec.getInputBuffer(index)!!
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val out = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        } else AudioFormat.ENCODING_PCM_16BIT
                    }
                    out >= 0 -> {
                        if (info.size > 0) {
                            if (!formatSent) {
                                onFormat(rate, channels)
                                formatSent = true
                            }
                            val buffer = codec.getOutputBuffer(out)!!
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val bytesPerSample = when (encoding) {
                                AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4
                                AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
                                else -> 2
                            }
                            val frames = info.size / (bytesPerSample * channels)
                            if (planes.size != channels || planes[0].size < frames) {
                                planes = Array(channels) { FloatArray(maxOf(frames, 4096)) }
                            }
                            deinterleave(buffer.slice().order(ByteOrder.nativeOrder()), encoding, channels, frames, planes)
                            onData(planes, frames)
                        }
                        codec.releaseOutputBuffer(out, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
            if (!formatSent) throw UnsupportedAudioException("The file has no audio")
        }

        private fun deinterleave(b: ByteBuffer, encoding: Int, channels: Int, frames: Int, planes: Array<FloatArray>) {
            when (encoding) {
                AudioFormat.ENCODING_PCM_FLOAT -> {
                    val f = b.asFloatBuffer()
                    for (i in 0 until frames) for (ch in 0 until channels) planes[ch][i] = f.get(i * channels + ch)
                }
                AudioFormat.ENCODING_PCM_32BIT -> {
                    val s = b.asIntBuffer()
                    for (i in 0 until frames) for (ch in 0 until channels) planes[ch][i] = s.get(i * channels + ch) / 2147483648f
                }
                AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                    for (i in 0 until frames) for (ch in 0 until channels) {
                        val p = (i * channels + ch) * 3
                        val v = (b.get(p).toInt() and 0xFF) or ((b.get(p + 1).toInt() and 0xFF) shl 8) or (b.get(p + 2).toInt() shl 16)
                        planes[ch][i] = v / 8388608f
                    }
                }
                else -> {
                    val s = b.asShortBuffer()
                    for (i in 0 until frames) for (ch in 0 until channels) planes[ch][i] = s.get(i * channels + ch) / 32768f
                }
            }
        }
    }
}
