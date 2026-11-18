# Flow → Morphix: what to borrow (2026-11-18)

Flow (`io.github.aedev.flow`, at `~/Documents/hermes-projects/YT_experiments/Flow`) is a mature
Android YouTube/music client: Compose + Hilt + Media3, a native InnerTube client with a NewPipe
fallback, downloads, casting, lyrics, sync and an on-device recommender. Morphix is deliberately
different: one JSON Experience Definition drives screens/theme/workflows, capabilities live behind
`core/api`, and an agent edits the definition. This report keeps that difference: it borrows
**patterns and product ideas**, not Flow's architecture or code.

Method: four parallel read-only deep dives (playback/media, data/offline/integrations,
personalization/UX, engineering practices), each starting from `graphify` and reading the cited
sources. Paths below are Flow evidence; each item says where it would live in Morphix, a size
(S/M/L) and the main risk. Both projects are GPL-3; any code copied would need a license/attribution
review, so the default is to reimplement the idea.

A second opinion was requested from Claude Code (2.1.327, `claude-opus-5-5`) reading the same repos;
its review is recorded verbatim in `docs/flow-claude-review.md`. It agrees with the deep dives on
the biggest gaps and sharpens two things: **playback failure naming/recovery caps** come before new
surfaces, and **downloads should use Media3's `DownloadManager` on a shared `SimpleCache`**, not
Flow's hand-written range/remux pipeline. The order in §5 reflects both.

## Executive summary — the best ideas

1. **Make the seek bar carry more of the video's structure.** Morphix already cuts chapter gaps;
   the missing parts are a scrub read-out that names the chapter and Flow's "back a little restarts
   this chapter, earlier goes to the previous one" rule.
2. **Persist the playback queue and use explicit resume thresholds.** The queue is in RAM today, so
   Up next dies with the process; Flow's thresholds (skip < 0.5 s, restart past 98 %/1.5 s from the
   end, 4 h fallback) are small and testable.
3. **A sleep timer with three modes** (countdown, end of media, close app), as a singleton with a
   `StateFlow`, not a Compose-held object.
4. **Audio-only as a mode** that disables video tracks and switches the wake mode, plus a
   "keep playing after task swipe" preference. This is what makes Morphix usable for background
   listening without becoming a music app.
5. **Downloads as a first-class subsystem**: Room rows are the queue, one unique WorkManager job is
   the engine, the request is resolved only when a slot is free, transfers resume by byte block, and
   playback checks a local copy before any network call.
6. **Read-only SponsorBlock and DeArrow** as the cheapest community integrations: small HTTP
   clients, pure policy objects, opt-in, with the same skip/mute policy expressed in the player.
7. **Per-channel subscription refresh with TTLs**, plus a bucketed feed cache with expiry. Morphix's
   refresh is all-or-nothing and gets slower as subscriptions grow.
8. **Post-rank policy stages** over the existing For you ranker: lane quotas, channel spacing,
   comfort-duration demotion, seeded exploration. Pure functions, unit-tested, no ML.
9. **"Why this" origins on feed cards** and a single "Your taste" screen with a visible, reversible
   hidden-content list and a pause-learning switch.
10. **Engineering gates**: Spotless/ktlint with a ratchet, CI jobs, Robolectric-hosted Compose tests,
    eval regression floors, a baseline profile + startup benchmark, and a device-state script for
    the ADB workflow.

## 1. Playback and media

### Adopt now (small, visible)

- **Scrub read-out and chapter-skip rule** — the bar already cuts chapter gaps; show the chapter
  name with the time while scrubbing, and use `chapterSkipTarget` (restart the current chapter if
  more than 3 s in, else go to the previous one) for a previous-chapter control. Flow:
  `ui/components/shared/MediaSeekTrackDrawing.kt`, `ui/components/videoplayer/controls/ScrubInfo.kt`,
  `ui/components/videoplayer/gesture/ChapterSkip.kt`. Morphix: `feature/video/PlayerSection.kt`.
  **S.** No new data.
- **Chapter sheet highlight policy** — a tapped chapter highlights immediately and holds the
  highlight until the seek lands, so the previous chapter never flashes. Flow:
  `ui/components/videoplayer/sheet/ChapterHighlightPolicy.kt`. Morphix: `feature/video`. **S.**
- **Sleep timer** — countdown, "pause at end of media", "close app"; one owner, observable state.
  Flow: `player/SleepTimerManager.kt`, `player/PlaybackShutdown.kt`. Morphix: `media/` + a player
  sheet. **S.**
- **Persisted queue** — ids/index/title only, written when there are two or more items, debounced.
  Flow: `data/video/VideoQueueStore.kt`. Morphix: `media/PlaybackQueue.kt` (it is a `StateFlow`
  today). **S.**
- **Resume policy** — explicit thresholds and event-driven saves (pause/transition/destroy), no
  polling timer. Flow: `player/PlaybackResumePolicy.kt`, `player/MusicResumeTracker.kt`. Morphix
  already resumes at the exact spot; adopt the constants and the no-timer rule. **S.**
- **Audio-only mode + wake mode** — entering audio-only disables video tracks, uses
  `WAKE_MODE_NETWORK` for streaming and `LOCAL` for a file, survives queue advances, and restores
  video only when a surface exists. Flow: `player/AudioOnlyMode.kt`,
  `EnhancedPlayerManager.kt:3636-3686`. Morphix: `media`. **S.**
- **Keep playing after task swipe** preference, with `onTaskRemoved` deliberately not stopping a
  live session. Flow: `service/Media3MusicService.kt:1514-1540`. Morphix: `media` + Settings. **S.**
- **Lock mode and immersive policy** — a touch shield with only an unlock affordance, a thin locked
  seek bar, and immersive landscape for compact windows. Flow:
  `ui/components/videoplayer/controls/LockModeTouchShield.kt`,
  `ui/components/videoplayer/PlayerImmersivePolicy.kt`. Morphix: `feature/video`. **S/M.**
- **Player settings as pages** (Video/Playback/Audio/Captions/Overlay/Display) instead of one
  growing dialog. Flow: `ui/components/videoplayer/settings/PlayerSettingsSheet.kt`. **S/M.**
- **Tap detector made for a player** — tap-up before the double-tap timeout, an edge strip reserved
  for system Back, repeated side-taps accumulating a seek, long-press speed boost. Flow:
  `ui/components/videoplayer/gesture/PlayerTapGestures.kt`, `DoubleTapSeekZones.kt`. Morphix uses
  `detectTapGestures`, so taps feel ~300 ms late. **M.**

### Reliability (adopt with care)

- **Stream cache** — `SimpleCache`/`CacheDataSource`, per-video keys, size caps, "clear this video".
  Flow: `player/cache/PlayerCacheManager.kt`. Morphix: `media`. **M.** Every replay currently
  re-downloads.
- **Retry below the player** — `DataSource` wrappers that re-open a refused 403 or unreachable host
  before ExoPlayer sees a fatal error, and one in-place decoder re-prepare. Flow:
  `player/datasource/RefusedStreamRetryDataSource.kt`, `player/error/VideoDecoderRecoveryPolicy.kt`.
  **M.** Needs a re-resolve callback from `data/youtube`.
- **Playability verdict** — distinguish "gone" from "blocked/rate-limited/retryable" so a dead id is
  not re-fetched. Flow: `player/stream/PlayabilityVerdict.kt`. Morphix: `data/youtube/ErrorMapping`.
  **S/M.**
- **In-flight request coalescer** — one shared `Deferred` per key, cancelled when the last waiter
  leaves. Flow: `player/stream/InFlightRequestCoalescer.kt`. Morphix: `core/kernel` utility. **S.**
- **Preload the next item** and prefetch extraction on tap. Flow:
  `player/preload/GaplessPreloadController.kt`, `player/stream/PlaybackPrefetcher.kt`. **M/L**; the
  cancellation/stale-target rules are the whole feature.
- **Stats for nerds and a diagnostics ring buffer** with "Copy logs". Flow:
  `player/stats/PlayerStatsReader.kt`, `player/error/PlayerDiagnostics.kt`. Morphix: `media` +
  player overlay/debug. **S.** High support value given extractor churn.
- **Loudness normalization** from YouTube's `loudnessDb`, keyed per media id, and
  `setSkipSilenceEnabled` instead of a custom processor. Flow: `player/audio/LoudnessGain.kt`. **S.**

### Bigger, only against a stated need

- Storyboard scrub previews and the "most replayed" heatmap need raw InnerTube data that NewPipe
  does not expose (`player/stream/StoryboardSpec.kt`,
  `innertube/models/response/VideoHeatmap.kt`). A thumbnail-only preview is the cheap fallback.
- DLNA casting without Google Play Services: SSDP discovery + SOAP + a local HTTP proxy
  (`player/dlna/`). **L**; only for TV output without GMS.
- Ambient mode via a 32×18 `PixelCopy` pipeline, not per-frame Compose animation
  (`ui/components/videoplayer/ambient/`). **M.**
- Shorts as a 3-slot player pool (`player/shorts/`). Copy the slot-ownership rules; prefer one
  player + a preloaded next item for battery/audio-focus reasons.

## 2. Data, offline and integrations

### Downloads

The only adoption that changes Morphix's product category. **Use the platform first:** Media3's
`DownloadManager`/`DownloadService` on a shared `SimpleCache` already gives resumable, adaptive
downloads. Flow's own `RangeDownloader`/`Mp4Remuxer`/tag writer is a 20-file correctness surface to
avoid; borrow its *queue and validation behaviour*, not its transfer code.

The behavioural reference:

1. **Room rows are the queue; one unique WorkManager job drains it.** Every request is a row; the
   worker is unique, persisted, foreground `dataSync`, and `requeueInterrupted()` on start. A pure
   plan function decides start/stop from status and a 1–5 concurrency limit. Flow:
   `data/video/downloader/work/DownloadQueue.kt`, `DownloadQueueWorker.kt`. **M.**
2. **Resolve streams only when a slot is free.** Store the `DownloadRequest` (quality/codec/itags/
   tracks/subtitles) in the row and resolve at run time, so a queued URL cannot expire. Flow:
   `data/video/downloader/request/DownloadRequest.kt`, `work/DownloadRunner.kt`. **S/M** — the most
   important design decision.
3. **Resume by byte block**, with a persisted block map keyed by role/itag/size and atomic
   temp+rename writes. Flow: `transfer/RangeDownloader.kt`, `TransferState.kt`. **S.**
4. **Validate before complete** — mux audio+video, then open with `MediaExtractor` and require the
   expected tracks and a duration within 5 s/5 %. Flow: `work/DownloadValidator.kt`, `StallLimit.kt`.
   **M**; the validator and stall detector are worth porting first.
5. **Local copy wins before any network call**, including captions downloaded beside the video and
   offline SponsorBlock segments. Flow: `player/stream/PlaybackLoadResolver.kt`,
   `data/video/OfflineSubtitleStore.kt`. **S/M.**
6. **Download collections are first-class** and own the files they created
   (`download_collections` / `download_collection_items`, per-item WANTED/EXCLUDED). Flow:
   `data/local/entity/DownloadCollectionEntity.kt`. Morphix: `data/local` schema + `data/downloads`.
   **M.**
7. **Pure format/quality policy** (codec priority differs from playback; AAC-only audio for MP4;
   labels from resolution+codec+fps+HDR). Flow: `data/video/DownloadStreamPolicy.kt`. **S.**

Storage/recovery (reinstall scans, SAF trees, tombstones) is **M/L** and should come after the queue
works. Avoid `MANAGE_EXTERNAL_STORAGE`; SAF-only is the safer path. For the download engine itself,
use Media3 `DownloadManager`/`DownloadService` on the shared `SimpleCache` (Slice 2) and keep
Flow's queue policy, stall detector and validator as the behavioural reference.

### Feeds, subscriptions, history

- **Per-channel refresh TTL planner** (30 min), RSS first, channel tabs only for the rest,
  progressive emission under one refresh lock. Flow:
  `data/subscriptions/SubscriptionRefreshPlanner.kt`, `SubscriptionFeedRepository.kt`. Morphix:
  `data/local` feed refresh. **M.**
- **A periodic subscription worker** sharing the same repository/lock, with backoff and 10-channel
  chunks. Flow: `notification/SubscriptionCheckWorker.kt`. **S.**
- **Bucketed feed cache with `expiresAt` and caps** (`home_feed_cache`). Flow:
  `data/local/HomeFeedCacheRepository.kt`. Morphix already has `fetchedAt`; add expiry. **S.**
- **History keyset paging** (`timestamp < before OR (timestamp = before AND id > last)`) to avoid a
  whole-table `CursorWindow`; plus text search, filters, year filter and a pause-history switch.
  Flow: `data/local/dao/WatchHistoryDao.kt`, `ui/screens/history/HistoryViewModel.kt`. Morphix:
  `data/local` + the History definition screen. **S/M.**
- **A visible pause-learning / pause-history gate** consulted by every writer. Flow:
  `PrivacyGate` + `isLearningPaused()`. **S/M.**

### Integrations

- **SponsorBlock**: `sponsor.ajay.app/api/skipSegments` with 4-char SHA-256 prefixes, per-category
  skip/mute, seek-bar colouring, offline segments on the download row; submission separate and
  opt-in. Flow: `data/repository/SponsorBlockRepository.kt`,
  `player/sponsorblock/SponsorBlockHandler.kt`. **M.** Third-party privacy/ToS disclosure required.
- **DeArrow** (community titles/thumbnails): one GET, negative results cached, 1 h LRU, bounded
  fan-out. Flow: `data/repository/DeArrowRepository.kt`. **S.** Needs an off switch and attribution.
- **Return YouTube Dislike**: one optional GET, never blocks first frame. **S.**
- **Lyrics**: start with LRCLIB only; Flow's 12-provider chain (`data/lyrics/`) carries legal and
  breakage risk. **M.**
- **Backup/import breadth**: Flow imports NewPipe (including history SQLite), LibreTube, FreeTube,
  Takeout, CSVs, playlists (`data/backup/ImportSource.kt`). Morphix has NewPipe + Takeout; add
  LibreTube/FreeTube history next, cap sizes and error counts. **S per format.**
- **Local media via MediaStore + ContentObserver + generation checks**
  (`data/localmedia/`). **L** and needs a new `localMedia` capability + `isLocal` history rows.
- **Sync**: do file export/import first. Flow's `sync/` (LAN/QR, SAS, HLC CRDT) is a sensible
  reference if sync ever becomes a requirement; `sync2/` is a product of its own. **L.**

### Small shared utilities

- Coalescer (above), `PlayabilityVerdict`, and Room patterns: `@Upsert` over `REPLACE` where FKs
  cascade, `ABORT` on unique file paths, composed `@Transaction` reads, keyset paging.

## 3. Personalization and UX

FlowNeuroEngine is **not ML**: it is a deterministic vector-space ranker with heuristic factors and
seeded jitter (`data/recommendation/`). That validates Morphix's on-device approach; copy structure,
not the constants.

- **Lane quotas, then policy stages.** Compose Home from quota'd lanes (subscriptions 35–40 %,
  related 25–30 %, discovery 25 %, channel-memory rest), round-robin with a channel gap, then demote
  (never drop) poor fits by comfort duration and low-effort titles. Flow:
  `data/recommendation/feed/` + `HomeFeedLogicTest`. Morphix: `core/kernel` `ForYouRanker`/`mix()`.
  **M.**
- **Seen/impression memory** gated by ≥50 % visible for 1 s, with decay and caps, so a refresh does
  not repeat cards. **S/M.**
- **Two-strength negative feedback** (explicit hides everywhere vs inferred suppression only where
  the app chose the card), escalating repeated channel rejections, with a reversible hidden list.
  Morphix has Not interested/hide channel; add topic-level and an undo page. **M.**
- **"More like this"** as a positive item action that injects a related chain after the current item.
  Flow: `FeedExclusions`/`LIKED`. Morphix: new `recommendations.moreLikeThis` action + ranker input.
  **S.**
- **A feed invalidation bus** that strips a blocked/Not-interested id from cached query results
  immediately, then refetches. **S.**
- **Card origins / "Why this"** — every card knows whether it came from a subscription, a related
  seed (with title), a search query or a frequent channel. Morphix's `Scored.origin` already
  exists; surface it. **S.**
- **Interest chips as declarative descriptors** `{kind, args, ttl}` rendered by one component, with
  stable names/keys and a 24 h recompute rule. This is a natural definition component. **M.**
- **One "Your taste" screen**: taste shape, interests with evidence labels, channel strengths,
  engine counts, last generated queries; hidden content in one reversible list; reset/export; a
  pause-learning switch with remaining time. Morphix's Settings → For you is a hard-coded slice of
  this. **S/M.**
- **A local monthly ledger + recap** only on demand, opt-in, nothing during pause, per-month
  deletion. **L.**
- **An offline replay harness with regression floors** (NDCG, ILD, group coverage, seen-repeat,
  fixed seed) so ranker changes are measured. Flow: `data/recommendation/eval/NeuroBenchmarkTest.kt`.
  Morphix: `agent` eval is the model analogue; add a ranker replay test. **S/M.**
- **Cold start** with starter queries/topics, capped imported-history weight, gentle exploration,
  and a decaying onboarding boost. **M.**
- **Search**: recent searches above suggestions, prefix-first, fill-in-place, voice via
  `RecognizerIntent`, and watched/unwatched filter chips. **S.** Morphix has suggestions and recent
  searches separately.
- **Fresh content never jumps the list** — Morphix already has the "New videos" pill; Flow's
  load-more rule (hold <4 cards; only an answered-empty response ends the feed) is the remaining
  idea. **S.**

Avoid: the "Neuro" ML framing and tuned constants, rank-time tokenization/IDF over hundreds of
candidates, persona labels, co-watch neighbour graphs, generated-query discovery by default, and
permanent not-interested marks without a review path. Also seed any jitter so a feed is replayable.

## 4. Engineering and quality

- **Spotless + ktlint with `ratchetFrom`**, LF `.gitattributes`, `.editorconfig`. Flow:
  root `build.gradle.kts`. Morphix: root build. **S.** No mass reformat; only touched files must
  pass. (Morphix currently has no formatter.)
- **CI as four jobs** (checks, tests, lint, build) with a CI-only `gradle.properties`, timeouts,
  `concurrency` cancellation, and `compile*AndroidTestKotlin` in the test job. Flow:
  `.github/workflows/build.yml`. Morphix has no `.github`. **M.**
- **Robolectric-hosted Compose tests** for components/screens, so composition/semantics run on the
  JVM instead of an emulator. Flow: `app/src/test/.../PlayerSettingsSheetTest.kt` (+ 25 more). **M.**
- **Characterization harnesses** with real `StateFlow`s and small fixtures instead of mocking the
  world. Flow: `VideoPlayerViewModelHarness.kt`, `PlayerTestFixtures.kt`. **M.**
- **Eval/benchmark floors in the build**, not only a checked-in report. Flow:
  `NeuroBenchmarkTest.kt`, `NeuroRankCostBenchmarkTest.kt`. Morphix: live eval + a ranker replay.
  **S.**
- **Deterministic fuzzing without a dependency** (`-Dflow.fuzz.cases/seed`, prints the failing
  seed). Flow: `sync2/Fuzz.kt`. Morphix: fuzz the definition validator and patch codec. **S.**
- **Golden vectors** for the definition/patch codec (Flow's sync fixtures; Morphix's `DocsSyncTest`
  is the same idea). **S.**
- **Baseline profile + macrobenchmarks** in a `:benchmark` module, with named trace sections and a
  separate startup journey; ship `profileinstaller`. Flow: `benchmark/`,
  `utils/AsyncTrace.kt`. Morphix: new `:benchmark`. **M.** Measure before/after; do not commit a
  50k-line profile.
- **Cadence contracts** written down: 1 Hz player state, a 250 ms tick only with a live consumer,
  per-frame values read in draw phase, `WhileSubscribed(5_000)`, one fetch per cause. **S/M.**
- **Bounded shared pools** for network I/O and media retrieval, injected rather than global. Flow:
  `utils/PerformanceDispatcher.kt`. **S.**
- **Diagnostics ring buffer + copy**, release identity/flavors, nightly-notes validation,
  Dependabot/CodeQL with documented exclusions, and a translation format-string test. **S each.**
- **A device-state script** that tars/restores `shared_prefs` before destructive device tests — a
  mechanical version of Morphix's AGENTS.md "leave the user's settings alone" rule. Flow:
  `scripts/device_state.sh`. **S.**
- **Accessibility/RTL**: Flow documents the rationale but has no automated a11y checks. Morphix can
  go further with semantics assertions in the Robolectric Compose tests and an RTL qualifier run.
  **S/M.**

Do not copy: Flow's single-module monolith and unenforced file-size budgets; `abortOnError = false`
lint; blanket R8 keeps with `-dontobfuscate`; the 5,994-line `PlayerPreferences`, `getInstance()`
service locators, per-profile databases, or two player owners. Morphix's 17 modules and single
Hilt-injected player are the better base.

## 5. Suggested order for Morphix

**Slice 1 — `flow-inspired` (done):** persisted queue, chapter controls, countdown sleep timer,
Spotless/ktlint ratchet and CI.

**Slice 2 — playback resilience (done):** named playback failures with capped recovery (Flow's
`ResolvedPlayback`/`StreamDenialRecovery`: 3 tries, 1.5 s debounce), one shared `SimpleCache` owner
with per-video keys, an in-flight request coalescer, and a diagnostics ring buffer. Claude Code
ranks this above new surfaces, and the cache must exist before downloads.

**Slice 3 — listening modes (done):** end-of-video sleep mode, audio-only as a mode with a Playback
sub-page, and network wake mode. The close-app timer, background/PiP policy and PiP actions remain.

**Slice 4 — personalization and history (P7, in progress):** "Why this" origins, immediate removal of
dismissed rows, pause-learning/history gate, a definition-driven "Your taste" tab, history search,
per-channel subscription refresh TTL. Keyset paging and date grouping are deferred with reasons.

**Slice 5 — offline and breadth:** Media3 `DownloadManager` downloads on a dedicated permanent cache
with resolve-at-attempt URLs (queue/validation/resume *behaviour* from Flow, not its transfer code),
read-only SponsorBlock/DeArrow, Assistant actions for the player features, and a device-state script.
Local media and the baseline profile are deferred with reasons.

**Later / only with a requirement:** sync/export, casting, Shorts pool, lyrics, ambient mode.
**Never:** a second InnerTube extraction stack, the sync2 protocol, or tuned Neuro constants.

## 6. What the slices contain

`flow-inspired` starts from `master` (it does not depend on the unreviewed P6 work). Commits:
`bad8872` queue, `72c8170` chapter scrub, `d8a7909` ktlint/CI, `0a4b6c7` countdown sleep, `1cfb086`
previous chapter, `6c4a315` failure naming/recovery, `5a8bbe5` coalescer, `a261477` stream cache,
`012a924` diagnostics, `db14b3b` settings scroll, `fb7ff65` end-of-video sleep, `9347db1` audio-only/wake mode, `abc705b` Playback settings page, `53545b5`
why-this origins, `6749b22` pause history/learning, `7b6d292` ranker replay (plus docs commits).

Slice 1, done:

1. **Persisted playback queue** (`media` `QueueStore` + app `PrefsQueueStore`): two or more queued
   videos survive process death; fewer are deliberately not kept. Tests cover load/save, clearing,
   single items and corrupt storage.
2. **Chapter controls** (`feature/video`): the seek bar already cut chapter gaps; the scrub label now
   reads "time · chapter", and holding the fullscreen back-10 button jumps to the start of the
   current chapter (or the previous one when within 3 s), backed by pure helpers and tests.
3. **Countdown sleep timer** (`media` `SleepTimer` + player settings): app-scoped, pauses whatever
   is playing at zero, and shows the remaining time. Tests drive it with a test scope.
4. **Engineering gate** (root build): Spotless + ktlint 1.8 with `ratchetFrom("master")`, an
   `.editorconfig`, LF `.gitattributes`, and a GitHub Actions job that runs `spotlessCheck`, `test`
   and `assembleDebug`.

Slice 2, done:

1. **Named playback failures with capped recovery.** `PlaybackFailure` (extraction, network,
   refused, format, decoder, no streams, unknown) backs `PlaybackInfo.failure`; a refused or dropped
   stream is re-resolved up to three times with a 1.5 s pause, while format/decoder failures stop at
   once. A ready state, a new video or a manual play resets the count.
2. **One shared stream cache.** A 256 MB `SimpleCache` behind `CacheDataSource`, keyed by video id +
   itag so a refreshed signed URL hits the same entry; if it cannot open, playback falls back to the
   network. The playback service uses it for every item.
3. **One extraction per video in flight.** `InFlightCoalescer` shares a running `streamDetails` call,
   which also covers related videos; a cancelled caller does not cancel the result for others.
4. **A playback diagnostics log.** The last 40 failures (kind, video id, technical detail, no
   titles) with a **Copy log** button on the player's error card.
5. **A scrolling player settings sheet**, so the fifth row (sleep timer) is reachable.

Verified: `./gradlew spotlessCheck test assembleDebug` passes; on the API 35 emulator the settings
sheet scrolls, the Sleep timer offers 5–60 minutes and shows the countdown (4:55). Not verified on a
device: a cache hit, the recovery retries, and the Copy log button (no failure was triggered).

Slice 3, done:

1. **End-of-video sleep mode.** The sleep timer has Off / Countdown / EndOfItem; the kernel checks
   the mode in the completion handler and skips the queue, autoplay workflows and completion event,
   then clears the mode. Tests cover arming/consuming and a queued video staying queued.
2. **Audio-only as a mode.** `PlaybackInfo.audioOnly`, `setAudioOnly` re-resolves at the same
   position, the mode survives the next video until video is turned back on, and an "Audio only"
   pill marks the black player. The service now uses `WAKE_MODE_NETWORK` for screen-off streaming.
3. **A Playback settings page.** Loop video, Audio only and the sleep timer moved off the main page;
   the sheet is height-capped and scrolls. The sleep page offers Off, End of this video and 5–60
   minutes. Verified on the API 35 emulator: the rows are reachable and Audio only gives a black
   video with the pill.

4. **Close-app sleep mode** (`08ea81a`). A countdown can stop playback and finish the task; the
   activity collects `SleepTimer.closeRequests`. The sleep page offers 15, 30 and 60 minutes.
5. **Picture-in-picture policy and actions** (`08ea81a`). Auto-enter is a setting (on by default),
   and the window has back-10-seconds and play/pause actions through a Hilt receiver.

Verified: `spotlessCheck test assembleDebug` passes; the timer test covers the stop and request.
Not replayed on a device.

Slice 4, in progress:

1. **Why this.** Every For you card carries a short reason: from your subscriptions, from a channel
   you watch, trending, or "Because you watched <seed>". The ranker keeps its scored origin/seed;
   rows carry the reason and every card style renders it.
2. **Pause history and pause learning.** Two switches in Settings -> For you. Paused history stops
   the periodic and departure saves; paused learning stops AI interest naming and new interest
   publication while the feed still ranks from existing signals.
3. **Ranker replay floor.** A synthetic two-week history replays deterministically, with no
   duplicates, a three-slot channel gap and no seed over four of any ten.

Verified: `spotlessCheck test assembleDebug` passes (477 tests, 0 failures); the pause switches are
visible in Settings -> For you on the API 35 emulator. The "Why this" line is covered by kernel and
feed tests (the recommended rows carry the reason) but was not seen on the emulator: after clearing
the test history the feed is empty, and seeding it needs a watched video. The card path is a single
`ReasonText` in every card style.

4. **Immediate feed invalidation.** Dismissing a video or a channel rebuilds the For you state from
   the feedback flow at once; cached related lists are kept, the rejected rows are re-filtered. A
   kernel test watches the card disappear without a refresh (`73e8c62`).
5. **Per-channel subscription refresh TTLs.** A non-forced refresh skips a channel that succeeded
   within 30 minutes and retries a failed one; pull to refresh still forces every channel. The
   process keeps the feed warm on a 30-minute pass (`7e3adcb`).
6. **History search.** `history` takes an optional `q` (escaped `LIKE` over the displayed title and
   channel name, at most 100 characters). The Library History tab has a `SearchBar` that writes the
   `q` screen param, debounced at 250 ms (`73e8c62`, `d6ce5fa`; `51fc381` is the ktlint pass over
   the first).
7. **A reversible hidden-content list.** Settings -> For you lists every hidden video with Show
   again, shows all, and offers a confirmed Reset For you that keeps history, collections and
   subscriptions (`189e077`, `dbf09e7`).
8. **A definition-driven "Your taste" tab.** Two local sources (`hiddenVideos`, `hiddenChannels`)
   feed a Library tab built only from Stats, a VideoList with Show in For you, and a ChannelList
   with Recommend again. Existing definitions get it through `HomeUpgrades.yourTaste`, offered in
   Settings and undoable from version history (`7fcf9eb`).

A new `set_screen_params` patch op lets existing layouts gain a defaulted param, and
`HomeUpgrades.historySearch` adds the History search bar to an old Library; Settings offers it, and
Undo covers it (`84184db`).

Verified: `spotlessCheck test assembleDebug` passes. On the API 35 emulator after clearing app data,
Library has the Your taste tab (text, two zero stats, hidden lists hidden when empty) and History
shows "Search your history"; typing "kotlin" writes the param and the list re-queries without a
crash. The upgrade paths are unit-tested but were not replayed on the device; the Settings Add rows
were seen before the last build.

Deferred, with reasons:

- **History keyset paging**: the history source reads at most 500 rows from an indexed table, and
  the UI already grows pages by 50. The cap is the real limit, and `q` now reaches older rows.
- **Date grouping**: `Row.Video` has no last-watched field, so it needs a row field plus a renderer
  prop; do it when someone asks.
- **Interests on the taste screen**: interests are not rows, so they stay in native Settings until an
  interest row type is justified.

Slice 5, downloads and integrations (done; local media and baseline profile deferred):

1. **Downloads with Media3.** A download is one or two requests (a muxed progressive stream, or
   separate video and audio tracks) with its metadata in the request data. A foreground
   `MorphixDownloadService` runs the transfers, and the persisted index restores the list after
   process death. Saved bytes live in `noBackupFilesDir/downloads` with no evictor, so neither the
   OS clearing the cache nor playback filling its 256 MB cache can delete them; playback reads the
   download cache first (read-only), then the stream cache, then the network.
2. **A fresh URL at every attempt.** `ResolvingDownloaderFactory` re-extracts the video when a
   transfer starts and finds the same `itag`; a ten-minute cache lets the two halves of a split
   download share one extraction. The persisted request's URL is only a placeholder.
3. **A playable, bounded selection.** `DownloadSelection` (pure, tested) caps the height at 1080p,
   requires a progressive track and asks `MediaCodecList` whether this device decodes the codec.
   A muxed stream is used when it is at least as tall as the best split pair, so a 360p muxed file
   never replaces a 1080p video+audio pair.
4. **Live progress.** `onDownloadChanged` reports state changes, not bytes; while a transfer is
   active the store polls the index every 500 ms and stops when nothing is queued. The Downloads
   screen and the notification both move.
5. **Offline playback.** Each track MediaItem carries `videoId:itag` as its cache key. A saved
   video skips extraction: `VideoViewModel` falls back to the download's `StreamDetails`, and
   comments fail on their own.
6. **Read-only SponsorBlock and DeArrow.** SponsorBlock skips a segment once, ignores segments the
   user seeks back into, and parses mute segments without acting on them. DeArrow uses the hashed
   video-id prefix, caches negative answers for an hour, and is a display overlay applied after
   playback starts, so history keeps the real title.
7. **Assistant actions.** `perform_actions` now proposes `player.sleep` (pause or close-app),
   `player.sleepEndOfItem`, `player.cancelSleep`, `player.audioOnly`, `download.save`,
   `download.remove` and `settings.set` for an allowlist
   (sponsorBlock, deArrow, pictureInPicture, autoplayNext, pauseHistory, pauseLearning). They run
   through the same kernel action and confirmation path as collection changes.
8. **Device-state script.** `scripts/device-test.sh start|stop|status|shot|dump` keeps the test
   phone awake without changing the user's screen timeout.

Review fixes (2026-11-18):

- Downloads moved from the cache folder to permanent storage, with a one-time move of an existing
  `cacheDir/downloads` folder.
- Progress polling added; the old listener-only refresh left the percentage at 0% while the database
  already showed 84%.
- Fresh resolution at every attempt, with a unit test for the resolver and for its shared cache.
- The selection policy and codec check replaced "highest resolution, then 360p muxed".
- The download notification passed the notification id where Media3 expects the small-icon resource;
  Android killed the download service with `BadForegroundServiceNotificationException`. It now uses a
  framework download icon, and the service survives a restart.
- `.editorconfig` and the Spotless override both disable the trailing-comma rules. Spotless does not
  apply per-rule `disabled` from `.editorconfig` alone, so the two extra `build.gradle.kts` lines are
  required; with both, a touched file keeps the commas the author wrote instead of being rewritten.
- Comments load in parallel with stream extraction again; DeArrow's request uses the anonymised
  prefix and its title is a display overlay, so watch history stores the real title; the 30-minute
  feed pass waits one interval before its first run instead of fetching at app start. Picture in
  picture stays on by default because `master` already auto-entered it; the branch only adds the
  switch and the window actions.

Verified: `spotlessCheck test assembleDebug` passes (516 tests, 0 failures, 1 skipped). On the API 35
emulator, a 1080p AVC video plus Opus audio was selected (itags 137 and 251), the Downloads screen
moved from 0% to 84% and completed, the download survived a force-stop and an APK reinstall (81 MB in
`no_backup/downloads`), and it played with airplane mode on while comments failed separately. The
notification's channel and icon were checked, and no download-service crash appeared after the fix.
Not replayed on the vivo; the phone was not connected.

Known limits: no WorkManager scheduler (a transfer stops when the OS kills the service and resumes on
the next app start); no storage cap or SAF management; only progressive tracks can be saved, so a
video with only a generated DASH manifest cannot; a queued download whose itag disappears from
extraction fails instead of switching quality; the saved quality is the best playable up to 1080p,
not the adaptive stream currently selected.

Still deferred in this slice: local media via MediaStore (needs a permission flow, a source and a
content-URI playback path) and a baseline profile plus startup benchmark (needs a macrobenchmark
module and a managed device).

