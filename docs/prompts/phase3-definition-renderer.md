# Agent brief — Phase 3: Experience definition, runtime and Home (Morphix)

You are a senior Android engineer working on **Morphix** in
`/home/curious/Documents/hermes-projects/Morphix`. Phases 1 and 2 are complete: the app is a working
YouTube client and `MorphixCore` (Contract 1) is the only surface above data/playback.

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
- No workflows/triggers/actions engine (P5). The schema may carry `workflows`, but nothing runs them.
- No custom user screens beyond the default Home screen, no collection types UI and no per-track
  screens (P4). Library stays native in P3.
- No Search or Channel migration into the definition (P8).
- No redesign of native video, search, channel, library or settings screens.
- No new libraries without a justification in `docs/decisions.md`.

## 3. Deliverables

### 3.1 `runtime/definition` — pure Kotlin/JVM (Contract 2)

Depends only on `core:model` and `core:api`; no Android, Room, Media3 or `data/*`.

- **Schema** (all `@Serializable`, stable discriminators):
  ```
  Experience(
    schemaVersion,
    theme,                 // mode, seed colour, dynamic colour, density, corner radius, type scale
    navigation,            // tabs[{id, screen, label, icon}], startScreen
    contentRules,          // hideShorts, blockedKeywords, blockedChannels, minDurationSec
    collectionTypes[],     // {id, name, fields[{key, type: bool|int|text|enum|timestamp, values?}]}
    dataSources{},         // name -> core/api Query
    screens[],             // {id, title, params[], root: Node}
    videoScreen,           // section order/visibility + player props for the native video screen
    workflows[]            // {id, name, enabled, trigger, conditions[], actions[]}
  )
  Node = Container(id, kind: Column | Row | Grid(cols) | Tabs | Section(title), children)
       | Component(id, type, props, data?, onItemClick?)
  ```
- **Values are literals or refs**: `{"ref":"screen.param.collectionId"}`, `{"ref":"item.id"}`,
  `{"ref":"event.videoId"}`. No expression language, no interpolation, no code.
- Every node, screen, data source and workflow has a stable `id`. Patches and runtime state (scroll
  position, selected tab) are keyed by it.
- **Limits enforced statically**: 20 screens, 40 nodes per screen, depth 4, 30 data sources,
  20 workflows, 5 actions per workflow.
- **Component descriptors** for the P3 registry: `VideoList` (`layout` = `list | grid | carousel`,
  card props from `VideoCardProps`, `paginate`), `SearchBar`, `Text`, `Spacer`. Each descriptor
  declares prop names, types, defaults, ranges/enums, accepted row types and a one-line description
  for the agent. The registry is the single authority: the renderer, validator, JSON Schema
  generator and future agent all read it.
- **Patch operations**, ID-addressed and applied as one transaction:
  `set_props`, `insert`, `move`, `remove`, `add_screen`, `remove_screen`, `set_data_source`,
  `remove_data_source`, `set_theme`, `set_navigation`, `set_content_rules`, `set_video_screen`,
  `upsert_collection_type`, `upsert_workflow`, `remove_workflow`.
- **Validator** with structured `{code, targetId, message, hint}` errors:
  1. structural — decodes, known types, prop types/ranges/enums, unique ids, limits;
  2. referential — every `data` name, screen id, collection type, field key and `ref` resolves;
     each query is legal for its source per `CapabilityCatalog`; the component accepts that row type;
     sorting/limits obey the per-source `maxLimit`;
  3. semantic — at least one nav tab, start screen exists, `Player` section present on the video
     screen, no self-retriggering workflow;
  4. renderability is guaranteed by a total renderer plus render fuzz tests, not runtime checks.
- **JSON Schema generator** from the descriptors (for the P6 agent; tests assert it is complete and
  valid).
- **`defaultExperience()`** matching the current Home: Continue watching above Latest, feed cards,
  system theme, Home/Search/Library tabs, Shorts visible until the user hides them.
- **Migrations scaffold** from `schemaVersion` onward; a definition from an older version either
  migrates or is rejected with a structured error.

### 3.2 `data/local` — schema v4

- New `definition_versions(id, parentId, json, createdAt, source: default|manual|agent|preset,
  summary, request)` table, DAO and repository.
- `MIGRATION_3_4`, exported schema, and a migration test that proves existing history, collections,
  subscriptions and settings survive.
- The Room implementation implements a **port declared in `runtime/definition`** (for example
  `DefinitionVersionStore`). `runtime/*` must not depend on `data/local`.
- Seed the default definition only when the store is empty. Never overwrite a user head on upgrade.

### 3.3 `runtime/engine`

Depends on `runtime/definition` and `core/api` only.

- **Definition engine**: load head → apply patch → validate → commit one Room transaction (insert
  version, move head) → publish `StateFlow<Experience>`. Undo moves head to the parent. Presets are
  named pointers. A mutex serialises commits.
- **Fallback**: on launch, decode/validate the head; fall back to the last valid parent, then to the
  built-in default. Report which path was taken.
- **Query runtime**: resolve a screen's `dataSources` to `MorphixCore.observe` flows, share one flow
  per distinct `Query`, keep the last `QueryState.Data` while a new local observation starts, and
  use `distinctUntilChanged` + stable row keys. The feed query is invalidated by `watch_history` and
  `collection_items` writes (about every 5 s during playback); the runtime must not reset scroll or
  show a loading spinner on those emissions.
- **Theme state**: publish the definition theme as a typed value the UI can consume.
- **Content rules**: merge global `contentRules` into every video query (hide Shorts, blocked
  keywords/channels, minimum duration) before observing.
- **Action dispatch**: resolve a component action/`onItemClick`/`onSubmit` to a `core/api Action` and
  call `MorphixCore.perform`; refs resolve from screen params, item and event. `collection.create`
  now returns `ActionResult.Ok(createdId)`.
- **Safe mode hooks**: `undoLast()`, `listVersions()`, `resetToDefault()` exposed to the native shell.
  P3 needs one-tap undo; the full safe-mode UI can be finished in P4.

### 3.4 `runtime/ui`

- A renderer from a typed `Experience` + query runtime. It must be **total**: every valid definition
  renders, enforced by property/fuzz tests.
- **Scrolling rule**: a screen is one lazy vertical grid. Vertical lists and grids flatten their
  items into it with spans; carousels are single items containing a lazy row. No nested vertical
  scrolling can be created by a definition. At most one list per screen paginates.
- P3 components: `VideoList` (list/grid/carousel, card props from `VideoCardProps`, optional
  pagination), `SearchBar` (submits an action), `Text`, `Spacer`.
- Theme engine maps the definition theme to `MorphixTheme`: mode, seed colour, dynamic colour,
  density, corner radius and type scale. A theme patch recomposes without recreating the player or
  resetting scroll.
- Runtime UI state (scroll position, selected tab) is keyed by node id and lives outside the
  definition; a definition patch must not reset it.
- Port the Home screen test to the renderer and keep its assertions (Continue watching, Latest,
  video opens, empty state points to import). `feature/home` may be deleted **only after** the
  replacement test passes.

### 3.5 App shell

- Navigation tabs and labels come from `navigation.tabs`; Home is the dynamic screen, Search and
  Library remain native in P3. At least Home, Search and Library must remain reachable; an unknown
  P3 tab/screen is reported, not silently broken.
- Theme comes from the definition. Settings must not silently disagree: either wire its theme rows
  to `set_theme` patches or remove them and expose theme through the definition/debug panel. Record
  the choice.
- The video, search, channel, library and settings screens stay native and usable.
- **Hidden debug panel** (debug builds only, reachable from Settings): apply a hand-written patch
  JSON, show structured validation errors, show the current head/version, one-tap Undo, and reset to
  default. It must be possible to run the Demo 1 patches from the panel.
- Deep links, mini player, background playback, watch-history recording and autoplay continue to
  work.

## 4. Rules

1. **Module boundaries are hard.** `runtime/definition` and `runtime/engine` depend on `core/api`
   (and `runtime/definition`), never on `data/*`, `media`, Android, Room or Media3. Only
   `core/kernel` and native features touch `data/*`. Only `app` wires everything.
2. Nothing above `core/kernel` sees `org.schabi.*`, `PagedResult`, `PageResult` internals or Room
   entities.
3. Definitions and user data are separate (D6). Undo/reset never deletes collections, progress or
   notes. A definition referencing a deleted screen/type leaves user data orphaned, not deleted.
4. Every schema change ships a Room migration and a migration test; no migration may delete
   collections, progress or notes.
5. Use the existing toolchain: KSP, Hilt, Room with exported schemas, kotlinx.serialization, version
   catalog for every dependency, JUnit 5 for pure modules, JUnit 4 + Robolectric for Room.
6. Follow the existing Compose props pattern (`@Immutable` `XxxProps`) in `runtime/ui`; do not put
   loaded data or scroll state in props.
7. Record every non-obvious choice in `docs/decisions.md`; small reviewable commits on a
   `phase3-definition-renderer` branch; do not push or merge.

## 5. Tests required

- **`runtime/definition`** (JUnit 5):
  - decode/re-encode the default definition; stable JSON;
  - each patch op: happy path, missing id, wrong parent, index clamping, one transaction;
  - each validator code (structural, referential, semantic), including limits, unknown component,
    bad prop type/range/enum, duplicate id, missing data source, unknown screen/type/field/ref,
    query illegal for its source, row type mismatch, no nav tab, missing start screen, missing
    player;
  - JSON Schema contains every P3 component and prop;
  - property/fuzz tests: random valid definitions and random patch sequences never crash, either
    accept a valid definition or return structured errors; limits hold after every accepted patch;
  - migration from the previous schema version.
- **`data/local`**: migration 3→4 on a real SQLite file; definition versions round-trip, parent
  chain and head move; existing user data survives.
- **`runtime/engine`**:
  - apply/publish/undo/preset with a fake store;
  - invalid head falls back to the last valid parent then default;
  - query runtime shares one flow per distinct query and keeps last data while re-observing;
  - content rules merge into video queries;
  - action dispatch resolves refs.
- **`runtime/ui`** (Compose, device/emulator):
  - each P3 component with key prop combinations;
  - one lazy grid per screen; carousel; grid spans; tabs; max-one-paginating list;
  - Home equivalence test: Continue watching, Latest, click opens video, empty state;
  - render fuzz/property test for valid definitions.
- **Existing suites**: `./gradlew lint test assembleDebug` green; all Compose screen tests that
  still exist pass on an emulator/device.

## 6. Definition of done

- Demo 1 works **by hand-written patch on a device**, with no AI:
  1. hide Shorts;
  2. switch Home to a compact list;
  3. reorder sections (subscriptions first);
  4. change the theme;
  5. live update without restart, scroll position preserved;
  6. one-tap undo;
  7. force-stop/relaunch keeps the new definition;
  8. reset to default works.
- `feature/home` is deleted only after the replacement passes the same screen test.
- `PROGRESS.md` updated with what was verified and how; `README.md` module map and
  `docs/decisions.md` updated.
- `graphify update .` run after code changes.
- Small, reviewable commits on `phase3-definition-renderer`; do not push or merge.

If something in the plan is impossible against the real code, stop, write the problem and the
proposed change in `docs/decisions.md`, take the smallest deviation that keeps the three contracts
intact, and call it out in the phase report.

**Do not start P3 code until this brief has been reviewed.** The next session should confirm the
module split for the definition store, the exact P3 component prop set and the theme/settings
handoff before writing implementation code.
