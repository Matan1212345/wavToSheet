# SPEC-06: Roadmap and risks

## Milestones

| Version | Scope |
|---|---|
| 0.1 | Import → process on device → sections → parts → PDF / MusicXML / MIDI; settings; crash catcher |
| 0.2 | Band arrangement (assign lines to players, hand-overs), direct PDF, better section/meter detection |
| 0.3 | Polyphonic keys/guitar (chords voiced), tablature, per-bar meter edits |
| 1.0 | Hebrew UI, store listing if wanted |

## Risks

| Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|
| Separation too slow on older phones | Medium | Users wait 20+ min | Measured stage timings shown; Fast setting; the work continues with the screen off |
| Out of memory (phones with 4 GB or less) | Medium | The system stops the app | Blocked attention, no ORT arena: 1.9 GB peak (was 4.7 GB), independent of song length; streamed separation; analysis of a 12-minute song fits a 192 MB heap. Next: find the remaining 1.5 GB of convolution scratch |
| Beat tracking locks to half or double tempo | High | Wrong bar lengths | Section edits ×2 / ÷2; meter detection from the bar cycle |
| Odd meters and pickups missed | Medium | Misaligned bars | Cycle-based meter; downbeat shift; pickups from leading beats |
| Verovio renders some MusicXML oddly | Medium | Ugly pages | Checked with Verovio in a headless browser before each push |
| WebView too old on a device | Low | Sheets don't draw | Android 12+ WebView supports WebAssembly; error state with the reason |
| Model export breaks with a new torch | Low | CI red | All export packages pinned |
| Compile errors only visible in CI | High | Slow rounds | `core/` compiled and run locally with kotlinc; Android code kept to stable APIs |
| Copyright of imported songs | — | — | The app processes locally; users are responsible for their files |

## Open questions

| ID | Question | Default until answered |
|---|---|---|
| Q-01 | Arrangement UI: per-section assignment or per-line? | Next round |
| Q-02 | Keep the 64 MB int8 model or offer a full-precision download? | Int8 only (offline, D-04) |
| Q-03 | Hebrew translation in 0.2? | English only |
