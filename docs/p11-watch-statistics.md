# P11 step 6: watch statistics (plan for review, 2026-12-23)

Status: **built** (2026-12-23), with the recommended decisions: "this week" is the last 7 days, and a streak day
needs at least a minute watched. Block 6 of `docs/p11-survey.md`.

## What is missing

| Request (survey) | Today |
|---|---|
| A dashboard showing how much I watched this week and my top channels | cannot be built: only the last time a video was watched is kept, not how long or on which days |
| A fitness space with workout videos and a streak counter | the space works, the streak does not: nothing knows on which days something was watched |

One thing is missing under both: **how long was played, per day**. Once that is kept, lists and numbers follow from it.

## 1. What is recorded

A new table `watch_time`, one row per day and video: `day`, `videoId`, channel id, name and URL, `playedMs`.
The channel is stored with it because rows in `videos` are cleaned up over time.

- **Real time spent**, not video length: an hour-long video at 2x is 30 minutes. Skipped sponsors and seeks add nothing.
- `PartProgress` already works out, between two samples, what was really played. The time comes from there, so
  there is one measure of "played", not two.
- A day ends at 04:00, as `hold: day` already does, so a late evening counts as one day.
- Nothing is recorded while watch history is paused. Removing a video from history, or clearing history, removes its time.
- It stays on the phone and is part of the backup. **It starts at zero**: the old history has no days to fill it from.
  A Takeout import has dates but no durations, so it is not used either.

Room 8 to 9, one new table, with a migration test.

## 2. What can be shown

| Building block | What it gives |
|---|---|
| `history` gets an optional `period` (`today`, `week`, `month`) | what was watched then; rows carry the time played |
| new source `watchedChannels` with `period` | channels by time played, most first, for `ChannelList` ("3 h 20 min") |
| new source `watchDays` with `period` and video filters | one row per day with its time |
| `Stat` gets `measure`: `count` (as now), `watchTime`, `streak` | "5 h 40 min this week", "6 days in a row" |
| new component `DayBars` | a small bar chart of `watchDays` |

Filters work as in other lists. "Fitness streak" is `watchDays` with `inCollection: workouts` and `measure: streak`; "how
long did I listen to music" is the same with another filter. No block is about one topic.

A tap on a channel opens it, a tap on a day does nothing in this step.

## 3. The Assistant

- The two survey requests must be built with these blocks, and "how much did I watch" answered from the data.
- The prompt and the patch reference are within a few characters of their limits (9,500 and 5,000). The new text needs
  room first: shorten what is there, do not raise the limits.
- Refuse a number typed into a label. "You watched 5 hours" as fixed text is a false completion.

## 4. Order of work

1. Recording, table, migration, deletion and backup. Useful from its first day, so it goes first.
2. `period`, `watchedChannels`, `watchDays`.
3. `Stat` measures and `DayBars`.
4. Assistant text, guards, survey requests, full live run.
5. Phone check, with the data restored afterwards.

## Decisions for the user

1. **What "this week" means.** Recommended: the last 7 days, so the number is never empty on a Monday. The other
   choice is the calendar week.
2. **What counts as a streak day.** Recommended: at least one minute of a matching video. The other choice is a finished
   video, which breaks a streak when a long video is spread over two days.

## Not in this step

Time limits and reminders ("stop me after an hour"), usage of the app outside videos, comparing with other people,
channel folders (block 7), "skipped three times" (block 8).
