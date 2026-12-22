# P11 step 4 — likes, "finished", and collections that react (plan for review, 2026-12-22)

Status: **built 2026-12-22, with both recommended decisions** (results in `PROGRESS.md`). Block 4 of `docs/p11-survey.md`.

## What is really missing

The survey is two weeks old, so its four collection requests were run again on today's build
(DeepSeek V4.1 Flash, canned rows, ops read by hand):

| Request | Today | Cause |
|---|---|---|
| Watch later inbox, oldest first, leaves when watched | builds it | but "watched" only fires at the very last second |
| Remove from Watch later when finished | offers it, after saying "can't" | takes "Watch later" to mean YouTube's |
| Like → Favourites | honest no | there is no like in Morphix |
| Music tab with liked music and shuffle | marked done, **filled with six videos nobody liked** | no like, and no check on made-up contents |

Removing a video by a workflow already works. The gaps are: no like, a "finished" that rarely fires,
events that do not say which video was added, and two Assistant mistakes.

## 1. Like

- A thumbs-up on the video screen, next to Share and Save, and "Like" in a video card's menu. Tap again
  to take it back. It stays on the phone; nothing is sent to YouTube, and the button's first use says so.
- Liked videos are one built-in collection, **Liked** (`liked`), made at the first like. Lists, sorting,
  shuffle, backup and the Library then work on it with no new storage and no database change.
- It can be renamed, not deleted. The Assistant may show it but never add to it unless the user names the videos.
- Action `video.like {videoId, liked}`; events `video.liked` and `video.unliked`, with `videoId`.
- A like counts as a stronger sign of taste in For you than a finished watch.

**Trap to avoid:** autoplay treats a video in a collection as part of a playlist. Without care, liking a
video would make the next *liked* video play instead of a related one. Liked is therefore left out of
"which collection is this video in" and of `notInAnyCollection`. (As built: always. The core does not know that
a video was started from a list, so the planned exception for playing Liked as a list was dropped.)

## 2. `video.finished`

Two meanings of "finished" exist today. History marks a video watched at 90%. The workflow event
`playback.completed` needs the last second, so leaving during the end credits never empties the inbox.

- New event `video.finished`: at least 90% was reached, and the video then ended or was left. Once per play,
  also on a rewatch, and also when the sleep timer stops at the end of the video.
- `playback.completed` keeps its meaning (autoplay needs the real end).
- It waits until the video is left, not at 90%, so nothing disappears while it is still playing.

**Trap to avoid:** removing the finished video from a collection while autoplay looks for the one after it.
The next video is worked out before the removal, and a test covers both orders.

## 3. Collections as triggers

- `collection.changed` also carries `videoId` when a video is added or removed.
- New condition `changeIs` (`itemAdded`, `itemRemoved`, ...), so a workflow can react to adding only.
- In a workflow, adding a video that is already there, or removing one that is not, counts as done. Today it
  stops the remaining actions and logs a failure.

This is what makes the block general. Beyond the survey's requests it allows, for example:

| Request | Built from |
|---|---|
| Liked music | `video.liked` + `videoMatches` music → add to "Liked music" |
| Download whatever I add to Commute | `collection.changed`, `inCollection`, `changeIs` itemAdded → `download.save` |
| Move finished videos to Watched | `video.finished` + `inCollection` → add to one, remove from the other |

## 4. The Assistant

- "Watch later" means a collection in Morphix, created if missing. It says once that it is not YouTube's list.
- New check: a list of the user's own picks (liked, favourites, watch later) may be filled only when the request asks
  for contents ("with three beginner videos"). Otherwise it stays empty and the summary says how it fills.
- Reference text for the new pieces, inside the 9,500 character limit.

## Order of work (one commit each, tests with each)

1. `video.finished`, with the autoplay order.
2. `videoId` on collection changes, `changeIs`, and add/remove that count as done.
3. Like: action, events, Liked collection, autoplay exception, For you.
4. The buttons on the video screen and card menu.
5. The Assistant's reference and check.
6. The four requests again, plus the three above; the full live eval; then the phone.

**Done when** all seven build what they say (read by hand), the live eval has not dropped from 95/98,
false completion stays at 0, and autoplay behaves as before for videos that are liked or in an inbox.

**Not included:** sending likes to YouTube, reading YouTube's Watch later (no account), importing old likes
(the user's Takeout has none), dislikes ("Not interested" covers them), and counts such as "skipped three
times" (block 8).

## Decisions (both taken as recommended)

1. **Should a like shape For you?** Recommended: yes, a little more than a finished watch. "Pause
   learning" would switch it off as it does for watching.
2. **When does a video count as finished?** Recommended: at 90%, the same as the red bar and history.
