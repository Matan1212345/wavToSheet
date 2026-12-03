package io.github.matan1212345.wavtosheet.core

import io.github.matan1212345.wavtosheet.core.analyze.Analyzer
import io.github.matan1212345.wavtosheet.core.audio.PcmReader
import io.github.matan1212345.wavtosheet.core.audio.PcmWriter
import io.github.matan1212345.wavtosheet.core.audio.Resampler
import io.github.matan1212345.wavtosheet.core.audio.WavReader
import io.github.matan1212345.wavtosheet.core.model.Analysis
import io.github.matan1212345.wavtosheet.core.model.Edits
import io.github.matan1212345.wavtosheet.core.model.JsonFormat
import io.github.matan1212345.wavtosheet.core.separate.CancelledException
import io.github.matan1212345.wavtosheet.core.separate.DemucsSeparator
import io.github.matan1212345.wavtosheet.core.separate.MonoSink
import io.github.matan1212345.wavtosheet.core.separate.StereoSource
import java.io.File
import java.io.InputStream
import kotlin.math.sqrt

/** Any decodable audio: calls onFormat(sampleRate, channels) once, then blocks of samples per channel. */
interface AudioSource {
    /** Expected length in seconds, if known (for progress). */
    val durationHint: Double?
    fun decode(onFormat: (sampleRate: Int, channels: Int) -> Unit, onData: (Array<FloatArray>, Int) -> Unit)
}

class WavSource(override val durationHint: Double? = null, private val open: () -> InputStream) : AudioSource {
    override fun decode(onFormat: (Int, Int) -> Unit, onData: (Array<FloatArray>, Int) -> Unit) {
        open().use { input -> WavReader.read(input, { f -> onFormat(f.sampleRate, f.channels) }, onData) }
    }
}

enum class Stage(val label: String, val from: Double, val weight: Double) {
    DECODE("Reading the file", 0.0, 0.04),
    SEPARATE("Separating instruments", 0.04, 0.84),
    ANALYZE("Finding beats and notes", 0.88, 0.12),
}

class Progress(val stage: Stage, val fraction: Double) {
    val overall: Double get() = stage.from + stage.weight * fraction.coerceIn(0.0, 1.0)
}

/** Where one song's files live (SPEC-04). */
class SongFiles(val dir: File) {
    val info = File(dir, "song.json")
    val analysis = File(dir, "analysis.json")
    val edits = File(dir, "edits.json")
    val mix = File(dir, "mix.pcm")
    val stemsDir = File(dir, "stems")
    val outDir = File(dir, "out")
    fun stem(name: String) = File(stemsDir, "$name.pcm")
    fun hasStems(): Boolean = mix.exists() && DemucsSeparator.SOURCES.all { stem(it).exists() }

    fun readAnalysis(): Analysis? = if (analysis.exists()) {
        runCatching { JsonFormat.decodeFromString(Analysis.serializer(), analysis.readText()) }.getOrNull()
    } else null

    fun readEdits(): Edits = if (edits.exists()) {
        runCatching { JsonFormat.decodeFromString(Edits.serializer(), edits.readText()) }.getOrDefault(Edits())
    } else Edits()

    fun writeEdits(e: Edits) {
        val tmp = File(dir, "edits.json.tmp")
        tmp.writeText(JsonFormat.encodeToString(Edits.serializer(), e))
        if (!tmp.renameTo(edits)) {
            edits.delete()
            tmp.renameTo(edits)
        }
    }
}

/**
 * The processing pipeline. Deterministic: the same input, settings and app version give the same
 * analysis. [threads] is ONNX Runtime's thread count.
 */
class Pipeline(
    private val files: SongFiles,
    private val tempDir: File,
    private val appVersion: String,
    private val log: (String) -> Unit = {},
) {
    class Decoded(val frames: Long, val mean: Float, val std: Float, val seconds: Double)

    private val timings = LinkedHashMap<String, Double>()

    fun timings(): Map<String, Double> = timings

    fun run(
        source: AudioSource,
        openSeparator: () -> DemucsSeparator,
        onProgress: (Progress) -> Unit,
        isCancelled: () -> Boolean,
    ): Analysis {
        files.dir.mkdirs()
        val decoded = timed("decode") { decode(source, onProgress, isCancelled) }
        timed("separate") {
            openSeparator().use { separate(it, decoded, onProgress, isCancelled) }
        }
        return timed("analyze") { analyze(onProgress, isCancelled) }
    }

    fun decode(source: AudioSource, onProgress: (Progress) -> Unit, isCancelled: () -> Boolean): Decoded {
        tempDir.mkdirs()
        val mix44 = File(tempDir, "mix44.pcm")
        var toStereo: Resampler? = null
        var toMono22: Resampler? = null
        var inRate = 0
        var inChannels = 0
        var sum = 0.0
        var sumSq = 0.0
        var frames44 = 0L
        var inFrames = 0L
        val expected = source.durationHint
        PcmWriter(mix44, 2).use { stereo ->
            PcmWriter(files.mix, 1).use { mono ->
                val monoBuf = arrayOf(FloatArray(4096))
                val emitMono: (Array<FloatArray>, Int) -> Unit = { out, n -> mono.write(out, 0, n) }
                val emitStereo: (Array<FloatArray>, Int) -> Unit = { out, n ->
                    stereo.write(out, 0, n)
                    if (monoBuf[0].size < n) monoBuf[0] = FloatArray(n)
                    val m = monoBuf[0]
                    for (i in 0 until n) {
                        val v = 0.5f * (out[0][i] + out[1][i])
                        m[i] = v
                        sum += v
                        sumSq += v.toDouble() * v
                    }
                    frames44 += n
                    toMono22!!.process(monoBuf, 0, n, emitMono)
                }
                val pair = arrayOf(FloatArray(0), FloatArray(0))
                source.decode(
                    onFormat = { rate, channels ->
                        inRate = rate
                        inChannels = channels
                        toStereo = Resampler(rate, DemucsSeparator.SAMPLE_RATE, 2)
                        toMono22 = Resampler(DemucsSeparator.SAMPLE_RATE, 22050, 1)
                    },
                    onData = { data, n ->
                        if (isCancelled()) throw CancelledException()
                        pair[0] = data[0]
                        pair[1] = if (inChannels >= 2) data[1] else data[0]
                        toStereo!!.process(pair, 0, n, emitStereo)
                        inFrames += n
                        if (expected != null && expected > 0) {
                            onProgress(Progress(Stage.DECODE, inFrames / (expected * inRate)))
                        }
                    },
                )
                toStereo?.flush(emitStereo) ?: throw java.io.IOException("The file has no audio")
                toMono22!!.flush(emitMono)
            }
        }
        if (frames44 == 0L) throw java.io.IOException("The file has no audio")
        val mean = sum / frames44
        val variance = (sumSq / frames44 - mean * mean).coerceAtLeast(0.0)
        onProgress(Progress(Stage.DECODE, 1.0))
        return Decoded(frames44, mean.toFloat(), sqrt(variance).toFloat(), frames44.toDouble() / DemucsSeparator.SAMPLE_RATE)
    }

    fun separate(separator: DemucsSeparator, decoded: Decoded, onProgress: (Progress) -> Unit, isCancelled: () -> Boolean) {
        files.stemsDir.mkdirs()
        val mix44 = File(tempDir, "mix44.pcm")
        try {
            PcmReader(mix44, 2).use { reader ->
                val buf = arrayOf(FloatArray(0), FloatArray(0))
                val source = object : StereoSource {
                    override val frames: Long = reader.frames
                    override fun read(start: Long, count: Int, left: FloatArray, right: FloatArray) {
                        buf[0] = left
                        buf[1] = right
                        reader.read(start, count, buf)
                    }
                }
                val sinks = DemucsSeparator.SOURCES.map { ResamplingSink(files.stem(it)) }
                try {
                    separator.separate(source, decoded.mean, decoded.std, sinks,
                        { done, total -> onProgress(Progress(Stage.SEPARATE, done.toDouble() / total)) }, isCancelled)
                } finally {
                    sinks.forEach { it.close() }
                }
            }
        } finally {
            mix44.delete()
        }
    }

    fun analyze(onProgress: (Progress) -> Unit, isCancelled: () -> Boolean): Analysis {
        val analyzer = Analyzer(22050, appVersion, log)
        val analysis = analyzer.analyze(
            loadMix = { PcmReader(files.mix, 1).use { it.readAllMono() } },
            loadStem = { name -> files.stem(name).takeIf { it.exists() }?.let { f -> PcmReader(f, 1).use { it.readAllMono() } } },
            stems = DemucsSeparator.SOURCES,
            onProgress = { onProgress(Progress(Stage.ANALYZE, it)) },
            isCancelled = isCancelled,
        )
        val tmp = File(files.dir, "analysis.json.tmp")
        tmp.writeText(JsonFormat.encodeToString(Analysis.serializer(), analysis))
        files.analysis.delete()
        tmp.renameTo(files.analysis)
        return analysis
    }

    private inline fun <T> timed(name: String, block: () -> T): T {
        val t0 = System.nanoTime()
        val r = block()
        timings[name] = (System.nanoTime() - t0) / 1e9
        return r
    }

    /** Downsamples a 44.1 kHz stem to 22.05 kHz and stores it as 16-bit PCM. */
    private class ResamplingSink(file: File) : MonoSink, AutoCloseable {
        private val writer = PcmWriter(file, 1)
        private val resampler = Resampler(DemucsSeparator.SAMPLE_RATE, 22050, 1)
        private val holder = arrayOf(FloatArray(0))
        private val emit: (Array<FloatArray>, Int) -> Unit = { out, n -> writer.write(out, 0, n) }
        private var finished = false

        override fun write(samples: FloatArray, count: Int) {
            holder[0] = samples
            resampler.process(holder, 0, count, emit)
        }

        override fun finish() {
            if (finished) return
            finished = true
            resampler.flush(emit)
        }

        override fun close() {
            finish()
            writer.close()
        }
    }
}
