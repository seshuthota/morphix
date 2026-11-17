# Morphix — next work (after 2026-11-17)

You are continuing work on Morphix, an Android YouTube client (NewPipe Extractor, Jetpack
Compose, Media3) whose screens, data sources and workflows come from a JSON Experience Definition
that the user, or the in-app Assistant, changes through validated, undoable patches. The
Assistant never changes source code; it edits the definition.

## Read first

1. `AGENTS.md` (device rules) and `README.md`.
2. `docs/v2-plan.md`: the architecture, contracts and milestones P2–P8. P2–P5 are done, P6 is
   mostly done, P7 and P8 have not started.
3. `PROGRESS.md`: what was built, in what state, and every "Known limits" list.
4. `docs/prompts/phase6-agent.md`: the brief the Assistant was built from.
5. `docs/experience-schema.md`: the definition schema and the action catalog.

This repository has a knowledge graph in `graphify-out/`. Before your first grep or source read
for a code question, run `graphify query "<question>"`; use `graphify path "<A>" "<B>"` and
`graphify explain "<concept>"` for relationships. After changing code, run `graphify update .`.

## Ground rules

- Branch: start a new branch from `master` (for example `phase6-finish`). Commit in small,
  coherent steps with clear messages. Do not push and do not merge into `master`; the user
  reviews first.
- Before every commit: `./gradlew test assembleDebug` passes. Add tests for every behaviour you
  add or fix; check that new tests actually ran (test result XML), not only that the build passed.
- Keep `PROGRESS.md` current: a dated section per piece of work with build state, what was
  verified and where (unit test, emulator or phone), and its known limits. Be exact about what
  was not verified.
- The layer rule holds: `core/api` is the contract, `core/kernel` implements it, `runtime/*` reads
  the definition, `feature/*` and `app` are native shells. Nothing above `core/kernel` may know
  about NewPipe. New user-facing abilities become catalog actions, sources or components that the
  definition (and so the Assistant) can use, not one-off native code.
- Never swap a list under the user while they look at it: offer newer data (see the "New videos"
  pill, `QueryState.Data.held`) or apply it on an explicit refresh.
- Watch position must resume at the exact point the user left (`bddcb88`). Any change near
  playback or history must keep that true; there are tests for it.
- Secrets: the Groq key lives in the git-ignored `.env`. Never print it, log it or commit it.
  Sending the user's watch data (titles, channels, tags) to a model is allowed only where the user
  already approved it: interest naming for For you.

### Device testing

- Test phone: vivo I2401 over wireless ADB. Its serial changes; find it with `adb devices`, or
  `adb mdns services` and `adb connect <ip:port>`. It disconnects now and then; reconnect rather
  than retry blindly. If it is locked, ask the user to unlock it.
- Follow `AGENTS.md`: `adb shell svc power stayon true` before testing and `false` afterwards;
  leave the screen timeout and the "Autoplay next" setting as they are; keep the media volume
  as you found it (it has been 0).
- Your test watches go into the user's real history and change their For you feed. Keep them
  few, and tell the user which videos you played. The phone's current watch history is all test
  data; ask the user before clearing it.
- Change the phone's layout only through a validated patch and Apply (so Undo and version
  history work), and only when the user agreed to that change.
- The `medium_phone_api35` emulator can be run headless when the phone is away.

## Work, in this order

### 1. Finish P6 — the Assistant

The P6 exit in the plan: all three demos work by natural language on a phone with one cloud and
one local model profile, and the eval is at least 90 % on the main model.

1. **Eval suite to ~60 cases**, about 20 per demo family (Demo 1: layout and theme; Demo 2:
   custom screens, data sources and collections; Demo 3: workflows), including ambiguous and
   impossible requests. Demo 3 is barely covered today. Add cases for what was built since:
   the For you source, `recommendations.*` actions and the `queue.*` actions.
2. **Run the live eval** (`MORPHIX_LIVE_EVAL=1`, see `PROGRESS.md`) on the main model
   (`openai/gpt-oss-120b` on Groq). Record scores and per-case results like the existing table
   in `PROGRESS.md` and `docs/p6-live-eval.txt`. Fix failures in the prompt, the tools or the
   validator's error hints, not by weakening cases. The provider rate-limits (429s); the runner
   already waits and retries. Use tokens with care.
3. **Provider profiles**: a list of profiles instead of the single hand-entered one, pick the
   active one, and a capability probe (tool calling, JSON reliability, context size) when a
   profile is added. Keys stay Keystore-encrypted.
4. **A local model profile**: an OpenAI-compatible local endpoint (for example Ollama or LM
   Studio on the user's machine, reached over the network). Ask the user which model and machine
   to use before setting it up; measure it with the eval and record the result.

### 2. P7 — durability, memory, adaptation

Per the plan:

- Resumable Assistant tasks: the conversation and a pending, not yet applied preview survive
  the app being killed.
- Memory notes the user can see and delete; the `NoteField` entity field.
- An on-device usage summary (sections never opened, repeated searches, channels always
  skipped) feeding opt-in suggestions shown as preview cards; nothing applies without a confirm.
- Exit: kill the app mid-design and resume it; after a week of simulated usage the app proposes
  one sensible change and applies it only on confirm.

### 3. Smaller YouTube-parity items (from `PROGRESS.md` known limits)

Pick these up between larger pieces or when blocked:

- Queue: "Play next" / "Add to queue" on search results and channel pages; reorder and
  drag-to-remove in Up next.
- History: grouping by date, search, and "pause watch history".
- Player: chapter marks on the seek bar, sleep timer.
- A cleanup patch (offered to the user, not applied silently) that removes the unused
  Tutorials/Learn screens and data sources still in the phone's layout.

### 4. P8 — hardening (later; confirm with the user before starting)

Baseline profiles, a macrobenchmark, recovery tests (kill during commit, corrupt head, schema
migration), render fuzzing, search and channel moved into the definition, a manual editor
generated from the descriptors, then voice input.

## When you report back

Lead with what is done and verified (and where), then what is not verified or blocked, then
decisions you made that the user may want to change. Give commit hashes. Ask before anything
irreversible or outward-facing: pushing, deleting user data, or sending user data to a new
service.
