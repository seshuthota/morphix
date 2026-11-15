# Agent brief — Phase 1: Build a working YouTube client (Morphix)

You are a senior Android engineer building **Morphix**, an Android YouTube client in Kotlin +
Jetpack Compose using **NewPipe Extractor** for data and **Media3** for playback. Work in this
repository: `/home/curious/Documents/hermes-projects/Morphix`.

Read these first for background (do not implement the AI parts):
- `rough-plan.md` — original vision
- `docs/v1-plan.md` — agreed V1 plan (stack, modules, milestones)

## 1. Objective

Deliver a **working, daily-usable YouTube client** that runs on a real Android device:
subscriptions feed, search, video playback (foreground + background), channel pages, comments,
related videos, watch history, and subscription import.

The long-term product is an app whose UI is reshaped at runtime by an AI agent via typed config.
**That is NOT part of this task**, but the code you write must be shaped so it can be added later
without rewrites (see §4 "Architecture rules"). If you're ever choosing between "quick hardcoded" and
"parameterized component", choose parameterized.

## 2. Non-goals for this phase

- No AI, LLM, agent, chat UI, or config engine/schema/patches.
- No YouTube account login, no Google APIs, no YouTube Data API keys.
- No downloads, no playlists (beyond what's free), no voice, no Play Store packaging.
- No Shorts player (Shorts items may appear in lists and play in the normal player).

## 3. Tech stack (use these; pin exact versions)

Use the **latest stable** version of each dependency. Verify versions on Maven Central / Google
Maven / JitPack before adding them — do not rely on memory. Pin exact versions in
`gradle/libs.versions.toml`.

| Concern | Choice |
|---|---|
| Language/build | Kotlin 2.x (K2), Gradle Kotlin DSL, version catalog, **KSP** (no kapt), Java 17 toolchain |
| SDK | `minSdk 26`, latest stable `compileSdk`/`targetSdk`, **core library desugaring enabled** (required by NewPipe Extractor below API 33) |
| UI | Jetpack Compose (BOM), Material 3, dynamic color on API 31+ |
| Navigation | **Navigation 3** (`androidx.navigation3`) with app-owned back stack; type-safe `@Serializable` destination keys |
| DI | **Hilt** (KSP) |
| Async | Coroutines + Flow / StateFlow |
| Serialization | kotlinx.serialization |
| Persistence | **Room** (KSP), exported schemas checked into `*/schemas/` |
| HTTP | **OkHttp** — one shared client provided by Hilt |
| Extraction | **NewPipe Extractor** from JitPack (`com.github.TeamNewPipe:NewPipeExtractor:<latest release tag>`) |
| Images | **Coil 3** using the shared OkHttp client |
| Playback | **Media3**: ExoPlayer, `MediaSessionService`, `MediaController`, Media3 UI Compose (or `PlayerView` wrapped in `AndroidView` if Compose UI is insufficient) |
| Tests | JUnit 5 (JVM modules), JUnit4 + Robolectric where Android needed, Turbine, kotlinx-coroutines-test |
| License | GPL-3.0-or-later (NewPipe Extractor is GPL) — add `LICENSE` |

Do not add other major libraries (Retrofit, Gson, Moshi, Koin, RxJava, Glide, Accompanist, etc.)
without writing the justification in `docs/decisions.md`.

## 4. Architecture rules (important — this is what makes the future AI layer possible)

1. **Module layout** (create now; extra modules listed in `docs/v1-plan.md` come later):
   ```
   app/                 Application, MainActivity, Hilt setup, Nav3 host, bottom nav
   core/model/          Pure Kotlin domain models (VideoItem, Channel, StreamDetails, Comment, ...)
   core/designsystem/   Theme, typography, shared components (VideoCard, ChannelRow, etc.)
   data/youtube/        NewPipe wrapper. Exposes ONLY our interfaces + core/model types
   data/local/          Room DB, DAOs, repositories for subscriptions/history/feed cache/settings
   media/               MediaSessionService, player factory, stream → MediaSource resolution
   feature/home/        Subscriptions feed screen
   feature/search/
   feature/video/       Video details screen (player surface + sections)
   feature/channel/
   feature/library/     History, subscriptions list, import
   feature/settings/
   ```
2. **NewPipe never leaks.** No `org.schabi.newpipe.*` type is visible outside `data/youtube`.
   Define `interface VideoSource` (search, suggestions, streamDetails, channel, channelVideos,
   channelFeed, comments, related) returning `core/model` types. This lets us swap/patch the extractor
   when YouTube changes.
3. **Components are stateless and props-driven.** Every visible UI building block is a composable
   taking `(props: XxxProps, data, callbacks, modifier)`, where `XxxProps` is an `@Immutable`
   data class holding *presentation options* with defaults — e.g.
   ```kotlin
   @Immutable data class VideoCardProps(
       val style: CardStyle = CardStyle.Standard,     // Compact, Standard, Large
       val thumbnailRatio: Float = 16f / 9f,
       val showDuration: Boolean = true,
       val showViews: Boolean = true,
       val showUploadDate: Boolean = true,
       val showChannelName: Boolean = true,
       val showChannelAvatar: Boolean = true,
       val titleMaxLines: Int = 2,
   )
   ```
   No presentation booleans hidden inside component bodies. Today the props come from defaults /
   settings; later they come from the config engine.
4. **Screens are ordered lists of sections.** E.g. the video screen is
   `listOf(Player, VideoInfo, Description, Comments, Related)` rendered in order, each section a
   separate composable with its own props and a **stable string id**. Home is
   `listOf(ContinueWatching, SubscriptionFeed)`. Keep the list in one place per screen
   (a `ScreenLayout` value in the ViewModel or a provider) — not spread through the layout code.
5. **UI config vs runtime state are separate.** Scroll position, selected tab, loaded data, and player
   state live in ViewModels / the playback service, keyed by section id — never in props.
6. **The player lives in `MediaSessionService`**, not in a screen. UI connects via `MediaController`.
   Leaving the video screen, rotating, or recomposing must never recreate the player.
7. **Performance:**
   - Lists use `LazyColumn`/`LazyVerticalGrid` with `key = item.id` and `contentType`.
   - Pass immutable types (`kotlinx.collections.immutable` or `@Immutable` wrappers) to composables.
   - All extraction on `Dispatchers.IO`; never block the main thread.
   - Image requests sized to the target; thumbnails pick the closest resolution available.
8. **Unidirectional data flow:** `ViewModel` exposes `StateFlow<UiState>` (sealed: Loading / Content /
   Error) and takes events via functions. Collect with `collectAsStateWithLifecycle`.

## 5. NewPipe Extractor integration — specifics

- Implement `org.schabi.newpipe.extractor.downloader.Downloader` with the shared OkHttp client.
  Respect request headers NewPipe passes; set a desktop-browser User-Agent consistent with what the
  NewPipe app uses (check its source). Map HTTP 429 to `ReCaptchaException` as NewPipe does.
- Call `NewPipe.init(downloader, localization, contentCountry)` once at app start (from device locale).
- Wrap extractor exceptions into our own sealed `SourceError`
  (`Network`, `ContentUnavailable`, `AgeRestricted`, `GeoBlocked`, `Captcha`, `ParsingFailed`,
  `Unknown`) — UI shows a friendly message and a retry button for each.
- **Before writing playback/stream code, study how the current NewPipe app resolves streams**
  (repo `TeamNewPipe/NewPipe`, the player's resolver / data-source code). YouTube regularly changes
  stream access (throttling, proof-of-origin tokens, delivery methods). Mirror NewPipe's current
  approach — including any PoToken provider the extractor expects the app to supply — rather than
  guessing. Record what you found in `docs/decisions.md`.
- Stream selection (`media/`):
  - Live: HLS (`hlsUrl`) or DASH (`dashMpdUrl`).
  - VOD: prefer `videoOnlyStreams` + best matching `audioStreams` combined via `MergingMediaSource`;
    fall back to muxed `videoStreams`. Respect each stream's `deliveryMethod` (progressive / DASH /
    HLS) when building the `MediaSource`.
  - Default quality: setting (Auto/1080/720/480/360), capped by screen size; Auto picks ≤ display
    height, Wi-Fi vs mobile defaults.
  - Audio-only mode for background playback uses only the audio stream.
- Search suggestions via the extractor's suggestion extractor.
- **Subscription feed:** for each subscribed channel, fetch via the extractor's YouTube feed
  extractor (RSS-based, fast); fall back to the channel's Videos tab if it fails. Run with bounded
  concurrency (e.g. 8 in parallel), cache results in Room with a fetch timestamp, show cached feed
  instantly and refresh in background. Pull-to-refresh forces refresh. Note RSS items lack duration;
  show it when available and don't block on it.
- Mark Shorts items (`isShortFormContent` or `/shorts/` URL) in `VideoItem.isShort` — the future
  config layer will filter on it.

## 6. Features & screens (acceptance criteria)

**Bottom navigation:** Home · Search · Library (Settings reachable from Library / top bar).

1. **Home — subscriptions feed**
   - Continue Watching row (from history, unfinished videos) above the feed.
   - Feed sorted by upload date, newest first; infinite list; pull-to-refresh; empty state that points
     to import/subscribe.
2. **Search**
   - Search field with suggestions as you type, recent searches (local), results with videos and
     channels, pagination on scroll, filter chip for Videos/Channels.
3. **Video screen**
   - Player at top; sections: VideoInfo (title, views, date, channel row with subscribe button, like
     count if available), Description (collapsed by default, expandable, links clickable,
     timestamps seek the player), Comments (paginated; replies expandable), Related videos.
   - Player controls: play/pause, seek bar with buffered position, ±10s double-tap, speed
     (0.5–2x), quality picker, fullscreen (landscape, immersive), captions on/off if available.
   - Mini-player when navigating away: persistent bar above bottom nav; tap expands, swipe dismisses.
   - Resume from last position (history). Autoplay next related video: setting, default off.
4. **Background playback**
   - Audio continues when the app is backgrounded or the screen is off; media notification with
     controls; lock-screen controls; Bluetooth/headset buttons; audio focus handled
     (pause on call, duck on notification).
   - Picture-in-Picture on home press while video plays (API 26+): nice-to-have, after everything else.
5. **Channel screen**
   - Header (banner, avatar, name, subscriber count, subscribe toggle), Videos tab paginated.
     Other tabs optional.
6. **Library**
   - Watch history (newest first, delete item, clear all).
   - Subscriptions list (unsubscribe).
   - **Import subscriptions:**
     - NewPipe export JSON: `{"subscriptions":[{"service_id":0,"url":"...","name":"..."}]}`
     - YouTube Takeout `subscriptions.csv` (columns: Channel Id, Channel Url, Channel Title)
     - Via the system file picker (`ACTION_OPEN_DOCUMENT`); dedupe; show imported count.
   - Export subscriptions in NewPipe JSON format.
7. **Settings (minimal)**
   - Theme: system/light/dark, dynamic color on/off.
   - Default quality (Wi-Fi / mobile), background playback on/off, autoplay next, default speed.
   - Clear feed cache, clear search history.
   - Store in Room or DataStore — your call, document it.

**Links:** handle `youtube.com/watch`, `youtu.be`, `youtube.com/shorts`, `youtube.com/@handle`,
`youtube.com/channel/...` via intent filter and the system "share to" sheet, opening the right screen.

## 7. Data (Room)

Tables (adjust as needed, document changes): `subscriptions(channelId PK, url, name, avatarUrl,
subscribedAt)`, `feed_items(videoId PK, channelId, title, thumbnailUrl, durationSec?, uploadedAt?,
viewCount?, isShort, fetchedAt)`, `watch_history(videoId PK, title, channelName, thumbnailUrl,
durationSec, positionMs, lastWatchedAt)`, `search_history(query PK, searchedAt)`.
Export schemas; write a migration test harness now even if only v1 exists.

## 8. Working process

1. `git init` first. Commit after each completed step with a clear message. Never commit secrets.
2. Work in this order, and **verify each step on an emulator or device before moving on**
   (build, install, exercise the feature, check logcat for errors):
   1. Gradle skeleton + all modules + Hilt + Compose "hello" screen builds and runs.
   2. `data/youtube`: Downloader + `VideoSource`; JVM tests (tagged `network`) for search,
      stream details, channel, comments, feed. Run them and paste results into `PROGRESS.md`.
   3. `media`: play one known video end-to-end in a bare screen via `MediaSessionService`.
      Resolve any 403/playback failures here before building UI (see §5).
   4. Search screen → video screen with player and sections.
   5. Subscriptions + Room + import + home feed.
   6. Channel screen, history, continue watching, resume position.
   7. Background playback, notification, mini-player, fullscreen.
   8. Settings, deep links, polish, error states.
3. Keep `PROGRESS.md` updated: what's done, what's verified and how, known issues, next step.
4. Record non-obvious decisions (and what you learned from NewPipe's source) in `docs/decisions.md`.
5. When an API is unclear, **read the library's source/docs** (NewPipe Extractor, NewPipe app,
   Media3 samples) rather than guessing. Don't invent method names.
6. No placeholder implementations, `TODO()` crashes, or fake data in shipped paths. If something is
   blocked, say so in `PROGRESS.md` and move to the next independent step.
7. Keep functions small and files focused; no file over ~400 lines without a reason.
8. Run `./gradlew lint test assembleDebug` before every commit; fix warnings you introduced.

## 9. Testing requirements

- Unit tests: repositories, import parsers (NewPipe JSON + Takeout CSV incl. malformed input),
  stream selection logic (pure function: given streams + preferences → chosen sources),
  feed merge/sort/dedupe, error mapping.
- Network-tagged integration tests for `VideoSource` (excluded from the default `test` task,
  runnable with a flag).
- One Compose UI test per screen for the happy path using fake `VideoSource`.
- Room DAO tests.

## 10. Definition of done

All of the following verified on a real device or emulator (API 34+), noted in `PROGRESS.md`:

- [ ] Fresh install → import NewPipe JSON and Takeout CSV → home feed shows recent uploads in < 5 s
      for ~50 subscriptions (cached thereafter, instant on relaunch).
- [ ] Search with suggestions → open video → plays within ~2 s on Wi-Fi, quality switch works.
- [ ] Description, comments (with replies), related videos load; timestamps seek.
- [ ] Back out to home: mini-player keeps playing; expand restores the same session without rebuffering.
- [ ] Lock screen / background: audio continues; notification controls work; headset button works.
- [ ] Rotate to fullscreen and back without playback interruption.
- [ ] Channel page with subscribe/unsubscribe reflected in the feed.
- [ ] History records position; reopening resumes; Continue Watching shows it.
- [ ] Shared `youtu.be` link opens the video.
- [ ] Airplane mode / unavailable video / age-restricted video each show a clear error + retry,
      no crash.
- [ ] `./gradlew lint test assembleDebug` passes; no `org.schabi` imports outside `data/youtube`.
- [ ] Every visible component takes a `Props` class; each screen's section order lives in one list.

## 11. Report back

When done (or blocked), reply with: what works, how you verified it, known issues/risks (especially
anything fragile about YouTube stream access), and the exact commands to build and install.
