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
   SponsorBlock and the on-device model already find them), and shuffle play.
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
