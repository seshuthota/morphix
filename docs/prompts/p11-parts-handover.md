# Handover: P11 block 5, parts of a video (written 2026-12-22)

**Status (2026-12-23):** the block is done on `phase10`. The schema, `PROGRESS.md` and `docs/p11-survey.md`
record the outcome. A review on the same day fixed how progress is counted. The phone
checks were done the same day and their results are in `PROGRESS.md`. The plan below stays as it was written.

You are taking over Morphix in this repo, on branch `phase10`. This file is both the plan and the
brief. It was written from the code as of commit `5f1f7d8`. Statements under "What the code does today"
were checked in the code; everything under "Design" is a proposal, so if the code disagrees, trust the
code and say so in your report.

**Start here:** read `AGENTS.md`, this file, `docs/p11-survey.md` (the building blocks) and the top section
of `PROGRESS.md`. Then commit this file as `docs: plan for parts of a video (P11 block 5)` and start step 1.

## What Morphix is

An Android YouTube client the user can morph: feed, interface, screens, behaviour. The core (YouTube through
NewPipe, playback, history, collections) is stable Kotlin. The Assistant writes a typed, validated, undoable
Experience Definition; a runtime interprets it. The Assistant never writes code. Judge every change by how many
different requests it unlocks. The long-term model is small and on the phone, so prefer checks in code,
few steps and short reference text.

Blocks 1 to 4 are done: feed rules, modes and moments, player actions, likes and collections that react.

## Goal of this block

A **part** is a stretch of a video: start, usually an end, and a title. Parts can be shown, saved in a
collection, opened at the right second, and finished on their own.

| Request | Built from |
|---|---|
| Show the video's chapters as a list under the player | new video section `chapters` |
| A button to save this moment, and a screen with my saved moments | part without an end, in a collection |
| Turn this 4-hour course into lessons with progress | the video's chapters added to a collection |
| Tick off recipe steps, exercises, talks of a conference stream | the same |
| When I finish a lesson, play the next one | event `part.finished` + `playNextInCollection` |

This is a general building block, **not a course maker**. An earlier plan became one and the user rejected it.
Do not build course search, outline generation or gap lessons.

## Decisions

The first three were still open when this was written. Ask the user once, before step 2, and use the
recommendation if they have no preference.

1. **What happens at the end of a part?** Recommended: the video just plays on. A workflow can do something
   else ("play the next lesson"). Stopping at every chapter would surprise people.
2. **When is a part done?** Recommended: when 90% of *that part* was really played. Jumping to chapter 5 must
   not finish chapters 1 to 4, and landing near the end of a chapter must not finish it.
3. **Where do saved moments go?** Recommended: a built-in collection "Moments" (`moments`), made at the first
   save, like Liked. The user can pick another collection.

Already settled by the user's earlier choices:
- Resuming at the exact point matters a lot to the user. Opening an unfinished part resumes inside it.
- One card, one Apply. Undo of the layout never deletes user data.
- "Pause watch history" also pauses progress on parts.

## What the code does today

- **Real chapters are never read.** `StreamDetails.chapters` exists and `VideoScreen.kt:186` prefers it, but
  `StreamInfo.toStreamDetails()` (`data/youtube/.../StreamMapping.kt:136`) never fills it. NewPipe v0.27.1 has
  `StreamInfo.getStreamSegments()` (title, start in seconds). So only timestamps typed in the description
  work, and `parseChapters` (`feature/video/.../Chapters.kt:16`) stops after 12.
- **Two `Chapter` types:** `core/model/Models.kt:111` (`title`, `startMs`) and the one in `Chapters.kt`
  (`startSec`, `label`). The kernel cannot reach the second.
- **A collection holds a video once.** `collection_items` has the key (`collectionId`, `videoId`) and
  `item_fields` (`collectionId`, `videoId`, `key`). Room is at version 7 (`MorphixDatabase.kt`).
- **Watched is per video:** joins on `watch_history` in `LocalQueryExecutor.kt` (`collectionSql`,
  `collectionsSql`, `progressExpression`).
- `Action.OpenVideo` and `UiCommand.OpenVideo` already carry `startMs`.
- `MorphixKernel.observePlayback` watches positions and sends `video.finished` and `playback.completed`.

## Traps

Each of these needs a test.

1. **Duplicate list keys crash Compose.** `Components.kt:232` and `:357` use `key = { it.id }`, and
   `QueryRuntime` removes rows with the same `Row.key` (`QueryRuntime.kt:59`). Two chapters of one video share
   `id`. Search for other uses of a video row's `id` as identity as well.
2. **Start 0 means "not given".** `VideoViewModel.load` only honours `requestedStartMs > 0`, and
   `VideoDestination.startMs` defaults to `0L`. Opening the first chapter (0:00) would resume somewhere else.
   Make the start nullable all the way through.
3. **Saved layouts contain `openVideo {videoId: {"ref": "item.id"}}`** and similar `collection.removeItem`
   entries. They must work on parts without a rewrite, so fill in the part in one place (`ActionResolver`),
   not in each layout.
4. **`item.id` must stay the plain video id.** Like, queue, download, share and "Not interested" all use it.
5. **A part does not put its video in the collection.** `firstForVideo`, `containsItem`, `inCollection` on
   video events and `notInAnyCollection` must ignore parts. Otherwise saving a moment changes autoplay, the
   mistake that block 4 avoided for likes.
6. **The queue holds whole videos** and moves on only when a video ends. `collection.shuffle` must skip parts,
   and say so when a collection holds nothing else.
7. **Automatic sponsor skipping** jumps over time that is never played. Count the skipped stretch as watched,
   or a chapter with a long sponsor can never be finished (`PlaybackControllerImpl.kt:341`).
8. **Playback state is a StateFlow** and may skip values. Never assume a tick for each second.
9. **Moments have no end**, so they can never be done. Leave them out of "n of m watched", both in the
   collection rows and in the `CollectionProgress` component.

## Design

### Identity
Each collection item gets an `itemId`: the video id for a whole video, `<videoId>@<startMs>` for a part. The
code makes it; the model and the user never write one. The same start twice in one collection is the same
item and returns `ALREADY_DONE`.

### Storage (Room 7 → 8)
- Rebuild `collection_items` with the key (`collectionId`, `itemId`): keep `videoId`, `position`, `addedAt`; add
  `startMs`, `endMs`, `title`, `doneAt` (all nullable) and `watchedMs` (default 0). Existing rows get
  `itemId = videoId`.
- Rebuild `item_fields` with the key (`collectionId`, `itemId`, `key`).
- New `watched_spans` (`videoId`, `startMs`, `endMs`), overlapping stretches merged on save. It holds what was
  really played, so a chapter saved after it was watched is done at once.
- Update `VERSION`, the exported schema and `ALL_MIGRATIONS`. The migration test must fill a version 7
  database with collections, order and fields, and find them all afterwards.
- Clearing history, or removing one video from it, also clears its `watched_spans`, `watchedMs` and `doneAt`,
  as it does for whole videos now.
- Watch statistics (block 6) will need dates as well. Do not add them here.

### Core API
- `Row.Video` gains `itemId` (default `id`) and `part: Part?` (`startMs`, `endMs?`, `videoTitle`). For a part,
  `title` is the part's title, `durationSec` its length, and `watchState` and progress are its own. Row
  identity is `itemId`.
- New source `chapters {videoId}` (remote, video rows with `part`). `videoId` may be `user.nowPlaying`, a new
  live param. It uses the cached stream details: the user asked for few YouTube requests.
- Actions:
  - `collection.addPart {collectionId?, videoId?, startMs?, endMs?, title?}`. No video or start means what is
    playing, now. No collection means Moments. The default title is the current chapter's, or "At 12:34".
  - `part.markDone {collectionId, itemId, done}` for ticking by hand.
  - `collection.removeItem`, `collection.moveItem` and `item.setField` gain an optional `itemId`.
  - `openVideo` gains an optional `endMs`: if the saved position lies between start and end, resume there;
    otherwise begin at the start.
  - `playNextInCollection` gains an optional `afterItemId`. If the next part follows on in the same video
    (within 2 s), do nothing, so playback has no gap. Otherwise play the next item from its start.
- Events:
  - `part.finished {videoId, itemId, collectionId, collectionType}`: once per pass, when a done part's end is
    crossed or the video is left; one event for each collection that holds the part. `inCollection` and
    `inCollectionOfType` mean that collection here.
  - `collection.changed` also carries `itemId`.
  - Starting playback on `part.finished` is allowed, unlike on `video.finished`, but only
    `playNextInCollection`, and only if the video is still the one playing.

### Definition and screens
- `VideoSection.Chapters`: a list under the player with the current chapter marked, a tick when done, and tap
  to seek. Hidden when the video has fewer than two chapters. Not in the default layout.
- A part's card shows the part's title, then the video's title, and its time range instead of the duration.
- "Save this moment" goes in the video screen's More actions, with an Undo message. A chapter's own menu offers
  "Save to collection". One entry, "Save all chapters", asks for a collection.
- Additions have defaults, so `SCHEMA_VERSION` stays 5, as in block 4. Check that a saved version 5 layout still
  loads.

### Assistant
- Reference text: `chapters`, `collection.addPart` and `part.finished`, in the sources and events scopes.
- `collection.addFromQuery` accepts the `chapters` source and turns each row into an `addPart` action. A
  proposal may hold 80 actions (`MAX_ACTIONS` in `AgentTools.kt`) and a long course can have more chapters. Add them
  as one action (for example `collection.addParts`), or say clearly how many were left out; never cut silently.
- `ProposalGuards` refuses several collections sharing the same videos. Compare `itemId`, so topics built from
  different chapters of one video pass.
- The model never invents times. `startMs` and `endMs` in a proposal must come from a `chapters` read or from the
  user's own words. Add this as a check in code, with a test.
- Limits enforced by tests: prompt plus tool specs under 9,500 characters, `get_capabilities(patch)` under 5,000,
  feed under 2,200, modes under 2,000. Shorten text; do not raise a limit.

## Steps (tests and one commit each)

1. **Real chapters.** Map `streamSegments`, use one `Chapter` type in `core/model`, move `parseChapters` there, and
   lift the cap of 12 (keep 12 chips in the description). Keep chapters in download metadata so they work
   offline. Add the `chapters` section. This step is useful alone.
2. **Storage and identity.** Migration, `itemId` through the DAO, repository and rows, list keys, traps 1, 4 and 5.
   Nothing visible changes.
3. **Saving and opening parts.** Actions, the `chapters` source, `ActionResolver`, traps 2, 3 and 6.
4. **Progress.** `watched_spans`, done, `part.finished`, next part, traps 7, 8 and 9.
5. **Screens.** Part cards, Save this moment, Save all chapters, ticks.
6. **Assistant.** Reference, fill from chapters, checks, and new survey requests (below).
7. **Prove it.** Full live eval, phone check, docs.

If you must stop early, stop after a whole step; each leaves the app working.

## Done when

- These build what they say, with ops **and** actions read by hand, not just the card's summary:
  `ui-chapters` (exists), plus new requests for saved moments with a screen, a course video split into lessons with
  progress, playing the next lesson after finishing one, and one from another field, such as recipe steps.
- Full live eval at least 95 of 98 (last run 97) and false completion 0 of 86. Repeat each failure three times
  before calling it noise.
- On the phone: the chapters list follows playback; the first chapter opens at 0:00 even with a saved position;
  finishing one chapter marks only that one; jumping around marks none; a moment opens at its second; an
  existing collection still has its videos, order and notes after the update; saving a moment does not
  change what "in a collection" means for its video.

## How to work here

**Code**
- `graphify query "<question>"` before searching the code, `graphify update .` after changing it.
- Gradle: two workers at most, only the modules you changed, `./gradlew --stop` at the end. A full run once used
  up the PC's memory.
- `spotlessKotlinCheck` already fails on `ProposalPartsTest.kt`, `RoomDefinitionVersionStoreTest.kt` and
  `ShellMenu.kt`. Format only files you changed, and put back any others `spotlessApply` touches.
- Fix causes, not symptoms. When something keeps failing, measure first.

**Git**
- Commit on `phase10`. Never push: there is no remote and the user has not asked for one.
- `assistant-overhaul.md` and `feedback.temp` are the user's own notes. Never commit, move or edit them.

**Live model** (the default compat key in `.env` is rejected; never print a key)
```
export OPENAI_COMPAT_BASE_URL=https://opencode.ai/zen/go/v1/chat/completions OPENAI_COMPAT_MODEL=deepseek-v4.1-flash
K="$(grep '^OPENCODE_API_KEY=' .env | cut -d= -f2- | tr -d "\"'")"
# some survey requests; report in agent/build/survey.txt
OPENAI_COMPAT_API_KEY="$K" MORPHIX_SURVEY=1 MORPHIX_SURVEY_WORKERS=5 MORPHIX_SURVEY_ONLY='ui-chapters|feat-x' \
  ./gradlew :agent:test --tests '*SurveyTest*' --rerun
# the full eval, about 9 minutes with four workers; report in agent/build/live-eval.txt
OPENAI_COMPAT_API_KEY="$K,$K,$K,$K" MORPHIX_LIVE_EVAL=1 MORPHIX_EVAL_TPM=200000 \
  ./gradlew :agent:test --tests '*LiveEvalTest*' --rerun
```
`MORPHIX_EVAL_ONLY='case name'` repeats one eval case.

**Phone** (vivo I2401 over adb; never start the emulator)
- Follow `AGENTS.md`. If another app is in front, the user is using the phone: wait.
- `svc power stayon true` does nothing on battery, so wake the screen with `KEYCODE_WAKEUP`. Mute with
  `input keyevent 164` and check it: `cmd media_session volume --set 0` did not work.
- **Back up first, and before installing the new database version:** `adb exec-out 'run-as com.morphix tar cf -
  databases files shared_prefs'`, kept outside the repo. An older build cannot open a version 8 database.
- Test workflows can be typed into Settings → Experience debug. Only the current layout and its parent are kept,
  so apply **one** test patch at most, or the user's own layout is lost.
- To restore the database: copy the clean file into the app's `files/`, then in **one** adb command force-stop, delete
  `morphix.db`, `-wal` and `-shm`, move the file in, and force-stop again. The app restarts itself within a second,
  and doing this in separate commands has already corrupted it once. A version 7 backup is upgraded again when the
  app opens, so compare contents, not files.
- Afterwards restore volume and settings, remove test downloads, and tell the user what you played.

**Reporting.** Plain language, results first. Say what was not tested. When done, update
`docs/experience-schema.md`, `PROGRESS.md`, `docs/p11-survey.md` and the status of this file.

## Not in this block

Course building, watch statistics (block 6), channel folders (block 7), parts in the queue, exporting clips,
splitting videos without chapters by their captions, and syncing anything to YouTube.
