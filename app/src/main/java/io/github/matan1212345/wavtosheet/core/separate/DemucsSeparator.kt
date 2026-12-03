package io.github.matan1212345.wavtosheet.core.separate

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import io.github.matan1212345.wavtosheet.core.dsp.DemucsSpec
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.min

/** Stereo audio at 44.1 kHz with random access; reads outside the song return silence. */
interface StereoSource {
    val frames: Long
    fun read(start: Long, count: Int, left: FloatArray, right: FloatArray)
}

/** Receives one stem as mono samples, in order. */
interface MonoSink {
    fun write(samples: FloatArray, count: Int)
    fun finish()
}

class CancelledException : RuntimeException("Cancelled")

/**
 * Runs Demucs htdemucs_6s (exported by tools/models/export_demucs.py) the way demucs.apply_model
 * does with split=True, overlap=0.25, shifts=0: 7.8 s segments, triangular cross-fades, the last
 * segment padded with real context. Each stem's channels are averaged into mono.
 *
 * ONNX Runtime writes into direct buffers allocated once ("pinned outputs"), so memory stays flat.
 */
class DemucsSeparator private constructor(
    private val env: OrtEnvironment,
    private val options: OrtSession.SessionOptions,
    private val session: OrtSession,
) : AutoCloseable {

    companion object {
        val SOURCES = listOf("drums", "bass", "other", "vocals", "guitar", "piano")
        const val SAMPLE_RATE = 44100
        const val SEGMENT = 343980
        const val STRIDE = 257985 // int((1 - 0.25) * SEGMENT)
        private val FRAMES = DemucsSpec.frames(SEGMENT)
        private const val BINS = DemucsSpec.BINS

        fun fromFile(path: String, threads: Int): DemucsSeparator {
            val env = OrtEnvironment.getEnvironment()
            val options = options(threads)
            return DemucsSeparator(env, options, env.createSession(path, options))
        }

        /** [model] should be a direct (for example memory-mapped) buffer. */
        fun fromBuffer(model: ByteBuffer, threads: Int): DemucsSeparator {
            val env = OrtEnvironment.getEnvironment()
            val options = options(threads)
            return DemucsSeparator(env, options, env.createSession(model, options))
        }

        /**
         * No memory arena and no memory-pattern planning: with them ONNX Runtime keeps every
         * intermediate buffer of a segment and peaks at several GB; without them a segment needs
         * about 1.5 GB (measured, SPEC-03 §2). Extended optimizations are as fast as "all" here
         * and use less memory.
         */
        private fun options(threads: Int): OrtSession.SessionOptions {
            val o = OrtSession.SessionOptions()
            o.setIntraOpNumThreads(threads)
            o.setInterOpNumThreads(1)
            o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.EXTENDED_OPT)
            o.setCPUArenaAllocator(false)
            o.setMemoryPatternOptimization(false)
            return o
        }

        private fun direct(floats: Int): FloatBuffer =
            ByteBuffer.allocateDirect(floats * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

        /** Triangle peaking at 1 in the middle of the segment (demucs.apply). */
        private fun weights(n: Int): FloatArray {
            val peak = (n - n / 2).toFloat()
            return FloatArray(n) { i -> (if (i < n / 2) i + 1 else n - i) / peak }
        }
    }

    private val sourceCount = SOURCES.size
    private val plane = BINS * FRAMES
    private val magBuffer = direct(4 * plane)
    private val mixBuffer = direct(2 * SEGMENT)
    private val specBuffer = direct(sourceCount * 4 * plane)
    private val waveBuffer = direct(sourceCount * 2 * SEGMENT)
    private val magTensor = OnnxTensor.createTensor(env, magBuffer, longArrayOf(1, 4, BINS.toLong(), FRAMES.toLong()))
    private val mixTensor = OnnxTensor.createTensor(env, mixBuffer, longArrayOf(1, 2, SEGMENT.toLong()))
    private val specTensor = OnnxTensor.createTensor(env, specBuffer,
        longArrayOf(1, sourceCount.toLong(), 4, BINS.toLong(), FRAMES.toLong()))
    private val waveTensor = OnnxTensor.createTensor(env, waveBuffer,
        longArrayOf(1, sourceCount.toLong(), 2, SEGMENT.toLong()))

    /**
     * Separates [source] into [sinks] (one per entry of [SOURCES], same order).
     * [mean] and [std] are the mono mix's statistics over the whole song (Demucs normalizes with them).
     */
    fun separate(
        source: StereoSource,
        mean: Float,
        std: Float,
        sinks: List<MonoSink>,
        onProgress: (done: Int, total: Int) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        require(sinks.size == sourceCount)
        val length = source.frames
        if (length <= 0) {
            sinks.forEach { it.finish() }
            return
        }
        val offsets = ArrayList<Long>()
        var o = 0L
        while (o < length) {
            offsets.add(o)
            o += STRIDE
        }
        val scale = if (std > 1e-8f) std else 1f
        val weight = weights(SEGMENT)
        val acc = Array(sourceCount) { FloatArray(SEGMENT) }
        val weightSum = FloatArray(SEGMENT)
        val left = FloatArray(SEGMENT)
        val right = FloatArray(SEGMENT)
        val re = FloatArray(plane)
        val im = FloatArray(plane)
        val planeA = FloatArray(plane)
        val planeB = FloatArray(plane)
        val mono = FloatArray(SEGMENT)
        val waveA = FloatArray(SEGMENT)
        val waveB = FloatArray(SEGMENT)
        val spec = DemucsSpec()
        val inputs = mapOf("mag" to magTensor, "mix" to mixTensor)
        val outputs = mapOf("spec" to specTensor, "wave" to waveTensor)

        for ((index, offset) in offsets.withIndex()) {
            if (isCancelled()) throw CancelledException()
            val chunk = min(SEGMENT.toLong(), length - offset).toInt()
            val delta = SEGMENT - chunk
            source.read(offset - delta / 2, SEGMENT, left, right)
            for (i in 0 until SEGMENT) {
                left[i] = (left[i] - mean) / scale
                right[i] = (right[i] - mean) / scale
            }
            spec.spec(left, re, im)
            put(magBuffer, 0, re)
            put(magBuffer, plane, im)
            spec.spec(right, re, im)
            put(magBuffer, 2 * plane, re)
            put(magBuffer, 3 * plane, im)
            put(mixBuffer, 0, left)
            put(mixBuffer, SEGMENT, right)

            session.run(inputs, outputs).close()

            for (s in 0 until sourceCount) {
                val base = s * 4 * plane
                get(specBuffer, base, planeA)
                get(specBuffer, base + 2 * plane, planeB)
                for (i in 0 until plane) re[i] = 0.5f * (planeA[i] + planeB[i])
                get(specBuffer, base + plane, planeA)
                get(specBuffer, base + 3 * plane, planeB)
                for (i in 0 until plane) im[i] = 0.5f * (planeA[i] + planeB[i])
                java.util.Arrays.fill(mono, 0f)
                spec.ispecAdd(re, im, FRAMES, SEGMENT, mono)
                get(waveBuffer, s * 2 * SEGMENT, waveA)
                get(waveBuffer, s * 2 * SEGMENT + SEGMENT, waveB)
                val trim = delta / 2
                val a = acc[s]
                for (i in 0 until chunk) {
                    val j = trim + i
                    val v = (mono[j] + 0.5f * (waveA[j] + waveB[j])) * scale + mean
                    a[i] += weight[i] * v
                }
            }
            for (i in 0 until chunk) weightSum[i] += weight[i]

            val last = index == offsets.size - 1
            val done = if (last) chunk else STRIDE
            val out = FloatArray(done)
            for (s in 0 until sourceCount) {
                val a = acc[s]
                for (i in 0 until done) out[i] = a[i] / weightSum[i]
                sinks[s].write(out, done)
                if (!last) {
                    System.arraycopy(a, done, a, 0, SEGMENT - done)
                    java.util.Arrays.fill(a, SEGMENT - done, SEGMENT, 0f)
                }
            }
            if (!last) {
                System.arraycopy(weightSum, done, weightSum, 0, SEGMENT - done)
                java.util.Arrays.fill(weightSum, SEGMENT - done, SEGMENT, 0f)
            }
            onProgress(index + 1, offsets.size)
        }
        sinks.forEach { it.finish() }
    }

    private fun put(buffer: FloatBuffer, at: Int, data: FloatArray) {
        val d = buffer.duplicate()
        d.position(at)
        d.put(data, 0, data.size)
    }

    private fun get(buffer: FloatBuffer, at: Int, into: FloatArray) {
        val d = buffer.duplicate()
        d.position(at)
        d.get(into, 0, into.size)
    }

    override fun close() {
        magTensor.close()
        mixTensor.close()
        specTensor.close()
        waveTensor.close()
        session.close()
        options.close()
    }
}
