# Morphix — Phase 3 progress

Last updated: 2026-11-15
Branch: `phase3-definition-renderer` (from `phase2-core-api`; not pushed or merged)

The Phase 2 record is on its branch: `git show phase2-core-api:PROGRESS.md`.

## Status

Phase 3 (definition engine and renderer) is implemented and **awaiting review before P4**. Home,
the bottom tabs and the theme now come from a versioned Experience Definition. Every change is a
validated patch that commits a new version; invalid input changes nothing and returns structured
errors. `feature/home` is deleted: Home is a definition screen rendered by `runtime/ui`, and it
passed the Home equivalence test on device before the old module was removed.

Demo 1 (hide Shorts → compact list → subscriptions first → dark teal theme, each undoable, all
persisted) was run on the test phone (vivo I2401, Android 16 / API 36) over the user's real P2
database. The exact JSON for the default definition and every patch is in
`docs/experience-schema.md`.

Build state: `./gradlew lint test assembleDebug` **passes** (291 JVM tests, 0 failures).

## What was built

### `runtime/definition` — Contract 2 (pure Kotlin/JVM)

- Schema v1 model: theme, navigation (tabs over definition screens or `native.search`,
  `native.library`, `native.settings`), content rules, named data sources (P2 `Query`), screens of
  `column | row | grid | section` containers and `VideoList | SearchBar | Text | Spacer` components.
  Workflows, collection types, the video screen, a `tabs` container, screen params and `event.*`
  refs are out of the schema (R4).
- `ComponentRegistry`: every prop with type, range/enum, default and description. The validator,
  the renderer's prop readers and the JSON Schema generator all read it.
- `ExperienceValidator` with stable codes (`Errors.kt`) and per-error `targetId` and `hint`;
  limits (20 screens, 40 nodes per screen, depth 4, 30 data sources, 5 tabs, 50 ops per patch).
- Patches: 11 ops, applied atomically; `set_theme`/`set_navigation`/`set_content_rules` merge
  key by key with `null` resetting a key.
- Codec with migrations, JSON Schema generation for definitions and patches, default definition,
  the four Demo 1 patches, `DefinitionVersionStore` port (plain types, R1).
- Content rules merged into discovery sources only (feed, search, channel videos, related) and
  winning there (R6).

### `data/local` — schema v4

- `definition_versions` and a single-row `definition_head`; `MIGRATION_3_4` creates them and
  touches nothing else. `RoomDefinitionVersionStore` inserts a version and moves the head in one
  transaction and prunes to 200 versions, never the head or an ancestor within the last 50 (R1).

### `runtime/engine` (pure Kotlin/JVM)

- `DefinitionEngine`: load head → seed default (copying `themeMode`/`dynamicColor` once) → fall
  back to the built-in default if the stored head does not decode or validate; `apply` /
  `applyJson` / `dryRun`, `undoLast`, `resetToDefault` (a new version), version listing.
- Query runtime: one handle per bound data source, rows keyed for stable diffing; local
  pagination re-observes a larger window keeping rows, remote pagination uses `loadMore` and
  restarts without clearing on `expired` (R8).
- `ScreenController`: plans the screen, exposes one snapshot, runs `feed.refresh` on first show
  and when subscriptions go from none to some, resolves item clicks/empty actions/search to core
  actions or navigation.

### `runtime/ui` and `core/designsystem`

- `DynamicScreen`: one lazy vertical grid with 12 tracks per screen, sections, carousels, inline
  rows/grids, pull-to-refresh, and the paginating list's full-page loading/error/empty states.
  Items keyed by node id and row id so patches keep the scroll position.
- Theme mapping to `ThemeProps` (seed colour, corner radius, type scale, density spacing); the
  design system gained theme tokens and a watched-progress bar on `VideoCard`.

### App shell

- Tabs, start screen and theme from the definition; one back stack per tab; native ids map to the
  native screens. A one-tap Undo snackbar appears after every new version whose parent is the
  previous head.
- Settings theme and dynamic-colour rows write `set_theme` patches (source `manual`); settings no
  longer own the theme (R3).
- Debug-only Experience panel (Library → Settings → Experience debug): head and load report,
  Undo, Reset to default, Demo 1 chips, a patch editor with structured errors, the version list
  and the current definition JSON.

## Verification

### Build and JVM tests

```
./gradlew lint test assembleDebug   # passes
runtime/definition 91 tests, 0 failures
runtime/engine     30 tests, 0 failures
runtime/ui         25 tests, 0 failures   (Robolectric renderer + layout)
data/local         73 tests, 0 failures   (incl. 3→4 migration, version store)
core/api           29 · core/kernel 14 · data/youtube 11 · media 9 · core/designsystem 9
total             291 tests, 0 failures
```

Renderer component tests and the render fuzz run on the JVM under Robolectric (R9).
`DocsSyncTest` keeps `docs/experience-schema.md` in step with the default definition and the
Demo 1 patches.

### Device (vivo I2401, wifi adb)

- **Install over P2 data:** Room `user_version` 3 → 4; the default definition was seeded with
  `mode: light` copied from the old setting; history (3), subscriptions (3) and the collection (1)
  were intact.
- **Home equivalence** (`runtime/ui` `HomeEquivalenceTest`, 2 tests) passed before `feature/home`
  was deleted, and again on the final build.
- **Device screen tests, final build:** `runtime/ui` 2, search 1, channel 1, video 2, library 1,
  settings 1 — all pass. (Library first failed with Gradle's "Unknown API Level" for the wifi
  device during the parallel multi-module run, not a test failure; it passed when rerun alone.)
- **R7 Shorts:** 27 feed rows, 7 with `isShort = 1` (set by the channel-tab refresh). No new
  detection was needed; see `docs/decisions.md`.
- **Demo 1**, applied from the debug panel while scrolled into the feed:

  | Step | Version | Result |
  |---|---|---|
  | 1. Hide Shorts | `c85736ed` | The Short ("plant rover") left the feed; first visible video kept |
  | 2. Compact list | `0d88d09a` | Compact cards; position kept |
  | 3. Subscriptions first | `df95dae3` | Latest above Continue watching; position kept |
  | 4. Dark teal theme | `8b8a5dd0` | Dark, teal, large corners, applied live; position kept |

  - Force-stop and relaunch: `Experience definition loaded: Head(8b8a5dd0…)`, all four changes
    still applied.
  - Settings → Theme → Light committed `Theme: Light` (manual) and showed the snackbar; Settings →
    Dark then one tap on the snackbar's Undo returned to Light.
  - Reset to default committed a `default` version whose parent is the previous head.
  - Theme applied during playback: the video kept playing (24 s → 57 s), the mini player stayed.
  - An earlier run confirmed the head survives force-stop plus reinstall.

## Bugs found on device and fixed

1. **Continue watching never appeared.** It loads after Latest; the key-anchored grid kept
   "Latest" as the first visible item, so the section was above the viewport. Fix: a user at the
   very top stays at the top (`ea202e7`, with a regression test that fails without it).
2. **Switching tabs reset Home.** Navigation 3 drops a tab entry's state, so opening the debug
   panel to apply a patch reloaded Home at the top. Fix: screen state is activity-scoped
   (`ba9d74e`).

## Known issues / deviations

- "Reset to default" restores the built-in theme (`system`, dynamic colour on), not the theme the
  seed copied from old settings.
- A `minDurationSec` rule would hide most feed items today, because feed durations are mostly
  unknown and unknown fails the filter.
- After "Subscriptions first", Continue watching sits below a feed that grows to 500 rows.
- The seed colour scheme is an HSL approximation, not Material HCT.
- Screen scroll position is lost on process death (as before).

All recorded in `docs/decisions.md`.

## Next step

Stop for review. P4 starts only after the P3 review.

## Commands

```bash
./gradlew lint test assembleDebug
./gradlew :runtime:definition:test :runtime:engine:test :runtime:ui:testDebugUnitTest
./gradlew :runtime:ui:connectedDebugAndroidTest      # Home equivalence (device)
./gradlew :feature:search:connectedDebugAndroidTest  # and channel, video, library, settings
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Commits on this branch

1. `P3: fold the brief review into the phase 3 brief and plan §4`
2. `P3: add runtime/definition — schema v1, registry, patches, validator, JSON Schema, store port`
3. `P3: add schema v4 definition versions, single-row head and the Room store`
4. `P3: add runtime/engine — definition engine with fallback, query runtime, pagination, screen controller`
5. `P3: add runtime/ui renderer, theme mapping and design-system theme tokens`
6. `P3: drive tabs and theme from the definition, Settings writes set_theme, debug patch panel, delete feature/home`
7. `P3: keep a top-of-list user at the top when content loads above the first item`
8. `P3: keep Home scroll and data handles across tab switches (activity-scoped screen state)`
9. `P3: document the experience schema, Demo 1 run and phase 3 decisions`
