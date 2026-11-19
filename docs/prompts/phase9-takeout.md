# Brief: P9 — YouTube Takeout jump start + hand-off from the YouTube app

You are taking over Morphix (an Android YouTube client, Kotlin + Compose, NewPipe Extractor). Work on
branch `phase8`, or branch off it as `phase9`. Read `docs/v2-plan.md` §6 **P9** first: it is the
spec, including the format of the user's real export. Note that P9 is not committed yet, so commit
the plan before you start.

## Goal
On day one, "For you" should be close to the user's taste, learned from 6 years of YouTube history,
and then adapt as they use Morphix. **No manual topic picking:** the user rejected it ("Tech" is too
broad). Secondly, make moving a video from the YouTube app to Morphix easy.

## Input data (private)
- `/home/curious/Downloads/takeout-20261119T150253Z-1-001.zip`. Unzip copies only into your
  scratchpad or tmp dir, **never into the repo**, and never commit any of it. Don't send its contents to any
  external service or LLM. Tests use small synthetic fixtures that you write yourself.
- Key facts are in the plan (P9a): `watch-history.json` is 25 MB with 61.7k entries, 60% of them
  YouTube Music (`header`); there is no Liked list; the channel id is in `subtitles[0].url`.

## Build in this order (each step tested and committed separately)
1. **P9a parser:** streaming parse of watch history, search history and playlists CSVs. Extend the
   existing importer in `data/local/src/main/kotlin/com/morphix/data/local/imports/` (subscriptions
   are already imported there). Users pick the zip or files with the system file picker. Show a
   summary before writing anything.
2. **P9b starting profile:** a separate `imported_watch` store (Room migration), kept out of the
   History tab. Channel affinity (rewatches and months-spread count more), fine-grained interests
   from titles and channels, reusing `ForYouRanker.interestTags`/`topicWords`
   (`core/kernel/.../ForYouRanker.kt`). A seed set spread across interests: fetch related lists only
   for a few dozen seeds. Imported ids join the already-watched filter. Music is weighted separately
   or kept out.
3. **P9c blending:** the import's weight halves every few weeks while real activity takes over.
   Settings → Your interests shows each interest's source. Add "Forget imported history" and make
   Undo work for a whole import.
4. **P9d hand-off:** share and `?t=` already work (`AppViewModel.handleIntent`, `YoutubeUrls`). Add a
   "Continue in Morphix" Quick Settings tile that reads YouTube's media session (notification access),
   pauses YouTube, matches the video by title and channel, and opens it at the same position. When
   the match is unsure, show choices.

## Rules (from AGENTS.md and memory, so follow them)
- Run `graphify query "<question>"` before grepping or reading source; run `graphify update .` after
  code changes.
- Light builds: Gradle is fixed at 2 workers. Run scoped tasks only, then `./gradlew --stop`.
- **Never start the emulator.** Test on the phone (vivo I2401, adb over wifi; reconnect with
  `adb mdns services` + `adb connect`). Run `adb shell svc power stayon true` before testing and
  `false` after. Don't change the screen timeout (30000 ms). Leave "Autoplay next" off.
- Don't hard-code UI into the bottom bar or Home. Change the definition through validated patches,
  so Undo and version history keep working.
- Ask before applying anything to the phone's real data, such as running the real import on the phone.
- Report results honestly: test output, what was checked on the phone, and what wasn't.

## Done when
The P9 exit criteria in `docs/v2-plan.md` are met: after an import, the first "For you" covers
several distinct, specific interests and nothing already watched. Real watching outweighs the import
after a week. The tile hands a playing YouTube video over at the same position, give or take a few
seconds. Update `PROGRESS.md`.
