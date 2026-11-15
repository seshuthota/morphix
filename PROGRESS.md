# Morphix — Phase 4 progress

Last updated: 2026-11-15
Branch: `phase4-custom-screens` (from `phase3-definition-renderer`; not pushed or merged)

The Phase 3 record is on its branch: `git show phase3-definition-renderer:PROGRESS.md`. The
short phase report is `docs/phase4-report.md`.

## Status

Phase 4 (custom screens and user state) is implemented and **awaiting review before P5**. The
definition can now describe screens over the user's own data: screen params, typed collection
types, six new components plus a `tabs` container, per-item actions, a configurable video screen,
and a Library that is itself a definition screen. A native shell overflow menu carries Settings,
Undo, Version history and Reset, so the definition cannot lock the user out. `feature/library` is
deleted.

Demo 2 was run by hand on the test phone (vivo I2401, Android 16 / API 36) over the user's real
database: Tutorials tab, Learning tracks list, per-track detail through `collectionId`, and removal
of the Library tab with the shell menu still reachable. The exact patches are in
`docs/experience-schema.md`.

Build state: `./gradlew lint test assembleDebug` **passes** (324 JVM tests, 0 failures).

## What was built

### Opening fixes

- **Feed durations.** A feed refresh now also reads each channel's Videos tab (one request per
  channel) and fills durations by video id; RSS still decides feed membership. Playback writes the
  stream duration into `videos`, and feed rows read `COALESCE(v.durationSec, f.durationSec)`.
  Unknown durations still fail duration filters. Device: 1 of 27 feed rows had a duration before,
  20 of 27 after (every regular video; the 7 Shorts are not on the Videos tab).
- **Validation warnings.** A second channel next to errors with the same shape; warnings never block
  a commit and are returned with the committed version. First warning: content after a paginating
  list. The debug panel shows warnings.
- **HCT seed colours.** Seed schemes now come from `material-color-utilities` 6.0.0
  (`SchemeTonalSpot` + `Hct`), replacing the HSL approximation. `SeedColorSchemeTest` checks 16
  text/background pairs at WCAG AA (4.5:1) across 12 seeds, light and dark.
- **Shell overflow menu.** Settings, Undo last change, Version history and Reset to default on every
  top-level screen. The required `native.library` tab rule is gone; navigation needs at least one tab
  and a valid `startScreen`. A native Version history screen lists versions and restores one as a
  new, undoable version.
- **Canonical JSON.** Definitions and patches encode without values equal to their defaults;
  `schemaVersion` is always written; decoding accepts minimal and expanded forms. Docs and
  `DocsSyncTest` use the canonical text.

### `runtime/definition` — schema v2

- `SCHEMA_VERSION = 2`. The 1→2 migration adds the default Library screen (History, Subscriptions,
  Collections) and its per-collection detail screen with unique ids, repoints a `native.library`
  tab, moves `navigate` targets to `native.settings`, and adds the default `videoScreen`.
- **Screen params** (`{name, required}`) and `screen.param.*` refs in data-source query params and
  action args. Data sources are `QuerySpec` templates resolved per screen before content rules.
- **`navigate.params`**: literals or refs, validated against the target's declared params; a
  non-tab screen is pushed on the current tab's back stack.
- **Collection types** (`bool | int | text | enum | timestamp`) with field/value validation, tied to
  `collections` queries, `collection.create` and, when unambiguous, `item.setField`.
- **Components**: `ChannelList`, `CollectionList`, `CollectionProgress`, `Stat`, `Button`,
  `EmptyHint`, plus `Tabs` (root-only, 2–5 sections, selected tab is screen state).
- **`itemActions`** (≤3) on the three list components, with `item.collectionId` available inside a
  `collection` source.
- **`videoScreen`**: section order/visibility and player defaults. `set_video_screen` merges player
  keys and replaces sections; Settings' speed row writes it; seeding and the upgrade copy the old
  speed once.
- **New ops**: `set_video_screen`, `upsert_collection_type`, `remove_collection_type`.
- Warnings, canonical encoding, every new validation code, the JSON Schema, fuzz/property tests and
  the schema doc are covered by tests.

### `runtime/engine`

- `ScreenController` takes screen params and resolves refs before building queries/actions.
- `ScreenStateRegistry` holds one controller per (screen id, params); the shell retains exactly the
  keys on all back stacks, and popped or removed screens are released (scope cancelled, handles
  closed).
- Apply returns warnings; version restore commits as a new version; schema upgrades commit once.
- Item actions, `Button`/`EmptyHint` actions and `screen.param.*` refs dispatch through the action
  resolver.

### `runtime/ui`

- Renderers for all ten components, Tabs (tab row + selected section flattened into the same lazy
  grid), card overflow menus and the native "Add to collection" entry on video cards.
- The default Library screen passed the Library equivalence test (history, subscriptions,
  collections, all click-throughs) before `feature/library` was deleted.

### App shell and native screens

- `DynamicDestination(screenId, params)`; the shell acquires controllers from the registry and
  retains only live keys.
- Shell overflow menu, native Version history (list + restore), native Add-to-collection bottom
  sheet (pick or create), Settings import/export and Clear watch history.
- Video screen reads `videoScreen` for section order/visibility, default speed and double-tap seek;
  a patch during playback keeps playing.

## Verified on device (vivo I2401, Android 16 / API 36)

- **1→2 upgrade of the real head.** The stored v1 head (Demo 1, dark teal) loaded as
  `Upgraded(fromVersion=1, previousId=d3985f14…)`; a new version `f2ddd09e…`, source `default`,
  summary "Upgrade to schema 2" became the head. Tabs point at `library`, screens are
  home/library/collection, data sources include the library ones, `collection` declares
  `collectionId`, the empty action now targets `native.settings`, and the head is schema 2.
- **Library equivalence.** History, Subscriptions and Collections tabs all render live data; a
  video/channel/collection tap opens the right destination, and a collection opens its detail
  screen with `Watched: 0 of 2` and the collection's videos through the `collectionId` param.
- **Demo 2 by hand.** Patches 5 (Unfinished tutorials), 6 (Learning tracks) and 7 (Remove the
  Library tab) applied in the debug panel. Tabs became Home/Search/Tutorials/Learn; Learn listed the
  user's collection and opened the per-track detail screen with progress and videos; after removing
  Library, the shell menu still offered Settings, Undo last change, Version history and Reset.
- **Video-screen patch during playback.** `set_video_screen` (player/info/description only) applied
  while a video played: playback went from 93.8 s to 110.1 s without restarting; the video screen
  showed only the three sections, and the mini player kept its position.
- **Add to collection.** The native sheet from the video screen added the playing video to the
  user's collection.
- **Version history.** Listed stored versions; Restore created a new head ("Restore ab8dda0b"), and
  Undo returned to the slim-video head.

## Known risks and limits

- The Tutorials demo can be empty unless the user has in-progress videos whose title contains
  "tutorial"; that is the demo's filter, not a bug.
- `item.setField` is type-checked only when the definition declares one collection type (the core
  action has no type id).
- A collection created from the native "Add to collection" sheet is untyped; typed collections are
  created through definitions/actions.
- Tabs selection and scroll are screen state and are lost on process death (as before).
- Warnings are returned by apply but are not stored in the definition version; the debug panel
  shows them for the last apply.
- Removing a collection type or screen never touches user collections, fields or history (D6).

## Next

Stop for review. P5 adds workflows, triggers and the run log on top of this schema.
