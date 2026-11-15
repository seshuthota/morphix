# Agent brief — Phase 3: Experience definition, runtime and Home (Morphix)

You are a senior Android engineer working on **Morphix** in
`/home/curious/Documents/hermes-projects/Morphix`. Phases 1 and 2 are complete: the app is a working
YouTube client and `MorphixCore` (Contract 1) is the only surface above data/playback.

Status: **reviewed and approved** (2026-11-15) with the changes folded in below. The review answers
are recorded as R1–R9 in §7 so later phases can cite them.

Read first:
- `docs/v2-plan.md` — §1 (D1, D2, D6, D7), §4 (Contract 2), §6 P3.
- `docs/prompts/phase2-core-api.md` — the accepted contract, especially `PageResult`, per-source
  `maxLimit`, and the debug screen conventions.
- `PROGRESS.md`, `docs/decisions.md`, `README.md` — current state, decisions and module map.

## 1. Objective

Make the app's Home screen, navigation and theme come from one **Experience Definition** stored in
Room and interpreted by a runtime. A user (or, later, an agent) can change the definition by
ID-addressed patch operations. Nothing in the definition is executed as code.

**Demo 1 must work by hand-written patch, with no AI:** hide Shorts, switch Home to a compact list,
reorder sections and change the theme — live, no restart, scroll position kept, one-tap undo, and
the change survives process death.

## 2. Non-goals

- No agent, LLM, chat UI, provider profiles, eval harness or natural-language input (P6).
- **The P3 schema defines only what P3 interprets (R4).** `workflows`, `collectionTypes`,
  `videoScreen`, the `Tabs` container, screen `params`, `screen.param.*` and `event.*` refs, and the
  ops that only touch them (`set_video_screen`, `upsert_collection_type`, `upsert_workflow`,
  `remove_workflow`) are **absent** from the schema, validator and JSON Schema. Each is added in its
  own phase with a `schemaVersion` bump and a tested migration. An unknown key is a decode error.
- No presets (R1). No custom user screens beyond what the generic renderer already supports, no
  collection types UI and no per-track screens (P4). Library stays native in P3.
- No Search or Channel migration into the definition (P8).
- No redesign of native video, search, channel, library or settings screens.
- No new libraries without a justification in `docs/decisions.md`.

## 3. Deliverables

### 3.1 `runtime/definition` — pure Kotlin/JVM (Contract 2)

Depends only on `core:model` and `core:api`; no Android, Room, Media3 or `data/*`.

- **Schema v1** (all `@Serializable`, stable discriminators, unknown keys rejected):
  ```
  Experience(
    schemaVersion = 1,
    theme,          // mode system|light|dark, dynamicColor, seedColor "#RRGGBB"?,
                    // density compact|comfortable, cornerRadius none|small|medium|large,
                    // typeScale small|default|large
    navigation,     // tabs[{id, screen, label, icon}], startScreen
    contentRules,   // hideShorts, blockedKeywords[], blockedChannels[], minDurationSec?
    dataSources{},  // name -> core/api Query. Components bind by name only.
    screens[]       // {id, title, root: Node}
  )
  Node = container {id, kind: column | row | grid | section, columns? (grid), title? (section), children}
       | component {id, component, props{}, data?, onItemClick?}
  ActionSpec = {action: <catalog action name>, args: {name: literal | {"ref": "item.<field>"}}}
  ```
- **Refs (P3):** only `item.*` on a component's `onItemClick`/`emptyAction` — `item.id`,
  `item.url`, `item.title`, `item.channelId`, `item.channelUrl` for video rows. No expression
  language, no interpolation, no code.
- **Native screens are addressable (R5).** `native.search`, `native.library` and `native.settings`
  are reserved screen ids. Navigation tabs and `navigate` actions may reference them; the validator
  knows them; no other id may start with `native.`.
- Every node, screen and data source has a stable `id`. Patches and runtime state (scroll position,
  selected tab) are keyed by it.
- **Limits enforced statically:** 20 screens, 40 nodes per screen, depth 4, 30 data sources,
  5 tabs.
- **Component descriptors (R2).** The registry is the single authority: renderer, validator, JSON
  Schema generator and the future agent all read it. Each descriptor declares prop names, types,
  defaults, ranges/enums, accepted row types and a one-line description.

  | Component | Props |
  |---|---|
  | `VideoList` | `layout` list\|grid\|carousel; `columns` 1–4 (grid only); `cardStyle` standard\|compact\|large (grid layout always uses the grid card); `showDuration`, `showViews`, `showUploadDate`, `showChannelName`, `showChannelAvatar`, `showProgress`; `titleMaxLines` 1–3; `thumbnailRatio` 16:9\|4:3\|1:1 (enum); `maxItems` 1–50 (when not paginating); `paginate`; `whenEmpty` hide\|message; `emptyMessage`; `emptyAction` {label, action} (optional). Requires `data` (video rows). Default `onItemClick` = `openVideo` with `videoId = item.id`; the video screen resumes from the saved position when no start time is given. Corner radius comes from the theme, not the card. No `title` prop. |
  | `SearchBar` | `placeholder`. Submitting navigates to the native search screen with the text. |
  | `Text` | `text` (≤ 200 chars), `style` title\|body\|caption, `align` start\|center\|end. |
  | `Spacer` | `size` s\|m\|l. |

  Containers: `section` has the `title` and **hides itself when every child is empty** — that is how
  "Continue watching" disappears. `grid` has `columns` 1–4. `column` and `row` have no props.
- **Patch operations**, ID-addressed and applied as one transaction (all or nothing):
  `set_props`, `insert`, `move`, `remove`, `add_screen`, `remove_screen`, `set_data_source`,
  `remove_data_source`, `set_theme` (partial), `set_navigation` (partial), `set_content_rules`
  (partial). Insert/move indices are clamped to the parent's bounds.
- **Validator** with structured `{code, targetId, message, hint}` errors:
  1. structural — decodes, known component, prop types/ranges/enums, unique ids, id syntax,
     reserved `native.` prefix, limits;
  2. referential — every `data` name, screen id and `ref` resolves; each query is legal for its
     source per `CapabilityCatalog` (wrapping `QueryValidator`); the component accepts that row
     type; action names and arguments match the catalog;
  3. semantic — 1–5 nav tabs, start screen is a tab, `native.library` stays a tab (Settings, the
     debug panel and Undo live behind it until P4's shell safe mode), at most one paginating list
     per screen and only where it can be flattened (ancestors are `column`/`section` only);
  4. renderability is guaranteed by a total renderer plus render fuzz tests, not runtime checks.
- **JSON Schema generator** from the descriptors (for the P6 agent; tests assert it is complete and
  valid, and contains no P4+ concepts).
- **`defaultExperience()`** matching the current Home: a "Continue watching" section (history,
  `inProgress`, carousel, compact cards) above a "Latest" section (feed, standard list, paginating,
  empty message with an "Import subscriptions" action to `native.library`), system theme, Home /
  Search / Library tabs, Shorts visible until the user hides them.
- **Migrations scaffold** from `schemaVersion` onward; a definition from an older version either
  migrates or is rejected with a structured error; a newer one is rejected.
- **`DefinitionVersionStore` port (R1)** using only plain types: version id, parent id, JSON string,
  source (`default | manual | agent`), summary, request, createdAt. No `Experience` type crosses it.

### 3.2 `data/local` — schema v4

- `definition_versions(id, parentId, json, source, summary, request, createdAt)` and a single-row
  `definition_head(slot = 0, versionId)` table. The head is **not** stored in `settings`.
- `RoomDefinitionVersionStore` implements the port and owns the atomic "insert version + move head"
  transaction. It keeps at most 200 versions and prunes the oldest ones that are neither the head
  nor one of the head's last 50 ancestors.
- `MIGRATION_3_4`, exported schema, and a migration test on a real SQLite file that proves existing
  history, collections, item fields, subscriptions and settings survive.
- Seeding happens only when the store is empty. Never overwrite a user head on upgrade.

### 3.3 `runtime/engine` — pure Kotlin/JVM

Depends on `runtime/definition` and `core/api` only.

- **Definition engine**: load head → apply patch → validate → `store.commit` → publish
  `StateFlow<Experience?>`. Undo moves the head to the parent. Reset commits the built-in default
  as a new (undoable) version. A mutex serialises commits.
- **Seeding (R3)**: when the store is empty, the app's seed copies the user's current `themeMode`
  and `dynamicColor` from `AppSettings` into the default definition. After that nothing reads them
  from `AppSettings`.
- **Fallback**: on launch, decode/validate the head; fall back to the nearest valid ancestor (and
  move the head there), then to the built-in default. Report which path was taken.
- **Content rules (R6)**: global `contentRules` merge into **discovery sources only** — `feed`,
  `search`, `channelVideos`, `related`. They never touch `history`, `collection`, `collections` or
  `subscriptions`; a user's own saved Short must not vanish. On discovery sources the rules always
  win (`hideShorts` forces `isShort = false`, keywords/channels are unioned, `minDurationSec` raises
  the floor) and a data source cannot opt out.
- **Query runtime**: resolve a screen's data sources (after the content-rule merge) to
  `MorphixCore.observe` flows; share one handle per distinct effective `Query`; keep the last rows
  while re-observing; `distinctUntilChanged` + stable row keys so the ~5 s history-driven feed
  invalidation never resets scroll or shows a spinner.
- **Pagination (R8)**: local source — re-observe with a larger limit (one page of the data source's
  own `limit` at a time, up to the catalog `maxLimit`), keeping the previous rows on screen. Remote
  source — `loadMore(cursor)`; on `Failed(expired)` restart from the first page without clearing the
  list until the new rows arrive.
- **Action dispatch**: resolve an `ActionSpec` with the item row into a `core/api Action` and call
  `MorphixCore.perform`. `collection.create` returns `ActionResult.Ok(createdId)`.
- **Safe-mode hooks**: `undoLast()`, `listVersions()`, `resetToDefault()` exposed to the native
  shell. P3 needs one-tap undo; the full safe-mode UI is P4.

### 3.4 `runtime/ui`

- A renderer from a typed `Experience` + query runtime. It must be **total**: every valid
  definition renders, enforced by property/fuzz tests.
- **Scrolling rule**: a screen is one lazy vertical grid. `list`/`grid` VideoLists under
  `column`/`section` flatten their items into it with spans; carousels are single items containing a
  lazy row; content under `row`/`grid` containers renders inline (bounded by `maxItems`). No nested
  vertical scrolling can be created by a definition. At most one list per screen paginates.
- **Screen states**: the paginating list owns the screen's full-page loading, error and empty
  states. One empty message with an "Import subscriptions" action is enough.
- **Pull-to-refresh is a renderer rule, not schema**: it performs `feed.refresh` when any data
  source on the screen uses `feed`, and re-observes remote sources otherwise. A screen that uses
  `feed` also refreshes once when first shown and when subscriptions go from none to some.
- Theme engine maps the definition theme to `MorphixTheme`: mode, seed colour, dynamic colour,
  density, corner radius and type scale. A theme patch recomposes without recreating the player or
  resetting scroll.
- Runtime UI state (scroll position, selected tab) is keyed by screen/node id and lives outside the
  definition; a definition patch must not reset it.
- Port the Home screen test to the renderer and keep its assertions (Continue watching, Latest,
  video opens, empty state points to import). `feature/home` may be deleted **only after** the
  replacement test passes.

### 3.5 App shell

- Navigation tabs and labels come from `navigation.tabs`; a tab points at a definition screen or a
  reserved native id. `navigate` to a tab's screen selects that tab; to another definition screen
  pushes it; to `native.settings` pushes Settings.
- **Theme (R3)**: the definition is the single source of truth. The Settings theme rows read the
  definition theme and write `set_theme` patches with `source = manual`.
- The video, search, channel, library and settings screens stay native and usable.
- **Hidden debug panel** (debug builds only, reachable from Settings): apply a hand-written patch
  JSON, show structured validation errors, show the current head/version list, one-tap Undo, and
  reset to default. The Demo 1 patches are presets in the panel.
- A committed patch shows a snackbar with **Undo** (one tap).
- Deep links, mini player, background playback, watch-history recording and autoplay continue to
  work.

## 4. Rules

1. **Module boundaries are hard.** `runtime/definition` and `runtime/engine` depend on `core/api`
   (and `runtime/definition`), never on `data/*`, `media`, Android, Room or Media3. Only
   `core/kernel` and native features touch `data/*`. Only `app` wires everything.
2. Nothing above `core/kernel` sees `org.schabi.*`, `PagedResult`, `PageResult` internals or Room
   entities.
3. Definitions and user data are separate (D6). Undo/reset never deletes collections, progress or
   notes. A definition referencing a deleted screen leaves user data orphaned, not deleted.
4. Every schema change ships a Room migration and a migration test; no migration may delete
   collections, progress or notes.
5. Use the existing toolchain: KSP, Hilt, Room with exported schemas, kotlinx.serialization, version
   catalog for every dependency, JUnit 5 for pure modules, JUnit 4 + Robolectric for Room and
   Compose-on-JVM.
6. Follow the existing Compose props pattern (`@Immutable` `XxxProps`) in `runtime/ui`; do not put
   loaded data or scroll state in props.
7. Record every non-obvious choice in `docs/decisions.md`; small reviewable commits on a
   `phase3-definition-renderer` branch; do not push or merge.

## 5. Tests required

- **`runtime/definition`** (JUnit 5):
  - decode/re-encode the default definition; stable JSON; unknown keys rejected;
  - each patch op: happy path, missing id, wrong parent, index clamping, one transaction;
  - each validator code (structural, referential, semantic), including limits, unknown component,
    bad prop type/range/enum, duplicate id, reserved prefix, missing data source, unknown
    screen/ref, unknown native screen, query illegal for its source, row type mismatch, no nav tab,
    missing start screen, `native.library` tab removed, two paginating lists, paginate under a row;
  - JSON Schema contains every P3 component and prop, and no P4+ concept;
  - property/fuzz tests: random valid definitions and random patch sequences never crash, either
    accept a valid definition or return structured errors; limits hold after every accepted patch;
  - migration scaffold: current version passes, newer rejected, older migrates through the chain or
    is rejected.
- **`data/local`**: migration 3→4 on a real SQLite file; versions round-trip, parent chain, head
  move, pruning keeps head + 50 ancestors; existing user data survives.
- **`runtime/engine`**:
  - apply/publish/undo/reset with a fake store; seed only when empty;
  - invalid head falls back to the nearest valid ancestor then default;
  - query runtime shares one handle per distinct query and keeps last rows while re-observing;
    local pagination grows the limit; remote `loadMore`; expired cursor restarts without clearing;
  - content rules merge into discovery sources only;
  - action dispatch resolves refs.
- **`runtime/ui`** — **JVM with Robolectric (R9)** so they run in `./gradlew test`:
  - each P3 component with key prop combinations;
  - one lazy grid per screen; carousel; grid spans; section hiding; max-one-paginating list;
  - render fuzz/property test for valid definitions.
- **Device tests**: the Home equivalence test (Continue watching, Latest, click opens video, empty
  state) and the Demo 1 run.
- **Existing suites**: `./gradlew lint test assembleDebug` green; all Compose screen tests that
  still exist pass on a device.

## 6. Definition of done

- **Shorts detection verified first (R7)**: confirm on the device that `isShort` is populated for
  feed rows fetched through channel tabs. If it is not, add detection in the data layer (the
  `/shorts/` URL, then a duration fallback) and record it in `docs/decisions.md`.
- Demo 1 works **by hand-written patch on a device**, with no AI:
  1. hide Shorts;
  2. switch Home to a compact list;
  3. reorder sections (subscriptions first);
  4. change the theme;
  5. live update without restart, scroll position preserved;
  6. one-tap undo;
  7. force-stop/relaunch keeps the new definition;
  8. reset to default works.
- `docs/experience-schema.md` is committed with the default definition JSON and the exact patch JSON
  for each Demo 1 step; both are included in the phase report.
- `feature/home` is deleted only after the replacement passes the same screen test.
- `PROGRESS.md` updated with what was verified and how; `README.md` module map and
  `docs/decisions.md` updated.
- `graphify update .` run after code changes.
- Small, reviewable commits on `phase3-definition-renderer`; do not push or merge.
- **Stop for review before P4.**

If something in the plan is impossible against the real code, stop, write the problem and the
proposed change in `docs/decisions.md`, take the smallest deviation that keeps the three contracts
intact, and call it out in the phase report.

## 7. Review record (2026-11-15)

- **R1 Store split.** Port in `runtime/definition`, plain types only; `data/local` implements it and
  owns the transaction; head in its own single-row table; ≤ 200 versions, never pruning the head or
  its last 50 ancestors; presets deferred.
- **R2 Component props.** As in the §3.1 table. Section owns titles and hides when empty.
- **R3 Theme.** Definition is the single source of truth; Settings writes `set_theme`
  (`source = manual`); seed copies `themeMode`/`dynamicColor` once.
- **R4 Scope.** Nothing P3 does not interpret is in the schema; later phases add it with a version
  bump and migration.
- **R5 Native ids.** `native.search`, `native.library`, `native.settings`.
- **R6 Content rules.** Discovery sources only; rules always win there.
- **R7 Shorts.** Verify on device before claiming Demo 1.
- **R8 Pagination.** Local grows the limit; remote pages and restarts on expiry without clearing.
- **R9 Tests.** Renderer fuzz and component tests on the JVM with Robolectric; device tests for
  Home equivalence and Demo 1.
