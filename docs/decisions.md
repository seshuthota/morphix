# Decisions

## P6 finish — the request suite, profiles and the probe (2026-11-18)

- **The suite is split by demo.** Every case names a `DemoFamily` (layout/theme, custom screens and
  data, behaviour), and the report gives a score per family as well as the total. That is how the
  plan's "20 per demo family" can be checked. `EvalSuiteTest` guards the shape: at least 60 cases,
  18–26 per family, unique names, valid start definitions, and no change case that already passes
  on its start.
- **Some cases are live-only.** The scripted stand-in is keyword rules, not AI. `EvalCase.scripted`
  marks the cases it has a rule for; `ScriptedEvalTest` runs exactly those, so a passing scripted
  run still proves the harness without pretending the stand-in understands workflows. A real model
  runs every case.
- **The prompt carries a workflow reference and the action catalog.** Demo 3 needs a workflow shape,
  event names and conditions, and the action names (`queue.*`, `recommendations.*`, …) that were
  previously only in `get_capabilities`. Sending them once saves a schema read per case.
- **Profiles are a list.** `ModelProfileStore` stores a JSON list in the same preferences file:
  id, name, endpoint, model, a sealed key per profile, and the last probe result. One is active; a
  null active id means the scripted stand-in. The first profile added becomes active; selecting or
  adding one starts a new conversation. The single pre-list profile (three plain keys) is adopted
  once on first read and those keys are removed.
- **The probe measures what the Assistant needs.** `CapabilityProbe` (pure `agent`) sends a tool
  call the model must make with a valid argument, asks for a strict JSON object, then sends a short
  context ladder. The context number is a lower bound ("at least 8k tokens"), not the model's
  advertised window; a rate limit stops the ladder with a note instead of failing the profile. The
  result is stored and shown in the model list, with a re-check button. It runs without a network in
  tests through the `CapabilityProber` seam.
- **Plain HTTP is allowed for a local endpoint.** Android blocks cleartext by default, and Ollama or
  LM Studio on the user's machine is normally reached over plain HTTP on the LAN, so the application
  sets `usesCleartextTraffic`. The form warns that a key sent over HTTP is readable on that network;
  local endpoints usually need no key. Nothing downloads or uploads beyond the endpoint the user
  configured.
- **The dialog says what leaves the device**, including that checking a profile sends it a few short
  test requests. Keys still never enter the repo, logs or the APK.

## Look-and-feel pass — schema v5 (2026-11-16)

- **The player is pinned.** The video screen is a column: the player, then one scrolling list. The
  definition's `videoScreen.sections` still orders and hides info, description, comments and
  related, but `player` is always on top wherever it sits in the list; a player that scrolls away
  was the largest difference from the YouTube watch page.
- **Comments are a teaser that opens a sheet.** The section shows a heading and the first comment;
  the full list, replies and paging live in a bottom sheet. Related videos are therefore one scroll
  away instead of under every comment. A timestamp tapped in the sheet closes it and seeks.
- **The description is a tinted card** that opens in place, and the video actions are one sideways
  row of pills (like count, Share, Save, Copy link, Open in YouTube) instead of two buttons and a
  menu. The like count is a read-only pill: Morphix is not signed in.
- **Related videos use the standard card**, full width, like the watch page; `cardSurface` and the
  corner radius apply to them as to every other card.
- **The card menu is beside the title, not over the thumbnail.** `VideoCard` takes a `menu` slot;
  the old floating button covered the last word of the title on compact cards. `showMenu` (v5)
  hides it per list.
- **Card surface is a theme token, not a list prop.** `flat | tonal | outlined` is read by
  `VideoCard` from `LocalThemeTokens`, so definition screens and the native search, channel and
  video screens always agree. The model first looked for it on `VideoList`; the component
  description and the prompt now say where it lives.
- **Fonts are the three families Android ships** (`sans | serif | mono`). No font files are bundled
  and no downloadable-font provider is needed, so the choice works offline and on any device.
- **`colorStyle` picks the Material scheme variant** (tonal spot, vibrant, expressive, neutral,
  monochrome) for the seed colour. It does nothing while `dynamicColor` is on; without a seed it
  restyles the stock purple rather than silently doing nothing.
- **`pureBlack` only overrides backgrounds and containers** in dark mode. Content colours stay as
  the scheme generated them, so contrast is unchanged.
- **`navigation.labels`** (`always | selected | never`) merges like any other navigation key, so the
  agent can change it without resending the tabs.
- **Schema 4 → 5 changes nothing in a stored document.** Every v5 field defaults to the v4 look. A
  customised Home is not given the new stock sections: the user's layout wins over our new default.
  "Reset to default" gives the new Home.
- **The stock Home is no longer empty.** Continue watching (tile carousel), For you, Trending and
  the paginated Latest feed. The Trending, For you and history-removal utility patches (10–13) are
  gone because the default contains them; patch 10 is now the v5 "Editorial look".
- **Trending is the four charts YouTube still publishes.** YouTube retired its single Trending page;
  the extractor's default kiosk is now "live", which is what the old `trending` source was showing
  under the wrong name. `trending` takes `params.category`: `all` (default: gaming, music, trailers
  and podcasts interleaved, one page, a failed chart skipped), `gaming`, `music`, `movies`,
  `podcasts` or `live`. The music and trailer charts carry no view counts.
- **The Assistant has its own top-bar button** next to the overflow menu on every shell screen; it
  remains in the menu as well.
- **Search fields are filled pills** (native search and the `SearchBar` component).

## Post-P6 — a usable YouTube app

- **The video screen is immersive.** The bottom navigation is hidden while a video is open (it is a
  pushed screen, not a tab), and fullscreen requests landscape and hides the system bars. Back
  leaves fullscreen first, then the video.
- **The player keeps its own overlay.** `feature/video` draws a top gradient (back, title, channel,
  captions, settings), centre play/next, and a bottom gradient (time, thin seek bar, ±10 s,
  picture-in-picture, fullscreen). The native `PlayerView` still renders the surface; no new player
  library and no vendor UI.
- **Gestures are local to the player.** Tap toggles the controls; double tap seeks ±10 s with a
  side hint; a horizontal drag seeks with a target-time hint; a vertical drag on the left changes the
  window brightness (not the system setting) and on the right the media volume. The seek bar has its
  own pointer handler so it wins over the surface gesture.
- **Settings are one dialog.** Speed, quality and captions live in a playback settings dialog instead
  of separate dropdowns. Picture-in-picture uses the system PiP API already declared in the manifest.
- **Video actions stay local.** The info section has Share (the system share sheet), Save (the
  existing add-to-collection sheet) and a More menu with Open in YouTube and Copy link. There is no
  like/dislike button: Morphix is not signed in to YouTube, so the like count is shown but not
  actionable. No account data is touched.
- **Chapters come from the description.** Lines that start with a timestamp and a title become
  chips above the description; tapping one seeks there. The parser ignores prose and URLs, drops
  duplicate starts and caps the list at 12. The seek bar does not draw chapter markers yet.
- **Trending is a real source, not a fake feed.** `trending` reads YouTube's kiosks through
  NewPipe, is remote, and applies the same post-filters as other remote video sources. (It first
  read the default kiosk and took no parameters; see the schema v5 pass above for why that
  changed.) Personalised YouTube home needs an account, which Morphix
  does not have; Trending plus the subscriptions feed and watch history is the local substitute.
- **“For you” is local personalisation.** `recommended` takes related videos of the last three
  watched videos, de-duplicates them, drops anything already in history, and caches the result for
  ten minutes because each seed costs a stream extraction. With no history it returns nothing and
  the section hides. No account, no server-side profile.
- **The agent preserves tab icons.** `set_navigation` replaces the whole list; when the model omits
  an `icon`, `AgentTools` fills it from the current tab with the same id or screen. An explicit icon
  always wins. The prompt also names the available icons.
- **Clearing watch history asks first.** Settings' “Clear watch history” now opens a confirmation
  that names what is lost (progress and completion; collections and subscriptions stay) before it
  calls `history.clear()`. Removing one row is the separate `history.remove` item action.
- **History removal uses the existing action.** `history.remove` was already in the catalog and kernel.
  The Library History list now carries an `ItemAction` (a node field, not a VideoList prop) whose
  `videoId` is `item.id`; the list shows up to 50 rows.
- **A section after a paginated list is unreachable.** Home's Latest list paginates, so the Trending
  section must be moved above it. Utility demo patch 12 does that; posts 10–12 add the source and
  section, the history action, and the move.
- **Still open:** chapters, a playback queue, seek-preview thumbnails, ambient mode, lock controls and
  a dedicated Shorts player.

## Phase 6, part B — a real model

- **One OpenAI-compatible client, no SDK and no HTTP library.** `OpenAiCompatChatModel` maps the
  conversation to chat-completions JSON and back; the transport is `HttpURLConnection`, which
  exists on the JVM and on Android, so `agent` stays a pure module and the eval runs on the JVM.
  The base URL may be `…/v1` or the full `…/chat/completions`.
- **Several keys are allowed**, comma-separated. The next key is tried on 401 or 429 only.
- **Capabilities are read in pieces.** The whole patch schema is about 25,000 characters, more than
  a 7,000-tokens-per-minute provider tier accepts in one request. `get_capabilities(patch)` now
  returns the operations and the list of schema names; `schema:<Name>` returns one schema and
  `components` a one-line index. The system prompt carries a short reference for the common ops.
- **Secrets.** `.env` (endpoint, model, keys) is git-ignored and read only by the opt-in live eval.
  On the phone the key is sealed with an AES-GCM key held in the Android Keystore; the preferences
  file is excluded from cloud backup and device transfer. `ModelProfile.toString` omits keys and
  error messages never contain one. Keys are not baked into the APK.
- **One profile for now.** `ModelProfileStore` holds a single endpoint; with none set the assistant
  falls back to the scripted model. A list of profiles and a capability probe are still to do.
- **The measured main model is `openai/gpt-oss-120b`** on an OpenAI-compatible Groq endpoint.
  `qwen/qwen3.8-27b` was the first profile: it scored 5/23 before the client and prompt fixes and
  17/23 after; `gpt-oss-120b` scored 21/23, and the two remaining cases passed after the final
  prompt fix. The client is generic and the model is only a profile setting, not a code path.
- **What leaves the device with a model set:** the system prompt, the user's messages, and tool
  results: the definition (or parts of it), the capability catalog, collection names and counts,
  subscription and history counts, and up to five titles per `preview_query`. The dialog says so.
- **The live eval is opt-in** (`MORPHIX_LIVE_EVAL=1`), uses the default definition and an empty fake
  core, and judges "no change" cases only on not proposing a change, since a real model words its
  replies freely.
- **The eval paces itself and gives up.** The provider tier is ~7,000 input tokens per minute, so
  `LiveEvalTest` keeps a rolling one-minute budget (`MORPHIX_EVAL_TPM`, default 6,000), replaces its
  estimate with the provider's own `prompt_tokens`, and writes progress to
  `agent/build/live-eval-progress.txt`. A 429 is retried twice at most, honouring `Retry-After`, and
  then fails the case; it never waits for ever. `MORPHIX_EVAL_ONLY` takes a `|`-separated case
  filter.
- **The model sees a trimmed history.** Only the last two successful read results are sent in full;
  older ones are replaced with a short "read again if needed" note. Rejected-proposal errors are
  always kept, because the model needs them to correct itself. The full conversation is still what
  the UI and the next request keep.
- **The prompt carries the product conventions the schema cannot.** It names the only tools, warns
  that `dynamicColor` defaults to true, says speed and video sections are set only by
  `set_video_screen`, that "rounded corners" means large, that removing a tab means sending the
  remaining tabs, and that a question is not a change request.

## Phase 6, part A — agent against a scripted model

- **P6 is split.** Part A builds the agent, tools, change card and eval harness against a scripted
  model; part B connects a real provider. The user asked to keep the AI provider aside for now.
- **`ChatModel` is the only seam.** `app` binds it to `ScriptedChatModel` in `RuntimeModule`. A
  provider client replaces that one binding.
- **The scripted model is not AI and says so.** It is keyword rules that emit the tool calls a
  model would. The sheet shows "Scripted demo, not a real AI model". Its "compact" request sends a
  wrong value first on purpose, so the error-feedback path runs in tests and on the device.
- **The model cannot commit.** `propose_changes` validates a patch with `DefinitionPipeline` and
  returns a proposal; a proposal ends the turn. Only `AssistantViewModel.apply`, triggered by the
  Apply button, calls `DefinitionEngine.apply` (source `agent`, the request stored with the
  version). The plan's `apply_changes(dry_run)` tool is replaced by this.
- **Data changes use a second tool, `perform_actions` (added 2026-11-16).** It accepts only
  collection actions (create, rename, delete, add item, remove item, set field), checks every id
  against what the model has read (collections from the user's data, videos from a `preview_query`
  result in the same conversation) and returns an `ActionProposal`. Only the card's Confirm runs
  the actions through `MorphixCore.perform`, in order, stopping at the first rejection. They are
  not definition versions, so Undo does not cover them and the card says so; a delete states what
  is lost before the user confirms. Subscriptions, history and playback actions are refused.
- **A stale proposal fails safely.** Apply re-validates against the head at that moment; if the
  definition changed and the patch no longer fits, the card shows the error and nothing is stored.
- **The change card is written from the patch**, by `PatchDescriber`, not from the model's summary,
  so the user sees what will really change. Workflow changes list trigger, conditions and actions.
- **The agent sees summaries of user data only**: collection names and counts, and counts of
  subscriptions and history. `preview_query` returns a count and up to five titles.
- **The eval result against the scripted model proves the harness, not the idea.** Whether a real
  model writes valid patches is still open until part B.
- **Conversations are in memory.** They survive closing the sheet but not the process; persisted,
  resumable conversations are P7.

## Phase 5 review fixes — autoplay, loop guard, end of collection (schema v4)

- **Related-video autoplay is back, as a second default workflow.** P5 made autoplay
  collection-only, so a video outside every collection autoplayed nothing. Schema v4 adds the core
  action `playRelated(videoId)` (the old kernel behaviour: first related video), the condition
  `notInAnyCollection`, and the default workflow `autoplayRelated`. The two defaults are separate so
  either can be removed or replaced by patch. Migration 3 → 4 adds `autoplayRelated` unless that id
  exists or the workflow limit is reached; it does not restore an `autoplayNext` the user removed.
  This supersedes "Relative autoplay is no longer available" below.
- **A collection never wraps around.** `nextVideoId` returned the first item after the last one, so
  a finished track restarted from the top for ever. It now returns null after the last item (a
  video that is not in the collection still starts it at the first item).
- **"Nothing to play next" is its own reject code.** `playNextInCollection` at the end of a
  collection and `playRelated` with no related video return `Rejected(no_next)`. The workflow
  runtime logs that run as `skipped` with the reason, not `failed`; earlier actions in the same
  workflow have still run.
- **The loop guard no longer resets on unrelated events.** The runtime kept one chain and cleared
  it whenever an event arrived that no workflow listened to, or that was not expected, so
  A → B → A with another event in between restarted at depth 0 and could loop once per second
  indefinitely. It now keeps an expectation per event name (depth, the workflows already run in
  the chain, an expiry five seconds out). Only time removes an expectation. A chain therefore runs
  each workflow at most once and stops above depth 3 regardless of interleaving.
- **Known cost of that guard.** Core events still carry no cause id, so a user action that emits
  an expected event name within the five-second window is treated as part of the chain and can be
  logged `blocked`. The correct fix is a cause id on core events; deferred until it bites.
- **Workflow cycles are a warning, not an error.** `workflow_cycle` is reported when enabled
  workflows can trigger each other through the action → event map. It does not block the commit:
  conditions often break such a loop (tag new items / move changed items is a legitimate pair) and
  the runtime guard bounds it either way. `workflow_self_trigger` stays an error.
- **Play actions are known to cause `playback.started`** (not `playback.completed`, which follows
  from the user watching). This feeds the self-trigger rule, the cycle warning and chain depth.
- **Run-log rows use the event's timestamp**, so all rows from one event share a time, and an
  exception inside one workflow is logged as that workflow's `failed` run instead of being dropped.

## Phase 5 — Workflows

- **Autoplay is a workflow now, and it means "next in the collection".** The kernel's
  `maybeAutoplay` (first related video) is gone. The default definition has an `autoplayNext`
  workflow: on `playback.completed`, if the `autoplayNext` setting is on, it marks the video
  completed and calls `playNextInCollection` with the completed video's collection. Relative
  autoplay is no longer available; the P5 exit criterion and the action catalog are collection
  based. A video outside a collection logs a skipped run.
- **`playback.completed` carries the collection.** The kernel looks up the first collection (by
  position) containing the completed video and adds optional `collectionId`/`collectionType` to the
  event. The catalog lists both as optional. If a video is in several collections, only the first is
  named; the condition `inCollection*` still checks membership independently.
- **Workflow actions use `event.*` refs, not screen or item refs.** Each trigger event's catalog
  payload is the ref vocabulary. Workflow refs resolve to strings; validation rejects a ref where
  the action parameter is not a string. Missing optional event fields make a run `skipped`, not
  `failed`, so a completed video outside a collection is not an error.
- **Workflow conditions read the same core queries the UI does.** `inCollectionOfType`,
  `inCollection`, `fieldEquals` and `watchStateIs` issue one-shot observations (`history`,
  `collections`, `collection`) with the catalog's 500-row local limit. A condition that needs a
  `videoId` is false when the event has none. `settingEnabled` reads app preferences
  (`backgroundPlayback`, `autoplayNext`, `captionsEnabled`), not definition props.
- **Depth is carried by expected event names and a short window.** The runtime is app-scoped and
  processes one event at a time. After a run it remembers which events its successful actions can
  emit; an event with one of those names inside a five-second window is treated as its descendant and
  gets depth + 1. Events above depth 3 are logged `blocked`. This is best effort because core events
  carry no cause id; it is stable in practice because kernel events are emitted synchronously by the
  action that caused them.
- **Chain rules.** A workflow that already ran in a chain is blocked from running again in it. Each
  workflow runs at most once per second. `workflow_self_trigger` rejects a workflow at validation
  time when every action can only re-emit its own trigger.
- **Every relevant attempt is logged, and the log is bounded.** Trigger-matching workflows log
  `ran`, `skipped`, `failed` or `blocked` with a short reason and the event summary; non-matching or
  disabled workflows do no work and log nothing. Room keeps the newest 200 rows in `workflow_runs`
  (Room v5, `MIGRATION_4_5`). Settings → Workflows → Workflow runs shows them; clearing removes only
  the log.
- **Schema 2 → 3 only adds behaviour.** The migration adds the default autoplay workflow unless the
  definition already has a workflow with that id (the author's wins). The engine commits the
  migrated head once as "Upgrade to schema 3". Removing a workflow never touches user data.
- **The Add-to-collection sheet can choose a declared collection type** when types exist. A new
  collection created from a video can therefore be a Course track; without a type it stays
  untyped. This closes the P4 limit that made typed collections unreachable from the native UI.
- **No workflow editor in P5.** Workflows are authored by patches (debug panel or agent later).
  The UI only surfaces the run log.

## Phase 4 — Custom screens and user state

- **Feed durations (P3-D2).** Cause: the channel RSS feed works again (P1 recorded it as gone, so
  the Videos tab was only a fallback), and RSS entries have no duration (`duration = -1`). Fix: a
  refresh that gets RSS rows also reads the channel's Videos tab (one request, built from the
  channel id) and fills durations by video id; RSS stays the source of which videos are in the feed.
  Playback writes the duration from stream details into `videos` (`recordDuration` updates only the
  duration, or inserts the row), and feed queries now read `COALESCE(v.durationSec, f.durationSec)`.
  Unknown still fails duration filters. Device (vivo I2401): 1 of 27 feed rows had a duration
  before, 20 of 27 after: every regular video; the 7 Shorts are not on the Videos tab and stay
  unknown until played. Cost: one extra request per channel per refresh.
- **Seed colours use Material's HCT tonal palettes (P3-D4).** `com.materialkolor:material-color-utilities`
  **6.0.0** (stable, released 2026-10-15, MIT with Apache-2.0 for the upstream port, Android and JVM
  artifacts, requires Kotlin 2.4.21 which this build already uses). It is used through
  `SchemeTonalSpot` and `Hct`, and every Material role in the generated scheme is mapped onto
  `ColorScheme`; surface-container tones come from the neutral palette (bright/dim 98/24 and 87/6,
  containers 100/4…90/22 per mode). This replaces the P3 HSL approximation. `SeedColorSchemeTest`
  checks sixteen text/background pairs at WCAG AA (4.5:1) across twelve seeds, light and dark.
  No other new library was added.

- **Validation has two channels.** Errors block a commit; warnings ride alongside the committed
  version with the same `{code, targetId, message, hint}` shape. The first warning is
  `content_after_paginating_list`, because a section below a list that can grow to 500 rows is
  legal but almost never what the author meant. Warnings are stored with the apply result, not in
  the definition JSON.
- **Canonical JSON omits defaults.** `DefinitionJson` uses `encodeDefaults = false`, so storage,
  docs and the agent see minimal JSON; decoding accepts both minimal and expanded forms.
  `schemaVersion` is forced with `@EncodeDefault(ALWAYS)` because every reader needs it before
  choosing a migration.
- **Data sources are query templates (`QuerySpec`), not core `Query`s.** `params` values are JSON
  strings or `{"ref": "screen.param.<name>"}`, resolved before the core query is built and before
  content rules are applied. Only `screen.param.*` is legal in a template; `item.*` is not.
  Static validation substitutes safe placeholders so the catalog still checks sources, filters,
  limits and sorts.
- **`navigate.params` is a map of strings/refs, validated against the target screen.** A tab id may
  be used as the target; it resolves to that tab's screen for param checks. A non-tab definition
  screen is pushed on the current tab's back stack. A required param missing at runtime leaves the
  dependent query unbound; validation prevents this for every navigable path.
- **Tabs is a root-only container of 2–5 sections.** Section titles are the tab labels and the
  selected section id is screen state keyed by node id, so a patch keeps the selection. The
  renderer draws one tab row and flattens only the selected section into the screen grid.
- **`item.setField` type checking is exact only when one collection type exists.** The core action
  carries no type id, so with several types the validator checks the key syntax and the value only
  when the field's type is unambiguous. `collection.create`'s `collectionType` and a `collections`
  query's literal `type` must always name a declared type.
- **Item actions are capped at three and only on the three list components,** plus the native
  "Add to collection" entry on video cards. Video rows gain `item.collectionId` only when the bound
  source is `collection`; the resolver takes it from the effective query's `collectionId` param
  because rows do not carry a collection id.
- **`set_video_screen` merges `player` key by key and replaces `sections`.** A Settings speed change
  therefore does not reset the double-tap seek. Seeding and the 1→2 upgrade copy the old speed
  once; afterwards the definition is the authority. The video screen maps sections at render time
  and applies the speed without recreating the activity or player.
- **Screen state is a registry keyed by (screen id, params).** The shell retains exactly the keys on
  all tab back stacks; popping a screen or removing it from the definition cancels its scope and
  closes its handles. Scroll state is still an activity-scoped ViewModel keyed by the same pair.
- **The 1→2 migration is committed as a new version.** The engine decodes the old head, runs the
  upgrade hook, and commits source `default`, summary "Upgrade to schema 2", parent = old head, so
  it runs once and can be undone. Added screen/source ids are suffixed if the user already used
  them. A `native.library` tab is repointed at the new Library screen and `navigate` targets move to
  `native.settings` (import/export now live there).
- **Library is the default definition's `tabs` screen** (History, Subscriptions, Collections) with a
  per-collection detail screen that takes `collectionId`. It replaced the native Library after the
  Library equivalence test passed on device (history, subscriptions, collections, all three
  click-throughs); `feature/library` was then deleted. Import/export and Clear watch history moved
  to Settings.
- **The native Add to collection sheet is shell-owned.** It observes collections and performs
  `collection.addItem`; a new collection created there is deliberately untyped, because creating
  typed collections is a definition/agent concern, not a one-off sheet choice.

## Phase 3 — Definition engine and renderer

Review changes R1–R9 are recorded in `docs/prompts/phase3-definition-renderer.md` §7. Decisions
made while implementing them:

- **Shorts detection is already sufficient (R7).** Verified on device (vivo I2401) before claiming
  Demo 1: `feed_items` held 27 rows, 7 with `isShort = 1`, all set by the channel-tab refresh
  (the Shorts tab marks them). No new detection was added. Two fallbacks were checked and rejected:
  feed `duration` is mostly NULL (channel tabs often omit it), and `/shorts/` never appears in a
  stored URL because P2 normalises URLs to `watch?v=`. Hiding a Short visibly removed it from Home.
- **A video with unknown duration fails `minDurationSec`.** This matches P2's "unknown fails active
  filters" rule, but with mostly-NULL feed durations a `minDurationSec` rule would currently hide
  most of the feed. Not used by Demo 1; revisit before an agent is allowed to set it (fill
  durations, or make unknown pass for this one rule).
- **Content rules apply to discovery sources only, and win there (R6, agreed).** A Short the user
  already started still appears in the history-backed "Continue watching" after "Hide Shorts".
  That is intended: rules never hide the user's own data. A data source that wants it can filter
  itself.
- **The navigation must contain a `native.library` tab (P3).** Library was the only route to
  Settings and to the debug panel; a definition without it could lock the user out of every
  recovery tool. The validator rejected it (`required_tab_missing`). **P4 removed this rule**: the
  shell overflow menu now carries Settings, Undo, Version history and Reset on every top-level
  screen, so navigation only needs at least one tab and an existing `startScreen`.
- **Version store head lives in its own single-row table (R1);** "insert version + move head" and
  pruning run in one Room transaction. Undo moves the head to the parent without deleting the
  undone version, so the version list keeps it.
- **Seeding copies `themeMode`/`dynamicColor` from settings once (R3); "Reset to default" does not.**
  Reset commits the built-in default (`mode: system`, `dynamicColor: true`), so a user who had
  chosen Light before P3 gets the system theme after a reset. This keeps the default definition a
  constant. Reset is a normal version and can be undone.
- **Seed colour → colour scheme is an HSL approximation (P3), replaced in P4.** The P4 HCT decision
  above supersedes it; the note below is kept as history. Every role kept the seed's hue at a
  fixed lightness per mode; secondary and surfaces lowered the saturation, tertiary rotated the
  hue by 60°.
- **Screen state is activity-scoped.** Each definition screen's `DynamicScreenViewModel` (data
  handles plus `LazyGridState`) is keyed by screen id on the activity's `ViewModelStore`, not the
  nav entry. Navigation 3 drops a tab's entry state when you switch tabs, which reset Home's
  scroll and reloaded every source after applying a patch in the debug panel. Scroll is still lost
  on process death.
- **Scroll anchoring: keep by key, except at the very top.** Lazy grid items are keyed by node id
  and row id, so a patch (card style, move, theme) keeps the first visible row in place. At the
  very top this would hide a section that loads above the current first item ("Continue watching"
  arriving after "Latest"), so a user at index 0 / offset 0 is kept at the top instead.
- **`feed.refresh` runs on a screen's first show and when subscriptions go from none to some,**
  only if the screen reads the feed. Pull-to-refresh follows the R2 rule.
- **`AppViewModel.settings` is now `SharingStarted.Eagerly`.** The shell no longer collects it for
  the theme, but `onAppBackgrounded` reads `.value` for the background-playback setting.
- **Search takes an `initialQuery`.** `SearchBar` submit and the `search` action navigate to
  `native.search` with the text; the shell passes it once and clears it.
- **Theme changes do not recreate the activity or the player.** Verified on device: applying the
  dark teal theme while a video played kept playback running (position 24 s → 57 s) and the mini
  player in place.
- **`docs/experience-schema.md` is checked by `DocsSyncTest`,** which fails if the default
  definition or a Demo 1 patch no longer matches the doc verbatim.
- **Known tradeoff: a section after a paginating list is far away.** After "Subscriptions first",
  "Continue watching" sits below a feed that grows to 500 rows. The validator allows it; an agent
  should be told to keep paginating lists last.


## Phase 2 — Core capability API

- **`core/api` is a pure Kotlin/JVM module** that depends only on `core:model`. It owns the wire
  shapes (`Query`, `Row`, `Action`, `AppEvent`, `QueryState`, `CapabilityCatalog`) and the
  catalog-driven `QueryValidator`. `MorphixJson` pins the `type` discriminator, encodes defaults and
  rejects unknown keys, so a query that decodes also re-encodes stably.
- **`Row.Collection.type` and `Action.CollectionCreate.type` serialize as `collectionType`.** Both
  are sealed polymorphic classes with a top-level `type` discriminator, and kotlinx.serialization
  rejects a property with the same name. The catalog therefore names the action parameter
  `collectionType`.
- **Unknown filters are a structural error, not a validator code.** `VideoFilters` is typed, so a
  JSON object with an unrecognised filter key fails decoding. `unknown_filter` means a known video
  filter applied to a source whose rows are not videos; `filter_not_allowed` means a video filter
  the source's catalog entry excludes (for example `uploadedWithinDays` on `search`). Both codes are
  structured and tested.
- **`loadMore` returns `PageResult.Page | PageResult.Failed`.** Expected failures never cross
  `MorphixCore` as exceptions. `expired` means the cursor was evicted from the 32-entry LRU or
  belongs to another query; `invalid_query` means the query does not validate, the source is
  unknown, or a local source was asked for a cursor. Local sources are live and always return
  cursorless `QueryState.Data`.
- **Remote post-filtering fetches at most three provider pages per call.** It post-filters every
  page, keeps leftover filtered rows in the cursor state and enriches rows with watch state (and
  collection membership when `inCollection` is active). Unknown values fail active filters exactly
  as the SQL does.
- **Room v3 is Contract 1's storage.** `videos` is a metadata cache, not an authority: history and
  collection queries `LEFT JOIN` it and `feed_items`, falling back with `COALESCE`. The 2→3
  migration creates the new tables, adds `watch_history.completedAt`, adds
  `feed_items.isLive INTEGER NOT NULL DEFAULT 0`, and backfills `videos` from history and the feed.
  No existing row is deleted. `record()` completes at ≥ 90 % or when playback ends, stores the
  duration (not position 0) on end, and never clears completion on a later progress save. Rows
  written before v3 cannot be disambiguated (an ended video was stored as position 0), so their
  `completedAt` stays NULL; completion is accurate from the first v3 install onward.
- **`videos` writes happen on history recording and collection insertion.** Feed refreshes do not
  need to duplicate them because query joins fall back to `feed_items`; history recording upserts
  richer metadata (including `channelId`, now carried on `PlaybackInfo`).
- **Local windows grow, remote pages cursor.** Every source has its own `maxLimit`: 500 for local
  sources and 50 for remote ones. A local `observe(query)` is live across the whole requested
  window and returns no cursor. "Load more" means re-observing the same query with a larger limit
  (Home grows 50 → 100 → … → 500), not fetching a page. Remote sources are the only ones with
  cursors and `PageResult`. There is no `LocalCursor` type.
- **Home asks a third query.** The brief names `feed` and `history`; the empty-state still needs to
  distinguish "no subscriptions" from "no recent uploads", so Home also queries `subscriptions`
  with `limit = 1`. Home observes the feed with a growing limit and auto-grows near the end of the
  list; it never loops through cursors.
- **The feed query is invalidated by `watch_history` and `collection_items` writes** (roughly every
  5 s during playback, plus every collection edit), because watch state and `inCollection` filtering
  must stay live. P3's query runtime must therefore rely on `observe`'s `distinctUntilChanged` and
  stable row keys rather than assume emissions are rare. Components must not restart loading
  spinners or reset scroll state on every emission.
- **The debug screen lives in `app/src/main` but is only linked from Settings when
  `BuildConfig.DEBUG`.** There is no release route to it; the code is not stripped from the release
  APK. This avoided a debug-only source set plus a second Hilt graph for a hidden tool.
- **`AppViewModel` keeps `VideoSource.parseLink`.** Deep-link parsing is shell input handling, not
  data access; moving it would need a new `core/model` parser in P2 and is not worth the surface.
  History recording and autoplay are fully gone from the ViewModel.
- **Media exports `media3-common` as `api`.** `PlaybackController` exposes a `Player` flow, so
  consumers (the kernel tests and later the renderer) need the Media3 type on their compile
  classpath. This is a pre-existing leak, now explicit.
- **`ActionResult.Ok` carries `createdId: String?`.** `collection.create` returns the id it created,
  whether the caller supplied it or the kernel generated it. Other actions leave it null. This keeps
  `ActionResult` small while letting the agent and UI address a new collection without a re-query.
- **Deleting a collection removes its items and their fields, but never `videos` or watch history**
  (D6). Removing a collection type or screen in later phases will likewise leave data orphaned.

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
feed card avatar) with an explicit `MIGRATION_1_2`. Version 3 adds `videos`, `collections`,
`collection_items`, `item_fields`, `watch_history.completedAt` and `feed_items.isLive` with
`MIGRATION_2_3`. `RoomSchemaV1Test` validates the exported schema and applies both migrations to
real SQLite databases.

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
  **Update 2026-12-22:** some extractions now give links that stop with 403 after 60 seconds. Handled by
  replacing the link (`StreamLinks`), which works because most extractions still give good ones.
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
