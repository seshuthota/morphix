# Morphix — Phase 5 progress

Last updated: 2026-11-15
Branch: `phase5-workflows` (from `phase4-custom-screens`; not pushed or merged)

The Phase 4 record is on its branch: `git show phase4-custom-screens:PROGRESS.md`. The short P5
report is `docs/phase5-report.md`.

## Status

Phase 5 (workflows, run log and Demo 3) is implemented in code and awaiting the device run /
review before P6. The definition now describes behaviour: workflows trigger on core events,
evaluate fixed conditions over the user's collections, fields, history and settings, and run core
actions. Autoplay-next is the default workflow, not kernel code. Every attempt is logged in Room and
shown in a native Workflow runs screen.

Build state: `./gradlew lint test assembleDebug` **passes** (344 JVM tests, 0 failures).

## What was built

### `core/api` and `core/model`

- `AppEvent.PlaybackCompleted` carries optional `collectionId` and `collectionType`, filled by the
  kernel from the first collection containing the completed video; the event catalog lists both as
  optional.
- `CollectionRepository.firstForVideo` and a matching DAO join return that collection.
- The kernel's `maybeAutoplay` and its related-video playback are gone. The `autoplayNext`
  preference remains and is read by the default workflow.

### `runtime/definition` — schema v3

- `SCHEMA_VERSION = 3`, `Experience.workflows`.
- `Workflow {id, name, enabled, trigger, conditions, actions}`; conditions are
  `inCollectionOfType`, `inCollection`, `fieldEquals`, `watchStateIs`, `settingEnabled`.
- Validation: ids/names/limits, event names, declared collection types, known setting keys,
  single-type field checks, action args, `event.*` refs against the trigger payload, and a
  `workflow_self_trigger` rule. New codes: `unknown_event`, `unknown_setting`,
  `workflow_self_trigger`, `invalid_workflow`.
- Ops `upsert_workflow`, `remove_workflow`.
- Migration 2→3 adds the default autoplay workflow (an author workflow with the same id wins).
- The default definition contains the autoplay workflow: on completion, when `autoplayNext` is on,
  mark completed and play the next item in the collection; a missing collection skips.
- JSON Schema and canonical encoding cover workflows; `docs/experience-schema.md` has schema v3 and
  every demo patch, checked by `DocsSyncTest`.
- Demo 3 patch “Continue the learning track”.

### `runtime/engine`

- `ActionResolver` accepts `event.*` refs.
- `WorkflowRuntime`, app-scoped: one event at a time, latest definition at event time, conditions
  over core queries/settings, ordered actions, depth ≤3, no self re-trigger in a chain, one run per
  workflow per second, and run records for `ran`/`skipped`/`failed`/`blocked`.
- Missing optional event fields skip a run instead of failing it.
- `WorkflowRunStore` port.
- Tests cover every condition, refs, rejection, depth, self-trigger, rate limit, settings, the
  default workflow and the missing-collection skip.

### `data/local` — Room v5

- `workflow_runs` table and DAO; the store keeps the newest 200.
- `MIGRATION_4_5` creates the table; schema v5 is exported and the migration test applies it.

### App

- `WorkflowRuntime` is started at application scope in `MorphixApplication`, so it runs during
  background playback.
- Settings → Workflows → Workflow runs opens the native log viewer (newest first, clear).
- Add-to-collection can choose a declared collection type for a new collection.
- Settings’ autoplay subtitle now describes collection autoplay.

## Device verification

Fresh install on an API 35 emulator: the seed is schema 3 with the default autoplay workflow, Room
is v5 with `workflow_runs`, and Settings → Workflows → Workflow runs shows the empty state.

Pending: the test phone left the network during the P5 device pass. The steps are:

- install the build -> 2→3 upgrade of the real head, committed once, undoable;
- DB 4→5 migration, log table present, user data unchanged;
- create a Course collection with two videos through the sheet (typed creation);
- apply Demo 3 patch 9, finish a track video with the screen off, confirm the next video starts and
  the run log shows `ran`;
- confirm Demo 2 and the video-screen patch still work.

## Known limits

- Workflow cause is not carried by core events; depth uses the set of events the run’s actions can
  emit plus a one-second window. This is best effort but stable because the kernel emits events
  synchronously during `perform`.
- Autoplay is collection-only now; the old related-video autoplay is removed.
- If a video is in several collections, the completion event names the first by position; membership
  conditions still check all collections.
- Workflows cannot be authored in the UI (patches only, until P6).
- `event.percent` and other non-string fields cannot be passed to an action parameter that is not a
  string; the workflow must compute with literals or use a string parameter.

## Next

Stop for review. P6 adds the agent, tools and natural-language editing over this definition and
workflow surface.
