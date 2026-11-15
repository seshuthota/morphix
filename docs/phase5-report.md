# Phase 5 report — Workflows, run log and Demo 3

Status: **implemented and run on the device; review fixes applied and run on the device (see below).** Branch `phase5-workflows`
from `phase4-custom-screens`, not pushed or merged. Build: `./gradlew lint test assembleDebug`
passes (344 JVM tests, 0 failures).

The detailed record is in `PROGRESS.md`; decisions are in `docs/decisions.md`; the schema reference
and the verbatim Demo 1/2/3 patches are in `docs/experience-schema.md`.

## What changed

- **Behaviour is part of the definition.** Schema v3 adds `workflows`: one event trigger, fixed
  conditions (`inCollectionOfType`, `inCollection`, `fieldEquals`, `watchStateIs`,
  `settingEnabled`) and 1–5 core actions with `event.*` refs. Ops `upsert_workflow` and
  `remove_workflow`; migration 2→3 adds the default autoplay workflow.
- **App-scoped runtime.** `WorkflowRuntime` processes one event at a time, runs during background
  playback, stops at depth 3, blocks self re-triggers in a chain and rate-limits each workflow to one
  run per second. Every attempt is logged as `ran`, `skipped`, `failed` or `blocked` with a short
  reason.
- **Run log.** Room v5 adds `workflow_runs` (newest 200). Settings → Workflows → Workflow runs is a
  native viewer with Clear.
- **Autoplay moved out of the kernel.** `playback.completed` now carries the completed video's first
  collection; the default workflow marks it completed and plays the next collection item when
  `autoplayNext` is on.
- **Typed collections from the sheet.** Add-to-collection can choose a declared type when creating a
  collection, so Demo 3 can create a Course track without an agent.

## Device verification (vivo I2401, Android 16 / API 36)

- Real v2 head (Demo 1 + Demo 2 + slim video screen) upgraded to schema 3 once:
  `Upgraded(fromVersion=2, previousId=9d352b02…, versionId=05f5c437…)`, summary
  "Upgrade to schema 3"; Demo 2 state, video sections and speed were preserved and the default
  autoplay workflow was added. Room migrated from v4 to v5.
- Created a typed Course collection through Add to collection, added two videos, applied Demo 3
  patch 9.
- Finished track videos: both history rows got `completedAt`, the track reads "2 items · 2 watched",
  and the next video started with the screen asleep. The Workflow runs screen showed three `ran`
  entries for `track-autoplay` with the video id, collection id, "2 actions" and depth 0.
- Demo 2's per-track screen and the slim video screen still work.

## Review fixes (schema v4)

Applied after the P5 review; details in `docs/decisions.md`.

- Related-video autoplay restored as a second default workflow (`autoplayRelated`), using the new
  `playRelated` action and `notInAnyCollection` condition. Migration 3 → 4 adds it.
- The workflow loop guard no longer resets when unrelated events arrive; mutually triggering
  workflows also get a `workflow_cycle` validation warning.
- A collection no longer wraps around after its last item; "nothing to play next" is logged as a
  skipped run.
- Exceptions inside a workflow run are logged as `failed` instead of being dropped.

Device run of the review fixes (vivo I2401, 2026-11-15):

- The real schema 3 head upgraded once: `Upgraded(fromVersion=3, previousId=e61a29a5…,
  versionId=4a6fcd30…)`, summary "Upgrade to schema 4". Workflows afterwards: `track-autoplay`
  (kept) and `autoplayRelated` (added). Demo 2 tabs and screens, 3 subscriptions, 5 history rows and
  both collections were unchanged.
- End of a track: the last "Rust Fundamentals" video played to its end and playback stopped. Run
  log: `track-autoplay | skipped | playNextInCollection: end of collection`. The earlier log shows
  the old behaviour, the two track videos restarting each other.
- Related autoplay: with Autoplay next switched on, a video outside every collection ended and a
  related video started by itself. Run log: `autoplayRelated | ran | 1 actions`. The setting was
  switched back off afterwards, as the user had it.
