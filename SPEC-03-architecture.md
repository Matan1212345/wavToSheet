# SPEC-03: Architecture

## Overview

```mermaid
flowchart TD
  U[Song URI] --> D[Decode: WAV reader or MediaCodec]
  D --> R1[Resample to 44.1 kHz stereo, 16-bit temp file]
  D --> R2[Resample to 22.05 kHz mono: mix]
  R1 --> S[Separation: STFT → ONNX Runtime → iSTFT, overlap-add]
  S --> ST[6 stems, mono 22.05 kHz]
  R2 --> A[Analysis]
  ST --> A
  A --> J[analysis.json]
  J --> N[Notation: bars, quantize, spell, beam]
  E[edits.json] --> N
  N --> X[MusicXML per part + MIDI]
  X --> V[Verovio in a WebView → pages, print to PDF]
```

## Tech stack

| Part | Choice | Version |
|---|---|---|
| Build | AGP (built-in Kotlin), Gradle | 9.2.1, 9.5.0 |
| Language | Kotlin | 2.3.21 |
| UI | Compose BOM, Material 3, Navigation | 2026.09.00, 2.9.8 |
| Inference | `com.microsoft.onnxruntime:onnxruntime-android` | 1.32.0 |
| Engraving | Verovio WebAssembly toolkit (npm `verovio`) | 6.4.1 |
| WebView assets | `androidx.webkit` (`WebViewAssetLoader`) | 1.18.0 |
| JSON | kotlinx.serialization | 1.11.0 |
| Model export (CI only) | torch 2.15.0, demucs 4.1.0, onnx 1.23.2, onnxruntime 1.32.0 | `tools/models/requirements.txt` |

## Modules (packages in one Gradle module)

| Package | Contents | Android? |
|---|---|---|
| `core.audio` | `WavReader`, `Resampler`, `PcmFile` | No |
| `core.dsp` | `Fft`, `DemucsSpec` (STFT/iSTFT), `Features` (mel, onset, chroma, RMS), `Yin`, `Peaks` | No |
| `core.separate` | `DemucsSeparator` (ORT Java API, same on Android and desktop) | No |
| `core.analyze` | `Analyzer`, `Tempo`, `Sections`, `Meter`, `NoteTracker`, `DrumTracker`, `Chords`, `Keys` | No |
| `core.model` | Serializable `Analysis`, `Edits`, `SongInfo` | No |
| `core.notate` | `BarGrid`, `Quantizer`, `Durations`, `Spelling`, `PartBuilder`, `MusicXmlWriter`, `MidiWriter` | No |
| `core` | `Pipeline` (stages, progress, cancel) | No |
| `data` | `SongRepository`, `SettingsStore` (SharedPreferences as flows) | Yes |
| `process` | `ProcessingService` (foreground, wake lock), `AndroidDecoder` (MediaCodec) | Yes |
| `ui.*` | Compose screens, theme, `SchemeGenerator` (pure) | Yes |
| `crash` | `CrashReporter` | Yes |

A unit test fails if any file under `core/` imports `android.*` (D-12). The same files compile in
`tools/cli` for local runs on a computer.

## 1. Decoding

- WAV files go through `WavReader` (PCM 8/16/24/32-bit, IEEE float 32/64, WAVE_FORMAT_EXTENSIBLE); everything else through `MediaExtractor` + `MediaCodec` (16-bit or float output).
- Mono becomes stereo; more than 2 channels keep the first 2.
- `Resampler`: windowed sinc (Kaiser β = 8.6, 32 taps each side), polyphase table for rational ratios (up to 4096 phases), cutoff 0.95 × the lower Nyquist, DC gain normalized per phase.
- Outputs: `mix44.pcm` (stereo 44.1 kHz, 16-bit, temporary), `mix22.pcm` (mono 22.05 kHz), and the mono mix's mean and standard deviation (Demucs normalizes with whole-song statistics).

## 2. Separation

- Model input: `mag` [1, 4, 2048, 336] (complex-as-channels spectrogram: L.re, L.im, R.re, R.im) and `mix` [1, 2, 343980]; outputs `spec` [1, 6, 4, 2048, 336] and `wave` [1, 6, 2, 343980]. Sources: drums, bass, other, vocals, guitar, piano.
- `DemucsSpec` reproduces `HTDemucs._spec`/`_ispec`: reflect-pad 1536 / 1536 + rounding, STFT (n_fft 4096, hop 1024, periodic Hann, centered with reflect padding, scaled by 1/√4096), keep bins 0–2047 and frames 2…T+1; the inverse adds a zero Nyquist bin and 2 zero frames each side, overlap-adds with the squared-window envelope, and crops. `tools/models/demucs_ref.py` is the NumPy copy, checked against PyTorch.
- Because the inverse STFT is linear, each stem's two channels are averaged in the spectral domain first: one inverse per stem.
- `apply_model` split: segments of 343,980 samples (7.8 s), stride 75%, triangular weights, the last segment padded with real context like `TensorChunk.padded`; outputs center-trimmed. Finished samples are flushed after each segment, so memory stays flat (accumulators ≈ 16 MB; ORT tensors are pre-allocated direct buffers reused for every segment through `OrtSession.run(inputs, pinnedOutputs)`, ≈ 100 MB native).
- The model asset is stored uncompressed and memory-mapped (`AssetFileDescriptor` → `FileChannel.map`) into `OrtEnvironment.createSession(ByteBuffer, options)`.
- Threads: 2 (Balanced) or 4 (Fast). No random shifts (Demucs `shifts = 0`), so runs repeat exactly.
- **Memory:** the export computes attention one head and 448 queries at a time (a full self-attention score matrix is 220 MB, twice), and the session runs without ONNX Runtime's memory arena and memory-pattern planning, at the *extended* optimization level. Measured peak of the whole pipeline on a desktop: 4.7 GB before, **1.9 GB** after, same output and speed. Phones need about 2 GB free (6 GB of RAM or more).
- Measured on a desktop CPU: 1.0–1.4 s per segment; a phone is expected at 4–10 s → a 4-minute song in 3–6 minutes.

## 3. Analysis (all at 22.05 kHz mono)

Stems are read one at a time; only features are kept.

| Feature | Settings | Used for |
|---|---|---|
| Log-mel onset strength | n_fft 2048, hop 512, 60 mel bands 30–8000 Hz, dB, positive flux averaged over bands | Tempo, beats, sections, downbeats |
| Chroma | n_fft 4096, hop 512, 12 pitch classes from 55 Hz to 5 kHz | Chords, keys, sections |
| RMS | hop 512 and hop 256 | Loudness, gates |
| YIN f0 | frame 2048, hop 256, threshold 0.15, parabolic refinement, per-stem range | Notes |
| Stem onset strength | n_fft 1024, hop 256, log-magnitude flux | Note starts |
| Drum band onsets | n_fft 1024, hop 256, bands 40–120 Hz, 150–1000 Hz, 6–10 kHz | Kick, snare, hi-hat; crash by decay |

### 3.1 Sections

- 1-second blocks of [chroma, 12 log-mel band means, RMS, and a 24-bin tempogram (the onset curve's autocorrelation over an 8 s window at log-spaced tempos from 40 to 320 bpm)], each z-scored per song; the tempogram bins together weigh about as much as the chroma.
- Novelty from a 16-block checkerboard kernel on the cosine self-similarity matrix; peaks above mean + 0.5 SD, at least 12 s apart.
- Plus loudness jumps (≥ 8 dB between the 3 s before and after).
- At most one boundary per 20 s on average (weakest dropped). Each boundary keeps its strength (novelty relative to the song's strongest).
- **Merging:** after tempo and meter are found per section (§3.2), neighbors merge when one is shorter than 16 s, or when their tempos match within 4.5% (or at double/half) across a boundary weaker than 0.75; the cheapest merge goes first and the merged section is analyzed again. Marks A, B, C… are given after merging.

### 3.2 Tempo, beats and meter (per section)

- Tempo: autocorrelation of the onset strength over lags for 40–240 bpm, weighted by a log-normal prior (centre 110 bpm, 1 octave), parabolic peak.
- Beats: Ellis's dynamic programming (`librosa.beat.beat_track`), tightness 300; gaps filled, then extended to the section's edges.
- Cycle: the bass and drum onset curves are each **beat-warped** (12 samples per beat, so tempo drift doesn't smear the bar cycle), and their normalized autocorrelations averaged so neither dominates; the strongest peak over 1.5 beats–8 s, replaced by a sub-multiple (½, ⅓) whose peak is ≥ 80% as strong.
- Meter: beats per bar = cycle / beat when within 0.15 of an integer (2…16); 8+ even beats are halved when the half cycle is ≥ 60% as strong; a 2-beat cycle that repeats nearly as strongly at 4 beats is 4/4. Otherwise an odd number of half-beats → n/8 with the beats split in two; otherwise an odd number (not a multiple of 3) of third-beats → n/8 with the beats split in three (13/8 tracked at dotted quarters). Pulses faster than 220 bpm are written as eighths.
- Downbeat: the bar phase that maximizes bass onset + kick at bar starts. Beats before the first downbeat form a pickup bar.

### 3.3 Notes, drums, chords, keys

- **Notes:** YIN frames gated by the stem's own loudness (−35 dB from its 95th percentile); median-smoothed (5 frames) with octave-jump repair; cut at onsets and at pitch changes stable for ≥ 60 ms; a note's pitch is its most common rounded MIDI value over ≥ 50 ms; scoops (< 160 ms, then 1–2 semitones up within 0.2 s) dropped.
- **Drums:** per-band peaks above a moving median + 3 × MAD, ≥ 60 ms apart; a high-band hit that stays loud for ≥ 300 ms is a crash.
- **Chords:** chroma of other + guitar + piano + ½ bass per beat; cosine match to 10 qualities (major, minor, 7, maj7, m7, sus2, sus4, dim, aug, 5) with a small bonus for triads; a change needs a margin of 0.03 over the current chord; the bass note from the bass stem's pitch makes slash chords.
- **Keys:** Krumhansl–Schmuckler per section; a section keeps the song's key unless it's ≥ 30 s long and its own key scores clearly higher.

## 4. Notation

- **Bar grid:** bars from the section's beats, meter, downbeat phase and edits; each bar keeps its beat times, so tempo drift and rubato stay aligned. Positions are in 16ths (a quarter beat = 4, an eighth beat = 2), interpolated between beat times.
- **Quantize:** onsets and ends to the nearest 16th; monophonic clean-up: overlaps trimmed, notes shorter than a 16th dropped, gaps of ≤ 1/8 beat filled (legato).
- **Durations:** split at the bar, at the half bar in 4/4, and at the beat for off-beat starts; printable values 16, 12, 8, 6, 4, 3, 2, 1 (16ths) with ties; rests never cross a beat except whole-bar rests. Groups in n/8: 3+3+…+(2 or 4).
- **Beams:** per beat (or 3- and 4-eighth group), primary beam over eighths and shorter, secondary beam for 16ths with hooks.
- **Spelling:** sharps in sharp keys, flats in flat keys and C; accidentals shown when they differ from the key or an earlier accidental in the bar, and as a reminder when another octave of the same note was altered differently in the bar; a tie keeps its first note's spelling across a key change, and a tied note that crosses a barline repeats its accidental in parentheses (Verovio 6 doesn't join the tie otherwise).
- **Clefs:** treble, treble 8vb (guitar, written an octave up), bass, bass 8vb (bass guitar, written an octave up), percussion; chosen from the part's range.
- **Directions:** rehearsal mark + "m:ss Label" at each section; metronome mark where the tempo changes by ≥ 3%; key and time changes; runs of empty bars become multi-bar rests.
- **MusicXML 4.0** partwise, divisions = 4. **MIDI** format 1, 480 ticks per quarter, tempo and time-signature events per bar, drums on channel 10.

## 5. Platform integrations

| Need | API |
|---|---|
| Pick a file | `ActivityResultContracts.OpenDocument` (`audio/*`), persistable read permission |
| Long work | Foreground service, type `dataSync` (Android 12–14) or `mediaProcessing` (15+), `PARTIAL_WAKE_LOCK` |
| Progress | Notification with a determinate progress bar, updated at most once a second |
| Sheets | `WebView` + `WebViewAssetLoader` serving `assets/web/` (Verovio toolkit) |
| PDF | `PrintManager.print` with `WebView.createPrintDocumentAdapter`, A4 |
| Share | `FileProvider` + `ACTION_SEND` |

## Permissions

`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `FOREGROUND_SERVICE_MEDIA_PROCESSING`,
`POST_NOTIFICATIONS` (asked when the first song starts), `WAKE_LOCK`. **No `INTERNET`.**

## Packaging

- Native libraries for `arm64-v8a` and `x86_64` only (D-18). The model is stored uncompressed (`noCompress "onnx"`) so it can be memory-mapped.
- R8 on; keep rules for ONNX Runtime (JNI) and the viewer's `@JavascriptInterface` methods.
- "Open with" / "Share" of an audio file imports it; the file is copied into the song's folder first (the sender's read grant ends with its task) and deleted after processing.

## Technical spikes (done)

| Spike | Result |
|---|---|
| Export htdemucs_6s to ONNX | Works with attention fast path off (opset 17); 115 MB float |
| Same output as PyTorch | Relative error 4e-4 (float), with the NumPy STFT/iSTFT |
| Quantization | MatMul-only int8: 64 MB, 30–44 dB on loud stems; all-ops int8 unusable |
| ORT Java pinned outputs | `OrtSession.run(inputs, pinnedOutputs)` exists in 1.32 (verified in the sources jar) |
