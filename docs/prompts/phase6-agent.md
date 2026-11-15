# Agent brief — Phase 6: Agent (Morphix)

Scope: `docs/v2-plan.md` §5 (Contract 3) and §6 P6. The phase is split so that everything except a
real language model can be built and tested first.

## Part A — agent against a scripted model (done, `f96a77c`)

- `agent` module (pure Kotlin/JVM; depends on `core/api` and `runtime/definition` only):
  `ChatModel` interface, tools, loop, plain-language change describer, eval harness.
- Tools: `get_definition`, `get_capabilities`, `list_user_data`, `preview_query`,
  `propose_changes`. There is no tool that commits and none that performs actions.
- `ScriptedChatModel`: keyword rules that answer with real tool calls. Not AI; the UI says so.
- App: Assistant sheet in the shell menu on every screen; change card with Apply and Discard;
  Apply goes through `DefinitionEngine.apply` with source `agent`, so undo and version history work.
- Eval harness with cases that assert on the resulting definition, run against the scripted model.

## Part B — a real model (done)

- **One client, no SDK.** `OpenAiCompatChatModel` maps the conversation to chat-completions JSON and
  back over `HttpURLConnection`; it works on the JVM and on Android, so `agent` stays pure.
  `ModelProfile` holds the base URL (or full `…/chat/completions`), the model and a comma-separated
  key list; the next key is tried on 401/429. `Retry-After` (or "try again in Ns") is honoured.
- **Provider-side tool validation is recoverable.** Some providers answer HTTP 400 when the model
  invents a tool or sends arguments that do not match its schema. `InvalidToolCallException` carries
  that message back to the model, with the exact tool list, and the loop continues. Tool schemas no
  longer mark arguments as required, which removed a class of provider rejection.
- **Capabilities are read in pieces.** `get_capabilities(patch)` returns the ops and schema names,
  `components` a one-line index, and `schema:<Name>` one schema. The whole patch schema was too
  large for the provider tier. The app also has a short op reference in the system prompt.
- **The model sees a trimmed history.** Only the last two successful read results are sent in full;
  older ones become a short "read again if needed" note. Rejected-proposal errors are always kept.
  The loop is capped at 8 steps.
- **The prompt carries product conventions**: the only five tool names, `dynamicColor` defaults to
  true, speed and video sections use `set_video_screen`, "rounded corners" means large, removing a
  tab means sending the remaining tabs, and a question is not a change request.
- **App profile.** The Assistant's **Model** dialog stores the endpoint and model in preferences and
  seals the key with an AES-GCM key in the Android Keystore. The preferences file is excluded from
  cloud backup and device transfer; nothing is logged or baked into the APK. With no profile set,
  the assistant falls back to `ScriptedChatModel`. There is still one profile, not a list.
- **Live eval.** `MORPHIX_LIVE_EVAL=1` reads `OPENAI_COMPAT_*` from the environment or the
  git-ignored `.env`. It paces requests to a rolling token budget (`MORPHIX_EVAL_TPM`, default
  6,000), reports the provider's own `prompt_tokens`, retries a 429 at most twice, and writes
  per-case lines to `agent/build/live-eval.txt` and progress to
  `agent/build/live-eval-progress.txt`. `MORPHIX_EVAL_ONLY` filters by case name with `|`.
- **Measured.** On `qwen/qwen3.8-27b` the first run scored 5/23; after the client, tool and prompt
  fixes it scored 17/23. On `openai/gpt-oss-120b` the full suite scored 21/23 (91%); the two
  remaining failures were a question treated as a change request and "rounded corners" mapped to
  medium. After the final prompt fix both pass on a targeted recheck, so the suite is expected to
  score 23/23. The full run is not repeated to save provider tokens.
- **Phone (vivo I2401).** Three requests through the Assistant with `openai/gpt-oss-120b`: "bigger
  cards" asked which lists, then produced a two-line change card; "change the theme" asked which
  mode; "download videos for offline" explained that it is not possible. Apply created `29b44829`
  (source `agent`); Undo from the shell menu restored `4a6fcd30`.

## Still to do for P6

- A **list** of provider profiles and a capability probe (the single profile and the manual model
  name are enough for now).
- `perform_actions` (data actions such as creating a collection), so Demo 2 and Demo 3 also work by
  natural language. Today the agent can only patch the definition.
- Grow the suite from 23 to about 60 cases (20 per demo family, with more ambiguous and impossible
  requests), and run it per profile.
- A **local** profile. The exit criterion asks for one cloud and one local profile; only a
  cloud OpenAI-compatible endpoint has been tested.
- The plan's deferred tools: `undo`/`list_history`/`restore`, `save_preset`, `remember` (P7).

## Deferred from the plan's tool list

`perform_actions` (data actions such as creating a collection), `undo`/`list_history`/`restore`
as tools, `save_preset` and `remember` (P7). Demo 2 and Demo 3 by natural language need
`perform_actions` or a richer script.

## Rules

1. Nothing the model produces is executed as code; it can only propose a validated patch.
2. Nothing is committed without the user's Apply.
3. `agent` never depends on `data/*`, `media` or `runtime/engine`. Only `app` depends on `agent`.
4. Keys never enter the repo, the APK, logs or error messages. `.env` is git-ignored.
5. A model request sends only the system prompt, the user's messages and the tool results described
   in `docs/decisions.md`; nothing else leaves the device.
