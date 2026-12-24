# Morphix

**An Android video app that users can reshape, screens and all, by asking for it.**

Most apps hard-code their screens. In Morphix the whole experience is data: the tabs, the theme,
every screen's layout, what each card does when tapped, and the automations that run on app events
all live in one versioned JSON **Experience Definition**. A runtime validates the definition and
renders it. An assistant can change it ("hide Shorts", "add a tab of unfinished tutorials", "pause
at the end of every video"), but only by proposing a patch that the user previews and applies, with
undo and full version history.

## Architecture: three contracts

```
 ┌───────────────────────────────────────────────────────────────┐
 │ 3. Agent           (agent/)                 pure Kotlin/JVM   │
 │    LLM tools that read the definition and propose a validated │
 │    patch or a checked list of collection actions. Nothing it  │
 │    writes runs as code; only the user's Apply commits it.     │
 ├───────────────────────────────────────────────────────────────┤
 │ 2. Experience      (runtime/definition, runtime/engine,       │
 │    runtime         runtime/ui)              pure Kotlin/JVM*  │
 │    Schema v6 definition: screens, components, queries, theme, │
 │    workflows. Validate → patch → new version; undo, reset,    │
 │    migrations v1→v6; a Compose renderer draws every screen.   │
 ├───────────────────────────────────────────────────────────────┤
 │ 1. Capabilities    (core/api, core/kernel)                    │
 │    MorphixCore: every query, action and event is a typed      │
 │    value (Query / Row / Action / AppEvent), checked against   │
 │    a capability catalog. Nothing above it sees YouTube,       │
 │    NewPipe, Room or Media3 types.                             │
 └───────────────────────────────────────────────────────────────┘
   data/youtube (NewPipe Extractor) · data/local (Room) · media (Media3)
   * runtime/ui is the Android/Compose renderer; the rest is JVM-only
```

Each layer only talks to the one below it through a typed contract, so the agent can be tested
against a scripted model, the runtime against plain JSON, and the capability API without a
device.

## What it does

- **A full client:** subscriptions, search, background and picture-in-picture playback, channels,
  comments, history, downloads, subscription import/export, deep links.
- **Definition-driven screens:** Home, Library, the tabs and the video screen are definition
  screens built from typed components (video lists, collections, progress, stats, buttons, tabs)
  over the user's own data.
- **Workflows:** declarative automations over app events, run by a workflow runtime with depth,
  self-trigger and rate limits, and a log of every run.
- **On-device "For you" feed:** ranked locally from watch history, subscriptions and frequently
  watched channels, with channel diversity rules. No account, and no server-side tracking.
- **The assistant:** a chat sheet on every screen; any OpenAI-compatible endpoint (including a
  local Ollama or LM Studio); keys sealed per profile in the Android Keystore; a probe that checks
  a model's tool calling, JSON reliability and context size before it is used; an eval harness
  with a live-provider mode.
  It also answers questions about a video from its captions, with times to tap.

About 62,000 lines of Kotlin and ~750 tests. The design decisions and their reasons are in
[`docs/decisions.md`](docs/decisions.md), the schema in
[`docs/experience-schema.md`](docs/experience-schema.md), and verified results and known risks in
[`PROGRESS.md`](PROGRESS.md).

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

A debug build scrolls slower than the real app, because Android cannot compile it ahead of time. For
daily use, or to measure speed, install the optimized build. It uses the same key, so it replaces a
debug build and keeps the data; `adb shell run-as` does not work on it.

```bash
./gradlew :app:assembleOptimized
adb install -r app/build/outputs/apk/optimized/app-optimized.apk
adb shell cmd package compile -m speed -f com.morphix
```

Live extractor integration tests (hit real YouTube; excluded from `test`):

```bash
./gradlew :data:youtube:testDebugUnitTest -Pnetwork=true
```

The assistant's live eval is opt-in and needs a model endpoint in the git-ignored `.env`
(`OPENAI_COMPAT_BASE_URL`, `OPENAI_COMPAT_API_KEY`, `OPENAI_COMPAT_MODEL`):

```bash
MORPHIX_LIVE_EVAL=1 ./gradlew :agent:test --tests '*LiveEvalTest*' --rerun-tasks
# one or more case names:
MORPHIX_LIVE_EVAL=1 MORPHIX_EVAL_ONLY='hide shorts|dark theme' ./gradlew :agent:test --tests '*LiveEvalTest*'
```

It writes per-case lines to `agent/build/live-eval.txt` and request pacing to
`agent/build/live-eval-progress.txt`. A comma-separated key list runs one worker per key (provider
limits are per key); `MORPHIX_EVAL_TPM` (default 6,000) is each worker's budget.
On the phone, the Assistant sheet's **Model** dialog keeps a list of OpenAI-compatible profiles,
picks the active one, and checks a new one's tool calling, JSON reliability and context size. Keys
are Keystore-encrypted per profile; with no active profile it uses the scripted demo model. A local
endpoint (Ollama, LM Studio) may use plain HTTP; the dialog warns that a key sent that way is
readable on the local network.

## Feeds, history and the player

Home is a definition screen. The stock definition has Continue watching and **For you**, the
endless main feed: related videos of the ~15 strongest watches (weighted by how much was watched and
how recently, at most three per channel), subscription uploads and uploads of channels watched often,
scored and mixed so no channel repeats within a few slots and no single seed fills more than 40% of
any ten. Related lists, YouTube categories and tags are cached on the device for three days; the
words in the tags boost matching titles, and trending videos join only when they match. When the
Assistant has a model configured, it names each watched video's interest ("Rust Programming",
"Cooking"); those names balance the feed and appear in **Settings → For you**, where interests
can be removed and hidden channels shown again. Cards carry "Not interested" and "Don't recommend
channel". The subscriptions feed alone is the
Subscriptions screen, and **Trending** (YouTube's gaming, music, trailer and podcast charts mixed;
`params.category` picks one) stays available as a source and as the Music, Live and Gaming tabs. History rows have a **Remove from history** action. Demo patches 1–10
are in `DemoPatches` and in Settings → Experience debug on a debug build; patch 10 shows the schema
v5 look-and-feel fields (font, colour style, true black, card surface, tab labels).

History lives in Library (per-row removal) and can be cleared in Settings after a confirmation.
The video screen keeps the player pinned above a scrolling page (title, channel, action pills,
description card, a comments teaser that opens a sheet, related videos). The player is immersive:
top gradient with back/title/captions/settings, centre play/next, a thin seek bar, ±10 s, PiP and
fullscreen; dragging horizontally seeks and vertically adjusts
brightness/volume; the settings dialog holds speed, quality and captions; description timestamp
lines become clickable chapters.

Compose screen tests (device/emulator):

```bash
./gradlew :runtime:ui:connectedDebugAndroidTest   # Home/Library equivalence (definition renderer)
./gradlew :feature:search:connectedDebugAndroidTest
# video, channel, settings likewise
```

## Module map

| Module | Responsibility |
|---|---|
| `app` | Hilt application, MainActivity, Nav3 host (one back stack per definition tab, pushed screens with params), the row of tabs at the top and theme from the definition, shell overflow menu (Settings/Undo/Version history/Reset), native Version history, Workflow runs and Add-to-collection sheet (with type picker), app-scoped `WorkflowRuntime`, Undo snackbar, mini player, deep links, foreground `UiCommand`/event shell, debug-only capability and experience screens |
| `core/model` | Pure Kotlin domain models, paging, settings, playback state, `SourceError` |
| `core/api` ★ | Contract 1: `MorphixCore`, typed `Query`/`Row`/`Action`/`AppEvent`, `CapabilityCatalog`, `QueryValidator`; pure Kotlin/JVM |
| `core/kernel` | Implements `MorphixCore` over Room, `VideoSource` and `PlaybackController`; app-scoped history recording, autoplay, events and remote page cursors |
| `core/designsystem` | Theme, props-driven components (`VideoCard`, `ChannelRow`, `CommentRow`, `MiniPlayerBar`, state views), formatters |
| `data/youtube` | The only module that imports `org.schabi.newpipe.*`; implements `VideoSource`, downloader, DASH manifest generation, URL parsing, error mapping |
| `agent` ★ | Contract 3 (P6): `ChatModel` interface, agent tools (read the definition and catalog, preview a query, propose a patch, propose collection actions), the loop with context trimming, plain-language change describer, eval harness with a live-provider mode and per-key workers, an OpenAI-compatible HTTP client, a capability probe (tool calling, JSON, context), and the scripted stand-in model; pure Kotlin/JVM, no vendor SDK |
| `runtime/definition` ★ | Contract 2, schema v5 (look-and-feel theme fields, tab labels and icons, tile cards): Experience Definition model, query templates with screen-param refs, component registry (six P4 components plus VideoList/SearchBar/Text/Spacer), collection types, video screen, workflows with fixed conditions, validator with errors and warnings, patches, codec + 1→2, 2→3, 3→4 and 4→5 migrations, JSON Schema, default definition, Demo 1/2/3 patches, version-store and workflow-run-store ports; pure Kotlin/JVM |
| `runtime/engine` | `DefinitionEngine` (load with fallback, schema upgrade, apply/undo/reset/restore, versions, warnings), query runtime, pagination, action resolution with item/screen/event refs, `ScreenController`, `ScreenStateRegistry`, app-scoped `WorkflowRuntime`; pure Kotlin/JVM |
| `runtime/ui` | Compose renderer for definition screens (`DynamicScreen`, 12-track grid layout, all components, Tabs, card overflow menus, theme mapping) |
| `data/local` | Room DB v5 (definition versions + head, workflow runs, subscriptions, feed cache, videos, history + completion, collections, item fields, search history, settings, feed metadata), repositories, SQL query executor, import/export + migration tests |
| `media` | `MediaSessionService`, ExoPlayer setup, stream selection, MediaSource tree, `PlaybackController` |
| `feature/*` | Native screens + ViewModels (search, video, channel, settings). `feature/home` was removed in P3 and `feature/library` in P4: both are definition screens now |

## Architecture rules (phases 2–4)

- NewPipe types never leave `data/youtube`.
- Every visible building block takes an `@Immutable` `XxxProps` data class; screens keep runtime
  state (scroll, playback, loaded data) in ViewModels/service, never in props.
- One ExoPlayer in the playback service; the UI observes a `MediaController` and a `StateFlow`.
- Extraction always runs on `Dispatchers.IO`; failures become `SourceException(SourceError…)` and
  map to a friendly retry UI.
- Room schemas are exported under `data/local/schemas`; v5 carries real 1→2, 2→3, 3→4 and 4→5 migrations.
- Workflows are app-scoped: one event at a time, depth ≤3, no self re-trigger in a chain, at most one run per workflow per second, and every attempt is logged.
- The definition is the only source of theme, tabs, video-screen layout and behaviour. Every change is a
  validated patch that becomes a new version; invalid input changes nothing and returns structured
  errors. Warnings never block a commit. Definitions encode canonically (defaults omitted).
- The agent can only propose a validated patch, or collection actions that run after the user
  confirms them; nothing it produces is executed as code. Only the
  user's Apply commits it, through `DefinitionEngine.apply` with source `agent`, so Undo and version
  history work.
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
expiry, Home's third query, Shorts detection, screen state scoping, HCT seed colours, canonical
JSON, schema v2/v3, the schema upgrades, the definition Library and workflow semantics) and
`PROGRESS.md` for verified results and known risks.

## License

GPL-3.0-or-later (NewPipe Extractor is GPL-3.0). See `LICENSE`.
