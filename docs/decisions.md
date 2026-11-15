# Decisions

## Room schema

The persisted tables follow the phase 1 brief with a few additions needed by the UI and refresh
logic:

- `feed_items` stores `url`, `channelName` and `channelUrl` in addition to the brief's columns.
  The cached feed must render without a subscription join (the feed can contain rows for a channel
  the user has just unsubscribed from) and `VideoItem` needs a watch URL. Indexes were added on
  `channelId`, `uploadedAt` and `fetchedAt`; the feed query orders by `uploadedAt DESC` (SQLite puts
  NULLs last for a descending sort), then `fetchedAt DESC`.
- `watch_history` stores `durationMs` and `positionMs` as the brief requires; `HistoryEntry` uses
  milliseconds, so no conversion column exists.
- `feed_meta` is new. It holds the last successful fetch per channel plus the last error, which
  gives the 15 minute refresh throttle a durable source of truth and lets the UI distinguish
  "never refreshed" from "refresh failed". A failed fetch updates `lastError` only; it never
  clobbers `lastFetchedAt`.
- `settings` is a key/value table. `AppSettings` is serialized with kotlinx.serialization under the
  key `app_settings`, so adding a field with a default value does not need a migration.
- Subscription imports that cannot resolve a `/@handle` or `/c/` URL keep the normalized URL as
  `channelId` instead of dropping the row.

Schema v1 is exported to `data/local/schemas`. Version 2 adds `feed_items.channelAvatarUrl` (the
feed card avatar) with an explicit `MIGRATION_1_2`; `RoomSchemaV1Test` validates the exported v2
schema and applies the migration to a real SQLite database.

## Build toolchain (2026-11)

- **AGP 9.5.1 with built-in Kotlin.** The `org.jetbrains.kotlin.android` plugin is gone. AGP 9.5.1
  ships KGP 2.2.10, so the root build script raises the Kotlin compiler to **2.4.21** through a
  `buildscript` classpath entry, exactly as the AGP 9 release notes prescribe. KSP is **2.3.14**
  (required by AGP 9's built-in Kotlin R-class handling). Compose compiler and serialization
  plugins are pinned to the same Kotlin version.
- **Gradle 9.7.1.** 9.9.1 is the latest release, but this network cannot download its distribution
  (the wrapper's HTTPS redirect to GitHub times out). 9.7.1 is a fully supported AGP 9.5 runtime and
  is already installed locally, so the wrapper pins it.
- **compileSdk/targetSdk 37.** The latest AndroidX/compose/OkHttp artifacts require compileSdk 37;
  minSdk stays 26 and core-library desugaring is enabled for NewPipe Extractor.
- **JUnit 5** is used for pure/JVM tests (`core:model`, `data:youtube`, `media`,
  `core:designsystem`); **JUnit 4 + Robolectric** for Room/import tests in `data/local`.
  Compose UI tests run on-device with `androidTest`.

## Navigation 3

- Destinations are `@Serializable` `Destination : NavKey` values in `app/navigation`.
- Three app-owned back stacks (Home, Search, Library) are created with `rememberNavBackStack`, so
  switching tabs preserves each tab's history and scroll state.
- `rememberViewModelStoreNavEntryDecorator()` scopes a `ViewModelStore` per `NavEntry`. That artifact
  (`lifecycle-viewmodel-navigation3`) has **no stable release** yet, so it is pinned to
  `2.12.0-alpha05`; Gradle consequently resolves the lifecycle family to that version. This is the
  only alpha dependency in the project.
- Deep links (`VIEW` for youtube.com/youtu.be, and `SEND` for the share sheet) are parsed by
  `data/youtube` (`ParsedLink`) and pushed onto the active back stack by `AppViewModel`.

## NewPipe Extractor integration

- Pinned **NewPipeExtractor v0.27.1** (JitPack). The downloader mirrors the NewPipe app: Firefox 153
  desktop User-Agent, extractor headers win over defaults, HTTP 429 → `ReCaptchaException`.
- **PoToken is deliberately not implemented.** In v0.27.1,
  `YoutubeStreamExtractor.setPoTokenProvider()` is documented as a no-op ("the extractor doesn't use
  any client supporting poTokens until SABR support is added"). Verifying live: video-only and audio
  URLs answer HTTP 206 range requests without any token. This must be revisited when the extractor
  adopts SABR/poToken clients; the `VideoSource` boundary is where the provider will be wired.
- **YouTube removed the public RSS endpoint.** `https://www.youtube.com/feeds/videos.xml?...`
  returns 404 for every channel tested (Nov 2026), not just for one. `channelFeed()` still attempts
  RSS (in case it returns), but after three consecutive 404s it short-circuits for the process, and
  `FeedRepository` falls back to the channel "Videos" tab. Consequence: the first refresh of ~50
  subscriptions is bounded by channel-tab fetches (8 in parallel) and is slower than the brief's 5 s
  target; cached feeds are instant.
- **DASH manifest generation happens in `data/youtube`.** YouTube progressive and OTF streams need
  NewPipe's `YoutubeProgressiveDashManifestCreator` / `YoutubeOtfDashManifestCreator`, which take
  extractor-only types (`ItagItem`). Generating the manifest XML during extraction lets `media`
  consume plain strings and keeps every `org.schabi` import inside `data/youtube`.
- YouTube descriptions/comments arrive as escaped HTML. They are converted to text (tags stripped,
  entities decoded) in the data layer; comment/description timestamps and URLs remain clickable in
  the UI.

## Playback

- One ExoPlayer lives in `MorphixPlaybackService` (`MediaSessionService`, foreground type
  `mediaPlayback`). The UI only holds a `MediaController`; navigation/rotation never recreate the
  player. Audio focus is delegated to ExoPlayer and becoming-noisy pauses playback.
- **Stream data crosses the MediaSession in `MediaMetadata.extras`, not `LocalConfiguration.tag`.**
  Media3's `MediaItem.LocalConfiguration.fromBundle()` intentionally drops `tag`, so a tag-based
  bundle arrives as null in the service. Metadata extras survive the controller → session hop.
- A custom `MediaSource.Factory` builds the source tree: generated DASH manifest when present,
  `ProgressiveMediaSource` for muxed progressive, `DashMediaSource`/`HlsMediaSource` otherwise,
  `MergingMediaSource` for video-only + audio, plus an optional `SingleSampleMediaSource` caption.
- Quality changes re-resolve and re-prepare at the current position (a short rebuffer, but no
  player recreation). Auto quality is capped by the shorter screen dimension (so a 1440×3168 phone
  picks ≤1440p rather than 4K). Codec preference at equal height is H.264 → VP9 → AV1 for hardware
  decode reliability.
- Background playback plays the same video+audio tracks; there is no separate audio-only
  re-resolution yet. If the "background playback" setting is off, `MainActivity.onStop` pauses.
- The mini player is rendered by the app shell above the bottom bar and is hidden on the video
  screen; dismiss calls `PlaybackController.stop()`.

## Data and settings

- Settings live in Room (JSON in the key/value `settings` table) rather than DataStore, so the app
  has one transactional store. Malformed/absent JSON falls back to defaults.
- Import accepts both NewPipe JSON and Takeout CSV, sniffs content (not filenames), dedupes by
  channel id and normalized URL, resolves `@handle`/`c/` URLs through `VideoSource` at concurrency 4,
  and inserts everything in one transaction. The picker opens Downloads directly via
  `EXTRA_INITIAL_URI`; export writes NewPipe JSON through SAF.
- Watch history stores the furthest position; a position below 5 s is treated as a restart.
  "Continue watching" requires >5 s watched and >30 s remaining.

## Known tradeoffs / next steps

- No audio-only track switch on backgrounding (bandwidth, not correctness).
- Caption toggling re-prepares playback because captions are part of the merged source.
- No Picture-in-Picture yet (explicitly a nice-to-have in the brief).
- No downloads, playlists, login, Shorts player (per scope).
- Feed refresh uses channel tabs because RSS is gone; consider a lighter HTML initial-data parser if
  refresh time becomes a problem.
