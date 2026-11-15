# Agent brief — Phase 6: Agent (Morphix)

Scope: `docs/v2-plan.md` §5 (Contract 3) and §6 P6. The phase is split so that everything except a
real language model can be built and tested first.

## Part A — agent against a scripted model (done)

- `agent` module (pure Kotlin/JVM; depends on `core/api` and `runtime/definition` only):
  `ChatModel` interface, tools, loop, plain-language change describer, eval harness.
- Tools: `get_definition`, `get_capabilities`, `list_user_data`, `preview_query`,
  `propose_changes`. There is no tool that commits and none that performs actions.
- `ScriptedChatModel`: keyword rules that answer with real tool calls. Not AI; the UI says so.
- App: Assistant sheet in the shell menu on every screen; change card with Apply and Discard;
  Apply goes through `DefinitionEngine.apply` with source `agent`, so undo and version history work.
- Eval harness with cases that assert on the resulting definition, run against the scripted model.

## Part B — a real model (not started; needs the user)

- One OpenAI-compatible chat-completions client implementing `ChatModel`, on the existing HTTP
  stack. No vendor SDK.
- Provider profiles (base URL, model, key, capability probe); keys in the Android Keystore, never
  logged, exported or backed up. A Settings screen to add and pick a profile.
- State exactly what leaves the device per request before the first network call is written.
- Token budget per request; trim `get_capabilities(patch)` if a model's context is small.
- Grow the eval suite to about 60 cases (20 per demo family, with ambiguous and impossible
  requests) and report the pass rate per profile. Exit: 90 % on the main model, and the three demos
  by natural language on the phone with one cloud and one local profile.
- Needed from the user: which cloud model, which local model, and how the API key reaches eval
  runs without entering the repo.

## Deferred from the plan's tool list

`perform_actions` (data actions such as creating a collection), `undo`/`list_history`/`restore`
as tools, `save_preset` and `remember` (P7). Demo 2 and Demo 3 by natural language need
`perform_actions` or a richer script; they wait for Part B.

## Rules

1. Nothing the model produces is executed as code; it can only propose a validated patch.
2. Nothing is committed without the user's Apply.
3. `agent` never depends on `data/*`, `media` or `runtime/engine`. Only `app` depends on `agent`.
