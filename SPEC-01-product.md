# SPEC-01: Product

## Summary

Band leaders and players who want to cover a recorded song spend hours transcribing it by ear.
wavToSheet does the first 80% on the phone: import a recording, wait a few minutes, and get one
part per instrument with bars, tempo, sections and chords already laid out, ready to correct.

## Problem

- Transcription tools are online (privacy, accounts, uploads of copyrighted audio) or desktop-only.
- Automatic transcribers get meters wrong (13/8, 2/4 pickups) and give no way to fix the structure.
- A band needs *parts*, not one big piano roll.

## Goals and non-goals

| Goals | Non-goals |
|---|---|
| Fully offline; nothing leaves the phone | Cloud processing, accounts |
| One part per instrument, readable at rehearsal | Perfect, publication-ready engraving |
| Correct structure first: sections, meter, tempo, bars | Note-perfect solos without a human check |
| Easy fixes for the structure, then regenerate in seconds | A full notation editor (MusicXML opens in MuseScore) |
| Same input → same output | Real-time transcription |

## Personas

- **Band leader (keys):** covers prog songs with a 5-piece band; needs parts for every player and the structure right.
- **Player:** gets a PDF and a MIDI file to learn a part.

## Release scope

0.1: import → process → review sections → view parts → export PDF / MusicXML / MIDI.

## Functional requirements

| ID | Requirement | Priority | Acceptance |
|---|---|---|---|
| F-01 | Import a song from the system file picker (WAV, MP3, FLAC, AAC, OGG…) | P0 | A WAV and an MP3 import; unreadable files show "Can't read this file" with the reason |
| F-02 | Process on the device: decode, separate into 6 stems, analyze | P0 | A 4-minute song finishes on a 2021+ phone; progress, stage and time left are shown |
| F-03 | Processing continues with the screen off and the app in the background | P0 | A notification shows progress; cancel from the notification or the app |
| F-04 | Find sections (A, B, C…) with start times, tempo and meter | P0 | On the reference song, the big changes (verse → 13/4 crescendo → 13/8) are separate sections |
| F-05 | Find beats, bars and downbeats per section; leading beats form a pickup bar | P0 | Bars line up with the recording within a 16th note on steady passages |
| F-06 | Notes per pitched stem (vocals, guitar, bass, keys, other), chord symbols, key signatures; drum hits (kick, snare, hi-hat, crash) | P0 | The reference song's main theme and bass riff come out with the right pitches |
| F-07 | Edit a section: label, meter (beats + 4 or 8), tempo ×2 / ÷2, downbeat ±1 beat | P0 | The parts regenerate in under 2 s |
| F-08 | View each part as sheet music, with rehearsal marks and timestamps | P0 | Pages render offline; pinch/scroll work |
| F-09 | Export a part as PDF | P0 | System print dialog → *Save as PDF* gives a vector PDF |
| F-10 | Export and share MusicXML and MIDI (per part and full score) | P0 | Files open in MuseScore; MIDI has the tempo map and time signatures |
| F-11 | Rename or hide parts | P1 | Hidden parts aren't exported in the full score |
| F-12 | Band arrangement: assign lines to players, hand-overs | P2 | Next round |
| F-13 | Delete a song, or only its stems, to free space | P1 | Sizes are shown |
| F-14 | Re-analyze a song from its stems (after an update) without separating again | P1 | Takes seconds to a minute |
| F-15 | Crash catcher: next launch offers *Copy details* / *Report on GitHub* | P0 | Nothing is sent automatically |
| F-16 | Timings for each stage, shown on the song and in Settings → Performance | P1 | Visible after processing |

## Non-functional requirements

| ID | Requirement |
|---|---|
| N-01 | No network permission. The app can't send anything |
| N-02 | Deterministic: no random numbers anywhere; fixed thread count per setting |
| N-03 | Memory: peak under ~600 MB for a 15-minute song (streamed separation; stems processed one at a time) |
| N-04 | Storage: input is decoded to a temporary file and removed; stems are 2.6 MB per minute each |
| N-05 | Accessibility: 48 dp targets, labels on icon buttons, 200% text, RTL-ready |
| N-06 | No I/O or heavy work on the main thread |

## Backlog

Band arrangement (F-12); direct PDF; polyphonic keys and guitar (chords voiced); swing and triplet
detection; tuning offset correction; stems export as WAV; Hebrew translation; tablature for
guitar and bass; per-bar meter edits; tap-along beat correction; loop-and-listen per bar.

## Assumptions

- A modern phone (6+ GB RAM, 2021 or newer). Older phones work but slower.
- The user owns or has the right to use the recordings they import.
