# Brief: P10 — Assistant that finishes what was asked

You are taking over Morphix, an Android YouTube client (Kotlin + Compose) whose UI and behaviour come
from a JSON *experience definition* that an LLM Assistant edits through validated patches. Branch
off `phase9` as `phase10`. Background: `docs/v2-plan.md` (§4 definition, §5 agent tools, P6/P7), and
`PROGRESS.md`. An untracked `assistant-overhaul.md` at the repo root is an outside review. Read it for
the goals, but **do not commit, move or edit it**; where it disagrees with this brief, follow this
brief, because this brief is based on the code.

## The problem
Asked for "a Rust learning workspace: learning progress, recently watched Rust videos, saved
tutorials, topics not yet covered, and progress updated automatically after a tutorial", the
Assistant created two collections and reported success. It needed collection types, a screen, data
sources and a workflow as well. It did a plausible subset and called it done.

## Root causes (verified in the code)
1. **One kind of change per turn.** A turn ends with either `propose_changes` (a definition patch:
   collection types, screens, data sources, workflows) or `perform_actions` (user data: create
   collections, add videos, playback/settings), never both. See `Agent.run` in
   `agent/src/main/kotlin/com/morphix/agent/Agent.kt`, which takes the first proposal, and the system
   prompt line "One call to propose_changes or perform_actions ends your turn, so do not send both".
   The Rust request needs both, and its actions depend on the patch:
   `collection.create` with a new type needs that type to exist, yet `performActions` in
   `AgentTools.kt` checks types against the **current** definition, not the proposed one.
2. **Nothing tracks what was asked.** The proposal has only a free-text `summary`, so the card
   cannot say what was left out, and no code checks coverage.
3. **The evals cannot see it.** `EvalCases.kt` (76 cases) expects either `Changes`, `Actions` or
   `NoChange`. It has no case that needs both, and no measure of claiming success while leaving
   parts undone.

Already in place, so don't rebuild it: definition schema migration (`DefinitionEngine`), stale
proposal protection, the workflow run log with depth and rate guards, the eval harness
(`AgentEval.kt`, `EvalSuiteTest`, `ScriptedEvalTest`, `LiveEvalTest`), and resumable pending
proposals (`AssistantSession.kt`: `PendingPatch`, `PendingActions`).

## Design constraints
- The long-term model is **small, possibly on-device**. Put orchestration and checking in code; keep
  the model-facing tool set the same size or smaller, and keep prompts short. No multi-agent setup,
  no separate `create_plan`/`update_plan` tools.
- Nothing changes until the user confirms. One card, one Apply.
- Report honestly: never describe a partly applied change as a success.

## Work, in order (each step tested and committed separately)

### Step 1 — Combined proposal (definition patch + actions, one card)
- `propose_changes` gains an optional `actions` array (the same format as `perform_actions`). Keep
  `perform_actions` for action-only requests such as playback and adding to an existing collection.
- Check the actions against the **previewed** definition (`PatchResult.Applied.experience`), so a
  `collection.create` may use a collection type the same patch adds. All other id rules stay as they
  are (videos only from `preview_query` results, collections only known or created earlier in the list).
- One outcome type, e.g. `AgentOutcome.Proposed(proposal, actions?, note)`, replacing the either/or.
  Update `AssistantViewModel`, the change card, and `AssistantSession` persistence (a pending
  combined proposal survives process death).
- **Apply order:** commit the patch first (one definition version), then run the actions in order.
  If an action fails, stop and show per-step results on the card: "✓ screen added, ✓ collection
  created, ✗ adding 3 videos failed: …". Undo reverts the definition version; actions that already
  ran are listed as kept, with how to remove them. Don't pretend the whole thing is atomic.
- Remove the "do not send both" line from the prompt; explain the combined form in a few lines instead.
- Update `ScriptedChatModel` so the scripted eval can exercise a combined proposal.

### Step 2 — Requirements checklist, checked in code
- `propose_changes` (and `perform_actions`) accept a `requirements` array: `{id, text, status, by}`
  where `status` ∈ `done | unsupported | needs_user` and `by` lists the op indexes and/or action
  indexes that implement it. Keep it optional for one-line requests ("hide Shorts"), but require it
  when the request has more than one part. Let the model decide that, and let the code nudge: if the
  request contains "and" or a list and there are no requirements, return a structured error with a hint.
- Code checks: every `done` must point to an existing op or action index, and an op/action that no
  requirement claims is a warning. An `unsupported` requirement needs a one-line reason. A failed
  check goes back to the model as a normal tool error with a hint.
- The card shows the checklist: done, not possible here (with the reason), and needs your input.
  The summary sentence may not claim more than the `done` items.
- A request where nothing can be done stays a plain reply (`NoChange`), as today.

### Step 3 — Make the Rust workspace work end to end, and find the real gaps
Use it as the reference case. With the existing building blocks the Assistant should be able to
propose: a "Rust track" collection type (fields such as topic as text or enum, and a status), a
learning screen with the collection progress component (see `DemoPatches.kt`, learning tracks, for
a working hand-written version), a data source for saved tutorials, recently watched Rust videos if
the history source can filter by text (check `CapabilityCatalog`; if it cannot, mark it unsupported
rather than faking it), a workflow on `playback.completed` with `inCollectionOfType` that updates
the item's status, and the actions to create the collection and fill it from `preview_query`.
- Hand-write this combined proposal first, as a test fixture, and prove it applies, renders, and
  that the workflow updates progress (unit and runtime tests; `WorkflowRuntimeTest` shows how).
- Expected result: "topics not yet covered" is **unsupported** today (there is no source for "enum
  values without a completed item"). The Assistant must say so. Record which gaps are real; this
  list decides whether collection references or a "workspace" grouping are ever needed. **Do not
  build those in this phase.**
- Check one risk: the progress shown should come from item state, not from a counter a workflow
  increments, so a repeated event cannot inflate it. If it is a counter, make the update idempotent.

### Step 4 — Evals that catch false completion
- Extend `Expectation` with a combined form (definition check + actions check) and a
  requirements check: the listed `done`/`unsupported` ids must match, as sets, per case.
- Add about 15 multi-part cases: the Rust workspace; "a cooking tab with my saved recipes video
  collection and auto-remove when watched"; a request with one impossible part; a request that
  needs clarification; "add a screen and put these 5 videos on it"; a workflow-plus-collection
  request; and changing an existing workspace without deleting its data. Mark which ones the scripted
  model handles.
- New metric in `EvalReport`: **false completion**, meaning a proposal whose summary or `done` set
  claims a part the expected result says is unsupported or missing. Report it next to the pass rate.
- Gate: all scripted evals pass, and the existing 76 cases do not regress. Run the live eval on the
  model profiles in `.env` (Groq, NVIDIA `mistralai/mistral-large-4-1t-a52b`), with
  `MORPHIX_LIVE_EVAL=1` and `MORPHIX_EVAL_ONLY` to limit cost. Mind Groq's free daily token cap.
  Target: ≥ 90 % overall, ≥ 12/15 on the new cases, and false completion ≤ 5 %. Report the real
  numbers even if they miss the target.

### Step 5 — Small fixes found on the way
- Add the eval cases that were missing for `player.*`, `download.*` and `settings.set`.
- Make the context budget account for the bigger combined proposal on the TIGHT budget (Groq 413).

## Out of scope (deliberately)
Workspace/experience grouping, typed references between collections, reusable composed components,
visual previews and diffs, automatic merging of conflicting changes, and more agents. Revisit them
only with evidence from step 3 and step 4.

## Rules (from AGENTS.md and memory)
- Run `graphify query "<question>"` before grepping or reading source; run `graphify update .` after
  code changes.
- Light builds: Gradle is fixed at 2 workers. Run scoped tasks (`:agent:test`,
  `:runtime:engine:testDebugUnitTest`…), then `./gradlew --stop`. Full gate before the last commit:
  `spotlessCheck test assembleDebug`.
- **Never start the emulator.** Phone: vivo I2401 over adb wifi (reconnect with `adb mdns services` +
  `adb connect`). Run `adb shell svc power stayon true` before testing and `false` after. Don't change
  the screen timeout (30000 ms). Leave "Autoplay next" off. The Assistant is a modal sheet: press Back
  before checking the bottom bar. Change tabs and Home only through validated patches and Apply. Ask
  before changing the phone's real data or definition.
- Don't commit `.env` or anything from `~/Downloads`. Don't touch `assistant-overhaul.md`.
- Commit per step on `phase10`; don't push. Update `PROGRESS.md` with what was built, the eval
  numbers, what was checked on the phone, and what wasn't.

## Done when
On the phone, the Rust workspace request produces **one** card that creates the collection type,
screen, data sources, workflow and filled collection after one Apply, and states plainly that
"topics not yet covered" isn't possible yet. Finishing a tutorial updates the screen's progress. The
eval gate above is met, or the shortfall is reported with numbers.
