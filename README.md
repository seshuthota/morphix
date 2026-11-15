# Morphix

An Android YouTube client built for a runtime-configurable UI. Phase 1 delivers the working client:
subscriptions feed, search, playback (foreground + background), channel pages, comments, related
videos, history/continue watching, subscription import/export, settings and deep links. Phase 2 puts
one typed capability API (`MorphixCore`) in front of every query, action and event; later phases
build the definition runtime, renderer and agent on that contract.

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
| `app` | Hilt application, MainActivity, Nav3 host (three owned back stacks), bottom nav, mini player, deep links, foreground `UiCommand`/event shell, debug-only capability screen |
| `core/model` | Pure Kotlin domain models, paging, settings, playback state, `SourceError` |
| `core/api` ★ | Contract 1: `MorphixCore`, typed `Query`/`Row`/`Action`/`AppEvent`, `CapabilityCatalog`, `QueryValidator`; pure Kotlin/JVM |
| `core/kernel` | Implements `MorphixCore` over Room, `VideoSource` and `PlaybackController`; app-scoped history recording, autoplay, events and remote page cursors |
| `core/designsystem` | Theme, props-driven components (`VideoCard`, `ChannelRow`, `CommentRow`, `MiniPlayerBar`, state views), formatters |
| `data/youtube` | The only module that imports `org.schabi.newpipe.*`; implements `VideoSource`, downloader, DASH manifest generation, URL parsing, error mapping |
| `data/local` | Room DB v3 (subscriptions, feed cache, videos, history + completion, collections, item fields, search history, settings, feed metadata), repositories, SQL query executor, import/export + migration tests |
| `media` | `MediaSessionService`, ExoPlayer setup, stream selection, MediaSource tree, `PlaybackController` |
| `feature/*` | Screens + ViewModels; each screen renders an ordered list of section ids. `feature/home` now goes through `MorphixCore` only |

## Architecture rules (phase 2)

- NewPipe types never leave `data/youtube`.
- Every visible building block takes an `@Immutable` `XxxProps` data class; screens keep runtime
  state (scroll, playback, loaded data) in ViewModels/service, never in props.
- One ExoPlayer in the playback service; the UI observes a `MediaController` and a `StateFlow`.
- Extraction always runs on `Dispatchers.IO`; failures become `SourceException(SourceError…)` and
  map to a friendly retry UI.
- Room schemas are exported under `data/local/schemas`; v3 carries real 1→2 and 2→3 migrations.
- `core/api`, `runtime/*` (from P3) and `agent` (from P6) are pure Kotlin/JVM and never import
  Android, Room, Media3 or `data/*`. Only `core/kernel` and native features touch `data/*`.
- Nothing above `core/kernel` sees `org.schabi.*`, `PagedResult` or Room entities. Queries are
  `Query` values; results are `Row` values; side effects are `Action` values; facts are `AppEvent`
  values.
- Local sources are live windows (up to 500 rows) and never use cursors; remote sources page in
  50-row chunks and return `PageResult.Page | PageResult.Failed`. Expected failures are values, not
  exceptions.

See `docs/decisions.md` for the non-obvious choices (AGP 9 built-in Kotlin, Nav3 ViewModel scoping,
RSS removal, poToken status, MediaItem extras vs tag, serializer discriminator collisions, cursor
expiry, Home's third query) and `PROGRESS.md` for verified results and known risks.

## License

GPL-3.0-or-later (NewPipe Extractor is GPL-3.0). See `LICENSE`.
