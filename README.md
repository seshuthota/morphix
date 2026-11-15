# Morphix

An Android YouTube client built for a future runtime-configurable UI. Phase 1 delivers the working
client: subscriptions feed, search, playback (foreground + background), channel pages, comments,
related videos, history/continue watching, subscription import/export, settings and deep links.

Data comes from [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor); playback uses
Jetpack **Media3** in a `MediaSessionService`.

## Requirements

- JDK 17+ (the build was verified with JDK 21)
- Android SDK with **compileSdk 37**, build-tools 36+
- A device/emulator with API 26+ (verified on API 36 hardware and an API 35 emulator)

Point Gradle at the SDK with `local.properties`:

```properties
sdk.dir=/path/to/Android/Sdk
```

## Build and install

```bash
./gradlew lint test assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.morphix/.MainActivity
```

Live extractor integration tests (hit real YouTube; excluded from `test`):

```bash
./gradlew :data:youtube:testDebugUnitTest -Pnetwork=true
```

Compose screen tests (device/emulator):

```bash
./gradlew :feature:home:connectedDebugAndroidTest
# search, video, channel, library, settings likewise
```

## Module map

| Module | Responsibility |
|---|---|
| `app` | Hilt application, MainActivity, Nav3 host (three owned back stacks), bottom nav, mini player, deep links, watch-history recorder, autoplay |
| `core/model` | Pure Kotlin domain models, paging, settings, playback state, `SourceError` |
| `core/designsystem` | Theme, props-driven components (`VideoCard`, `ChannelRow`, `CommentRow`, `MiniPlayerBar`, state views), formatters |
| `data/youtube` | The only module that imports `org.schabi.newpipe.*`; implements `VideoSource`, downloader, DASH manifest generation, URL parsing, error mapping |
| `data/local` | Room DB (subscriptions, feed cache, history, search history, settings, feed metadata), repositories, import/export + migration tests |
| `media` | `MediaSessionService`, ExoPlayer setup, stream selection, MediaSource tree, `PlaybackController` |
| `feature/*` | Screens + ViewModels; each screen renders an ordered list of section ids |

## Architecture rules (phase 1 subset)

- NewPipe types never leave `data/youtube`.
- Every visible building block takes an `@Immutable` `XxxProps` data class; screens keep runtime
  state (scroll, playback, loaded data) in ViewModels/service, never in props.
- One ExoPlayer in the playback service; the UI observes a `MediaController` and a `StateFlow`.
- Extraction always runs on `Dispatchers.IO`; failures become `SourceException(SourceError…)` and
  map to a friendly retry UI.
- Room schemas are exported under `data/local/schemas`; v2 carries a real 1→2 migration.

See `docs/decisions.md` for the non-obvious choices (AGP 9 built-in Kotlin, Nav3 ViewModel scoping,
RSS removal, poToken status, MediaItem extras vs tag) and `PROGRESS.md` for verified results and
known risks.

## License

GPL-3.0-or-later (NewPipe Extractor is GPL-3.0). See `LICENSE`.
