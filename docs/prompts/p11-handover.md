# Handover — P11, widen what can be morphed (written 2026-12-08)

Paste the block below into a fresh session started in the Morphix repo.

---

You are continuing work on Morphix (repo root: this folder, branch `phase10`, nothing pushed — the
repo has no remote; do not push without asking). Read `AGENTS.md` first and follow it.

**What Morphix is.** An Android YouTube client where the user can morph *anything*: the feed (what
is in it, how it ranks and mixes), the interface, new screens and features, and behaviour. The core
(YouTube via NewPipe, playback, history, collections) is stable. The AI writes a typed, validated,
undoable Experience Definition, and a runtime interprets it. It never writes code. Do not narrow
plans to one use case (an earlier plan wrongly became a "course maker"). Judge every change by how
many different requests it unlocks, and design for small models: fewer steps, higher-level typed
ops, checks in code. The long-term goal is a small on-device model.

**Where things stand.**
- `docs/v2-plan.md` §P11 is the plan. `docs/p11-survey.md` holds the results of a 55-request survey
  (`agent/src/test/kotlin/com/morphix/agent/SurveyRequests.kt`, runner `SurveyTest.kt`): 27 fine,
  9 overclaimed, 2 out of steps, 15 real gaps. Read both before doing anything.
- Done earlier on 2026-12-08, all checked on the phone: live segment-detection switch (1c14bb0), a
  link's start time seeks the already-playing video (67a9b49), the model check takes 2.9 s instead
  of 76 s (6d4002e), and whole Settings switch rows toggle (e03144d).

**Next task (step 1 of the agreed order): catch overclaiming in code.** Today the requirement
checks (`agent/.../Requirements.kt`, `AgentTools.kt`) only verify that a "done" part references
some op or action. The survey found two patterns the code can detect:
1. **Frozen snapshots.** Ids copied from a read into a query that should follow the user. Examples:
   "similar to the last one I finished" became `related` with the fixed `videoId` "tut1"; "channels
   I've never watched" became a fixed `channelNotIn` list of today's history channels. Detect
   video/channel ids in a proposal that came from tool reads (`preview_query`, `list_user_data`)
   while the part speaks of something that changes ("last", "latest", "most", "never", "new",
   "recent"). Then refuse the "done" status with a clear error, so the model either marks the part
   unsupported or uses a live source.
2. **One item set reused across many lists.** The same video ids added to several collections that a
   card presents as distinct topics (the "Rust course" put six chess videos into all six topics).
   Also flag items that don't match the topic the part names, if this can be done cheaply.

Also look at destructive side effects in cards the request never asked for: "saved moments"
removed `for_you_list` and `library_history_list`, and "folders" removed the `subscriptions`
screen. Check whether existing guards should already have caught these, and fix the cause.

For each guard: write unit tests (see `FalseCompletionTest.kt` and `ProposalPartsTest.kt` for the
style). Run the scoped agent tests. Then re-run the survey on the affected ids and the full live eval
(`LiveEvalTest`, 98 cases; it was 96–98/98 with false completion 0/86) to confirm no regression.
Update `docs/p11-survey.md` and `PROGRESS.md`. Commit in small steps, ending each message with
`Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Then report back and propose step 2:
**feed rules** (more or less of a topic, channel or length instead of hide-only; mix ratios;
history-derived sets that stay live). Design it as a short plan for the user's review before
building.

**How to run a live model.** Groq in `.env` has a daily cap that is too small for full runs. Use
DeepSeek through OpenCode Go and pass these as environment variables (leave `.env` alone):
```
K=$(grep '^OPENCODE_API_KEY=' .env | cut -d= -f2- | tr -d "\"'")
export OPENAI_COMPAT_BASE_URL=https://opencode.ai/zen/go/v1/chat/completions \
       OPENAI_COMPAT_MODEL=deepseek-v4.1-flash OPENAI_COMPAT_API_KEY="$K"
MORPHIX_SURVEY=1 MORPHIX_SURVEY_ONLY="feat-course|feed-similar-last" ./gradlew --max-workers=2 :agent:test --tests '*SurveyTest*' --rerun-tasks -q
MORPHIX_LIVE_EVAL=1 ./gradlew --max-workers=2 :agent:test --tests '*LiveEvalTest*' --rerun-tasks -q   # report: agent/build/live-eval.txt
```
Run long ones in the background (the full survey takes about 25 minutes).

**House rules.**
- Gradle: always `--max-workers=2`, scoped module tasks, and `./gradlew --stop` when done. Do not
  run repo-wide `spotlessApply` (it reformats unrelated files and fails on an existing lint in
  `SpaceBlock.kt`).
- Never start the emulator. Test on the vivo phone over adb; its mDNS serial is
  `adb-10BF6M0R0R004FR-zfjPc2._adb-tls-connect._tcp` (reconnect with `adb mdns services` and
  `adb connect`). Phone test watches pollute For you: say what you played.
- `assistant-overhaul.md` and `feedback.temp` at the repo root are the user's private review notes:
  keep them untracked, never commit or move them.
- `graphify-out/` exists: run `graphify query "<question>"` before grepping or reading source for a
  codebase question, and `graphify update .` after code changes.
- The user prefers top-down fixes of root causes over patch fixes or new product rules. Write
  plain language when reporting.
