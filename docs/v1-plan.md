# Morphix — V1 Plan

> **Superseded by `docs/v2-plan.md` (2026-11-15).** Kept for history; §1 (stack, renderer performance
> rules), §5.2 (agent loop) and §5.6 (provider abstraction) are still referenced by the V2 plan.

An Android YouTube client whose UI and behaviour are reshaped by an AI agent through
**typed configuration changes**, never code changes.

V1 goal, in one sentence:

> On a real phone, the user types *"hide Shorts, make the feed a compact list, hide view
> counts and put comments above the description"* — the app changes live, shows what changed,
> and one tap undoes it.

---

## 1. Stack (chosen for runtime performance and reliability)

| Concern | Choice | Why |
|---|---|---|
| Language / build | Kotlin 2.x (K2), Gradle Kotlin DSL, version catalog, **KSP** (no kapt) | Fastest compiler path; KSP is 2x+ faster than kapt |
| SDK levels | `minSdk 26`, `targetSdk`/`compileSdk` latest, **core library desugaring** on | NewPipe Extractor requires desugaring below API 33 |
| UI | **Jetpack Compose** (BOM), Material 3, strong skipping (default) | Recomposition is the live-update mechanism |
| Navigation | **Navigation 3** | Back stack is a plain list *we* own — ideal when tabs/destinations come from config |
| Immutability | `kotlinx.collections.immutable` + `@Immutable` render models | Stable params → Compose skips unchanged nodes on config change |
| Serialization | **kotlinx.serialization** (JSON) | Reflection-free, codegen, sealed-class polymorphism for the node tree; also used for tool schemas/LLM JSON |
| Persistence | **Room** (single DB): subscriptions, history, feed cache, **config versions** | One transactional store → atomic commit + history in one place. No separate DataStore for config |
| DI | **Hilt** (KSP) | Compile-time graph, zero runtime reflection |
| HTTP | **OkHttp** (one shared client) | NewPipe's `Downloader` impl, image loading, LLM calls share pools/cache |
| Extraction | **NewPipe Extractor** (JitPack, pinned version) behind our own `VideoSource` interface | Swappable when YouTube breaks things |
| Images | **Coil 3** (OkHttp network, memory+disk cache) | Compose-native, coroutine-based |
| Playback | **Media3 ExoPlayer + MediaSessionService** | Player outlives UI; `MergingMediaSource` for split video/audio streams, DASH where available |
| Async | Coroutines + `StateFlow` | Config published as `StateFlow<RenderConfig>` |
| LLM protocol | **OpenAI-compatible Chat Completions** (`POST {baseUrl}/chat/completions`, `tools` + `tool_calls`, SSE streaming) | The de-facto common surface: OpenAI, OpenRouter, Groq, Together, DeepSeek, Mistral, local Ollama / LM Studio / llama.cpp / vLLM servers, etc. |
| LLM client | **Own thin client** in `core/agent`: OkHttp + `okhttp-sse` + kotlinx.serialization (no vendor SDK) | Reuses the app's single OkHttp; ~300 lines; full control over provider quirks |
| Model choice | **User-defined provider profiles** — no default vendor (see §5.6) | Swap providers/models at runtime from settings |
| Secrets | API keys per profile, encrypted with **Android Keystore** (Tink AEAD) | Keys never leave the device except to the configured endpoint |
| Startup perf | **Baseline Profiles** + R8 full mode, Macrobenchmark module | Biggest cheap win for Compose startup/jank |
| Tests | JUnit 5 + **kotest property testing** (config fuzzing), **Roborazzi** (JVM screenshot tests), Turbine (Flows) | Fast JVM tests; no emulator for the core |

### Performance rules for the renderer
1. **Parse once, render typed.** Config JSON is decoded and validated into a typed, immutable
   `RenderConfig` *before* publishing. Composables never read `Map<String, Any>` or switch on strings.
2. **Split state.** Expose per-screen flows (`config.map { it.home }.distinctUntilChanged()`), so a
   video-screen change doesn't recompose home.
3. **Lazy everything.** Feeds are `LazyColumn`/`LazyVerticalGrid` with stable `key = videoId` and
   `contentType = cardStyle`, so switching card style doesn't thrash item reuse.
4. **Config ≠ state.** Scroll positions, selected tab, player, feed data live in ViewModels/service,
   keyed by node `id`, never inside config. A config change can't reset them.
5. **The renderer is total.** Compose can't try/catch a composable, so every *valid* config must render.
   Enforced by property tests that generate random valid configs and render them headlessly.

---

## 2. Module layout (V1)

```
Morphix/
├── app/                    Android app: activity, Hilt graph, nav host, chat sheet
├── core/config/            ★ PURE KOTLIN/JVM: schema, registry, patch engine, validator,
│                             history model, JSON-Schema generation for the agent
├── core/agent/             ★ PURE KOTLIN/JVM: agent loop, tool definitions, ChatModel interface,
│                             OpenAI-compatible client, provider profiles, confirmation policy
├── data/youtube/           NewPipe wrapper + OkHttp Downloader, VideoSource interface, feed builder
├── data/local/             Room DB, DAOs, config repository (atomic commit)
├── ui/runtime/             Component registry (Compose impls), renderer, theme engine
├── media/                  MediaSessionService, player setup, stream selection
├── eval/                   JVM CLI: runs NL requests through the agent against core/config
└── benchmark/              Macrobenchmark + baseline profile generator
```

The two ★ modules have **no Android dependency**. That is what makes the agent testable from the
command line in seconds and keeps the config contract honest.

Dependency rule: `ui/runtime` and features depend on `core/config`; nothing depends on `core/agent`
except `app`.

---

## 3. V1 scope

### In
- **Subscriptions**: subscribe from channel/video page; import NewPipe export JSON.
- **Home = subscription feed**: built locally by fetching channel feeds in parallel (NewPipe feed
  extractor), cached in Room, pull-to-refresh.
- **Search**: results list (videos + channels).
- **Video screen**: player, title/metadata, description, comments, related videos.
- **Channel screen (minimal)**: header + videos tab.
- **Playback**: foreground + background audio, media notification.
- **History**: local watch history + "continue watching".
- **Config engine**: schema, registry, patches, validation, versions, undo, named presets.
- **Agent**: text chat sheet, tool calling, change summary card, undo, confirmation for big changes.
- **Manual editor (stretch)**: settings screen auto-generated from the registry.

### Out (post-V1)
Voice, playlists, Level-3 behaviour/event system, account login, downloads, multiple profiles,
on-device models, generic framework extraction.

---

## 4. The config contract (V1)

### 4.1 Shape
```
AppConfig(schemaVersion, theme, navigation, screens: { home, video, search, channel }, contentRules)
Screen   = root: Node
Node     = Container(id, kind: Column | Row | Grid(cols), children)
         | Component(id, type, props)         // type ∈ registry
```
- Tree from day one (so Level-2 rearranging is possible), with limits: depth ≤ 4, nodes ≤ 40/screen.
- Every node has a stable `id`; IDs are how patches and runtime state address things.
- `schemaVersion` + migration functions from v1 onward.

### 4.2 V1 configurable surface

| Area | Components / settings | Properties |
|---|---|---|
| Theme | global | dark/light/system, seed color, contrast, typography scale, density, corner radius |
| Navigation | `BottomNav` | visible tabs, order, labels on/off |
| Home | `SearchBar`, `ContinueWatching`, `SubscriptionFeed`, `ShortsShelf` | visibility, order, feed `layout` (list/grid), `columns`, `spacing` |
| Video cards | `VideoCard` (props on feed/list nodes) | `style` compact/standard/large, `thumbnailRatio`, show duration/views/date/channel/avatar, title max lines |
| Video screen | `Player`, `VideoInfo`, `Description`, `Comments`, `Related` | order, visibility, description expanded by default, comments collapsed/expanded |
| Player behaviour | `Player` | default speed, double-tap seek seconds, autoplay next, background play |
| Content rules | `contentRules` (global or per feed) | hide Shorts, min/max duration, hide watched, blocked keywords, blocked channels, sort |

Content rules are a first-class category: requests like *"only videos longer than 10 minutes"*
filter **data**, not layout. Shorts detection: NewPipe's short-form flag, URL `/shorts/`, and a
duration fallback.

### 4.3 Patch operations (ID-addressed, applied as one transaction)
```
set_props(id, props{})          set_theme(props{})
insert(parentId, index, node)   remove(id)
move(id, parentId, index)       set_content_rules(scope, rules{})
set_navigation(props{})
```
ID-addressed ops are more robust for an LLM than JSON-Pointer paths (`/screens/home/root/children/2`).

### 4.4 Validation (all static, before publish)
1. **Structural** – decodes, known component types, prop types/ranges/enums, unique IDs, limits.
2. **Semantic** – component allowed on that screen/slot, required components present
   (e.g. `Player` on video screen, at least one nav tab), compatible props.
3. **Renderability** – guaranteed by the renderer being total (property tests), not checked at runtime.

Errors are structured (`code`, `nodeId`, `message`, `hint`) because the agent reads them to self-correct.

### 4.5 Commit & history
- Room table `config_versions(id, parentId, json, createdAt, source: manual|agent|preset, summary, request)`.
- `apply(patch)` = load current → apply → validate → **Room transaction** (insert version, move head
  pointer) → *then* publish to `StateFlow`. Crash mid-commit leaves the old head intact.
- Undo = move head to parent version (full snapshots; configs are a few KB).
- Presets = named pointers to versions.
- On launch: if the head fails to decode/validate (e.g., after an app update), fall back to the last
  valid version, then to defaults.

---

## 5. The agent

### 5.1 Tools (small set, JSON Schema parameters; `strict: true` only when the profile supports it)

| Tool | Purpose |
|---|---|
| `get_schema(scope)` | JSON Schema + descriptions for a screen/area, generated from the registry |
| `get_config(scope)` | Current config for that scope (compact JSON) |
| `apply_changes(ops[], summary, dry_run)` | Validate + commit a transaction; `dry_run` returns the diff without committing |
| `undo(steps)` | Revert N versions |
| `list_history(limit)` / `restore(versionId)` | History & presets |
| `save_preset(name)` / `list_presets()` | Named layouts |

No separate `propose`/`validate` tools: `apply_changes` always validates, and validation errors come
back as `tool_result` with `is_error: true` so the model fixes and retries.

### 5.2 Loop
- Manual loop in `core/agent` (owns approval gates): request → `tool_calls` → execute → append
  `role: "tool"` messages → repeat, max 8 iterations. `tool_choice: "auto"`.
- **Never trust tool-call JSON.** Arguments are parsed leniently, then validated against our own
  schema; malformed args come back to the model as a tool error ("invalid arguments: …") instead of
  crashing. Validation in `core/config` is the real safety net, whatever the model.
- Context sent per turn: system prompt + tool defs (kept byte-stable so providers with automatic
  prefix caching can reuse it), **active screen id** and the
  node the user last touched (for "make *this* smaller"), recent chat turns. Config/schema fetched
  via tools on demand, not stuffed into every request.
- Streaming responses; assistant text shown in the chat sheet.
- Refusal / error / max-iteration handling → friendly message, nothing applied.

### 5.3 Confirmation policy (enforced in code, not by the prompt)
| Change | Behaviour |
|---|---|
| ≤ 5 ops, no `remove` of a section, no nav change | Apply immediately, show summary + Undo |
| `remove`/`move` of sections, nav changes, > 5 ops | Agent's call is turned into a dry run → user sees diff card → Confirm/Cancel |
| Delete presets / reset all | Explicit confirmation |

### 5.4 Change summary card
Request text, bullet list of human-readable changes (generated from the ops by our code, not by the
LLM), version number, **Undo** button.

### 5.5 Eval harness (`eval/`)
- ~50 cases at first: `{ request, startingConfig, assertions }` where assertions check the resulting
  config (e.g. `home.feed.cardStyle == compact`, `contentRules.hideShorts == true`, nothing else changed).
- Includes ambiguous and impossible requests ("make it purple and 3D") → expected: clarify or explain.
- Run from CLI against any provider profile; track pass rate, tokens and latency per case.
  `eval --profile groq-llama --profile local-qwen` produces a side-by-side table, so choosing a model
  is a measurement, not a guess. Gate prompt/tool changes on it.

### 5.6 Provider abstraction

```kotlin
interface ChatModel {
    fun stream(request: ChatRequest): Flow<ChatEvent>   // TextDelta, ToolCallDelta, Done(usage, finishReason), Error
}

@Serializable
data class ProviderProfile(
    val id: String,
    val name: String,                 // "OpenRouter – Qwen", "Local Ollama"
    val baseUrl: String,              // https://openrouter.ai/api/v1, http://192.168.1.10:11434/v1
    val model: String,                // free text
    val apiKeyRef: String?,           // Keystore alias; null for local servers
    val extraHeaders: Map<String, String> = emptyMap(),
    val extraBody: JsonObject? = null,          // provider-specific params (reasoning effort, etc.)
    val caps: ModelCaps = ModelCaps(),
)

@Serializable
data class ModelCaps(
    val toolCalling: Boolean = true,
    val parallelToolCalls: Boolean = true,
    val strictSchemas: Boolean = false,
    val streaming: Boolean = true,
    val streamToolCalls: Boolean = true,   // some servers only send tool calls in the final chunk
    val systemRole: Boolean = true,        // else fold system prompt into first user message
    val maxOutputTokens: Int = 4096,
    val temperature: Double? = null,       // omitted when null (some models reject it)
)
```

- **One implementation, `OpenAiCompatibleChatModel`**, configured by the profile. Quirks are flags
  in `ModelCaps`, not subclasses.
- **Settings screen**: add/edit/delete profiles, "Test connection" button (sends a tiny tool-call
  request and reports whether tools, streaming and strict mode work → fills `caps` automatically).
- **Routing (optional in V1)**: two slots — `fastProfile` for simple property changes and
  `smartProfile` for structural/multi-step requests; falls back to one profile if only one is set.
- **Fallback for models without tool calling**: JSON-mode prompt asking for
  `{"ops": [...], "summary": "..."}` validated the same way. Lower quality, but local models still work.
- Profiles, not keys, are exportable (JSON) so you can move setups between devices.

---

## 6. Milestones

Each milestone ends in something you can demo. Rough sizing assumes part-time solo work.

### M0 — Skeleton & spike  (~1 week)
- Gradle project with the module layout, Hilt, version catalog, desugaring, CI build.
- NewPipe Extractor initialized with an OkHttp `Downloader`.
- JVM test: search → pick result → extract stream info.
- Play that stream in Media3 on a device.
- **Exit:** tap a search result on a phone, video plays. Note the extractor version pinned.

### M1 — Config core, pure Kotlin  (~2 weeks)
- Models, registry, `ComponentDefinition`/`PropertyDefinition`, defaults.
- Patch engine, 3-stage validator with structured errors, migrations scaffold.
- JSON Schema generator from the registry.
- Unit + property tests (random patches never produce an invalid accepted config).
- **Exit:** `./gradlew :core:config:test` green; a CLI applies a JSON patch file and prints the diff.

### M2 — Runtime renderer + Home  (~3 weeks)
- Subscriptions (subscribe + NewPipe import), feed builder, Room cache.
- Component implementations for home + `VideoCard` variants, theme engine.
- Renderer from typed `RenderConfig`; per-screen flows; state kept outside config.
- Room-backed versions, atomic commit, undo, presets.
- **Debug panel** (hidden) with hand-written patches and an undo button.
- Roborazzi screenshots per component × key props; render fuzz test.
- **Exit:** the §14 prototype from the rough plan — hide Shorts, grid → compact list, hide views,
  change spacing, undo — live, no restart, scroll position preserved. **No AI yet.**

### M3 — Video, search, channel, playback service  (~3 weeks)
- `MediaSessionService`, background audio, notification, mini-player.
- Configurable video screen (section order/visibility, player behaviour props).
- Search screen, minimal channel screen, history + continue watching.
- **Exit:** daily-driver usable; reordering video sections during playback doesn't interrupt it.

### M4 — Agent  (~3 weeks)
- `ChatModel` + `OpenAiCompatibleChatModel` (SSE streaming, tool-call delta assembly, quirk flags).
- Provider profiles settings screen, "Test connection" capability probe, Keystore-encrypted keys.
- Tools, agent loop, confirmation policy, chat bottom sheet (reachable from every screen),
  change summary card.
- Eval harness with the first 50 cases.
- **Exit:** the V1 goal sentence works on a phone with at least one cloud profile **and** one
  local/self-hosted profile; eval pass rate ≥ 90% on your chosen main model.

### M5 — Hardening  (~2 weeks)
- Baseline profiles, macrobenchmark (cold start, feed scroll jank, config-apply latency target
  < 1 frame of work beyond recomposition).
- Recovery tests: kill during commit, corrupt head, schema migration from v1.
- Extractor failure UX (clear error, "update extractor" note).
- Stretch: auto-generated manual customization screen from the registry.
- **Exit:** V1 done.

**Total: ~14 weeks part-time.** M0–M2 are the riskiest; if M2 slips, cut channel screen and
presets before cutting anything in the config core.

---

## 7. Risks

| Risk | Mitigation |
|---|---|
| YouTube breaks extraction/playback | `VideoSource` interface, pinned + quickly bumpable extractor, error UX |
| Schema too narrow → AI feels like a settings search | Tree-based layout from day one, content rules, theme tokens; grow via eval failures |
| Schema too loose → ugly/broken layouts | Limits, semantic rules, confirmation for structural changes, undo |
| LLM cost/latency | Byte-stable prompt prefix (provider caching), small tool set, on-demand config fetch, fast/smart profile routing |
| "OpenAI-compatible" servers differ in subtle ways | Quirk flags in `ModelCaps`, capability probe, lenient parsing + our own validation, per-profile evals |
| Weak models produce bad tool calls | Errors fed back for self-correction, iteration cap, eval shows which models are good enough |
| Renderer crash on odd-but-valid config | Total renderer + render fuzz tests |
| GPL-3.0 (NewPipe) / YouTube ToS | Personal/sideload distribution; license the repo GPL-3.0 |

---

## 8. First tasks (M0)
1. Create the Gradle project + modules + version catalog.
2. Add NewPipe Extractor (pinned) + OkHttp `Downloader`; JVM search/extraction test.
3. Media3 playback of an extracted stream in a bare Compose screen.
4. Write `docs/customization-schema.md` draft from §4 before starting M1.
