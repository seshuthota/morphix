# Morphix — V2 Plan

Supersedes `docs/v1-plan.md` (kept for history; its stack table, performance rules and provider
abstraction in §1 and §5.6 still apply and are referenced here rather than repeated).
Concept source: `new-rough-plan.md`.

## 0. What we are building

An Android YouTube client where **the user decides what the app is**. They can restyle it,
rearrange it, remove what they don't want, build screens that never existed (a learning workspace,
an "unfinished tutorials" dashboard), attach behaviour to them, and let the app propose changes
that fit how they actually use it. They do this by talking to an assistant, or by hand.

The rule that makes this safe:

> Developers ship **capabilities**. The AI writes **definitions**. A stable **runtime** interprets
> definitions. Nothing the AI produces is ever executed as code.

Three acceptance demos drive every milestone:

1. **Redesign** — "Remove Shorts, make home a compact list, put subscriptions first."
2. **Create** — "Make a dashboard that tracks all my unfinished tutorials."
3. **Behave** — "When I finish a tutorial, mark it completed and move me to the next one in that track."

Each demo must work **first by a hand-written patch with no AI**, then by natural language.

## 1. Decisions taken

| # | Decision | Why |
|---|---|---|
| D1 | **One Experience Definition per install**, versioned as a whole. "Workspaces" are screens inside it, not separate documents. | Navigation, theme and workflows cross-reference screens; one document gives atomic validation and one global undo. Presets are named versions. |
| D2 | **Hybrid native/dynamic.** The shell, video player screen, settings, assistant and safe mode are native. Home, library and every user-created screen are rendered from the definition. Search and channel migrate last. | Playback is the most fragile part and gains nothing from being dynamic. The user can never customise themselves out of the app. |
| D3 | **User state = collections + typed item fields.** No AI-defined tables or entities. | Covers tracks, queues, dashboards, notes and progress, and stays validatable and migratable. |
| D4 | **Queries are per-source with a declared filter set.** No general query language. | We have no index of YouTube. Local sources can filter and sort freely; remote sources (search, channel, related) can only be post-filtered page by page. The contract must say so honestly. |
| D5 | **Workflows are trigger → conditions → actions from fixed catalogs.** No expressions, loops or variables. | Enough for Demo 3; cannot run away; an LLM can author it reliably. |
| D6 | **Definition and user data are separate.** Undoing a definition never deletes collections, progress or notes. | A layout undo must not destroy what the user has watched or written. |
| D7 | **Everything from V1's mechanics carries over**: ID-addressed patch ops, structured validation errors, full-snapshot versions and undo, code-enforced confirmation policy, eval harness, own OpenAI-compatible client with provider profiles. | These were the strongest parts of the old plan and the new concept doc silently dropped them. |
| D8 | **Vertical milestones.** Each phase ships one demo end to end instead of one abstract layer. | Otherwise three layers get built before anything is visible. |
| D9 | **Adaptation is suggestion, never silent change.** The app may notice usage patterns and propose a change as a preview card. | "Adapts to me" must not mean "moved my buttons overnight". |

## 2. Layers and modules

```
Layer 3  Experience Definition (JSON in Room)      ← the only thing the AI and user edit
Layer 2  Runtime: definition, query, state, events, workflows, renderer
Layer 1  Core: YouTube access, playback, subscriptions, history, collections
```

Mapped onto the existing Gradle project (★ = pure Kotlin/JVM, no Android):

| Module | Status | Role |
|---|---|---|
| `core/model` ★ | keep | Domain models |
| `core/designsystem` | keep | Props-driven Compose components (already the seed of the registry) |
| `data/youtube` | keep | `VideoSource` over NewPipe Extractor |
| `data/local` | extend | Single Room DB; new tables in §3.4 and §4.6 |
| `media` | keep | Playback service, `PlaybackController` |
| `core/api` ★ | **new** | Contract 1: `MorphixCore`, `Query`, `Row`, `Action`, `AppEvent`, `CapabilityCatalog` |
| `core/kernel` | **new** | Implements `core/api` over `data/*` and `media`; app-scoped |
| `runtime/definition` ★ | **new** | Contract 2: schema, registry descriptors, patch engine, validator, migrations, default definition |
| `runtime/engine` | **new** | Definition store (versions, undo), query runtime, workflow engine |
| `runtime/ui` | **new** | Renderer and Compose implementations of registry components |
| `agent` ★ | **new** | Contract 3: tools, loop, `ChatModel`, OpenAI-compatible client, confirmation policy |
| `eval` ★ | **new** | CLI that runs requests through the agent against `runtime/definition` |
| `feature/video`, `feature/settings` | keep | Native screens |
| `feature/home`, `feature/library` | replaced in P3/P4 | Become screens in the default definition |
| `feature/search`, `feature/channel` | keep until P8 | Migrate when the vocabulary covers them |
| `app` | slim down | Shell only: nav host, mini player, assistant entry, safe mode |

Dependency rules: `runtime/*` and `agent` depend on `core/api`, never on `data/*` or `media`.
Only `core/kernel` and native features touch `data/*`. Only `app` depends on `agent`.
`org.schabi.*` stays inside `data/youtube`.

## 3. Contract 1 — Core API (`core/api`)

```kotlin
interface MorphixCore {
    val catalog: CapabilityCatalog                    // machine-readable: sources, filters, actions, events
    fun observe(query: Query): Flow<QueryState>       // Loading | Data(rows, cursor?) | Failed(SourceError)
    suspend fun loadMore(query: Query, cursor: String): Page
    suspend fun perform(action: Action): ActionResult // Ok | Rejected(code, message)
    val events: SharedFlow<AppEvent>
}
```

### 3.1 Sources

| Source | Kind | Required params | Sort | Row |
|---|---|---|---|---|
| `feed` | local, live | — | `uploadedAt`, `fetchedAt` | Video |
| `history` | local, live | — | `lastWatchedAt` | Video |
| `collection` | local, live | `collectionId` | `position`, `addedAt`, any declared field | Video (+ fields) |
| `collections` | local, live | optional `type`, `parentId` | `position`, `name`, `progress` | Collection (+ item count, completed count) |
| `subscriptions` | local, live | — | `name`, `subscribedAt` | Channel |
| `search` | remote, paged | `text`, optional `kind` | provider order only | Video / Channel |
| `channelVideos` | remote, paged | `channel` | provider order only | Video |
| `channel` | remote, one row; subscription live | `channel` | — | Channel (with banner, P8) |
| `related` | remote | `videoId` | provider order only | Video |

### 3.2 Video filters (same names on every source that returns videos)

`durationMinSec`, `durationMaxSec`, `isShort`, `isLive`, `titleContainsAny`, `titleContainsNone`,
`channelIn`, `channelNotIn`, `uploadedWithinDays`, `watchState` (`unwatched | inProgress |
completed`), `inCollection`, plus `field` equality on `collection` rows.

Rules the implementation must keep:
- Local sources apply filters and sort in SQL. Remote sources post-filter; the kernel fetches at
  most 3 provider pages to fill `limit`, then returns what it has with a cursor.
- `sort` on a remote source is a validation error, not a silent no-op.
- A row whose value is unknown (for example `uploadedAt == null` on search results) **fails** a
  filter on that field. `uploadedWithinDays` on `search` is rejected by the catalog.
- `limit` ≤ 50. Cursors are opaque strings; the kernel keeps the stateful `PagedResult` behind
  them in a small LRU and returns `Failed(Expired)` when one is gone.
- Global `contentRules` from the definition are merged by the runtime into discovery-source
  queries only (`feed`, `search`, `channelVideos`, `related`); see §4.1.

### 3.3 Actions and events (fixed catalogs)

Actions: `navigate(screen, params)`, `openVideo(videoId, startMs?)`, `openChannel(url)`, `back`,
`play(videoId)`, `playNextInCollection(collectionId)`, `subscribe`, `unsubscribe`,
`collection.create/rename/delete`, `collection.addItem/removeItem/moveItem`,
`item.setField(collectionId, videoId, key, value)`, `history.markCompleted/remove`,
`feed.refresh`, `showMessage(text)`.

Events: `playback.started`, `playback.paused`, `playback.progress` (only at 25/50/75/90 %),
`playback.completed`, `collection.changed`, `item.fieldChanged`, `subscription.changed`,
`feed.refreshed`, `screen.opened`.

Events are emitted by the kernel at application scope, so they fire during background playback.
Navigation actions are dropped (and logged) when the app is not in the foreground.

### 3.4 Data added to the core

- `videos(id, title, channel…, thumbnail, durationSec, uploadedAt, updatedAt)` — one metadata row
  per video that history or a collection references. History and collections join to it.
- `watch_history.completedAt` — set at ≥ 90 % or on end. Today a finished video is stored as
  position 0 and is indistinguishable from an unstarted one.
- `collections(id, name, type, parentId, position, createdAt)`,
  `collection_items(collectionId, videoId, position, addedAt)`,
  `item_fields(collectionId, videoId, key, value)`.
- History recording and autoplay-next move out of `AppViewModel` into the kernel. History
  recording is core behaviour and cannot be switched off by a definition; autoplay becomes a
  default workflow in P5.

## 4. Contract 2 — Experience Definition (`runtime/definition`)

### 4.1 Shape

```
Experience(
  schemaVersion,
  theme,                 // mode, seed colour, dynamic colour, density, corner radius, type scale
  navigation,            // tabs[{id, screen, label, icon}], startScreen
  contentRules,          // hideShorts, blockedKeywords, blockedChannels, minDurationSec
  collectionTypes[],     // {id, name, fields[{key, type: bool|int|text|enum|timestamp, values?}]}
  dataSources{},         // name → Query. Components bind by name only.
  screens[],             // {id, title, params[], root: Node}
  videoScreen,           // section order/visibility + player props for the native video screen
  workflows[]            // {id, name, enabled, trigger, conditions[], actions[]}
)
Node = Container(id, kind: Column | Row | Grid(cols) | Tabs | Section(title), children)
     | Component(id, type, props, data?, onItemClick?)
```

**The schema grows by phase.** Each version of the schema defines only what the runtime of that
phase interprets. P3 ships `schemaVersion = 1` with `theme`, `navigation`, `contentRules`,
`dataSources` and `screens` (containers `column | row | grid | section`; components from §4.2). The
`Tabs` container, screen `params`, `screen.param.*`/`event.*` refs, `collectionTypes`,
`videoScreen` and `workflows` — and the ops that only touch them — are added in the phase that
interprets them (P4/P5), each with a `schemaVersion` bump and a tested migration. Until then an
unknown key is a decode error, not a silently ignored field.

Native screens are addressable by the reserved ids `native.search`, `native.library` and
`native.settings`. Navigation tabs and `navigate` actions may reference them; no other id may use
the `native.` prefix.

Global `contentRules` apply to discovery sources only (`feed`, `search`, `channelVideos`,
`related`) and always win there. They never filter `history` or collection sources: a user's own
saved Short must not vanish.

- Every node, screen, data source and workflow has a stable `id`. Patches and runtime state
  (scroll position, selected tab) are keyed by it.
- Values are literals or a reference: `{ "ref": "screen.param.collectionId" }`,
  `{ "ref": "item.id" }`, `{ "ref": "event.videoId" }`. There is no expression language.
- Screen `params` let one "track detail" screen serve every track.
- Limits: 20 screens, 40 nodes per screen, depth 4, 30 data sources, 20 workflows, 5 actions each.

### 4.2 Components (start small; grow from eval failures)

| Phase | Components |
|---|---|
| P3 | `VideoList` (layout `list | grid | carousel`, card props from `VideoCardProps`), `SearchBar`, `Text`, `Spacer` |
| P4 | `ChannelList`, `CollectionList`, `CollectionProgress`, `Stat` (count of a data source), `Button` (runs an action), `EmptyHint` |
| P7+ | `NoteField` (bound to a text item field), `FilterChips`, `Chart` |

Each component has a descriptor in `runtime/definition` (prop names, types, ranges, enums, accepted
row type, description for the agent) and an implementation in `runtime/ui`. The JSON Schema the
agent sees is generated from the descriptors.

**Scrolling rule.** A screen is one lazy vertical grid. Vertical lists and grids flatten their
items into it with spans; carousels are single items containing a lazy row. No nested vertical
scrolling exists, so no definition can create it. At most one list per screen may paginate.

### 4.3 Workflows

`trigger`: one event from §3.3. `conditions`: fixed predicates — `inCollectionOfType(type)`,
`inCollection(id)`, `fieldEquals(key, value)`, `watchStateIs(state)`, `settingEnabled(key)`.
`actions`: from §3.3.

Engine rules: app-scoped; one event processed at a time; events caused by a workflow carry a
depth and stop at depth 3; a workflow never re-triggers itself within one chain; at most one run
per workflow per second. The last 200 runs are logged in Room so the user and the agent can see
why something did or did not happen.

### 4.4 Patch operations (ID-addressed, one transaction)

```
set_props(id, props)            insert(parentId, index, node)     move(id, parentId, index)
remove(id)                      add_screen(screen)                remove_screen(id)
set_data_source(name, query)    remove_data_source(name)          set_theme(props)
set_navigation(props)           set_content_rules(rules)          set_video_screen(props)
upsert_collection_type(type)    upsert_workflow(workflow)         remove_workflow(id)
```

### 4.5 Validation (static, before publish; errors are `{code, targetId, message, hint}`)

1. **Structural** — decodes, known types, prop types and ranges, unique ids, limits.
2. **Referential** — every `data` name, screen id, collection type, field key and `ref` resolves;
   each query is legal for its source per the catalog; the component accepts that row type.
3. **Semantic** — at least one nav tab, start screen exists, `Player` section present on the video
   screen, no workflow whose only effect is to re-emit its own trigger.
4. **Renderability** — guaranteed by a total renderer and render fuzz tests, not checked at runtime.

### 4.6 Commit, history, safe mode

- `definition_versions(id, parentId, json, createdAt, source: default|manual|agent|preset, summary, request)`.
- `apply(patch)` = load head → apply → validate → Room transaction (insert, move head) → publish
  to `StateFlow`. Undo moves head to the parent. Presets are named pointers (deferred past P3).
- On launch, an invalid head falls back to the last valid version, then to the built-in default.
- **Safe mode** is native and always reachable from the shell's overflow menu: "Undo last change",
  "Version history", "Reset to default experience". Settings and the assistant live in the shell,
  not in the definition, so they cannot be removed.
- Removing a collection type or screen never deletes collections or item fields (D6).

## 5. Contract 3 — Agent tools (`agent`)

| Tool | Purpose |
|---|---|
| `get_capabilities(scope)` | Sources and their filters, components and props, events, actions, limits |
| `get_definition(scope)` | Current definition for a screen, workflows, theme, etc. |
| `list_user_data(kind)` | Summaries only: collections with counts, subscription count, collection types |
| `preview_query(query)` | Runs a query, returns ≤ 5 rows — lets the agent check a data source is not empty |
| `apply_changes(ops[], summary, dry_run)` | Validate and commit a definition patch |
| `perform_actions(actions[], summary)` | Data actions only (create collection, add items, set field) |
| `undo(steps)`, `list_history(limit)`, `restore(versionId)`, `save_preset(name)` | History |
| `remember(note)` | Store a durable preference (P7) |

Loop, lenient argument parsing, error feedback, context policy and provider profiles are exactly
as in `docs/v1-plan.md` §5.2 and §5.6.

**As built after P10 (2026-11-21).** The model sees five tools: `get_definition`,
`get_capabilities`, `list_user_data`, `preview_query` and `propose_changes`. `propose_changes`
builds **one** proposal over one or more calls: each call adds patch ops and/or data/player
actions for one `part` of the request, is checked at once against the definition with the earlier
parts applied, and is kept; a failed call is dropped on its own. The call with a `summary` (and,
for a multi-part request, `requirements` linked by part) shows everything as one card with one
Apply. `perform_actions` is folded into it (still accepted from old conversations).
`get_capabilities` returns short text references generated from the catalog and schema
(`AgentReference.kt`), and the outline is an indented text tree. Agent-only conveniences that
expand in code: `add_tab`/`remove_tab` (to `set_navigation`) and `collection.addFromQuery` (runs
the query; the card lists each video). Why: a small model cannot read ~30k characters of JSON
Schema and write a 6-op, 16-action answer in one go; it can write and fix one small part at a time.

Confirmation policy, enforced in code:

| Change | Behaviour |
|---|---|
| ≤ 5 prop/theme/content-rule ops | Apply, show summary card with Undo |
| New or removed screen, nav change, any workflow change, > 5 ops | Dry run → preview card → Confirm / Cancel |
| Any `perform_actions` call | Preview card listing the data changes → Confirm / Cancel |
| Delete collection, reset, delete preset | Explicit confirmation naming what is lost |

What leaves the device: the request, the relevant slice of the definition, capability
descriptions, and whatever `list_user_data` / `preview_query` return. The provider settings
screen states this, and both tools can be disabled per profile.

## 6. Milestones

Phases 0–1 (extractor, working client) are done. Sizes are rough part-time estimates.

### P2 — Core API (~2 weeks)
`core/api`, `core/kernel`, the tables in §3.4, history/autoplay moved out of `AppViewModel`,
`HomeViewModel` re-pointed at `MorphixCore` as proof. Brief: `docs/prompts/phase2-core-api.md`.
**Exit:** a hidden debug screen runs a pasted JSON query against every source; all existing unit
and screen tests still pass; no user-visible change.

### P3 — Definition, renderer, Home (~4 weeks) → Demo 1 by hand
`runtime/definition` (schema, descriptors, patch engine, validator, JSON Schema generator,
property tests), `runtime/engine` (store, versions, undo, query runtime with shared caching),
`runtime/ui` (renderer, P3 components, theme engine). Home, navigation and theme come from the
default definition; `feature/home` is deleted. Hidden debug panel applies hand-written patches.
**Exit:** hide Shorts, switch to compact list, reorder sections, change theme — live, no restart,
scroll position kept, one-tap undo, survives process death.

### P4 — Custom screens and user state (~3 weeks) → Demo 2 by hand
P4 components, screen params, collection types, "add to collection" on video cards and the video
screen, configurable video-screen sections, library moved into the default definition, safe mode.
**Exit:** a hand-written patch adds an "Unfinished tutorials" tab backed by a new data source and
a learning-track screen with per-track progress.

### P5 — Workflows (~2 weeks) → Demo 3 by hand
Workflow engine, run log, log viewer, autoplay-next re-expressed as a default workflow.
**Exit:** finishing a video in a track marks it completed, updates progress and plays the next
one — including with the screen off.

### P6 — Agent (~4 weeks) → all three demos by natural language
OpenAI-compatible client, provider profiles with capability probe and Keystore-encrypted keys,
tools, loop, confirmation policy, chat sheet reachable everywhere, change summary card, eval
harness with ~60 cases (20 per demo family, including ambiguous and impossible requests).
**Exit:** the three demos work on a phone with one cloud and one local profile; eval ≥ 90 % on the
chosen main model.

### P7 — Durability, memory, adaptation (~3 weeks)
Resumable agent tasks (conversation and pending preview persisted), user-visible and deletable
memory notes, `NoteField`. On-device usage summary (sections never opened, repeated searches,
channels always skipped) feeding opt-in suggestions shown as preview cards (D9).
**Exit:** kill the app mid-design and resume; the app proposes one sensible change after a week of
simulated usage and applies it only on confirm.
**Status (2026-11-18):** done on `phase6-with-flow`, except the "channels always skipped" signal;
see PROGRESS.md.

### P8 — Hardening and remaining screens (~3 weeks)
Baseline profiles, macrobenchmark, recovery tests (kill during commit, corrupt head, schema
migration), render fuzzing, search and channel moved into the definition, manual editor generated
from the descriptors. Voice input after this.
**Status (2026-11-19):** search and channel moved into the definition (branch `phase8`); the rest
is open.

### P9 — Jump start from YouTube, and hand-off from the YouTube app (~3 weeks)

Two features. The main one: "For you" should be close to the user's taste on day one, by learning
from years of YouTube use instead of from an empty history. The user never has to pick topics: a
long-time viewer has too many interests, and a label like "Tech" is too broad to be useful.

**P9a — Takeout import (watch history, likes, playlists).**
Subscriptions already import from Takeout CSV and NewPipe (`data/local/.../imports/`). Add:
- `watch-history.json`: video id, title, channel, time. The main signal.
- Liked videos and playlists (CSV): stronger than a plain watch.
- Search history (optional): only adds interest words.
- Input: the Takeout zip, or the files inside it, picked with the system file picker. The
  import runs entirely on the device, nothing is uploaded, and it shows "X watches, Y channels,
  Z likes found" before anything is written.
- Format checked against the user's real export on 2026-11-19 (61.7k watches, 2020–2026):
  - `history/watch-history.json` is an array of `{header, title, titleUrl, subtitles[{name,
    url}], time, products, activityControls}`. `title` is "Watched <title>". The channel id is
    in `subtitles[0].url` (`/channel/UC…`). No ad entries were found.
  - `header` separates "YouTube" (24.6k) from "YouTube Music" (37.1k, `music.youtube.com`).
    Music must be weighted separately or kept out, or it would swamp the video interests.
  - Watches without a channel (1.1k) and removed videos (1.2k, where the title is the URL)
    count toward channel or already-watched data only. Drop `playables` and "Used Shorts
    creation tools" entries. Shorts cannot be told apart from normal videos in the export.
  - Rewatches are a strong signal: 6.8k videos were watched more than once.
  - `playlists/*.csv`: `Video ID, Playlist video creation timestamp`. Watch later (238) is
    intent, and named playlists are strong likes. This export has **no Liked videos list**,
    so likes are out of scope unless a later export includes them.
  - `subscriptions/subscriptions.csv`: `Channel ID, Channel URL, Channel title`, handled by the
    existing importer.
  - `history/search-history.json`: 3.2k queries, the same shape as watch history. They give
    interest words.
  - Scale: 4.7k distinct YouTube channels, 364 of them with 10 or more watches. Parse with a
    streaming reader, because the file is 25 MB.

**P9b — Starting profile (a base layer, not history).**
Takeout says nothing about how much of each video was watched, and most entries are old, so
feeding them into `ForYouRanker.seeds()` would weight them at about zero. Keep them in their own
table, `imported_watch`, out of the History tab, and derive the following from it:
- Channel affinity: watches per channel, with more weight for channels watched across many
  months than for a one-week phase.
- Fine-grained interests from titles and channel names, using the same words the ranker already
  uses (`interestTags`, `topicWords`, optional AI labels). "Tech" splits into "rust", "home lab",
  "camera reviews"...
- A seed set spread across those interests (a cap per interest and per channel), so the first
  feed is varied. Related lists are fetched only for those few dozen seeds, never for the whole
  history, which keeps the import fast and light on data.
- Imported video ids join the already-watched filter, so "For you" never recommends them again.

**P9c — Blending in real use.**
`weight(source) = base × importShare`. The import's share starts at 1 and halves with every
~25 full watches in Morphix, not with the calendar; imported channels keep a small floor. Real watches, skips, "Not interested" and hidden
channels apply on top of it as they do today. An imported interest the user never touches in
Morphix fades out; one the user keeps watching is reinforced by real history. Settings → Your
interests shows where each interest comes from ("from import", "from watching"). Remove,
More/Less and asking the Assistant stay there for corrections, but none of them is required.
Settings also gets "Forget imported history", and Undo works for a whole import.

**P9d — Hand-off from the YouTube app.**
Already done: Morphix shows up in the share sheet (`ACTION_SEND` text) and opens
youtube.com/youtu.be links (`ACTION_VIEW`), and `?t=` is read into `ParsedLink.Video.startMs`.
Open:
- A shared link carries no timestamp unless the user added one, so "resume where I was" does not
  work through Share. Add a **"Continue in Morphix" Quick Settings tile**. With the user's
  one-time notification-access permission it reads YouTube's active media session (title,
  channel, position), pauses YouTube, finds the video (by exact title and channel match through
  search) and opens it at that position. When the match is unsure, it shows the top results
  instead of guessing.
- Share without a timestamp: when the video is in Morphix's history, offer "Resume at 12:34".
- Device check: confirm the share sheet entry and the link handling on the phone, including
  Android's "Open supported links" setting for Morphix.

**Exit:** after a Takeout import on a fresh install, the first "For you" covers several distinct,
specific interests from the user's own history, none of it already watched. After a week of use,
real watching visibly outweighs the import. The Quick Settings tile moves a playing YouTube video
to Morphix at the same position, give or take a few seconds.

### P11 — Courses: a space you learn from, topic by topic (~3 weeks)

**Why.** A learning space today is a search filled into a collection ("just search results in a
tab", user, 2026-11-28). The user wants a real course: one well-structured source split into
topics, in order, with progress per topic, and "topics not covered" answered by the course itself.

**What the prototype showed** (2026-11-28, DeepSeek, 7 scenarios; scratch code, not kept):
1. The model shortlists candidate courses from search titles with a fit score of 1–5.
2. Code ranks them: chapters per hour, no chapter over 90 minutes, preferred channel, age, views,
   and fit × 3. It drops badly structured courses.
3. The model compares the top two foundations by their chapter lists and picks one.
4. The model writes the plan: every chapter of the foundation; for a goal, only its parts; gap
   lessons for topics the foundation lacks; prerequisites.
5. Code checks the plan and gives one retry.
6. Long chapters are split. On the phone the captions load (NewPipe), so they can be split by
   their captions; otherwise they become "Part 1/2".

Weak spots: courses with few chapters (React: 7 chapters over 15 h), gap search for non-tech
topics, and a slow plan step (12–104 s).

**The structural change: a lesson is a span of a video.** A collection holds each video once
(`collection_items` key = collectionId + videoId) and progress is per video, so 20 chapters of
one 4-hour course cannot be 20 lessons today.
- `data/local`: a `lessons` table (courseId, position, videoId, startMs, endMs, title, topic).
  `lesson_progress` is derived from watch spans, not a status field. A Room migration is needed.
- Done = 90 % of the lesson's span watched. The player records watched spans per video (a new
  `watch_spans` table, merged on save), so one long video can finish several lessons.
- `core/api`: source `course` (rows = lessons, with done/next), actions `course.playLesson`
  (seek to start, stop or go on at the end per setting) and `course.next`.
- `runtime/ui`: a course outline component (topics, done marks, "continue at …"), and
  "Not covered yet" = the lessons not done. This replaces the unsupported "topics not covered".
- Agent: `add_space` gains `kind: "course"`. The code runs the steps above, calling the model only
  for the shortlist, the compare and the plan. The card shows the outline before Apply.
- YouTube load: search pages plus stream details for at most ~6 candidates, cached, and
  throttled (the user asked us to be gentle with YouTube).

**Decisions for the user before building:**
1. Lesson end: stop at the lesson's end, or carry straight on to the next lesson?
2. A course built from many short videos (no chapters): allowed as a fallback, or only courses with
   chapters?
3. Gap lessons from other channels: on by default, or only when the user asks?

**Exit:** "Make me a Rust course" on the phone gives an outline from one foundation course, split
by topic, each lesson playing its own span. Finishing a span marks only that lesson. "Not covered
yet" lists the rest. Undo of the layout keeps the progress.

## 7. Risks

| Risk | Mitigation |
|---|---|
| Scope is roughly double V1 | Vertical phases; each ends in a usable app. P7 and P8 can be cut without losing the concept. |
| Query contract promises more than YouTube data allows | Per-source catalog, unknown-fails-filter rule, `preview_query` so the agent sees empty results |
| Vocabulary too small → feels like a settings search | Tree layout, custom screens, data sources and workflows from P4/P5; grow from eval failures |
| Vocabulary too loose → broken screens | Limits, flattening scroll rule, referential validation, total renderer, safe mode |
| Workflow surprises ("why did it skip my video?") | Fixed catalogs, depth and rate guards, run log, confirmation for every workflow change |
| Definition undo destroying user data | D6: separate stores, orphaned data kept |
| Feed refresh is slow (RSS gone, channel tabs at concurrency 8) | Unchanged by this plan; `feed` is served from cache and refreshed in the background |
| Weak models write bad patches | Structured errors fed back, iteration cap, per-profile evals |
| YouTube breaks extraction | `VideoSource` boundary; nothing above `core/kernel` knows about it |
