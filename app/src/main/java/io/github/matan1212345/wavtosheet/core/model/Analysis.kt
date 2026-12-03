package io.github.matan1212345.wavtosheet.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Everything the analysis found; notation is a pure function of this plus [Edits]. */
@Serializable
data class Analysis(
    val version: Int = VERSION,
    val appVersion: String = "",
    val durationSec: Double,
    /** Detected tuning offset in semitones (+0.09 = 9 cents sharp); notes are corrected for it. */
    val tuning: Double = 0.0,
    val sections: List<SectionData>,
    val notes: Map<String, List<NoteData>>,
    val drums: List<DrumHit>,
    val chords: List<ChordData>,
    /** Loudness of each stem in dB (RMS over the song). */
    val stemLevels: Map<String, Double>,
) {
    companion object {
        const val VERSION = 1
    }
}

@Serializable
data class SectionData(
    val start: Double,
    val end: Double,
    val mark: String,
    /** Beats per minute of the tracked pulse (the beat unit below). */
    val bpm: Double,
    /** Beat times in seconds, covering the section. */
    val beats: List<Double>,
    val beatsPerBar: Int,
    /** 4 = quarter-note beats, 8 = eighth-note beats. */
    val beatUnit: Int,
    /** Index in [beats] of the first downbeat; earlier beats form a pickup bar. */
    val downbeat: Int,
    val keyFifths: Int,
    val keyMinor: Boolean,
)

/** A note: start [t] and duration [d] in seconds, MIDI pitch [m], velocity [v]. */
@Serializable
data class NoteData(val t: Double, val d: Double, val m: Int, val v: Int)

/** A drum hit: kind is kick, snare, hihat or crash. */
@Serializable
data class DrumHit(val t: Double, val k: String, val v: Int)

/** A chord change at [t]: root pitch class, MusicXML kind, bass pitch class or -1. */
@Serializable
data class ChordData(val t: Double, val root: Int, val kind: String, val bass: Int)

@Serializable
data class Edits(
    val sections: Map<String, SectionEdit> = emptyMap(),
    val parts: Map<String, PartEdit> = emptyMap(),
)

@Serializable
data class SectionEdit(
    val label: String? = null,
    val beatsPerBar: Int? = null,
    val beatUnit: Int? = null,
    /** 2.0 doubles the tempo (beats twice as fast), 0.5 halves it. */
    val tempoFactor: Double = 1.0,
    /** Moves the first downbeat by this many beats. */
    val downbeatShift: Int = 0,
)

@Serializable
data class PartEdit(val name: String? = null, val hidden: Boolean = false)

@Serializable
data class SongInfo(
    val id: String,
    val title: String,
    val sourceName: String,
    val createdAt: Long,
    val durationSec: Double = 0.0,
    /** queued, processing, ready, failed, cancelled */
    val status: String = "queued",
    val error: String? = null,
    /** Seconds per stage: decode, separate, analyze. */
    val timings: Map<String, Double> = emptyMap(),
    val appVersion: String = "",
    /** Where the recording came from (a content URI with a persisted read permission), for *Try again*. */
    val sourceUri: String = "",
    /** The seed color of the song's monogram and hero screen (ARGB). */
    val color: Int = 0,
)

val JsonFormat = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/** For files people read (the desktop runner's analysis.pretty.json). */
val PrettyJsonFormat = Json(JsonFormat) { prettyPrint = true }
