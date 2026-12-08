package io.github.matan1212345.wavtosheet.play

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import io.github.matan1212345.wavtosheet.core.audio.PcmReader
import java.io.File
import java.io.FileInputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Plays a song's separated instruments in sync: the stored 22.05 kHz mono tracks (the original
 * recording and each stem) are mixed sample by sample with per-track gains, so any instrument can be
 * heard alone, muted, or combined with others while playing.
 */
class StemMixer(tracks: Map<String, File>) : AutoCloseable {
    private val readers = tracks.mapValues { PcmReader(it.value, 1) }
    val frames: Long = readers.values.maxOfOrNull { it.frames } ?: 0L
    val durationSec: Double get() = frames.toDouble() / SAMPLE_RATE

    /** Gain per track name; tracks not listed are silent. Read by the playback thread. */
    @Volatile
    var gains: Map<String, Float> = emptyMap()

    private val track: AudioTrack = run {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val min = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(format)
            .setBufferSizeInBytes(max(min, BLOCK * 4 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    /** First frame of the current run; the track's play head counts from here. */
    @Volatile
    private var base = 0L

    /** Next frame the playback thread writes. */
    @Volatile
    private var next = 0L

    @Volatile
    private var running = false
    private var thread: Thread? = null

    /** Called on the playback thread when the end of the song is reached. */
    @Volatile
    var onEnd: (() -> Unit)? = null

    val isPlaying: Boolean get() = running

    /** The frame being heard now. */
    val positionFrames: Long
        get() = if (running) min(frames, base + (track.playbackHeadPosition.toLong() and 0xFFFFFFFFL)) else base

    @Synchronized
    fun play() {
        if (running || frames == 0L) return
        if (base >= frames) base = 0L
        next = base
        track.flush()
        track.play()
        running = true
        thread = Thread({ loop() }, "wavToSheet-mixer").apply { start() }
    }

    @Synchronized
    fun pause() {
        if (!running) return
        val heard = positionFrames
        running = false
        thread?.join(1000)
        thread = null
        track.pause()
        track.flush()
        base = heard
    }

    @Synchronized
    fun seekTo(frame: Long) {
        val wasPlaying = running
        if (wasPlaying) pause()
        base = frame.coerceIn(0L, frames)
        if (wasPlaying) play()
    }

    private fun loop() {
        val out = FloatArray(BLOCK)
        val buf = arrayOf(FloatArray(BLOCK))
        while (running) {
            val start = next
            if (start >= frames) {
                running = false
                track.stop()
                base = 0L
                onEnd?.invoke()
                return
            }
            val count = min(BLOCK.toLong(), frames - start).toInt()
            java.util.Arrays.fill(out, 0, count, 0f)
            val g = gains
            for ((name, reader) in readers) {
                val gain = g[name] ?: 0f
                if (gain == 0f) continue
                reader.read(start, count, buf)
                val b = buf[0]
                for (i in 0 until count) out[i] += gain * b[i]
            }
            for (i in 0 until count) out[i] = out[i].coerceIn(-1f, 1f)
            var written = 0
            while (written < count && running) {
                val n = track.write(out, written, count - written, AudioTrack.WRITE_BLOCKING)
                if (n <= 0) break
                written += n
            }
            next = start + count
        }
    }

    override fun close() {
        pause()
        track.release()
        readers.values.forEach { it.close() }
    }

    companion object {
        const val SAMPLE_RATE = 22050
        private const val BLOCK = 2048
    }
}

/** Plays one MIDI file with the phone's built-in synthesizer. */
class MidiPlayer : AutoCloseable {
    private var player: MediaPlayer? = null

    fun play(file: File, onDone: () -> Unit) {
        stop()
        val p = MediaPlayer()
        try {
            FileInputStream(file).use { p.setDataSource(it.fd) }
            p.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            p.setOnCompletionListener { stop(); onDone() }
            p.prepare()
            p.start()
            player = p
        } catch (e: Exception) {
            p.release()
            throw e
        }
    }

    fun stop() {
        player?.release()
        player = null
    }

    override fun close() = stop()
}
