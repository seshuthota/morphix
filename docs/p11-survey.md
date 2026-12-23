# P11 survey — what can be morphed today (2026-12-08)

55 requests (`SurveyRequests.kt`) on DeepSeek V4.1 Flash, default definition, canned rows. The raw
report is written to `agent/build/survey.txt` by `MORPHIX_SURVEY=1`. Every card was read by hand,
ops and actions included, not just its summary.

## Result

| | Count | Requests |
|---|---|---|
| **Fine** | 27 | Subscriptions only, newest first; hide watched; under a month old; no reactions (by keywords); trending tech; no videos under 2 min; grid; minimal cards; no comments; tab order; big text; purple + rounded; rename tab; search bar on Home; compact Subscriptions; progress bars; unfinished screen; notes; Shorts from subscriptions; no autoplay outside playlists; description already first (said so); Kids (asked which channels); upload, Netflix and comments (honest no) |
| **Claimed more than it built** | 9 | see below |
| **Ran out of steps** | 2 | Watch later inbox, Podcasts tab |
| **Honest no, but a gap Morphix should fill** | 15 | see the building blocks |

### Claimed more than it built (false completion the checks missed)

- **Rust course:** the same six *chess* videos in all six topic collections; every topic marked done.
- **Dashboard:** "watched this week" is the last 50 history rows (no date filter); "top channels" is
  the subscription list.
- **Deep dives:** "from the channels you watch most" is only a 20-minute minimum.
- **Similar to the last finished video:** today's last video is fixed into the query; it never changes.
- **Discover (channels never watched):** today's history channels are copied into a fixed exclude list.
- **Liked music:** filled from Trending; Morphix has no likes.
- **Subscription folders:** folders hold videos, not channels; two random videos went to Tech; the
  Subscriptions screen was removed.
- **Saved moments:** no way to capture the moment; it also removed the For you and History lists.
- **Less news / more long-form:** "less" and "more" became hard filters (said so in the summary).

Common cause: requirement checks verify that a part points at an op, not that the op does what the
part says. Two patterns are detectable in code: (1) **frozen snapshots**, ids copied from a read into
a query meant to follow the user (last finished, never-watched channels); (2) **one item set reused
across many lists** (the same videos in every topic).

## Missing building blocks, by requests unlocked

1. **Feed rules: ranking and mixing** (7). More or less of a topic, channel or length instead of
   hide-only; mix ratios ("one music video per five"); history-derived sets that stay live ("channels
   I watch most", "channels I've never watched", "related to my last finished video").
   Requests: less news, more long-form, more from two channels, music mix, deep dives, discover,
   similar to last.
2. **Time and context in workflows** (6). Time-of-day and weekday conditions, a daily trigger,
   network type, screen off, and dates for streaks.
   Requests: time-of-day feed, night mode at 11pm, Daily 3 refresh, pause on mobile data, audio
   when the screen is off, fitness streak.
3. **Player actions in workflows** (5). Speed, audio-only, skip a segment category (intros:
   SponsorBlock marks them; the on-device model does not find intros), and shuffle play.
   Requests: podcasts at 1.5x, podcasts audio-only, skip intros, shuffle button, audio when screen off.
4. **Collection changes from events** (3). Remove from a collection on completion, plus an
   "oldest first, leaves when watched" inbox.
   Requests: Watch later cleanup, inbox tab (also ran out of steps), like → Favourites (needs a
   local "like").
5. **Parts of a video as items** (3). Spans (start, end, title) with their own "done": chapters
   under the player, saved moments, lessons from one long course.
6. **Watch statistics as a source** (2). Time watched per period, and top channels by watch time.
7. **Channel collections** (1). Folders of channels, not videos.
8. **Smaller:** upload notifications from followed channels (RSS is already polled), skip events with
   counts ("skipped three times"), title pattern rules (all-caps), and a like count to hide.

## Suggested order

First, catch the two false-completion patterns in code, since they affect every block. Then build
1 (feed rules), 2 + 3 together (one workflow change: new conditions, triggers and player actions),
then 4, 5 and 6.

## Overclaim guards (2026-12-09)

Built on `phase10` (d2e843e, 2feec6a), with unit tests in `ProposalGuardsTest` and `PatchTest`:

- **Frozen snapshots.** Values read from the user's own data (history, feed, For you,
  subscriptions, collections) and copied into a data source query are refused when the done part
  speaks of something that changes (last, latest, most, never, recent, not yet, ...). A value the
  request names itself ("the latest from Kotlin Daily") is the user's choice and passes.
- **One item set reused.** New collections that share at least two videos (half the smaller list), or
  are filled from the same query, are refused unless the request says "both" or "same".
- **Unasked removals.** A change that removes an existing screen, tab or node is refused when the
  request asks to remove or replace nothing. The cause in "saved moments" was the reference itself:
  no op could edit a list's item menu, so it told the model to remove the list and insert a copy.
  `set_props` now sets a component's `data`, `onItemClick` and `itemActions` in place.
- Items that don't fit a topic were not made a check: the survey's chess videos came from the test
  fixture's search, which ignores the search words. In the app the search returns the topic.

Re-run of the 9 affected requests (DeepSeek V4.1 Flash):

| Request | Before | After |
|---|---|---|
| Similar to last finished | fixed video, done | unsupported, the reason says the row will not follow |
| Discover (never watched) | fixed exclude list, done | honest no |
| Dashboard | last 50 rows, done | honest no (no tool call, so the guards were not involved) |
| Saved moments | removed For you and History | nothing removed; `set_props` menu entry |
| Folders | removed Subscriptions screen | nothing removed; still folders of videos, not channels |
| Rust course | same six videos in every topic | no reuse; but the topic collections are empty while the summary says they are filled |
| Deep dives | "channels you watch most" = 20-min minimum | unchanged (For you + length; no frozen values) |
| Liked music | filled from Trending | an empty "Liked music" collection, done |
| Less news | hard filter | unchanged (hard filter, says so) |

Still not caught: an empty collection described as filled, and a wording claim ("channels you watch
most", "liked") with no frozen value behind it. Both shrink once feed rules and watch statistics
exist (blocks 1 and 6).

Live eval after the guards (full run, 2026-12-22, DeepSeek V4.1 Flash): 96/98, false completion 0/86.
The two failures are "unfinished tutorials dashboard" and "course autoplay". Set `MORPHIX_EVAL_TPM=200000`
for this provider: the default of 6,000 tokens a minute is Groq's limit and makes the run take hours.

## Feed rules (2026-12-22)

Block 1 is built (`docs/p11-feed-rules.md`). Re-run of its seven requests on DeepSeek V4.1 Flash, ops read by
hand. All seven build what they say:

| Request | Built |
|---|---|
| Less news | rule: `about` news, politics, `less` (was a hard filter) |
| More long-form | rule: at least 20 minutes, `more` (was a hard filter) |
| More from two channels | rule: `channels` Veritasium, Kurzgesagt, `more` |
| One music video per five | rule: `every` 6 from Trending music |
| Discover | For you with `channelSet` neverWatched (was today's channels, copied) |
| Deep dives | For you with `channelSet` mostWatched, 20 minutes or more (was only the length) |
| Similar to last finished | `related` to `user.lastFinishedVideo` (was one fixed video) |

This checks what the Assistant writes, against canned rows. What the rules do to a real feed is covered by unit
tests (`FeedRulesTest`, `LiveValuesTest`) and still has to be seen on the phone.

The Rust-course and "liked music" gaps are unchanged: they need blocks 4 and 5.

The survey and the eval run faster with several workers: `MORPHIX_SURVEY_WORKERS=5`, and for the eval the same key
listed four times in `OPENAI_COMPAT_API_KEY` (one worker per key).

## Modes, moments and player actions (2026-12-22)

Blocks 2 and 3 are built (`docs/p11-moments.md`). Run of their nine requests on DeepSeek V4.1 Flash, ops read by hand:

| Request | Built | Right? |
|---|---|---|
| Night mode | mode 23:00–06:00: dark, autoplay off | yes |
| Weekday mornings | two lists, two modes; the rest of the Home tab hidden meanwhile | yes |
| Daily 3 | For you, 3 rows, `hold: day` | yes |
| Pause on mobile data | mode on mobile data: autoplay off | yes, except that videos queued by hand still follow |
| Audio when the screen is off | two workflows, off and on | yes |
| Podcasts at 1.5x | `videoMatches` podcast, `player.speed`; says that no watched video fits yet | yes |
| Skip intros on tutorials | `player.skipSegments` intro; says it needs SponsorBlock marks and Skip sponsors on | yes |
| Podcasts tab, audio-only | long videos of every followed channel, not only podcast channels; marked done | partly |
| Liked music with shuffle | shuffle button works on a new, empty "Liked music" collection; marked done | partly: there are no likes (block 4) |

Live eval after this block (full run, 2026-12-22): 95/98, false completion 0/86. The three failures ("unwatched in a
collection", "message on subscribe", "finish a course video, remove it and continue") each passed three times out of
three when repeated.

## Likes, finished videos and collections that react (2026-12-22)

Block 4 is built (`docs/p11-likes-and-inbox.md`). Its requests on DeepSeek V4.1 Flash, ops read by hand:

| Request | Built | Right? |
|---|---|---|
| Watch later inbox | a collection in Morphix, oldest first, emptied on `video.finished` | yes |
| Remove from Watch later when finished | the same cleanup; says it is not YouTube's list | yes |
| Like → Favourites | workflow on `video.liked` | yes |
| Music tab with liked music and shuffle | own collection, filled on `video.liked` when the video is music, emptied on unlike | yes, after sharpening the reference; before that it listed every like |
| Make a Commute collection, download what is added | `collection.changed` with `changeIs` itemAdded | yes; "my Commute collection", when there is none, gets a question first |
| Move finished videos to Watched | add to one, remove from the other on `video.finished` | yes |

Live eval after this block (full run): 97/98, false completion 0/86.

## Parts of a video (2026-12-23)

Block 5 is built (`docs/prompts/p11-parts-handover.md`). Five requests on DeepSeek V4.1 Flash, ops and actions
read by hand. Nothing was playing in the survey fixture, so a request that needs the current video's chapters
cannot save them.

| Request | Built | Right? |
|---|---|---|
| Show chapters under the player | `set_video_screen` sections: player, chapters, info, description, comments, related | yes |
| When I finish a lesson, play the next | workflow on `part.finished`: `playNextInCollection` with `afterItemId` `event.itemId` | yes |
| Split this course video into lessons | reply: start the course video, chapters could not be read | yes: no invented times |
| Save recipe steps and tick them | empty "Recipe steps" collection, and Mark step done / not done on each item via `item.id` | partly: the save line is marked done while the reason says the list is empty. A menu that passes `item.id` is filled with the part's item id when the row is a part |
| Moments screen, and a way to save the moment | Moments collection, a Moments screen and tab, and `playback.paused` → `collection.addPart` with no start | yes: pause saves the moment that is playing. `playback.paused` is a real event |

Live eval after this block (full run, 4 workers, DeepSeek V4.1 Flash): 95/98, false completion 3/86.
Each failure was run three more times. "Sleep timer and true black" passed all three. "Library tab and
auto-hide" passed two. "Rename a collection and compact cards" failed all three, the same way it failed
before this block: the rename is applied, the cards are already compact, and the check still wants one
combined change.

### After the review (2026-12-23)

The survey now has a course video with chapters playing, so splitting a video is really exercised.

| Request | Built | Right? |
|---|---|---|
| Split this course video into lessons | one `collection.addParts` with the chapters, progress on the collection's rows | yes |
| Save the first 5 chapters of this video | a collection with five parts | yes |
| Show chapters under the player | first refused as impossible; after the fix built 3 of 3 times | yes |
| Moments screen, and a way to save the moment | first said the current position cannot be read; after the fix a screen with a Save button, 3 of 3 | yes |
| Save recipe steps | the playing video's chapters, though that was a Rust course | partly |

The two refusals came from our own text: the op reference listed the video sections without `chapters`, and the
tool text showed `videoId` and `startMs` of `collection.addPart` as required. A test now checks the sections.

Live eval (full, 8 workers, before those two text fixes): 95/98, false completion 0/86. Repeated three times
after them: "audio only" and "message on subscribe" passed two of three. "A collection and a question" failed two
of three: asked only for a Chess collection, the model also fills it with videos.

## Statistics, folders and the smaller items (2026-12-23)

Blocks 6, 7 and 8 are built. Their requests on DeepSeek V4.1 Flash, ops read by hand:

| Request | Built | Right? |
|---|---|---|
| Dashboard: watched this week and my top channels | `watchDays` and `watchedChannels` with period week; time, bars and streak | yes |
| Fitness space with a streak counter | the space, and a Stat with `measure` streak | yes; it is the streak of all watching, not of workouts |
| Folders Tech, Cooking and Gaming, each with its own tab | three collections, channels put in by name, a Folders screen with three inner tabs | yes; the bottom bar holds five tabs, so they are inner tabs |
| Notify me when a channel I follow uploads | `channel.uploaded` → `notify` | yes |
| Skipped a channel three times | `video.skipped`, `countAtLeast` 3 → `recommendations.hideChannel` | yes; says it hides it from For you only |
| No all-caps clickbait titles | content rule `hideAllCapsTitles` | yes |
| Hide like counts | `showLikeCounts` false | yes |

With this, every building block the survey asked for exists.
