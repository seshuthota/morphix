# Claude Code review of Flow (Opus 5.5, 2026-11-18)

Requested by the owner. Claude Code 2.1.327, model `claude-opus-5-5`, read-only in Flow and
Morphix. Recorded verbatim; the synthesis in `flow-inspiration.md` reconciles it with the four
parallel deep dives.

# Flow → Morphix: 10 ideas for the next branches

I read Flow's AGENTS.md, used `graphify query` to find the right areas, then read the cited files. In Morphix I only looked at `media/`, `data/youtube/`, `data/local/` and PROGRESS.md, and changed nothing in either repo.

Two things in Morphix's current state shape the list:
- **The queue is lost on restart.** `PlaybackQueue` holds it only in memory (`media/.../PlaybackQueue.kt`).
- **Error recovery is a single retry.** `PlaybackControllerImpl.onPlayerError` retries a refused stream once and nothing more (`PlaybackControllerImpl.kt:259-263`).

Morphix has no Media3 `SimpleCache`, no WorkManager and no SponsorBlock. It already has NewPipe/Takeout import and a `positionMs` field in history, so I left those out.

I grouped the ideas into three branches:
- **Branch A, playback resilience:** ideas 1–3.
- **Branch B, listening modes:** ideas 4–6.
- **Branch C, offline:** ideas 7–9.
- **Idea 10** applies to all of them.

---

## Branch A: playback resilience

### 1. Save and restore the queue. Effort S–M
- **What Flow does:** It saves the queue, current index, position, shuffle and repeat to DataStore. Saves are debounced to 5 s, there's a 30 s auto-save, and writes are serialized with a mutex. Video queues are saved separately with their title.
- **Evidence:** `app/.../data/local/QueuePersistence.kt`, `app/.../data/video/VideoQueueStore.kt`, `app/.../player/BackgroundPlaybackPolicy.kt` (`shouldCollapseToAudioBar(isRestoredSession)`, #1513)
- **Why it matters:** This is your biggest reliability gap. When the process is killed, the session is gone, and every later feature (sleep timer, audio-only, downloads) assumes a queue that survives.
- **Where it goes in Morphix:** the `media` module. Back `PlaybackQueue` with DataStore or a Room table in `data/local`, and expose `queue.*` actions so workflows can use it.
- **Main risk:** Restoring playback on cold start. Flow learned to restore the queue *paused* and not treat it as an active session. Auto-playing on restore, or running stream resolution during startup, adds latency and unexpected network calls.

### 2. Name each playback failure and cap the recovery loops. Effort M
- **What Flow does:**
  - A sealed `ResolvedPlayback` result names each kind of failure: `EXTRACTION`, `TIMEOUT` or `UNEXPECTED`. Upcoming premieres and local copies get their own cases, so they aren't shown as errors.
  - `StreamDenialRecovery` treats a refused stream (403/410) differently from a broken one. It caps retries at 3 in a row with a 1.5 s debounce.
  - `MusicPlaybackRecoveryPlanner` works out which item actually failed, since it is not always the one playing. It also stops a run of failures from skipping through the whole queue (#1378).
  - `PlaybackErrorLog` keeps the last 30 failures across restarts.
- **Evidence:** `app/.../player/stream/ResolvedPlayback.kt`, `app/.../player/error/StreamDenialRecovery.kt`, `app/.../player/MusicPlaybackRecoveryPlanner.kt`
- **Why it matters:** One retry per video can't tell expired URLs, region blocks and decoder failures apart. A named result also gives the agent something to work with: it can explain a failure, and workflows can react to it (for example `on playback.failed(reason)`).
- **Where it goes in Morphix:** `media/PlaybackControllerImpl` plus `data/youtube/ErrorMapping.kt`. The log goes in `data/local`.
- **Main risk:** Recovery loops. Every retry path needs a cap and a test. Flow's #1378 bug was an endless skip loop with Repeat all on.

### 3. Share one in-flight request per video. Effort S
- **What Flow does:** `InFlightRequestCoalescer<K,V>` makes concurrent requests for the same key share one `Deferred`, and removes the entry when it finishes. `PlaybackPrefetcher` warms the next item through it.
- **Evidence:** `app/.../player/stream/InFlightRequestCoalescer.kt`, `app/.../player/stream/PlaybackPrefetcher.kt`
- **Why it matters:** Morphix screens and workflows are generated from the JSON definition, so two nodes can ask for the same stream or related list at once. Flow's AGENTS.md lists a duplicated related-videos fetch as a known regression. Sharing one request makes "one fetch per cause" hold no matter how the definition is written.
- **Where it goes in Morphix:** `data/youtube/YoutubeVideoSource`.
- **Main risk:** Cancellation. If the first caller is cancelled, the shared request must not fail for the other callers. Flow handles this with a lazy `async` and a count of waiters; copy that logic, not just the idea.

---

## Branch B: listening modes

### 4. Sleep timer with an "end of track" option. Effort S
- **What Flow does:** One timer serves both music and video. It supports a set number of minutes, "at end of current media" and "close app on expiry". It stores an absolute trigger time (`triggerTimeMs`), and attaches to whichever player is active.
- **Evidence:** `app/.../player/SleepTimerManager.kt`, `app/.../ui/components/shared/SleepTimerContent.kt`
- **Why it matters:** This gap is listed by name and the effort is small. It also fits well as workflow actions (`timer.sleep(minutes)`, `timer.endOfItem`).
- **Where it goes in Morphix:** `media`, as an injected `@Singleton`. Flow uses a global `object`, which Morphix should not copy.
- **Main risk:** The countdown has to run in the service scope, not the UI scope. "End of track" has to hook `onMediaItemTransition` and not poll the position.

### 5. Audio-only and background playback that survive queue changes. Effort M
- **What Flow does:**
  - `AudioOnlyMode` turns off video tracks.
  - Skipping to the next item while in the background *stays* audio-only. Otherwise playback stalls waiting for a video surface that doesn't exist.
  - Turning video back on waits until a surface exists.
  - `BackgroundPlaybackPolicy` holds the decisions about picture-in-picture, the audio bar and keeping a paused video loaded (#1699) as small pure functions.
- **Evidence:** `app/.../player/AudioOnlyMode.kt`, `app/.../player/BackgroundPlaybackPolicy.kt`
- **Why it matters:** Audio-only mode is a listed gap. Flow already found the edge cases (skipping in the background, resuming with no surface), and these small policy objects can be unit-tested.
- **Where it goes in Morphix:** `media` (track selection through `TrackSelectionParameters`), with a settings entry in the definition.
- **Main risk:** Stalls and a black screen when video comes back. Test with the screen locked, picture-in-picture, a rotation, and a queue skip while backgrounded.

### 6. SponsorBlock exposed as workflow actions. Effort M
- **What Flow does:**
  - It fetches segments by category and decides skip, mute or just show for each category. Only filler and preview default to "show without skipping".
  - It saves segments with downloads and fetches them later for older downloads (`needsSponsorBlockBackfill`).
- **Evidence:** `app/.../data/repository/SponsorBlockRepository.kt`, `app/.../player/sponsorblock/SponsorBlockActionPolicy.kt`, `app/src/test/.../SponsorBlockSegmentsUrlTest.kt`
- **Why it matters:** Your scripted model currently answers "There is no ad or sponsor control in the app" (`agent/.../ScriptedChatModel.kt:127`). Per-category rules are a natural fit for the definition, so the agent could set "skip sponsors, mute intros".
- **Where it goes in Morphix:** a new `data/sponsorblock` module. Skipping uses `PlayerMessage` at segment boundaries in `media`.
- **Main risk:** Skipping on a timer or by polling would waste battery. Schedule at the segment boundaries instead, and fail open: if the API is down, playback must not be blocked.

---

## Branch C: offline

### 7. One owner for the player cache. Effort M
- **What Flow does:** A single provider creates the app's `SimpleCache` instances and their shared database, because only one `SimpleCache` may be open on a folder. Read-ahead uses half the cache limit (`DiskReadAheadPolicy.budgetBytes`).
- **Evidence:** `app/.../player/cache/SharedPlayerCacheProvider.kt`, `app/.../player/cache/PlayerCacheManager.kt`, `app/.../player/cache/VideoCacheKeys.kt`
- **Why it matters:** Morphix has no cache, so every replay and every seek back goes to the network. Downloads (idea 8) need the same cache and database, so this comes first.
- **Where it goes in Morphix:** `media/StreamMediaSourceFactory` with `CacheDataSource.Factory`, provided as a Hilt `@Singleton`.
- **Main risk:** Cache keys. YouTube stream URLs expire, so the key must be built from video id + itag, not the URL. Flow has a whole file for this (`VideoCacheKeys`). Opening the same folder twice crashes the app.

### 8. Downloads with WorkManager. Effort L
- **What Flow does:**
  - One persisted `CoroutineWorker` (`flow_download_queue`) runs the download queue. Its network requirement (any, or Wi-Fi only) is a WorkManager constraint.
  - It runs as a foreground service when Android allows, and falls back cleanly on Android 12+ when the app is in the background.
  - Downloads resume from saved byte ranges.
  - `DownloadValidator` refuses to mark a download done unless the file opens, has the expected tracks, and its length is within 5 s or 5 % of the video's.
- **Evidence:** `app/.../data/video/downloader/work/DownloadQueueWorker.kt`, `.../work/DownloadValidator.kt`, `.../transfer/RangeDownloader.kt`
- **Why it matters:** Downloads are your top listed gap. The parts worth copying are the single persisted worker, the validation step and the resume behaviour, not Flow's byte-transfer code.
- **Where it goes in Morphix:** a new `data/download` module. Use Media3 `DownloadManager`/`DownloadService` on the cache from idea 7, add a Room table for collections, and expose `download.*` workflow actions.
- **Main risk:** Stream URLs expire mid-download, and Android's foreground-service rules are strict. Resolve the stream again when a download resumes, and validate the file before showing it as done.

### 9. Local media through MediaStore. Effort M
- **What Flow does:** Separate video and music queries on MediaStore, reading embedded tags in two passes (known first, then all). A `ContentObserver` reports changes, a MediaStore generation check lets it skip unchanged rescans, and there is a manual reindex.
- **Evidence:** `app/.../data/localmedia/LocalMediaRepository.kt`, `app/.../data/localmedia/LocalMediaStore.kt`
- **Why it matters:** This closes a listed gap, and it's a good test of the JSON definition: a "Local" data source the agent can place on any screen.
- **Where it goes in Morphix:** a `data/localmedia` module plus a new `Query` data-source kind in `runtime/definition`.
- **Main risk:** Permissions (`READ_MEDIA_AUDIO`/`READ_MEDIA_VIDEO`, partial media access) and rescan cost. Use the generation check to avoid a full scan on every observer callback.

---

## Across all branches

### 10. Gate ranker changes on offline benchmarks. Effort S–M
- **What Flow does:** Recommendation changes have to pass offline benchmark tests with minimum scores, run before and after the change: ranking quality, how far the seed drifts, how lanes come out, and ranking/text cost.
- **Evidence:** `app/src/test/.../recommendation/eval/NeuroBenchmarkTest.kt`, `.../music/eval/MusicBenchmarkTest.kt`, `.../eval/NeuroRankCostBenchmarkTest.kt`
- **Why it matters:** Morphix has `ForYouRankerTest`, but nothing that measures quality or cost. Once the agent can change ranking settings in the definition, you need a fixed floor it can't quietly regress, the same way your 63-case eval suite guards definition patches.
- **Where it goes in Morphix:** `core/kernel/src/test`, using fixed synthetic histories.
- **Main risk:** Overfitting to the synthetic data. Keep the floors loose and track how they change over time, rather than chasing exact numbers.

---

## Three things Morphix should not copy

1. **Flow's own encrypted sync stack** (`sync2/`: about 80 files of key derivation, sealed boxes, epochs, rosters, WebDAV mailboxes, plus the older `sync/`). It is impressive but it's custom-built security code, which Flow's own AGENTS.md forbids for new work. It's also a very large thing to maintain. For a first step, Morphix should export a backup of the definition and its data to a file the user picks (via the Storage Access Framework), or to a WebDAV folder (`sync2/store/WebDavStore.kt` shows the simple version). Leave live sync between devices for later.

2. **The custom MP4 and tag-writing pipeline** (`downloader/tags/Mp4Remuxer.kt`, `Mp4TagWriter.kt`, `IlstAtoms.kt`, `MatroskaTextTags.kt`, and `RangeDownloader.kt`). Flow wrote its own multi-connection range downloader, remuxer and tag writer. Media3's `DownloadManager` already provides resumable and adaptive downloads on the shared cache. Copying Flow's version would mean taking on 20-plus files of container-format handling.

3. **Global singletons with hidden state** (`object SleepTimerManager`, `QueuePersistence.getInstance()`, `ViewHistory.getInstance()`). Flow's own AGENTS.md calls these migration debt. Morphix uses Hilt and keeps its modules separate, so port the *behaviour* into injected classes in `media`/`data`. Otherwise you can't test them with fakes, and the agent's workflow actions end up depending on hidden global state.

I left casting out of the top ten on purpose. Flow's DLNA path (`player/dlna/`: SSDP discovery plus a local `StreamProxyServer`) is large and fragile. If you want casting later, start with Google Cast through `FlowCastOptionsProvider`-style options and the Media3 cast extension.
