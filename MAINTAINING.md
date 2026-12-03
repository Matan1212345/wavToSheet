# Maintaining wavToSheet

Notes for the owner and maintainers. Users start at [README.md](README.md); the spec starts at
[SPEC.md](SPEC.md).

## Release flow

| You do | CI does |
|---|---|
| Push to `main` | Exports the model (or restores it from the cache), builds the shrunk release APK, processes a test recording on an emulator, publishes a pre-release `build-N` with `wavtosheet-N.apk` and `mapping-N.zip`, runs the unit tests |
| Push a tag `vX.Y.Z` | The same, then an official release `vX.Y.Z` (needs the release key) |

- Version code = the run number, so every build installs over the previous one. Version name = `0.1.N` for development builds, the tag for releases. Raise the minor version in `app/build.gradle.kts` each round.
- A red build is fixed before new work. The run's **Summary** page has the error lines in a box (build errors, test failures, smoke test diagnostics); the smoke test's screenshot and log are a workflow artifact.

## Installing builds

- **Phone:** open the release page and tap the APK. Expect "unknown sources" and Play Protect's *Install anyway*.
- **Updates:** Obtainium with *Include prereleases*.
- **Computer:** `adb install -r wavtosheet-N.apk`.

## Signing keys

Until the release key exists, builds are signed with a debug key kept in the Actions cache (and
renewed weekly by the scheduled run). Caches aren't secret, so create the release key early:

1. Actions → **Create release signing key** → *Run workflow*.
2. Download the `release-signing-key` artifact (it's kept for one day).
3. Settings → Secrets and variables → Actions → *New repository secret*: `RELEASE_KEYSTORE_BASE64` (contents of `RELEASE_KEYSTORE_BASE64.txt`) and `RELEASE_KEYSTORE_PASSWORD` (contents of `RELEASE_KEYSTORE_PASSWORD.txt`).
4. Keep `wavtosheet-release.keystore` and the password somewhere safe (a password manager). Delete the artifact.
5. Builds from then on are signed with it. Android won't update an app signed with a different key, so **uninstall a debug-signed build once** before installing the first release-signed one.

## The separation model

- `tools/models/export_demucs.py` exports Demucs `htdemucs_6s` to ONNX (STFT outside the graph), checks it against PyTorch (fails above a 1e-3 relative error), and quantizes the matrix multiplications to int8 (64 MB). `tools/models/demucs_ref.py` is the NumPy reference of the STFT code that the app reimplements in Kotlin (`core/dsp/DemucsSpec.kt`).
- CI caches the result by the hash of `tools/models/**`. Changing any file there exports again (about 10 minutes).
- The model isn't committed (`.gitignore`). The export's summary (SNR per stem, size, SHA-256) is on the build run's Summary page.
- The Kotlin STFT is tested against values from PyTorch in `app/src/test/resources/demucs_spec_fixture.json`.

## Verovio

The sheet music viewer (`app/src/main/assets/web/viewer.html`) loads `verovio-toolkit-wasm.js`, which
CI downloads from npm and checks against `VEROVIO_SHA512` in `build.yml`. To update: pick a version,
get its checksum with `npm view verovio@<version> dist.integrity` (drop the `sha512-` prefix), and
change `VEROVIO_VERSION` and `VEROVIO_SHA512` together. Check a few parts render before releasing.

## Crash reports

After a crash, the app offers *Report on GitHub*: a pre-filled issue titled `Crash: …` whose first
line is `wavToSheet <version> (<build>)`. The **Decode crash report** workflow then comments with
the stack trace's original names, using that build's mapping file. Run it by hand (with the issue
number) to decode again.

## Checking analysis changes on a computer

`tools/cli` runs the same Kotlin pipeline on a computer (see [tools/cli/README.md](tools/cli/README.md)).
Use it to compare a change against real recordings before pushing: `--stage=analyze` re-runs only the
analysis on saved stems (seconds), `--stage=notate` only rewrites the parts.

## Security

- No secrets in the repository. The release key lives only in the two Actions secrets.
- Settings → Actions → General → *Fork pull request workflows from outside collaborators*: require approval. The build workflow doesn't run on pull requests.
- No `INTERNET` permission. Keep it that way: everything the app needs is bundled.

## Google Play notes

- Foreground service types `dataSync` (Android 12–14) and `mediaProcessing` (15+) need a declaration in Play Console: "transcodes and analyzes a user-selected audio file on the device".
- Release builds are shrunk with R8; upload each release's mapping file to Play Console for readable crash reports.
