# Phase 5 report — Workflows, run log and Demo 3

Status: **implemented, awaiting the device run and review before P6.** Branch `phase5-workflows`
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

## Device verification

Fresh install on an API 35 emulator: seed schema 3 with the default workflow, Room v5 with
`workflow_runs`, and the empty Workflow runs screen.

Pending: the test phone left the network during the P5 device pass. When it is back:

1. install -> verify the real head upgrades 2→3 once, summary "Upgrade to schema 3", and DB 4→5
   keeps user data;
2. create a Course collection with two videos through the sheet; confirm the type picker appears;
3. apply Demo 3 patch 9; finish the first track video with the screen off; confirm the second starts,
   the track progress changes and Workflow runs shows `ran`;
4. re-check Demo 2 and the video-screen patch-during-playback path.
