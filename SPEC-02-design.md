# SPEC-02: Design

Follows [DESIGN-PHILOSOPHY.md](DESIGN-PHILOSOPHY.md). Vocabulary mapping: **item** = a song;
**artwork** = a monogram squircle from the song's title; **hero screen** = the song screen;
**now surface** = the processing card (the ongoing job).

## Principles for this app

1. **One tap to the core action:** *Import a song* is the primary button on Home.
2. **Structure first:** the song screen leads with sections (what the user is most likely to fix), then parts.
3. **Honest about time and space:** progress shows the stage, the percentage and time left; sizes are shown before deleting.
4. **Sheet music is paper:** pages are always black on white, also in dark mode; the chrome around them follows the theme.

## Information architecture

```mermaid
flowchart LR
  Home -->|tap a song| Song
  Home -->|Import a song| Picker[System file picker] --> Home
  Home -->|settings icon| Settings
  Song -->|tap a section| SectionSheet[Section sheet]
  Song -->|tap a part| Sheet[Sheet music]
  Sheet -->|Print or save as PDF| Print[System print dialog]
  Song -->|Share| Share[Share sheet]
```

Only two top-level places (Home, Settings), so no navigation bar: Settings is an icon in Home's top row.

## Screens

### Home

```
┌──────────────────────────────────────┐
│ ( 🔍 Search songs             )  ⚙   │  pill search, settings at the end
│                                      │
│ ┌──────────────────────────────────┐ │  processing card (now surface)
│ │ [St] Starless                    │ │
│ │ Separating instruments · 42%     │ │
│ │ ▓▓▓▓▓▓▓▓░░░░░░  about 9 min left │ │
│ │                        [Cancel]  │ │
│ └──────────────────────────────────┘ │
│ Songs                                │  titleLarge
│ [Re] Red              4:58 · Ready   │  rows: 48 dp monogram, title, meta
│ [On] One More…        7:10 · Ready   │
│                                      │
│                  [ + Import a song ] │  extended FAB
└──────────────────────────────────────┘
```

- Empty: an invitation card (`secondaryContainer`): "No songs yet. Import a recording and get sheet music for every instrument." + *Import a song*.
- Long-press a row → *Delete song* · *Delete stems* (with sizes).
- Failed processing: the row says "Couldn't finish" in `error`, tap opens the reason and *Try again*.

### Song (hero)

```
┌──────────────────────────────────────┐
│ ←                            ⋮ (Share│
│            ┌──────┐                  │  monogram squircle, tinted scheme
│            │  St  │                  │
│            └──────┘                  │
│            Starless                  │  headlineMedium bold
│   12:31 · G minor · 60 bpm           │  bodyMedium onSurfaceVariant
│   Processed in 14 min 2 s            │  labelMedium
│                                      │
│ Sections                    Edit tips│
│ ╭──────────────────────────────────╮ │  grouped list (24/4 dp corners)
│ │ A  0:03  Intro        4/4 · 60   │ │
│ │ B  0:27  Theme        4/4 · 60   │ │
│ │ M  4:28  Section M   13/4 · 112  │ │
│ ╰──────────────────────────────────╯ │
│ Parts                                │
│ ╭──────────────────────────────────╮ │
│ │ ♪ Vocals        312 notes      › │ │
│ │ ♪ Guitar        1,104 notes    › │ │
│ │ ♪ Bass          980 notes      › │ │
│ │ 🥁 Drums        2,210 hits     › │ │
│ ╰──────────────────────────────────╯ │
│ [Share full score (MusicXML)] [MIDI] │
└──────────────────────────────────────┘
```

- Hero colors from the song's seed color (§2.2 generator); chrome elsewhere stays app-colored.
- Overflow menu: *Re-analyze*, *Delete stems*, *Delete song*.

### Section sheet (bottom sheet)

- Header: "Section B · 0:27–0:51".
- Label (text field), Meter: beats per bar stepper (1–32) + segmented *4* · *8*.
- Tempo: *Half* · *Double* (tonal buttons), shows the bpm.
- Downbeat: *Earlier* · *Later* (moves the first full bar by one beat).
- *Reset* (text button), *Done*.
- Every change regenerates the parts in the background; the sheet shows "Updated" when done.

### Sheet music

- Top app bar: part name; actions: *Print or save as PDF*, *Share MusicXML*, *Share MIDI*.
- Content: Verovio pages (white paper cards, 16 dp margins, 8 dp gaps), pinch to zoom.
- Loading: a progress indicator inside the content area; error: "Couldn't draw this part" + *Retry*.

### Settings (grouped)

1. **Colors:** Theme (System · Light · Dark), Pure black, Dynamic color, Accent (8 swatches).
2. **Interface:** Animations.
3. **Processing:** Speed (Balanced: 2 threads, cooler · Fast: 4 threads, warmer and quicker), Keep stems ("Lets you re-analyze after an update. About 16 MB per minute of song").
4. **Storage:** Space used; *Delete all stems*.
5. **Performance:** last run's stage timings.
6. **About:** version, license (GPL-3.0-or-later), source code, *Report a problem*, credits (Demucs, Verovio, ONNX Runtime), the disclaimer.

## States

| State | Treatment |
|---|---|
| Processing | The card on Home and a notification: stage, percent, time left, *Cancel* |
| Empty Home | Invitation card + *Import a song* |
| Error | "Couldn't finish: <reason>" + *Try again*; never a raw exception |
| Part with no notes | "No notes found for this part" + *Hide part* |
| After a crash | Dialog: *Copy details* · *Report on GitHub* · *Close* |

## Words

- App name: *wavToSheet*. Stages: *Reading the file*, *Separating instruments*, *Finding beats and notes*, *Writing parts*.
- Buttons are verbs: *Import a song*, *Print or save as PDF*, *Share MusicXML*.
- Disclaimer (About): "Automatic transcriptions are a starting point. Check every part by ear."

## Accessibility and RTL

- Rows read as one sentence ("Starless, 12 minutes 31, ready").
- Start/end paddings; icons from Material Symbols; no directional icons except back (auto-mirrored).
- Sheet pages have a content description ("Page 1 of 3 of Guitar").
