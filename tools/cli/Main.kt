// Desktop runner for the app's core code: the same Kotlin files, on a computer, for checking the
// pipeline on real recordings. Not part of the Android build. See tools/cli/README.md.

import io.github.matan1212345.wavtosheet.core.Pipeline
import io.github.matan1212345.wavtosheet.core.Progress
import io.github.matan1212345.wavtosheet.core.SongFiles
import io.github.matan1212345.wavtosheet.core.WavSource
import io.github.matan1212345.wavtosheet.core.model.Analysis
import io.github.matan1212345.wavtosheet.core.model.PrettyJsonFormat
import io.github.matan1212345.wavtosheet.core.notate.Notation
import io.github.matan1212345.wavtosheet.core.notate.MusicXmlWriter
import io.github.matan1212345.wavtosheet.core.separate.DemucsSeparator
import java.io.File
import java.io.FileInputStream

fun main(args: Array<String>) {
    val opts = args.filter { it.startsWith("--") }.associate { a ->
        val kv = a.removePrefix("--").split("=", limit = 2)
        kv[0] to (kv.getOrNull(1) ?: "true")
    }
    val pos = args.filterNot { it.startsWith("--") }
    if (pos.size < 2) {
        System.err.println("usage: cli <input.wav> <songDir> [--model=path.onnx] [--threads=4] [--stage=all|analyze|notate] [--title=...]")
        return
    }
    val input = File(pos[0])
    val files = SongFiles(File(pos[1]))
    val stage = opts["stage"] ?: "all"
    val title = opts["title"] ?: input.nameWithoutExtension
    val pipeline = Pipeline(files, File(files.dir, "tmp"), "cli") { println("  $it") }
    var lastPrint = 0L
    val progress: (Progress) -> Unit = { p ->
        val now = System.currentTimeMillis()
        if (now - lastPrint > 2000) {
            println("  ${p.stage.label}: ${"%.1f".format(p.fraction * 100)}% (overall ${"%.1f".format(p.overall * 100)}%)")
            lastPrint = now
        }
    }
    val analysis: Analysis = when (stage) {
        "all" -> {
            val model = opts["model"] ?: error("--model is required")
            val threads = (opts["threads"] ?: "4").toInt()
            pipeline.run(WavSource { FileInputStream(input) }, { DemucsSeparator.fromFile(model, threads) }, progress) { false }
        }
        "analyze" -> {
            val t0 = System.nanoTime()
            val a = pipeline.analyze(progress) { false }
            println("analyze: ${"%.1f".format((System.nanoTime() - t0) / 1e9)} s")
            a
        }
        else -> files.readAnalysis() ?: error("No analysis.json in ${files.dir}")
    }
    for ((k, v) in pipeline.timings()) println("timing $k: ${"%.1f".format(v)} s")
    println("duration ${"%.1f".format(analysis.durationSec)} s, tuning ${"%.0f".format(analysis.tuning * 100)} cents")
    for (s in analysis.sections) {
        println("section ${s.mark} ${MusicXmlWriter.timeLabel(s.start)}-${MusicXmlWriter.timeLabel(s.end)} " +
            "${"%.1f".format(s.bpm)} bpm ${s.beatsPerBar}/${s.beatUnit} downbeat ${s.downbeat} key ${s.keyFifths}${if (s.keyMinor) "m" else ""} beats ${s.beats.size}")
    }
    for ((stem, notes) in analysis.notes) println("notes $stem: ${notes.size}")
    println("drum hits: ${analysis.drums.size}, chords: ${analysis.chords.size}, levels: ${analysis.stemLevels.mapValues { "%.0f".format(it.value) }}")
    val score = Notation.score(title, analysis, files.readEdits())
    files.outDir.mkdirs()
    println("bars: ${score.grid.bars.size}")
    for (p in score.parts) {
        File(files.outDir, "${p.id}.musicxml").writeText(Notation.musicXml(score, listOf(p.id)))
        File(files.outDir, "${p.id}.mid").writeBytes(Notation.midi(score, listOf(p.id)))
        println("part ${p.id} '${p.name}' clef ${p.clef} events ${p.events.size} chords ${p.harmonies.size}")
    }
    File(files.outDir, "score.musicxml").writeText(Notation.musicXml(score))
    File(files.outDir, "score.mid").writeBytes(Notation.midi(score))
    File(files.outDir, "analysis.pretty.json").writeText(PrettyJsonFormat.encodeToString(Analysis.serializer(), analysis))
}
