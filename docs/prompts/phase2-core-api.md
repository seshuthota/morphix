# Agent brief — Phase 2: Core capability API (Morphix)

You are a senior Android engineer working on **Morphix** in
`/home/curious/Documents/hermes-projects/Morphix`. Phase 1 (a working YouTube client) is complete.

Read first:
- `docs/v2-plan.md` — the plan. §2 (modules), §3 (Contract 1) and §6 P2 are your scope.
- `PROGRESS.md`, `docs/decisions.md`, `README.md` — current state, toolchain and conventions.

## 1. Objective

Put one typed capability API, `MorphixCore`, in front of everything the app can do: query data,
perform actions, observe events. Later phases build a definition-driven UI runtime and an AI agent
on top of it; neither will be allowed to touch repositories, `VideoSource` or the player directly.

**This phase has no user-visible change.** The app must look and behave exactly as it does now.

## 2. Non-goals

- No experience definition, renderer, patch engine, workflows, agent, LLM or chat UI.
- No redesign of existing screens. No new user-facing collections UI (the data layer only).
- No new libraries without a justification in `docs/decisions.md`.

## 3. Deliverables

### 3.1 `core/api` — pure Kotlin/JVM module, depends only on `core/model`

Define, all `@Serializable` with kotlinx.serialization:

- `Query(source, params, filters, sort, limit)` and the `VideoFilters` set from plan §3.2.
- `Row` sealed type: `Video`, `Channel`, `Collection` (with item count and completed count).
  `Video` carries watch state, position, and a `fields` map when it comes from a collection.
- `QueryState`: `Loading`, `Data(rows, cursor)`, `Failed(error)`; `Page(rows, cursor)`.
- `Action` sealed type and `ActionResult` (`Ok`, `Rejected(code, message)`) per plan §3.3.
- `AppEvent` sealed type per plan §3.3.
- `CapabilityCatalog`: for each source its kind (local/remote), required params, allowed filters,
  allowed sort fields and row type; for each action its parameters; for each event its payload
  fields. Every entry has a one-line description (the agent will read these later).
- `QueryValidator.validate(query, catalog): List<QueryError>` with structured errors
  (`code`, `field`, `message`, `hint`). Sorting a remote source, a missing required param, an
  unknown filter, a filter the source does not allow, and `limit > 50` are all errors.
- `interface MorphixCore` exactly as in plan §3.

JSON round-trip must be stable: a `Query` decoded from the JSON in plan examples must re-encode
to equivalent JSON. Use a class discriminator, never positional or reflective encoding.

### 3.2 `data/local` — schema v3

- New tables `videos`, `collections`, `collection_items`, `item_fields` (plan §3.4), with DAOs and
  repository interfaces in the existing style (`Repositories.kt`).
- `watch_history.completedAt` (nullable epoch millis). Set when position ≥ 90 % of a known
  duration or playback ended. Fix the current behaviour where an ended video is stored with
  position 0 and looks unstarted.
- `MIGRATION_2_3`, exported schema checked in, and a migration test in the style of
  `RoomSchemaV1Test`. Existing history rows must survive; backfill `videos` from `watch_history`
  and `feed_items`.
- Local query execution lives here: build the SQL for `feed`, `history`, `collection`,
  `collections`, `subscriptions` with the filter set and sorts. Parameterised queries only.

### 3.3 `core/kernel` — Android library implementing `MorphixCore`

- Depends on `core/api`, `core/model`, `data/youtube`, `data/local`, `media`. Hilt `@Singleton`,
  with an application-scoped `CoroutineScope`, started from `MorphixApplication`.
- Local sources: `observe` returns a live Flow backed by Room.
- Remote sources (`search`, `channelVideos`, `related`): post-filter; fetch at most 3 provider
  pages to fill `limit`; keep the stateful `PagedResult` behind an opaque cursor string in an LRU
  (size 32); an evicted cursor yields `Failed(Expired)`.
- Unknown value fails the filter (plan §3.2). Enrich remote video rows with watch state from
  history.
- Actions: implement the whole catalog. Navigation-type actions (`navigate`, `openVideo`,
  `openChannel`, `back`, `showMessage`) are published on a `uiCommands: SharedFlow` that the app
  shell collects; when nothing is collecting they return `Rejected("not_foreground", …)`.
- Events: derive `playback.*` from `PlaybackController.playback`. `playback.progress` fires once
  per video per threshold (25/50/75/90 %), not on every tick. Emit `collection.changed`,
  `item.fieldChanged`, `subscription.changed`, `feed.refreshed` from the corresponding writes.
- Move `recordWatchHistory()` and `watchForAutoplay()` out of `AppViewModel` into the kernel,
  preserving behaviour (5 s save granularity, autoplay setting respected, background playback
  keeps recording). `AppViewModel` keeps deep links and shell state only.

### 3.4 Proof of use

- Re-point `HomeViewModel` at `MorphixCore` (two queries: `feed`, and `history` with
  `watchState = inProgress`). It must no longer depend on `data/local` or `data/youtube`.
  The Home screen test must pass unchanged.
- A debug-build-only screen reachable from Settings: paste or pick a JSON `Query`, see validation
  errors or the first rows, tap "Load more"; a second tab shows a live tail of `events`.

## 4. Rules

1. `core/api` has no Android imports and no dependency on `data/*` or `media`.
2. Nothing outside `data/youtube` imports `org.schabi.*`. Nothing in `core/api` exposes
   `PagedResult`, Room entities or Media3 types.
3. Follow existing conventions: KSP, Hilt, JUnit 5 for JVM modules, JUnit 4 + Robolectric for
   Room, version catalog for every dependency.
4. Record every non-obvious choice in `docs/decisions.md`.

## 5. Tests required

- `core/api`: catalog-driven validator tests (each error code), JSON round-trips.
- `data/local`: migration 2→3 on a real SQLite file; each local source with each filter and sort;
  the unknown-fails-filter rule; `completedAt` transitions.
- `core/kernel` (Robolectric with a fake `VideoSource` and fake `PlaybackController`): remote
  post-filtering stops after 3 pages; cursor expiry; progress thresholds fire once; history is
  recorded with no UI attached; each action's happy path and one rejection.
- Existing suites: `./gradlew lint test assembleDebug` green, all six Compose screen tests green.

## 6. Definition of done

- Exit criteria of plan §6 P2 met and demonstrated on a device or emulator.
- `PROGRESS.md` updated with what was verified and how; `README.md` module map updated.
- `graphify update .` run after the code changes.
- Small, reviewable commits on a branch; do not push or merge without being asked.

If something in the plan turns out to be impossible or wrong against the real code, stop, write
the problem and your proposed change in `docs/decisions.md`, and continue with the smallest
deviation that keeps the `MorphixCore` contract intact.
