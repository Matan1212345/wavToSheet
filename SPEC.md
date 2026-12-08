# wavToSheet: specification

An Android app that turns a recording into sheet music for every player in a band, fully on the
phone. Import a song; the app separates it into instruments, finds the beats, bars, sections,
chords and notes, and writes a part for each player as sheet music (PDF through the system's
print dialog), MusicXML and MIDI. Nothing leaves the device.

| File | Contents |
|---|---|
| [SPEC-01-product.md](SPEC-01-product.md) | Problem, goals, personas, requirements (F-xx) |
| [SPEC-02-design.md](SPEC-02-design.md) | Screens, states, words, design system |
| [SPEC-03-architecture.md](SPEC-03-architecture.md) | Pipeline, algorithms, modules, Android integration |
| [SPEC-04-data.md](SPEC-04-data.md) | The bundled model and notation engine, stored data, schema |
| [SPEC-05-quality-release.md](SPEC-05-quality-release.md) | Tests, CI, versions, signing, privacy, licenses |
| [SPEC-06-roadmap-risks.md](SPEC-06-roadmap-risks.md) | Milestones, risks, open questions |

## At a glance

| | |
|---|---|
| Platform | Android 12+ (API 31), phones and tablets |
| Stack | Kotlin, Jetpack Compose, Material 3; ONNX Runtime for the separation model; Verovio (in a WebView) for engraving |
| Offline | Yes, from the first run: the model (64 MB) and the engraver ship in the APK |
| Input | WAV (8/16/24/32-bit, float), and any format Android decodes (MP3, FLAC, AAC, OGG…) |
| Output | Per part: sheet music on screen, PDF (system print → *Save as PDF*), MusicXML, MIDI |
| Deterministic | Same file + same app version + same settings → same result |
| License | GPL-3.0-or-later |

## Decision log

| ID | Decision | Why |
|---|---|---|
| D-01 | Android app, fully on-device | Owner's choice (over a Windows app or a CLI) |
| D-02 | Git for Windows (portable, per-user) on the owner's PC; the agent pushes; CI builds | Owner's choice; nothing else installed system-wide |
| D-03 | GPL-3.0-or-later | Owner's choice; keeps forks open |
| D-04 | Bundle the separation model in the APK | Owner's choice: works offline from the first run (+64 MB) |
| D-05 | Test each round locally on the owner's recording, in a throwaway sandbox (Python, a portable JDK and kotlinc in the agent's session folder) | Owner's choice; the recording can't go into a public repo |
| D-06 | Demucs `htdemucs_6s` (6 stems: drums, bass, other, vocals, guitar, piano), exported to ONNX with the STFT outside the graph | The model that produced the reference transcription; ONNX has no complex type; verified against PyTorch (relative error 4e-4) |
| D-07 | 8-bit weights for matrix multiplications only (dynamic quantization); convolutions stay float | 115 MB → 64 MB and ~25% faster; loud stems stay 30–44 dB from full precision on real music. Quantizing convolutions too broke the output (SNR < 10 dB) |
| D-08 | The model is exported in CI from pinned packages and cached; it's never committed | Keeps the repo small and the model reproducible (`tools/models/`) |
| D-09 | Hand-written DSP in Kotlin (FFT, STFT, YIN, onset, beat tracking, chroma) instead of more models | Deterministic, small, testable on the JVM; mirrors the analysis that produced the reference parts |
| D-10 | Notation as MusicXML, engraved by Verovio's WebAssembly build in a WebView | Verovio is LGPL (GPL-compatible), engraves MusicXML well, and a WebView needs no native build. LilyPond (used for the reference parts) can't run on Android |
| D-11 | PDF through the system print dialog (*Save as PDF*) | The only stable public API that turns a WebView into a vector PDF |
| D-12 | Core code (`core/` package) uses no Android APIs | Runs in JVM unit tests and in a desktop CLI (`tools/cli`) for local checks on real recordings |
| D-13 | One Gradle module; versions copied from Shidur (AGP 9.2.1, Kotlin 2.3.21, Gradle 9.5.0, Compose BOM 2026.09.00) | Known-good combination (playbook §4) |
| D-14 | A foreground service with a wake lock runs the processing | Separation takes minutes; it must survive the screen turning off |
| D-15 | Stems are kept as mono 22.05 kHz 16-bit files, deletable | Re-analysis after an app update needs them; 4 minutes of song ≈ 63 MB |
| D-16 | Signing: the release key from repository secrets; until they exist, a debug key cached in CI | The repo is public, so the key can't live in a cache long-term; the build workflow runs only on pushes to `main`, never on pull requests |
| D-17 | Package `io.github.matan1212345.wavtosheet`, app name *wavToSheet* | Matches the repository |
| D-18 | Native libraries for `arm64-v8a` and `x86_64` only | Separation would take too long on 32-bit phones; x86_64 runs the CI emulator smoke test; the APK is 146 MB (the model and native libraries are stored uncompressed) |
| D-19 | The CI smoke test processes a generated 12-second recording through the whole shrunk pipeline and draws a part | R8 can break ONNX Runtime (JNI) and the viewer's JavaScript bridge only at run time |
| D-20 | Keep stems on by default | Re-analysis after an app update takes seconds instead of minutes; the cost (~18 MB per minute of song) is stated in Settings and deletable |
| D-21 | The song screen is tinted with a scheme generated from the song's color (DESIGN-PHILOSOPHY §2.2, in CIELAB) | "Content tints the hero"; the generator is unit-tested for contrast |
| D-22 | Attention exported in blocks (per head, 448 queries); ONNX Runtime without memory arena or memory patterns | Build 2's smoke test showed the app silently killed: the pipeline peaked at 4.7 GB. Now 1.9 GB, same output (checked against PyTorch) and speed |
| D-23 | CI frees disk space and gives the emulator a 4 GB disk | Build 5 couldn't start the emulator: the runner had 6.7 GB free and the default data partition needs 7.4 GB |
| D-24 | `Service.startForeground` called directly, not through `ServiceCompat`; the smoke test also runs on Android 17 | Build 6 crashed on import on Android 17: `ServiceCompat` (core 1.19) masks the type to Android 14's types, so mediaProcessing became "none". The Android 14 emulator only exercised dataSync |
| D-25 | Listen and download on the song screen: stems mixed in sync with `AudioTrack` (Solo, on/off), MIDI through `MediaPlayer`, and PDFs made on the phone (Verovio pages drawn to PNG at ~200 dpi in the WebView, put into `PdfDocument`) saved with `MediaStore` into Download/wavToSheet | Saving sheet music, hearing the MIDI and hearing each instrument was too hard through the share sheet and print dialog. Raster pages keep the PDF path simple and need no new library |

## Implementation notes: first build (0.1)

| Spec says | 0.1 does | Why / next step |
|---|---|---|
| One-tap PDF (F-09) | Done in D-25: *Save PDF* writes to Downloads directly (pages are images at ~200 dpi) | The print dialog stays for printing |
| Band arrangement: map lines to players, hand-overs (F-12) | One part per stem; rename and hide parts | Next round |
| Per-bar meter edits (F-07) | Per-section edits: meter, tempo ×2 / ÷2, downbeat shift; a section's leading beats become a pickup bar | Covers the 2/4 bars at the start of a refrain; free per-bar edits later |
| Polyphonic notes (chords voiced in the keys part) | Melody line per stem + chord symbols | Next: a polyphonic note model (Basic Pitch) |
| Drums | Kick, snare, hi-hat and crash, one voice | Guide quality; toms and two voices later |
| Sections: one boundary per 20 s (SPEC-03 §3.1) | Boundaries from harmony, timbre, loudness **and tempo** (a tempogram); then neighbors with the same pulse across a weak boundary are merged and re-analyzed | On Starless the first version found 28 sections; now 9, matching the song's movements |
| Meter from the raw bass+drum autocorrelation | Bass and drum onsets, each beat-warped (tempo drift removed) and weighted equally; odd counts of half- or third-beats become n/8 | Finds Starless's 13/4 crescendo (112→121 bpm drift) and 13/8 at 300 eighths/min |
| Search as full-screen (DESIGN §3.1) | The pill filters the list in place | Few items; a full-screen search adds nothing yet |
| *Background gradient* switch (DESIGN §2.6) | Washes follow *Pure black* only | Fewer settings |
| Now surface mini ↔ full (DESIGN §3.5) | A processing card on Home and a notification | Processing has no "full" view to expand to |
| Notification permission | Asked when the first song is imported | Processing works without it; only the notification is hidden |
| Tied notes across a barline | Written with a courtesy accidental (in parentheses) when the note is altered | Verovio 6 leaves such ties open otherwise (verified); also clearer for players |

### Reference results (desktop runner, Starless, 12:31)

| Stage | Time |
|---|---|
| Decode | 3.0 s |
| Separate (4 threads) | 192.8 s |
| Smoke test on the CI emulator (12 s test recording, whole pipeline) | 38 s |
| Analyze | 24 s |

| Section | Found | By ear (reference parts) |
|---|---|---|
| 0:00–4:29 | 4/4 at ~120 (double time) | 4/4 at 60 |
| 4:29–4:49 | 2/4 at 78 | 13/4 at 112 |
| 4:49–9:13 | **13/4 at 115** | 13/4 at 112 → 121, then 3/8 at 8:49 |
| 9:13–10:07 | **13/8 at 299** | 13/8 at 300 |
| 10:07–10:31 | 4/4 at 165 | 4/4 at 110 |
| 10:31–11:27 | 9/4 at 102 | 13/8 at 300 |
| 11:27–12:31 | **4/4 at 75** | 4/4 at 75 |

The section sheet fixes the rest (tempo ÷2, meter 13/8, downbeat) in a few taps.

## Next steps

1. Owner creates the release signing key, installs the next build, imports a short song, then Starless; reports timings and problems.
2. Round 2 options: band arrangement, direct PDF, polyphonic keys/guitar, Hebrew UI, stems export.

## Glossary

| Term | Meaning |
|---|---|
| Stem | One separated instrument track (drums, bass, other, vocals, guitar, piano) |
| Part | The sheet music for one player |
| Section | A stretch of the song with one tempo and meter (A, B, C…) |
| Pickup bar | A short bar at the start of a section (e.g. 2/4 before 4/4) |
| Beat grid | The beat times the app found; bars and notes are placed on it |
| ORT | ONNX Runtime, which runs the separation model |
