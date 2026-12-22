# P11 step 2 — feed rules (plan for review, 2026-12-22)

Status: **approved 2026-12-22, with both recommended decisions; built; checked on the emulator, phone check with a full history open.** Block 1 of `docs/p11-survey.md`.

## What it is

Today a feed can only hide things. This adds three general pieces the Assistant can combine, so
a feed can lean towards something, away from it, or mix it in at a fixed rate, and can follow
the user's own watching without copying today's values.

| Piece | What it says | Survey requests |
|---|---|---|
| **1. Rules on For you** | less / more / one in N of whatever matches | less news, more long-form, more from two channels, one music video per five |
| **2. Live channel sets** | "channels I watch most", "never watched", "subscribed" as a filter | Discover, Deep dives |
| **3. Live video reference** | "the last video I finished" where a video id goes | similar to the last one I finished |

They are not tied to those requests: a rule matches on subject, channel, length, age or a live
channel set, and any effect works with any match.

## 1. Rules

A For you data source gets an optional list of rules. A rule is a match and one effect:

```json
{"id":"less_news", "match":{"about":["news","politics","election"]}, "amount":"less"}
{"id":"long",      "match":{"durationMinSec":1200},                  "amount":"more"}
{"id":"music",     "match":{"about":["music"]}, "every":6, "from":{"source":"trending","params":{"category":"music"}}}
```

- **Match** uses the filters that exist (length, age, channel) plus `about`: whole words looked
  for in the title, the channel name and the topic For you already knows for the video.
  An unknown length is neutral: the video neither matches nor is pushed down.
- **All three effects are one mechanism**, a share of every stretch of the list:
  `less` = at most 1 in 10, `more` = at least 4 in 10 while there are matching videos,
  `every: N` = one in each N. ("One per five others" is `every: 6`.) The ranker's mix step already
  limits a topic's share this way, so this extends it instead of adding a second scoring system.
- **Supply.** Reordering cannot show what was never fetched. A rule asking for more of named
  channels adds their uploads; `about` adds a search like the ones For you runs for interests; `from`
  names a source. These use the existing one-hour caches, with at most 3 extra fetches per build.
- Hidden channels, "Not interested", Hide Shorts and the gap between videos of one channel still win.
  One channel can therefore reach about 1 in 4, not more.

**One new op, `tune_feed`**, adds, changes or removes rules by id and keeps the rest of the source.
The model does not rewrite the query, which suits small models.

## 2. Live channel sets

A new filter, `channelSet`: `mostWatched`, `neverWatched` or `subscribed`. It is worked out from
history and subscriptions each time the feed is built. `mostWatched` is the ten channels with the most
recent watching, using the weights For you already has. It means "watch often lately", not hours
watched; real watch time is block 6. A video whose channel is unknown is not in any set.

This needs one existing bug fixed first. The catalog says a video with an unknown channel passes
`channelNotIn`, but `LocalQueryExecutor` and `RemoteQueryRunner` both drop it, so blocking one channel also
hides every video that arrived without a channel id.

## 3. Live video reference

`"user.lastFinishedVideo"` is accepted where `related` takes a `videoId` (a plain string, so it also works in
`preview_query`; the `{"ref":...}` form is read too). The section
updates when another video is finished and stays hidden until there is one.

## A change needed underneath

Every For you list runs the whole build today, and each build marks its top videos as "just shown"
so the next one moves them down. With For you, Discover and Deep dives on one screen, the lists would
push each other's videos around. So the build is split: **gather and score once, then arrange per
list**. Filters and rules then work on all candidates, not on the 200 left after mixing, and the
saved list shown at app start gets the same rules.

## Keeping the Assistant honest

- `preview_query` on a tuned feed reports how many of the first 20 videos match each rule, before and after.
- A "more" or `every` rule that finds no matching videos is reported to the model, which must say so.
- The frozen-snapshot error points to `channelSet` and `user.lastFinishedVideo` instead of
  only suggesting "unsupported".

## Order of work (one commit each, tests with each)

1. Split the For you build; no visible change.
2. Fix `channelNotIn` for unknown channels; add `channelSet` and `user.lastFinishedVideo`.
3. Rules in the ranker, with supply.
4. Definition validation, `tune_feed`, Assistant reference and the checks above.
5. Re-run the seven survey requests, then the full live eval, then check on the phone.

**Done when** all seven build what they say (read by hand), the live eval has not dropped, false
completion stays at 0, and For you without rules gives the same list as before in the ranker tests.

**Not included:** the Subscriptions feed keeps strict newest-first order, so rules do not apply there
(`channelSet` does). Time-of-day feeds are block 2, watch-time statistics block 6.

## Decisions (both taken as recommended)

1. **How strong are "less" and "more"?** Recommended: at most 1 in 10, and at least 4 in 10. "None"
   stays a separate, explicit hide.
2. **Does "never watched" count the imported YouTube history?** Recommended: yes, a channel in the
   import counts as watched, so Discover is really new.
