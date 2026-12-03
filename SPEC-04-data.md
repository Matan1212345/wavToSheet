# SPEC-04: Data

## Bundled assets

| Asset | Source | Size | License | How it gets into the APK |
|---|---|---|---|---|
| `models/htdemucs_6s.onnx` | Demucs `htdemucs_6s` weights (Meta AI), exported by `tools/models/export_demucs.py` | 64 MB | MIT | CI exports it from pinned packages and caches it by the hash of `tools/models/` |
| `models/htdemucs_6s.json` | Written by the export: sources, sample rate, segment, sha256 | 1 KB | — | Same |
| `web/verovio-toolkit-wasm.js` | npm `verovio@6.4.1` | ~8 MB | LGPL-3.0 | CI downloads the npm tarball and checks its sha512 integrity |
| `web/viewer.html` | This repo | small | GPL-3.0 | Committed |

Neither large file is committed. `tools/fetch-assets.ps1` / the workflow fetch them for local builds.

## Evaluation of separation models

| Model | Stems | Size | Verdict |
|---|---|---|---|
| Demucs htdemucs_6s | 6 (incl. guitar, piano) | 64 MB (int8 MatMul) | **Chosen**: guitar and piano stems matter for band parts |
| Demucs htdemucs (4 stems) | 4 | ~80 MB float | No guitar/piano |
| Open-Unmix | 4 | ~35 MB | Lower quality, no guitar/piano |
| Spleeter 5 stems | 5 | TF only | No guitar; TensorFlow conversion risk |

## Stored data (app-private storage)

```
files/songs/<id>/
  song.json        title, source name and URI, color, duration, status (queued, processing, ready,
                   failed, cancelled), error code, stage timings, created, app version
  edits.json       per-section user edits, part names and visibility
  analysis.json    beats, sections, notes, drum hits, chords, keys (schema below)
  stems/<stem>.pcm mono 22.05 kHz 16-bit little-endian (deletable)
  mix.pcm          mono 22.05 kHz mix (deletable with the stems)
  out/             generated MusicXML / MIDI (rewritten after every edit)
  share/           copies with readable names, for the share sheet
  source           a copy of a file shared to the app (deleted after processing)
cache/decode/      mix44.pcm during processing (deleted afterwards)
```

### analysis.json (version 1)

| Field | Type | Meaning |
|---|---|---|
| `version` | int | Schema version (1) |
| `appVersion` | string | App that produced it |
| `durationSec` | double | Song length |
| `sections[]` | `{start, end, mark, label, bpm, beats[], beatsPerBar, beatUnit, downbeat, keyFifths, keyMinor}` | `beats[]` are seconds; `downbeat` is the index of the first full bar's beat |
| `notes{stem}[]` | `{t, d, m, v}` | Start s, duration s, MIDI pitch, velocity 0–127 |
| `drums[]` | `{t, k, v}` | Time, kind (`kick`, `snare`, `hihat`, `crash`), velocity |
| `chords[]` | `{t, root, kind, bass}` | Time of change, pitch class 0–11, quality, bass pitch class or −1 |
| `stemLevels{stem}` | double | Loudness of each stem (dB), to hide silent parts |

### edits.json

`{ sections: { "<index>": {label, beatsPerBar, beatUnit, tempoFactor, downbeatShift} }, parts: { "<stem>": {name, hidden} } }`

## Governance

- The model and the engraver are pinned by version and hash; changing either is a code change reviewed in CI.
- `analysis.json` carries a version; older versions are re-analyzed from stems when present.
- The app never downloads anything; updating the model means a new app release.
