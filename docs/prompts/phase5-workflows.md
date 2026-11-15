# Agent brief — Phase 5: Workflows, run log and Demo 3 (Morphix)

You are a senior Android engineer working on **Morphix** in
`/home/curious/Documents/hermes-projects/Morphix`. Phases 1–4 are complete and accepted: the app is
a working YouTube client over `MorphixCore` (Contract 1), and Home, Library, tabs, theme, custom
screens and the video screen come from a versioned Experience Definition (Contract 2, schema v2)
rendered by `runtime/ui`.

Status: **written from the P4 acceptance (2026-11-15) and implemented without a separate brief
review**, at the reviewer's request. Branch `phase5-workflows` from `phase4-custom-screens`.

Read first:
- `docs/v2-plan.md` — §3.3 (actions/events), §4.3 (workflows), §4.4 (ops), §6 P5.
- `docs/prompts/phase4-custom-screens.md` — the accepted P4 contract.
- `docs/experience-schema.md`, `docs/decisions.md`, `PROGRESS.md`, `README.md`.

## 1. Objective

Let the definition describe **behaviour**, not only layout: declarative workflows that react to
core events, evaluate fixed conditions over the user's data and run core actions. Workflows are
app-scoped, so they run during background playback. Every run is logged and visible in the app.
Autoplay-next stops being kernel code and becomes the default workflow.

**Demo 3 must work by hand-written patch on the device, with no AI:**
1. create a typed Course collection containing at least two videos (the Add-to-collection sheet
   gains a type picker when the definition declares types);
2. apply a workflow that triggers on `playback.completed`, checks the video is in a Course track,
   marks it completed and plays the next item in that track;
3. finish the first video with the screen off (or let it end there) and confirm the next video
   starts, the track progress updates, and the run log shows the workflow run.

## 2. Opening fixes

None requested from P4. The P4 known limits stay as recorded; P5 only touches
`Add-to-collection` enough to choose a collection type (needed by Demo 3), and uses the logging
surface to make workflow decisions observable.

## 3. Non-goals

- No agent, LLM, chat or natural-language input (P6).
- No arbitrary code, scripting or expression language.
- No workflow editor UI; workflows are created by patches / the debug panel in P5.
- No new libraries.
- No change to how screens render; P5 has no new components.
- No general job scheduler; workflows run only from core events.

## 4. Deliverables

### 4.1 `core/api` and `core/model` — event facts for tracks

- `AppEvent.PlaybackCompleted` gains optional `collectionId` and `collectionType`, filled by the
  kernel from the completed video's first collection (by position). The event catalog payload lists
  both as optional. This is additive; existing events still decode.
- `core/model`: a small `CollectionRef(id, type)` for the kernel/repository query.
- `CollectionRepository` (and DAO) gains a read for the first collection containing a video.
- Remove the kernel's `maybeAutoplay` and the `autoplayNext` setting branch from playback handling.
  The `autoplayNext` preference stays and is read by the default workflow's condition.

### 4.2 `runtime/definition` — schema v3

- `SCHEMA_VERSION = 3`. `Experience.workflows: List<Workflow>`.
  - `Workflow {id, name, enabled (default true), trigger {event}, conditions[], actions[]}`.
  - `conditions` are a sealed set with a `condition` discriminator:
    `inCollectionOfType(type)`, `inCollection(collectionId)`, `fieldEquals(key, value)`,
    `watchStateIs(state)`, `settingEnabled(key)`.
  - `actions` are core `ActionSpec`s whose refs may be `event.*`.
- Limits: 20 workflows, 5 actions each, 10 conditions each.
- Validation:
  - ids/names/limits, unique workflow ids;
  - `trigger.event` exists in the catalog;
  - conditions: `inCollectionOfType.type` names a declared collection type; `settingEnabled.key` is
    one of `backgroundPlayback`, `autoplayNext`, `captionsEnabled`; `inCollection.collectionId` and
    `fieldEquals` values are non-blank; `item.setField`-style field typing uses the same
    single-declared-type rule as P4;
  - every action is a catalog action, with known/required args and valid literals; `event.*` refs
    must name a field of the trigger event's payload; refs are legal only where the action parameter
    is a string (event values resolve to strings);
  - `navigate` in a workflow validates its screen and `params` like a screen action, with event refs
    in params;
  - a workflow whose every action can only re-emit its own trigger is rejected
    (`workflow_self_trigger`).
  - New codes for the above; warnings stay non-blocking.
- Patch ops: `upsert_workflow(workflow)`, `remove_workflow(id)`. Removing a workflow never touches
  user data. Updates are by id.
- Migration 2→3: adds the default autoplay workflow (unique id if taken) and leaves definitions
  otherwise alone. The engine commits the migrated head as a new version (source default, summary
  "Upgrade to schema 3"), so it runs once and can be undone.
- Default definition gains the default autoplay workflow:
  trigger `playback.completed`, condition `settingEnabled("autoplayNext")`, actions
  `history.markCompleted(videoId=event.videoId)` then
  `playNextInCollection(collectionId=event.collectionId)`. If the completed video is not in a
  collection, the run is logged as skipped, not failed.
- JSON Schema covers workflows, conditions, triggers and the new ops, and still contains no P6
  concept.
- Canonical encoding unchanged; `docs/experience-schema.md` and `DocsSyncTest` cover the default
  definition, Demo 1, Demo 2 and Demo 3 patches.

### 4.3 `runtime/engine` — the workflow runtime

- `ActionResolver` accepts `event.*` refs next to `item.*` and `screen.param.*`.
- `WorkflowRuntime`, app-scoped:
  - subscribes to `MorphixCore.events` and processes one event at a time;
  - reads the latest definition after every change; disabled workflows and non-matching triggers are
    ignored;
  - evaluates conditions against the event payload and core queries: collection type/membership,
    item fields, watch state and settings;
  - runs actions through `MorphixCore.perform` in order; a rejection fails that run, later actions
    still do not run;
  - depth: events caused by a run carry depth + 1; processing stops above depth 3;
  - a workflow never re-runs itself within one chain;
  - at most one run per workflow per second (rate-limited events are logged as blocked);
  - every relevant attempt is logged: `ran`, `skipped` (condition or unresolved ref), `failed`
    (action rejection) or `blocked` (depth/self/rate), with the event payload, depth and a short
    reason.
- `WorkflowRunStore` port in `runtime/definition` (plain values), implemented in `data/local`.
- Tests with a fake core: trigger matching, every condition, event refs into actions, action
  rejection, depth cap, self-trigger, rate limit, settings, no-op without a definition.
- Version history/restore already exist and must keep working with workflows in the JSON.
- Single screen-param and per-screen state behaviour is unchanged.

### 4.4 `data/local` — Room v5

- `workflow_runs(id, workflowId, workflowName, trigger, outcome, detail, depth, at)`.
- `MIGRATION_4_5` creates the table; no existing row changes. The store keeps the newest 200 runs.
- Export schema v5 and extend the migration test to apply 4→5.

### 4.5 App shell and native screens

- Start `WorkflowRuntime` at application scope after the kernel and definition engine; it must keep
  running during background playback and with the screen off.
- Settings gets a "Workflows" section with a "Run log" row opening a native **Workflow runs**
  screen: newest first, time, workflow, trigger, outcome, detail; a Clear action. Debug builds also
  keep the Experience debug panel.
- Add-to-collection sheet: when the definition declares collection types, a new collection can pick
  one; the created collection is typed. Existing collections are still selectable.
- Update the Settings autoplay subtitle to say it plays the next item in a collection.
- No UI to author workflows in P5.

### 4.6 Demo 3 patches

Add to `DemoPatches` (and print verbatim in `docs/experience-schema.md`):
1. **Continue the learning track** — remove `autoplayNext` if present and upsert a workflow
   `track-autoplay`: trigger `playback.completed`, condition `inCollectionOfType("course")`,
   actions `history.markCompleted(event.videoId)` and
   `playNextInCollection(event.collectionId)`. It always runs, so the demo does not depend on the
   autoplay setting.

The device run creates a Course collection and adds two videos through the sheet, applies this
patch, seeks the first video near the end, turns the screen off, and verifies the next video starts,
the completion/progress changed, and the run log shows `ran`.

## 5. Rules

The P3/P4 rules still hold: hard module boundaries, D6 (workflows never delete user data), every
schema change with a migration and test, existing toolchain, props pattern, decisions recorded,
small commits on `phase5-workflows`, no push or merge, `graphify update .` after code changes.

Performance: condition queries use at most the catalog's local limits (500); the runtime must not
run a query per workflow when no workflow matches the event.

## 6. Tests required

- `runtime/definition`: v3 model and migration 2→3 (default head and a head with a taken workflow
  id); every workflow validation code; canonical encode/decode; workflow actions and event refs in
  the JSON Schema; fuzz/property tests extended to workflows and ops; docs sync.
- `runtime/engine`: every condition, action refs, action rejection, depth 3 cap + stop, self-trigger
  block, one-per-second block, settings, disabled workflow, run records for each outcome, and no
  query work for non-matching triggers.
- `data/local`: run insert/prune/order, Room 4→5 migration.
- App: Add-to-collection typed creation, log viewer empty/content.
- Device: Demo 3 with the screen off, track progress, run log, 2→3 upgrade of the real head,
  video-screen patch still does not interrupt playback, and the P4 Demo 2 still applies.

## 7. Definition of done

- Demo 3 works by hand-written patch on the device (§1), including the screen-off playback and the
  run log entry.
- The real head upgrades 2→3 once and is undoable.
- `docs/experience-schema.md` documents schema v3 and every demo patch verbatim (checked by
  `DocsSyncTest`); `docs/phase5-report.md`, `PROGRESS.md`, `README.md`, `docs/decisions.md` and
  `graphify update .` are current.
- `./gradlew lint test assembleDebug` passes.
- **Stop for review before P6.**

## 8. Semantics recorded in the brief

| Event | Fields usable as `event.*` |
|---|---|
| `playback.started` | `videoId`, `title` |
| `playback.paused` | `videoId` |
| `playback.progress` | `videoId`, `percent` |
| `playback.completed` | `videoId`, `collectionId`?, `collectionType`? |
| `collection.changed` | `collectionId`, `change` |
| `item.fieldChanged` | `collectionId`, `videoId`, `key`, `value` |
| `subscription.changed` | `channelId`, `subscribed` |
| `feed.refreshed` | `itemCount` |
| `screen.opened` | `screenId` |

- Conditions that need a video (collection membership, fields, watch state) are false when the
  event carries no `videoId`; the run is logged as skipped.
- `fieldEquals` checks the video's item fields in its collection(s); `watchStateIs` reads history.
- `settingEnabled` reads the app preferences, not definition props.
- Workflow navigation actions are allowed but, like all navigation, are dropped while the app is
  backgrounded.
