# Morphix — Phase 2 progress

Last updated: 2026-11-15
Branch: `phase2-core-api`

## Status

Phase 2 (Core capability API) is implemented. `MorphixCore` sits in front of every query, action
and event; `feature/home` now depends only on the contract; Room is at schema v3 with a real 2→3
migration; history recording and autoplay are application-scoped in `core/kernel`. There is no
intentional user-visible change.

Build state: `./gradlew lint test assembleDebug` **passes**. All six Compose screen tests pass on
the physical test device (vivo I2401, Android 16/API 36). The hidden debug screen was exercised on
that device against every source, including the network-backed ones.

## What was built

### `core/api` — Contract 1 (pure Kotlin/JVM)

- `Query(source, params, filters, sort, limit)`, typed `VideoFilters` (duration, Shorts, live,
  title terms, channel in/not-in, upload window, watch state, collection membership, collection
  field equality), `SortSpec` with catalog defaults.
- Sealed `Row` (`Video` with watch state/position/fields, `Channel`, `Collection` with item and
  completed counts), `PageResult.Page | PageResult.Failed`, `QueryState`,
  `ActionResult.Ok(createdId) | Rejected`, `Action` (the whole §3.3 catalog), `UiCommand`,
  `AppEvent` (the whole §3.3 event set).
- `CapabilityCatalog.Default`: eight sources with kind, row types, required/optional params,
  allowed filters, sorts, pagination, a per-source `maxLimit` (500 local / 50 remote) and one-line
  descriptions; every action and event with parameter payloads and descriptions.
- `QueryValidator` with structured `{code, field, message, hint}` errors: missing/unknown source,
  missing/unknown/invalid param, limit above the source's `maxLimit`, remote sort, unknown sort,
  filter not allowed, filter on a non-video source, invalid filter values.
- `MorphixJson` pins the `type` discriminator, encodes defaults and rejects unknown keys.
  `SourceError` became `@Serializable` with stable serial names so `QueryState.Failed` is JSON-safe.

### `data/local` — schema v3

- New `videos`, `collections`, `collection_items`, `item_fields` tables and DAOs.
- `watch_history.completedAt`; `record()` sets completion at ≥ 90 % or on end, stores the duration
  (not position 0) on end, and never clears completion on a later progress save.
- `feed_items.isLive` so the `isLive` filter is answered honestly instead of always failing.
- `MIGRATION_2_3` creates the tables, adds both columns, and backfills one `videos` row per video
  referenced by history or the feed. No user data is deleted.
- `RoomLocalQueryExecutor` builds parameterised SQL for `feed`, `history`, `collection`,
  `collections` and `subscriptions`, including every filter and catalog sort. Local observations
  are live across the whole requested window (up to 500 rows), always cursorless, and use Room's
  invalidation tracker. `LocalQueryExecutorTest` covers each filter/sort, unknown-value-fails,
  field equality, progress counts, the live window and cursorless results.

### `core/kernel` — `MorphixCore` implementation

- Local queries delegate to Room; remote sources post-filter page by page and fetch at most three
  provider pages per call. Remote rows are enriched with watch state and, when needed, collection
  membership.
- Remote cursors are tokens into a 32-entry LRU that holds the stateful `PagedResult`.
  `loadMore` returns `PageResult.Failed(expired)` for an evicted/mismatched cursor and
  `PageResult.Failed(invalid_query)` for an invalid query or any cursor sent to a local source;
  expected failures never throw across `MorphixCore`.
- Every action in the catalog is implemented with structured rejections (`not_found`,
  `invalid_argument`, `not_foreground`, `failed`). Navigation actions publish to a foreground-only
  `SharedFlow<UiCommand>` and are rejected when the shell is not collecting.
- Application-scoped playback observer: 5 s history save granularity, completion on end, progress
  events once per video per 25/50/75/90 threshold, `playback.started/paused/completed`,
  collection/item/subscription/feed events. Autoplay-next moved here from `AppViewModel` and
  respects the setting while backgrounded.

### Runtime consumers

- `HomeViewModel` now injects only `MorphixCore`: feed, continue-watching (`watchState =
  inProgress`) and a `limit = 1` subscriptions query for the empty state. The feed is observed with
  a growing limit (50 → 500, one page when the list nears its end); there is no `loadAllPages`,
  signature check or cursor loop. It no longer depends on `data/local` or `data/youtube`, and the
  Home screen test still passes.
- `AppViewModel` keeps settings, playback mirror, deep links and shell state only. `MorphixApp`
  collects `UiCommand` while the activity is `RESUMED`, handles open video/channel/back/message,
  follows autoplay via `playback.started`, and reports `screen.opened`.
- Debug-only screen reachable from Settings in debug builds: source presets for all eight sources,
  editable JSON query, Validate/Run/Load more, structured errors, row JSON and a live event tail
  with a real `feed.refresh` action button.

## Verification

### Build and JVM tests

```
./gradlew lint test assembleDebug          # passes
core/api       29 tests, 0 failures
data/local     66 tests, 0 failures
core/kernel    14 tests, 0 failures
data/youtube   11 tests, 0 failures
media           9 tests, 0 failures
core/designsystem 9 tests, 0 failures
```

The kernel suite includes remote three-page stopping, cursor expiry after 32 cached queries,
local cursor rejection, progress thresholds firing once, history recording with no UI, autoplay,
foreground command rejection, each action's happy path and rejection, the created collection id,
and remote watch-state enrichment. The data/local suite applies `MIGRATION_2_3` to a real SQLite
file with existing history and feed rows and proves the backfill.

### Screen tests (device I2401, Android 16)

```
:feature:home:connectedDebugAndroidTest       pass (2 tests)
:feature:search:connectedDebugAndroidTest     pass
:feature:video:connectedDebugAndroidTest      pass
:feature:channel:connectedDebugAndroidTest    pass
:feature:library:connectedDebugAndroidTest    pass
:feature:settings:connectedDebugAndroidTest   pass
```

The first run failed because the physical device was locked/asleep; after waking and dismissing the
keyguard all six passed. No test code changed.

### Debug screen against every source (physical device)

Installed over the Phase 1 database (so the 2→3 migration ran on real data):

| Source | Result |
|---|---|
| `feed` | 20 rows, no cursor (local sources are live; raise `limit` to widen) |
| `history` | 3 rows, no cursor |
| `collection` (`debug-track`) | 2 rows with item fields, no cursor |
| `collections` | 1 row (the seeded debug track), no cursor |
| `subscriptions` | 3 rows, no cursor |
| `search` (`kotlin`, videos) | 20 rows + cursor |
| `channelVideos` (`@NewPipe`) | 2 rows |
| `related` (`dQw4w9WgXcQ`) | 20 rows |
| Events tab | `FeedRefreshed(itemCount=27)` appeared live from the Refresh feed button |

After the accepted contract fixes were installed, the same screen was re-checked: `feed` returned
20 rows with no cursor, while `search` returned 20 rows with a cursor. Local sources no longer offer
a cursor and remote paging still works.

After installing over the Phase 1 database:

```
PRAGMA user_version = 3
videos row for the just-watched video exists with its channelId
watch_history has the new rows
```

### Playback / history moved to the kernel

- Opened a video: `dumpsys media_session` reported `state=PLAYING`; `watch_history` recorded the
  video at 42 s of 62 s with `completedAt` NULL (not completed).
- Pressed Home and waited 8 s: playback stayed `PLAYING`, and the kernel saved 53.7 s while the app
  was in the background. This is the application-scoped recorder working with no UI.
- `videos` was upserted with title and `channelId` (`UC_x5XG1OV2P6uZZ5FSM9Ttw`), so collection and
  history joins have metadata.

## Known issues / deviations

1. **Local sources reject `loadMore` by design.** They are live; callers raise `Query.limit` up to
   the catalog maximum (500) and re-observe. `PageResult.Failed(invalid_query)` is the documented
   response if a cursor is sent to a local source.
2. **Home makes a third query (`subscriptions`, limit 1).** The brief named two; the empty state
   still needs to distinguish no subscriptions from no uploads.
3. **The feed query is invalidated by `watch_history` and `collection_items` writes** — roughly
   every 5 s during playback. P3's query runtime must rely on `observe`'s `distinctUntilChanged`
   and stable row keys; components must not treat every emission as a fresh load or reset scroll.
4. **The debug screen is compiled into release builds** but only linked from Settings when
   `BuildConfig.DEBUG`. No release route exists; stripping it would need a debug source set and a
   second Hilt graph.
5. **`AppViewModel` still uses `VideoSource.parseLink` for deep links.** This is shell input parsing,
   not data access; moving it is deferred.
6. The `data/local` debug collection (`debug-track`) and its two items were inserted directly with
   `sqlite3` on the test device to demonstrate the collection source. They are device data, not
   repository data.
7. The physical device must be awake and unlocked for Compose instrumentation tests; a locked
   screen produces "No compose hierarchies found".
8. History rows written before v3 cannot be marked completed retroactively: the old app stored an
   ended video as position 0, which is indistinguishable from an unstarted one. `completedAt` is
   accurate from the first v3 install onward.

## Next step

`docs/prompts/phase3-definition-renderer.md` is written and awaiting review. No P3 code has been
written. After review, implement `runtime/definition`, `runtime/engine` and `runtime/ui`, move
Home/navigation/theme into the default definition, and delete `feature/home` only once the
replacement passes the Home screen test.

## Commands

```bash
# build + static checks
./gradlew lint test assembleDebug

# contract / storage / kernel tests
./gradlew :core:api:test :data:local:testDebugUnitTest :core:kernel:testDebugUnitTest

# live extractor tests (network)
./gradlew :data:youtube:testDebugUnitTest -Pnetwork=true

# install on a connected device/emulator
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.morphix/.MainActivity

# Compose screen tests (device/emulator)
./gradlew :feature:home:connectedDebugAndroidTest   # and search, video, channel, library, settings
```

## Commits on this branch

1. `P2: add core/api contract and local schema v3 with query execution`
2. `P2: implement MorphixKernel with remote paging, actions, events and app-scoped playback observers`
3. `P2: re-point Home at MorphixCore, add shell command bus and debug capability screen`
4. `P2: document the core API, schema v3 and verified exit demo`
5. `P2: accept the contract fixes — PageResult, per-source limits, ActionResult payload, live local windows`
