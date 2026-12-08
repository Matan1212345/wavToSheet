# SPEC-05: Quality and release

## Test strategy

| Level | What | Where |
|---|---|---|
| Unit (JVM) | FFT and real FFT vs a naive DFT; Demucs STFT/iSTFT round trip and against PyTorch fixtures; resampler (frequency, length, DC gain); WAV reader (16/24-bit, float, extensible); YIN on sines; tempo and meter on click tracks (4/4, 3/4, 13/8); note segmentation; duration splitting, beaming and spelling; MusicXML well-formed and every measure's length equals its time signature; MIDI header and tempo map; chord and key templates; color scheme contrast; `core/` has no `android.*` imports | CI on every push (`testDebugUnitTest`) |
| Model export | ONNX + NumPy pipeline vs PyTorch: relative error < 1e-3 (float); int8 SNR printed | CI when `tools/models/` changes |
| Desktop run | `tools/cli` on the owner's recording: stage timings, sections, meters, a MusicXML per part, rendered with Verovio in a headless browser | Agent's sandbox, before each push |
| Emulator smoke test | The shrunk release APK on Android 14 (API 34) and Android 17 (API 37) emulators, which run the processing service as two different foreground-service types: launch, import a generated 12-second recording with *Open with*, wait for the whole pipeline, open the song and one part, check the sheet music is drawn, save it with *Save PDF to Downloads* and check the PDF was written; no crash at any step (decoded with the mapping file) | CI before publishing (`.github/scripts/smoke-test.sh`) |
| Device | The owner installs each build | Owner's phone |

## Static analysis

Kotlin compiler warnings as information; Android lint for release builds is off (as in Shidur) to keep CI fast.

## CI/CD (`.github/workflows/build.yml`)

1. Check out; set up JDK 21, Gradle 9.5.0, Python 3.14.
2. Restore the model from the cache (key: hash of `tools/models/**`); on a miss, install the pinned packages and run `export_demucs.py` (≈ 5 min), which verifies against PyTorch.
3. Download the Verovio toolkit (npm tarball, sha512 checked).
4. Build the release APK (R8 on), errors to the run's summary.
5. Smoke-test it on an emulator (above); the screenshot and log are kept as an artifact.
6. Publish a pre-release `build-<n>` with `wavtosheet-<n>.apk` and `mapping-<n>.zip`.
7. Run unit tests, failures to the summary.

## Versioning

- `versionCode` = CI run number; `versionName` = `0.<minor>.<run>`; the minor version goes up every round (0.1 now).

## Signing

- Release key from secrets `RELEASE_KEYSTORE_BASE64` + `RELEASE_KEYSTORE_PASSWORD`, created by the *Create release signing key* workflow (MAINTAINING.md).
- Until then: a debug key cached in CI (the build workflow never runs for pull requests). Switching keys needs one uninstall, so the owner creates the release key before installing.

## Distribution

GitHub pre-releases (sideloading); Obtainium for updates. No store in 0.1.

## Crash reporting

Uncaught exceptions are saved on the device; the next launch offers *Copy details* /
*Report on GitHub* (a pre-filled issue, size-limited) / *Close*. Mapping files are attached to
every release for decoding.

## Privacy

No `INTERNET` permission; no analytics; songs, stems and results stay in app storage; nothing is
shared unless the user taps *Share*.

## Licensing

- App: GPL-3.0-or-later.
- Third parties: ONNX Runtime (MIT), Demucs code and weights (MIT), Verovio (LGPL-3.0, used as a separate unmodified file), AndroidX (Apache-2.0), Kotlin libraries (Apache-2.0). Listed in About and README.
