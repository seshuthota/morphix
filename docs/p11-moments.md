# P11 step 3 — modes, moments and player actions (plan for review, 2026-12-22)

Status: **approved 2026-12-22, with both recommended decisions; all six steps are built and checked on the emulator and the phone (2026-12-22); only the mobile-data workflow is unchecked on the phone.** Blocks 2 and 3 of `docs/p11-survey.md`.

## What it is

Workflows today answer "when X happens, do Y". Many requests are about a stretch of time instead:
"after 11pm", "on weekday mornings", "on mobile data". Doing those with two workflows (switch on at 11,
switch back at 6) breaks as soon as the app is closed at either time. So this adds a second form, a
**mode**: while something is true, parts of the app are different, and they go back by themselves.

| Piece | What it says | Survey requests |
|---|---|---|
| **1. Moments** | time of day, weekdays, Wi-Fi or mobile, screen on or off | used by all below |
| **2. Modes** | while a moment holds, change the look, what is shown, or autoplay | night mode, time-of-day feed |
| **3. Moments and video matches in workflows** | only on mobile data; only for podcasts | pause on mobile data, podcasts at 1.5x |
| **4. Player actions** | speed, skip kinds of segment, shuffle | podcasts at 1.5x, skip intros, shuffle button |
| **5. Lists that hold for a day** | the same picks until tomorrow | Daily 3 |

## 1. Moments

```json
{"from":"23:00", "to":"06:00", "days":["mon","tue"], "network":"mobile", "screen":"off"}
```

Every field is optional and all given ones must hold. A range may cross midnight; its day is the day it
started. Times are the phone's local time. At least one field is required.

## 2. Modes

```json
{"id":"night", "name":"Night", "when":{"from":"23:00","to":"06:00"},
 "theme":{"mode":"dark"}, "settings":{"autoplayNext":false}}
{"id":"mornings", "name":"Weekday mornings", "when":{"from":"06:00","to":"12:00","days":["mon","tue","wed","thu","fri"]},
 "show":["short_videos"], "hide":["long_videos"]}
```

- A mode lays its changes over the definition while it holds. It never rewrites the definition or the
  user's saved settings, so nothing has to be put back, and Undo removes the mode as one change.
- It can change theme fields, show or hide sections by id, and override `autoplayNext`.
- If two modes hold at once, the later one in the list wins, field by field.
- It is worked out when the app opens and every minute while it is open. No alarms and no
  background work. A section does not change under the user while they scroll: it changes on the next
  screen open or refresh. The theme changes at once.
- Settings shows which mode is active and has a switch for each, so a changed look is never a mystery.
- New ops: `set_mode` adds a mode or replaces the one with its id, `remove_mode` removes it.

## 3. Workflows

- Two conditions: `moment` (above) and `videoMatches`, the match that feed rules already use (`about`,
  channels, length), so "podcasts" means the same thing in a feed and in a workflow.
- Two triggers: `device.screenOff` and `device.screenOn`, sent only while something is playing.
- "Pause after every video on mobile data" then needs no new action: `playback.started`, a `moment` with
  `network: mobile`, and the existing `player.sleepEndOfItem`.

## 4. Player actions

- `player.speed {speed}`: this video only; the next one starts at the usual speed again.
- `player.audioOnly` exists but stays on for later videos. It gets an optional `scope: "video"`.
- `player.skipSegments {category}`: skip this kind in this video.
- `collection.shuffle {collectionId}`: play a collection in random order through the queue. It can sit on a button.

**Intros need SponsorBlock.** The survey says the on-device model also finds intros; it does not, it finds
sponsors, self-promotion and reminders only. "Skip intros" therefore works on videos the SponsorBlock
community has marked, and only with SponsorBlock on (off by default). The Assistant must say so on the card.

## 5. Lists that hold for a day

A data source may say `"hold":"day"`: its first result is kept until 04:00 the next morning, so a list
limited to three is "Daily 3". Pull to refresh does not change it.

## Keeping the Assistant honest

- `preview_query` and the card say when a mode would next start, worked out in code, not by the model.
- An empty or impossible moment is refused (no fields, or `from` equal to `to`).
- A mode that hides every section of a screen is refused.
- A `videoMatches` that matches nothing in history is reported to the model, which must say so.

## Order of work (one commit each, tests with each)

1. Moments: the type, the clock and network and screen readers, and next-boundary logic.
2. Modes: overlay, validation, `set_mode`, the Settings list.
3. Workflow conditions and triggers.
4. Player actions.
5. `hold: "day"`.
6. Assistant reference and the checks above, the survey requests again, the live eval, then the phone.

**Done when** the nine requests build what they say (read by hand), the live eval has not dropped, false
completion stays at 0, and a definition without modes behaves exactly as before.

The nine: weekday mornings, night mode, Daily 3, pause on mobile data, audio when the screen is off,
podcasts at 1.5x, audio-only podcasts, skip intros, shuffle button.

**Not included:** the fitness streak (needs watch dates, block 6), "liked music" (Morphix has no likes, block 4),
notifications, and anything that must happen while the app is closed.

## Decisions for the user

1. **May a mode change settings other than autoplay?** Recommended: autoplay only for now. Privacy settings
   such as pausing history should not switch by themselves.
2. **When a mode starts while a screen is open, do its sections change at once?** Recommended: no, on the next
   open or refresh, as with the "New videos" pill. The theme does change at once.
