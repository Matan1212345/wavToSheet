# wavToSheet

**Turn a recording into sheet music for every player in your band, on your Android phone, offline.**

[![Build APK](https://github.com/Matan1212345/wavToSheet/actions/workflows/build.yml/badge.svg)](https://github.com/Matan1212345/wavToSheet/actions/workflows/build.yml)
[![License: GPL v3+](https://img.shields.io/badge/license-GPL--3.0--or--later-blue.svg)](LICENSE)

Import a song (WAV, MP3, FLAC, M4A…). wavToSheet separates it into six instruments, finds the
sections, tempo, meter and key, transcribes each instrument, and writes a part for each player:
vocals, guitar, keys, bass, drums and "lead and other" (strings, wind, synths). Everything runs on
the phone: no account, no upload, no internet permission.

> Automatic transcriptions are a starting point. Check every part by ear.

## Features

- **Six parts from one recording:** vocals, guitar, keys, bass, drums (kick, snare, hi-hat, crash) and lead/other, with chord symbols on the pitched parts.
- **Sections with rehearsal marks and timestamps** ("B · 0:27"), tempo marks, and odd meters such as 13/4 and 13/8.
- **Fix what the analysis got wrong:** per section, change the meter, halve or double the tempo, move the downbeat, add a label. Parts are rewritten in about a second.
- **Read, print and share:** sheet music on screen with pinch to zoom; *Print or save as PDF*; MusicXML (opens in MuseScore, Sibelius, Finale, Dorico) and MIDI for every part and the full score.
- **Listen:** play the original or any separated instrument alone (*Solo*), or switch instruments on and off to practise along; play every part, or the full score, as MIDI.
- **Download in one tap:** PDFs, MIDI files or each instrument's audio (WAV) go straight to *Download/wavToSheet/<song>* on the phone.
- **Works in the background** with a progress notification, and keeps going with the screen off.
- **Deterministic:** the same recording and app version always give the same result.
- Material 3 design: dynamic color or an accent color, light, dark and pure black, large text and screen readers.

## Install

Android 12 or newer, on a 64-bit phone with 6 GB of memory or more (separation needs about 2 GB).

- **On the phone:** open the [latest release](https://github.com/Matan1212345/wavToSheet/releases) and tap the `.apk` file. Android asks to allow installs from your browser, and Play Protect may ask you to confirm (*Install anyway*).
- **Updates:** install [Obtainium](https://github.com/ImranR98/Obtainium), add this repository and turn on *Include prereleases*.
- **From a computer** (needs Android's platform tools): `adb install -r wavtosheet-<number>.apk`.

The APK is about 146 MB: the separation model (64 MB) and ONNX Runtime are stored uncompressed so they load fast.

## How long it takes

Separation is the slow part. On this project's desktop test (a 12½-minute song) it took 3 minutes 13
seconds; a recent phone is expected to take about 1–2 minutes per minute of music with
*Settings → Processing → Fast*. Settings → Performance shows the real timings on your phone.

## Privacy and permissions

Nothing leaves the phone unless you share it.

| Permission | Why |
|---|---|
| Run in the foreground (`FOREGROUND_SERVICE`, `…_DATA_SYNC`, `…_MEDIA_PROCESSING`) | Keeps processing going with a progress notification |
| Notifications (`POST_NOTIFICATIONS`) | Shows progress, and tells you when a song is ready. Asked the first time you import |
| Keep awake (`WAKE_LOCK`) | Processing continues with the screen off |

There is **no internet permission.** Crash reports stay on the phone; after a crash the app offers
to copy them or to open a pre-filled GitHub issue that you can review before sending.

## How it works

```mermaid
flowchart LR
  A[Recording] --> B[Decode and resample]
  B --> C[Demucs htdemucs_6s, ONNX Runtime]
  C --> D[6 instruments]
  D --> E[Sections, tempo, meter, key, notes, drums, chords]
  E --> F[MusicXML and MIDI per part]
  F --> G[Verovio draws the pages]
```

The details are in [SPEC-03-architecture.md](SPEC-03-architecture.md).

### Run the same pipeline on a computer

The processing code is plain Kotlin, so the same files also run as a desktop command-line tool:
see [tools/cli/README.md](tools/cli/README.md).

## Build from source

You don't need anything installed: every push to `main` builds the APK in GitHub Actions, runs it on
an emulator (it processes a test recording and draws its sheet music), runs the unit tests and
publishes a pre-release. To build locally you need JDK 21, Gradle 9.5, the Android SDK (API 37),
Python 3.14 to export the model, and these steps from [build.yml](.github/workflows/build.yml):

1. `pip install -r tools/models/requirements.txt` and `python tools/models/export_demucs.py --out app/src/main/assets/models/htdemucs_6s.onnx`
2. Put `dist/verovio-toolkit-wasm.js` from the npm package `verovio@6.4.1` in `app/src/main/assets/web/`.
3. `gradle assembleRelease`

## Contributing

Issues and pull requests are welcome. Please describe the recording (genre, length, what came out
wrong) when reporting a transcription problem. The working agreement and design rules are in
[BUILD-PLAYBOOK.md](BUILD-PLAYBOOK.md) and [DESIGN-PHILOSOPHY.md](DESIGN-PHILOSOPHY.md); the spec
starts at [SPEC.md](SPEC.md); maintainer notes are in [MAINTAINING.md](MAINTAINING.md).

## Acknowledgements

- [Demucs](https://github.com/facebookresearch/demucs) (MIT) by Meta AI Research: the `htdemucs_6s` source-separation model, exported to ONNX in CI.
- [Verovio](https://www.verovio.org) (LGPL-3.0) by the RISM Digital Center: draws the sheet music. It's loaded as a separate file (`assets/web/verovio-toolkit-wasm.js`), which you may replace with your own build.
- [ONNX Runtime](https://onnxruntime.ai) (MIT) by Microsoft: runs the model.
- [Material Icons](https://fonts.google.com/icons) (Apache-2.0) by Google.
- Beat tracking follows Ellis's dynamic programming, as in [librosa](https://librosa.org) (ISC).

## License

[GPL-3.0-or-later](LICENSE). Copyright © 2026 Matan1212345.
