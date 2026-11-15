# Morphix — progress

Last updated: 2026-11-15
Branch: `phase6-agent` (from `master`, which now holds P1–P5 and the P5 review fixes; nothing pushed)

## Phase 6, part A — agent against a scripted model (in progress, part A done)

- New `agent` module: `ChatModel`, five tools, the agent loop (cap of 6 steps, errors fed back),
  `PatchDescriber`, `ScriptedChatModel` and the eval harness.
- App: "Assistant" in the shell menu opens a sheet with the conversation, example chips and change
  cards (Apply / Discard). Applied changes are stored with source `agent` and the request text.
- Tests: 13 in `agent` (tools, loop, 24 eval cases against the scripted model) and 4 for the
  assistant view model. `./gradlew lint test assembleDebug` passes.
- Device (vivo I2401): opened the sheet from Home, typed "I want bigger cards", got a change card,
  tapped Apply (version `b5d6225b`, source `agent`), then Undo from the menu restored `4a6fcd30`.
- Not done: a real model, provider profiles and keys, the 60-case suite, `perform_actions`
  (see `docs/prompts/phase6-agent.md`, part B).

The Phase 5 record follows.

## Status

Phase 5 (workflows, run log and Demo 3) is implemented and **awaiting review before P6**. The definition now describes behaviour: workflows trigger on core events,
evaluate fixed conditions over the user's collections, fields, history and settings, and run core
actions. Autoplay-next is the default workflow, not kernel code. Every attempt is logged in Room and
shown in a native Workflow runs screen.

Build state: `./gradlew lint test assembleDebug` **passes** (356 JVM tests, 0 failures, after the review fixes).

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

## Device verification (vivo I2401, Android 16 / API 36)

- **2→3 upgrade of the real head.** The stored schema-2 head (`9d352b02…`, Demo 1 + Demo 2 + slim
  video screen, speed 1.5) loaded as `Upgraded(fromVersion=2, previousId=9d352b02…,
  versionId=05f5c437…)`. The new head is schema 3, source `default`, summary "Upgrade to schema 3";
  it kept the Demo 2 tabs and screens, the slim video sections and speed, and added the default
  `autoplayNext` workflow. Room is v5 and `workflow_runs` exists.
- **Fresh install also seeds schema 3 / Room v5** (checked on an API 35 emulator); Workflow runs
  showed the empty state.
- **Demo 3 by hand.** Created a typed Course collection "Rust Fundamentals" through Add to
  collection (type picker), added two videos, and applied patch 9. The patch removed
  `autoplayNext` and installed `track-autoplay`.
- **Completion, progress and next video.** Both track videos got `completedAt`; the track shows
  "2 items · 2 watched"; finishing the first started the second with the screen asleep
  (`mWakefulness=Asleep` while playback continued). Workflow runs showed three `ran` entries for
  `track-autoplay`, e.g. `videoId=vLAegkGGWrM, collectionId=89279405…; 2 actions`, depth 0.
- **P4 still works.** Demo 2's Learn screen opened the Course track through the `collectionId`
  param, progress updated, and the slim video screen still showed only player/info/description.

## Review fixes after P5 (schema v4)

- `playRelated` action, `notInAnyCollection` condition and the `autoplayRelated` default workflow
  restore related-video autoplay for videos outside every collection; migration 3 → 4 adds it.
- `nextVideoId` no longer wraps around; `playNextInCollection` and `playRelated` reject with
  `no_next` when there is nothing to play, and the runtime logs that as a skipped run.
- The workflow loop guard keeps one expectation per event name and is not reset by unrelated
  events; `workflow_cycle` is a validation warning for workflows that can trigger each other.
- Exceptions inside a workflow run are logged as `failed`.
- Run on the device on 2026-11-15: the 3 → 4 upgrade of the real head, a track stopping after its
  last video, and related autoplay. Details in `docs/phase5-report.md`.

## Known limits

- Workflow cause is not carried by core events; a chain is tracked by the event names a run's
  actions can emit plus a five-second window. A user action that emits one of those names inside the
  window is treated as part of the chain and may be logged `blocked`.
- If a video is in several collections, the completion event names the first by position; membership
  conditions still check all collections.
- Workflows cannot be authored in the UI (patches only, until P6).
- `event.percent` and other non-string fields cannot be passed to an action parameter that is not a
  string; the workflow must compute with literals or use a string parameter.

## Next

Stop for review. P6 adds the agent, tools and natural-language editing over this definition and
workflow surface.
