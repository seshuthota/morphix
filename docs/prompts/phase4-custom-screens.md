# Agent brief — Phase 4: Custom screens and user state (Morphix)

You are a senior Android engineer working on **Morphix** in
`/home/curious/Documents/hermes-projects/Morphix`. Phases 1–3 are complete and accepted: the app is a
working YouTube client, `MorphixCore` (Contract 1) is the only surface above data and playback, and
Home, tabs and theme come from a versioned Experience Definition (Contract 2) rendered by
`runtime/ui`.

Status: **written from the P3 acceptance (2026-11-15) and implemented without a separate brief
review**, at the reviewer's request. The reviewer's P3 decisions are recorded as P3-D1…D6 in §7.

Read first:
- `docs/v2-plan.md` — §1 (D1, D2, D6), §4 (Contract 2), §6 P4.
- `docs/prompts/phase3-definition-renderer.md` — the accepted P3 contract and its review record.
- `docs/experience-schema.md`, `docs/decisions.md`, `PROGRESS.md`, `README.md`.

## 1. Objective

Let the definition describe **custom screens over the user's own data**: screens that take
parameters, typed collection types, components for channels, collections and progress, per-item
actions, a configurable video screen, and a Library that is itself a definition screen. A native,
always-reachable shell menu replaces the "Library tab must exist" rule as the user's safety net.

**Demo 2 must work by hand-written patch on the device, with no AI:**
1. add an "Unfinished tutorials" tab backed by a new data source;
2. add a learning-track list whose items open one per-track detail screen (a screen with a
   `collectionId` param) showing the track's progress and videos;
3. remove the Library tab by patch, then confirm Settings, Undo and Reset are still reachable from
   the shell menu.

## 2. Opening fixes (reviewer decisions on P3, do these first)

1. **Feed durations (P3-D2).** Find out why feed rows mostly lack a duration and fix the mapping.
   Write the authoritative duration into `videos` whenever stream details load, and make feed rows
   read it. Keep "unknown fails the filter". Report the share of feed rows with a duration before
   and after, measured on the device.
2. **Validation warnings (P3-D3).** A warnings channel next to errors, same
   `{code, targetId, message, hint}` shape. Warnings never block a commit and are returned from
   apply with the new version. First warning: content placed after a paginating list. The debug
   patch panel shows them.
3. **HCT seed colours (P3-D4).** Replace the HSL approximation with Material's HCT tonal palettes
   (material-color-utilities or a maintained Kotlin port). Verify artifact, licence and latest
   stable version first and justify it in `docs/decisions.md`. Test that text/background pairs of
   generated schemes meet WCAG AA (4.5:1) for a spread of seed colours, light and dark.
4. **Shell overflow menu (P3-D5).** Remove the required `native.library` tab. Add a native overflow
   menu on every top-level screen with Settings, Undo last change, Version history and Reset to
   default. Navigation rules become: at least one tab, and `startScreen` exists.
5. **Canonical JSON (P3-D6).** Encode definitions without default values (no empty filter arrays,
   params or maps) for storage, docs and the agent. Decoding accepts both forms. Update
   `docs/experience-schema.md` and `DocsSyncTest`.

P3-D1 (Reset restores the built-in theme) is accepted as is.

## 3. Non-goals

- No workflows, triggers or run log (P5). No agent, LLM or chat (P6).
- No Search or Channel migration into the definition (P8); they stay native.
- No presets, no item-field editor UI beyond what `itemActions` can express, no notes component.
- No new libraries other than the HCT port, and that one justified in `docs/decisions.md`.

## 4. Deliverables

### 4.1 `runtime/definition` — schema v2

- `SCHEMA_VERSION = 2` with a JSON migration step 1→2, tested on fixtures **and run against the real
  head on the device**. The migration:
  - adds the default Library screen and its data sources (ids made unique if taken);
  - repoints tabs whose screen is `native.library` to that screen;
  - repoints `navigate` actions to `native.library` to `native.settings` (import/export moved there);
  - adds the default `videoScreen`.
  The engine commits the migrated head as a new version (`source = default`, summary
  "Upgrade to schema 2") so the migration runs once and can be undone.
- **Screens take params**: `params: [{name, required}]`. Values are `{"ref": "screen.param.<name>"}`
  wherever a string is accepted: data source query params, action args, and the `Text` text prop is
  not a ref target (literal only). A data source that uses `screen.param.x` may be bound only on
  screens that declare `x`.
- **Navigate with params**: `navigate` takes `params` (string → literal or ref). Params must match
  the target screen's declared params; required ones must be present. Navigating to a non-tab
  screen pushes it on the current tab's back stack.
- **`collectionTypes`**: `[{id, name, fields: [{key, type: bool|int|text|enum|timestamp, values?}]}]`.
  Validation: unique type ids and field keys, `values` only and always on `enum`, a `collections`
  query's `type` param and `collection.create`'s `collectionType` must name a declared type, and
  `item.setField` keys/values must match the declared field when the type is known.
- **Components** (descriptor + total spec reader + JSON Schema):
  - `ChannelList` (channel rows; `layout` list|carousel, `showSubscriberCount`, `maxItems`,
    `whenEmpty`, `emptyMessage`, `itemActions`; default tap opens the channel);
  - `CollectionList` (collection rows; `layout` list|grid, `columns`, `showProgress`,
    `showCount`, `maxItems`, `whenEmpty`, `emptyMessage`, `itemActions`; tap is
    `onItemClick`, by default nothing; refs `item.id`, `item.name`, `item.collectionType`);
  - `CollectionProgress` (binds a `collection` source; progress bar plus "n of m watched";
    `label`, `style` bar|ring);
  - `Stat` (count of a data source's rows, capped at its limit; `label`, `icon`);
  - `Button` (`label`, `style` filled|outlined|text, `action`);
  - `EmptyHint` (`title`, `message`, optional `action`; with `data` it shows only while that
    source is empty, without `data` always).
- **`itemActions`** on `VideoList`, `ChannelList`, `CollectionList`: at most 3 `{label, action}`
  with `item.*` refs, shown in each card's overflow menu. Video refs gain `item.collectionId`
  inside a `collection` source.
- **`Tabs` container**: `kind: tabs`, allowed only as a screen root; each child must be a
  `section` (its title is the tab label); 2–5 children. Selected tab is screen state.
- **`videoScreen`**: `sections` (ordered list of shown ids from player, info, description,
  comments, related; `player` required) and `player` (`defaultSpeed` 0.25–3, `doubleTapSeekSec`
  5–60). New op `set_video_screen` (merge). Settings' default-speed row writes it (as theme does
  since P3); seeding and the 1→2 upgrade copy the setting once.
- **New ops**: `set_video_screen`, `upsert_collection_type`, `remove_collection_type`.
  `set_navigation` keeps merge semantics.
- **Validation codes** for every new rule, plus warnings (§2.2).

### 4.2 `runtime/engine`

- `ScreenController` takes a screen id **and params**; refs resolve before queries are built.
- Per-screen state is held in a registry keyed by (screen id, params). Entries not on any back
  stack, and entries for screens that no longer exist, are **released** (scope cancelled, handles
  closed); they are not kept for the activity's lifetime.
- Item actions and `Button`/`EmptyHint` actions dispatch through the action resolver with
  `item.*` and `screen.param.*` refs.
- `apply` returns `Committed(versionId, experience, warnings)`. Version history: list, and restore a
  version (committed as a new version).

### 4.3 `runtime/ui`

- Renderers for the six components, the Tabs container (tab row + the selected section flattened
  into the same lazy grid), card overflow menus with `itemActions` plus the native "Add to
  collection" entry on video cards.
- The default Library screen passes a Library equivalence test (history, subscriptions,
  collections, click-through) before `feature/library` is deleted.

### 4.4 App shell and native screens

- Shell overflow menu on every top-level screen: Settings, Undo last change, Version history,
  Reset to default. Native Version history screen (list, restore).
- Back-stack destination `DynamicDestination(screenId, params)` for pushed definition screens.
- Native "Add to collection" bottom sheet (pick a collection, or create one) from video cards and
  the video screen.
- Video screen reads `videoScreen` for section order/visibility, default speed and double-tap seek.
  Patching it during playback must not interrupt playback.
- Settings gains the import/export rows and "Clear watch history" (from Library).
- `feature/library` deleted once the replacement passes the Library test.

### 4.5 `data/local` and data

- Feed durations (§2.1). No Room schema change is expected; if one is needed, ship a migration and
  a migration test.

## 5. Rules

The P3 rules (brief §4) still hold: hard module boundaries, D6 (definitions never delete user
data; removing a screen or collection type leaves collections and fields alone), every schema
change with a migration and test, existing toolchain, props pattern, decisions recorded, small
commits on `phase4-custom-screens`, no push or merge, `graphify update .` after code changes.

## 6. Tests required

- `runtime/definition`: 1→2 migration on fixtures (default v1, Demo 1 head, a head with a
  `native.library` navigate); canonical encoding omits defaults and decodes both forms; every new
  validation code and the warning; Tabs-at-root, params/refs, collection types, item actions;
  JSON Schema covers every new component, prop and op and no P5 concept; fuzz/property tests extended
  to the new nodes and ops.
- `runtime/engine`: params resolve into queries and actions; registry releases popped and removed
  screens; apply returns warnings; restore; schema upgrade commits once.
- `runtime/ui` (Robolectric): each new component, Tabs, overflow item actions, render fuzz.
- `core/designsystem`: WCAG AA contrast for generated schemes across seeds, light and dark.
- `data`: duration merge in feed refresh; feed rows read `videos.durationSec`.
- Device: Library equivalence, existing screen tests, Demo 2, video-screen patch during playback,
  1→2 upgrade of the real head.

## 7. Definition of done

- Opening fixes (§2) done, with the before/after duration share from the device.
- Demo 2 works by hand-written patch on the device (§1), including removing the Library tab and
  reaching Settings, Undo and Reset from the shell menu.
- `docs/experience-schema.md` documents schema v2 and the Demo 2 patches verbatim (checked by
  `DocsSyncTest`); both are in the phase report.
- `PROGRESS.md`, `README.md`, `docs/decisions.md` updated; `graphify update .` run.
- **Stop for review before P5.**

## 8. Review record — P3 acceptance (2026-11-15)

- **P3-D1** Reset to default restoring the built-in theme: accepted as is.
- **P3-D2** Missing feed durations: fix at the start of P4 (§2.1).
- **P3-D3** Sections below a paginating list: keep the behaviour; add warnings (§2.2).
- **P3-D4** Seed colour: HCT tonal palettes with a contrast test (§2.3).
- **P3-D5** Required `native.library` tab removed; shell overflow menu instead (§2.4).
- **P3-D6** Canonical JSON without defaults (§2.5).
