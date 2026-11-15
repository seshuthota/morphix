# Phase 4 report — Custom screens and user state

Status: **implemented, awaiting review before P5.** Branch `phase4-custom-screens`, not pushed or
merged. Build: `./gradlew lint test assembleDebug` passes (324 JVM tests, 0 failures).

The detailed record is in `PROGRESS.md`; decisions are in `docs/decisions.md`; the schema reference
and the verbatim Demo 1/Demo 2 patches are in `docs/experience-schema.md`.

## What changed

Opening fixes: feed durations filled from each channel's Videos tab and playback, validation
warnings (`content_after_paginating_list` first), Material HCT seed colours with a WCAG AA test,
a native shell overflow menu replacing the required Library tab, and canonical JSON without
defaults.

Schema v2: screen params and `screen.param.*` refs, `navigate.params`, typed collection types,
`ChannelList`/`CollectionList`/`CollectionProgress`/`Stat`/`Button`/`EmptyHint`, a root-only `Tabs`
container, `itemActions`, `videoScreen` with `set_video_screen`, and the 1→2 migration.

Runtime: per-screen controllers keyed by (screen id, params) and released with the back stacks,
item/button/empty-hint actions, apply warnings, version restore, and a one-time schema upgrade
commit.

App: pushed definition screens with params, native Version history, native Add-to-collection sheet,
Settings import/export and Clear watch history, video screen driven by `videoScreen`, and deletion
of `feature/library` after the Library equivalence test passed.

## Device verification (vivo I2401, Android 16 / API 36)

- Real v1 head upgraded to schema 2 and committed as a new version ("Upgrade to schema 2"); tabs
  repointed to the definition Library, collection detail got its required `collectionId` param,
  empty action moved to `native.settings`.
- Library equivalence: History, Subscriptions, Collections and click-through to video, channel and
  per-collection detail with `Watched: 0 of 2`.
- Demo 2 by hand: Tutorials tab, Learning tracks from the user's collections, per-track detail via
  `collectionId`, Library tab removed while the shell menu still offered Settings, Undo, Version
  history and Reset.
- `set_video_screen` applied during playback: playback continued 93.8 s → 110.1 s, and the video
  screen showed only player/info/description.
- Add to collection from the video screen succeeded; Version history restore created a new head and
  Undo returned to the previous one.

## Known limits

- The Tutorials data source only matches in-progress videos whose title contains "tutorial", so the
  demo can legitimately be empty on a library without such videos.
- `item.setField` is type-checked only when one collection type is declared (the core action has no
  type id).
- A collection created from the native Add-to-collection sheet is untyped.
- Warnings are shown and returned with the apply result but not stored in the definition version.
