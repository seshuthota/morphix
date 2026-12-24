# Morphix — progress

Last updated: 2026-12-24 (a better YouTube client: playlists, live, skips, seek pictures, resume, channel tabs)
Branch: `client-first` (from `phase10`; nothing pushed)

## Lessons that adapt (2026-12-24)

- Under the lesson strip on the video page: **I know this** marks the lesson done and opens the next
  one not done; on a done lesson it is **Mark as not done** (`HistoryRepository.markNotCompleted`).
- **I didn't get it** sends the Assistant `PathRequests.easierLesson`: an easier video goes right
  after the lesson, as a card to approve. A changed topic may hold 6 videos (a new one 4).
- Live: 3 of 3 paths got an easier video in the right place with the rest untouched
  (`LearningPathLiveTest`, "first >> not understood 2"). On the phone (vivo I2401): both buttons,
  "Mark as not done", applying the easier video and going on to it all work; the easier video took
  over a minute to arrive.
- Then 6 s on the phone: `EasierLesson` searches and writes the change in code and asks the model one question,
  which video is easier (`Agent.easierLesson`; the general loop took 6 to 11 calls and is the fallback). Live:
  12 of 12 paths got a fitting video, 2 to 3 s once DeepSeek's thinking is off for it (`ChatRequest.quick`).
- Also on the phone: preview of a video-page change (bar on the page, Go back), a blocked word (gone from
  search, back after Undo; the user's own history is not filtered) and the suggestion bar (Preview, Go back,
  Keep, Undo, Not now stays away after a restart; run with a build that accepts searches of a single day).
- Change cards are in words throughout: `PlainWords` names every event and action (a test checks that none is missing),
  and parts of a screen go by their heading ("Continue watching" on Home). Seen on the phone.

## The Assistant takes fewer model calls (2026-12-24)

- The ops reference (`get_capabilities(patch)`) comes with the prompt while the provider has room; 22 of 30 changes
  began with a call for it. A provider that refuses the size gets the short prompt, as before.
- A part marked done without a link is linked to the ops that carry its words (`Requirements.carrying`), since one
  automation often answers two parts. One that nothing carries is still sent back.
- "Make a Rust workspace and a tab for my favourite team" no longer fails: "favourite" is judged only against the part
  of the request that names the collection. A search of kind "video" is read as "videos".
- Live, deepseek-v4.1-flash: 30 usual cases 30/30, 105 -> 89 calls; all 110 cases 108/110, 0 false completions,
  339 -> 315 calls. "Create a Chess collection and ask me..." is a coin flip (4 of 8 before, 6 of 8 now): the model
  sometimes fills the collection unasked. Bounced summaries for a missing link: 19 -> 6.

## Phone test of the client-first build (2026-12-24, vivo I2401, optimized build)

Walked through: the top row, feeds, learning paths and lessons, questions about a video, search,
arranging, saved layouts, previews, video answers. Found there and fixed:

- **Crash:** a second tap on a page's back arrow while it faded out emptied the back stack
  ("NavDisplay backstack cannot be empty"). Pages now leave through `leave(page)`, once.
- **Wrong video:** "What are the main points?" was answered from an earlier lesson named in the chat.
  The model is now told what is in the player.
- The Assistant called an applied change "still a proposal": `ProposalOutcomes` tells it what was
  applied, discarded or undone.
- Inner tabs shared one scroll position. "Up next" skipped a half-watched lesson (new filter
  `completed`). Playing a video wiped its stored views and date (`VideoDao.merge`).
- Search opens with the keyboard up; Back leaves a preview instead of the app; watched videos have a
  full bar; tab names end at a word; avatars without a picture show their letter; no loading ring
  behind "Play next"; the last card's buttons are in view when the sheet opens.

A saved layout from before the search filters gets them from Settings, not by itself.

## A better YouTube client (2026-12-24, on `client-first`)

Fixes for what the phone baseline found, then additions. "Phone" means checked on the vivo with the optimized build.

**Fixed.**
- Playlist links open a playlist page: Play all, Shuffle, Save to Library (phone). `playlist` is also a query source, so
  any screen can show one. A link Morphix cannot open says so (phone).
- Live streams were read through the on-disk cache, so an old playlist came back and playback failed and restarted every
  few seconds. `StreamCache.liveDataSourceFactory` skips the cache (phone: 42 s without an error). There is a LIVE badge,
  and a seek bar when the stream can be rewound at least two minutes (phone).
- A finished video shows its picture with Replay in the mini player, and Replay / Play next on the page, in the place of
  the buttons (phone).
- Automatic skips paused for about 0.55 s. The landing spot is now fetched ahead (`StreamPrefetcher`), segments that touch
  are one jump, and a video that opens with a segment starts after it. Phone: 0.17 s on the one mid-video skip measured,
  no stall on three openings.
- "New videos" sits below the tab row. Unit test only: the phone did not offer new videos during the checks.
- An unavailable video shows YouTube's reason (phone).
- Opening an unavailable video left the one before it playing behind the error page. It is paused now and waits in the
  mini player.
- A section that first appeared while another page was open (Continue watching after the first video) was scrolled out of
  sight above For you on return. Unit test; the older test for this could not fail and is corrected.
- The Channels chip in search stopped at 3 channels; it shows them all and loads more (phone).

**Added.**
- The next video is prepared 25 s before the end: 0.24 s between two queued videos (phone); a normal start is about 1.5 s.
- Hold for 2x. `player.holdSpeed`, 1.25 to 3, 0 is off; the Assistant can change it (phone for the default).
- Pictures while seeking, from YouTube's storyboards (`SeekPreviews`), with time and chapter (phone). The controls no
  longer hide while a finger is on the bar. Downloads and live streams show the time alone.
- Play on Android's media controls or a headset continues the last unfinished video after the app was closed
  (`onPlaybackResumption`; phone: 2.9 s with the app not running, using a media button command).
- Videos, Shorts, Live and Playlists on channel pages: `params.tab` on `channelVideos` (phone).
- Playlists in search: a chip, and up to two among mixed results (phone). New row type `playlist`, component
  `PlaylistList` and action `openPlaylist`. Lists of different rows over one source may all set `paginate`; `maxItems`
  counts only while the source returns other rows too.
- Layouts from before get the tabs and playlists from Settings, "Playlists, Shorts and Live".
- Search filters: Date, Length and Sort (most viewed) under the chips, for videos. `uploaded`, `length` and `order` on the
  `search` source; `FilterChips` gained `menu` and `showWhen`. The extractor cannot pass these on, so `FilteredSearch` asks
  for the first page. YouTube ignores "newest first" (checked 2026-12-24), so it is not offered. Live check on the PC,
  not on the phone. Saved layouts get them from Settings, "Search filters, playlists, Shorts and Live".
- Shorts player (`ShortsScreen`): full screen, swipe up for the next. It goes through the Shorts of the list the first was
  opened from, then on with the channel of the last one. A Short repeats, comments load when opened, and nothing goes on
  in the mini player afterwards. `player.shortsPlayer` false opens Shorts like other videos; the Assistant can set it.
  Appetize, light theme: link and list, swiping, pause, comments, channel, picture-in-picture, Back.
- A video that plays knows whether it is a Short (upright or square, up to three minutes). A Short left halfway is in
  the history but not in Continue watching, and a headset's Play does not resume it.

**Live preview of an Assistant change.** Preview on the card shows the change in the app itself, with a bar: Go back or
Keep. `DefinitionEngine.preview` puts it in `EngineState.shown`, which screens, tabs and theme draw from; `current` stays
the saved definition, so workflows, playback defaults and the Assistant never act on a preview. Saving any version ends
it. `ChangedPlaces` says where to look, and the shell opens there and returns afterwards. An applied card has its own
Undo while its version is the latest. Long proposals fold after four lines. Appetize: a theme and a new screen, Go back,
Keep, Undo. Not checked on a device: the keyboard closing on send, and a preview of the video page.

**Arrange by touch.** Hold a section's title, or More, "Arrange this screen": move, rename, resize cards, remove, for
sections and for the tabs at the top. Edits are ordinary patch ops (`Arrange`), offered only when the validator accepts
the result, drawn at once as a preview and saved as one version, so one Undo takes them all back. "Ask the Assistant"
opens it with the section named. Appetize: moving a tab, card size, Done, Undo. Not checked on a device: holding a title
(unit test only), rename, remove, and the Assistant hand-over.

**Saved layouts.** More, "Layouts": save the current layout under a name, look at a saved one through the same preview,
Keep to switch, one Undo back. A layout is the whole definition; collection types made since it was saved are kept
(`layoutOnto`). They live in `saved_layouts.json` (at most 15), which the backup includes. The Assistant cannot save or
switch layouts yet: its prompt is at its size limit. Unit and UI tests and a rendered picture; not on a device.

**Suggestions on the start screen.** With usage suggestions on (Settings, off by default), one is offered at the
bottom with Preview and Not now; leaving the screen puts it away until the next start. Settings still lists them
all. Unit tests only.
- The Assistant's prompt says each thing once: the actions `propose_changes` runs are listed there only
  (`PROPOSED_ACTIONS`, checked against the lists that run them). Limit for prompt plus tools: 9,100 characters, was 9,500.
  20 live cases on deepseek-v4.1-flash: 20/20 before, 20/20 on the final text; two runs on the way were 19/20.
- A part such as "auto-remove when watched" cannot be marked done when the change has no workflow
  (`Requirements.withoutWorkflow`). One of those runs had claimed it. `MORPHIX_EVAL_REPEAT` repeats chosen live cases.

**The Assistant and saved layouts.** "Save this as Work" keeps the layout in use under a new name; it never replaces one.
"Switch to my evening layout" answers with a Preview button, and Keep or Go back decide, as from the Layouts sheet
(`LayoutShelf`, `StoredLayoutShelf`). It cannot rename or delete layouts. 23/23 live cases with the new tools offered,
three of them about layouts. Unit tests only for the app side: the button and the way back are not checked on a device.

**Videos in an answer.** "Play the latest from X" or "that one on bread I saw last week" is answered with video cards
(`show_videos`, at most 10): tap to play, or add them all to the queue. Nothing plays before a tap. The model now sees a
video's length, age and watched state. Following and leaving channels and emptying the queue go through the usual card.
Unit tests only: no live model run and no device check.

**Learning paths.** "I want to learn inference engineering" is a guide, not one search: the Assistant names the topics in
order, `find_lessons` brings candidates for all of them in one call (at most 12 topics, three searches at a time), it picks
one to four videos a topic, and `add_path` (`PathBlock`) builds a tab with progress, Up next and numbered topics, each with
why it matters and how many lessons are done. No video twice, none it was not shown, no topic without one.
- All lessons are one collection with a `topic` field. `VideoList` has `groupByField` and `numberGroups`, for any
  collection. One list a topic was tried first: with 30 data sources at most, a second path did not fit.
- `collection.addItem` can set fields. A lesson or a topic added later is an item, not a layout change.
- Live run (`LearningPathLiveTest`, deepseek-v4.1-flash with real YouTube searches): five requests, five complete paths,
  2 to 4 model calls and 12 to 25 s each; topics, order and videos read by hand. Two faults fixed: videos with almost no
  views were picked (now candidates need 1,000 views when there are enough of those), and "inference engineering" began
  with the field's own terms. A second run of that request starts with transformers and GPUs. Not checked on a device.
- Changing a path: "skip the basics", "only an hour", "a different video for derivatives", "add a step". `get_capabilities(paths)`
  lists every lesson of the paths there are; the model sends the whole path as it should be (`change_path`), and the code
  works out what goes, what comes and one `collection.arrange` for order, topics and reasons. Watched lessons stay watched.
  The prompt names the paths, only when there are any: without that, "the derivatives video is boring" was looked for in the
  history. A second change in one request replaces the first. Live runs read by hand; not checked on a device.

**Questions about a video.** "Summarise this", "where do they explain X", "what did that mean" are answered from the
captions. `read_video` (`VideoReader`, `CaptionVideoReader`) gives the model the words with their times; an hour of talk
fits whole, a longer video is thinned evenly and `find` or `from`/`to` give one part in full. Times in the answer are links
(`answerText`) when the request read exactly one video. More actions on a video page has "Ask about this video"; the
Assistant offers such questions first while something is in the player.
- Captions: written ones in the language that is spoken, else the automatic ones (`CaptionReader`, shared with the segment
  model). Without captions it says so and uses title, chapters and description. The last six videos are kept in memory.
- The words are sent only for the request that asks, then dropped from the conversation, so neither the saved session nor
  later requests carry them.
- Live run (`VideoQuestionLiveTest`, deepseek-v4.1-flash, four real videos, nine questions): every time it named was read
  beside what is said there and fits, also in a two-hour lecture and a German video; 5 to 11 s each. A provider with a small
  request limit gets the start of a long video only. Not checked on a device.

**Lessons on the video page.** A video that is a lesson of a learning path shows the path, "Lesson 4 of 18" and the next
lesson under the channel (`LessonStrip`); a tap lists every lesson by topic, with what is done (`LessonList`). "Play next"
at the end and the player's next button go to the next lesson instead of YouTube's first related video; the queue still
goes first. With "Autoplay next" on it plays by itself, as in any collection; off, it waits for the tap.
- A course is any collection whose videos have the `topic` field (`LessonPath`). `firstForVideo` prefers it, so a lesson
  also saved in Favourites goes on with the course.
- Database, Compose tests and a rendered picture; not checked on a device.

**Tabs at the top.** The bottom bar is gone. One row under the title holds the tabs by name and scrolls sideways
(`ShellTabRow`), up to 12 of them, so paths and feeds have room. The start screen's inner tabs (Music, Live, Gaming)
follow in the same row (`topPlaces`); other screens show theirs as chips. Pages opened from a tab have the back arrow and
no row. Back goes to Home before it leaves the app. The row slides away with the title ("Hide bars while scrolling").
- "+" at the start of the row opens the Assistant on "Make a new feed of". A feed made that way has Change feed, Rename
  and Remove at its top (`OwnFeeds`): Rename and Remove are saved as versions with Undo, Change opens the Assistant.
- Schema 6: saved layouts had `labels: never` for the bar of icons, which would leave bare icons at the top; it is dropped.
- Lists run on behind the system's bar. Unit and Compose tests only: not checked on a device.

**Feeds about a subject.** "The latest AI research" used to be one search phrase over one source. Read by hand, such feeds
held headlines, spam with 1 to 60 views, and for "good indie dev channels" nothing at all, because the `feed` source has
followed channels only. "More Rust" was half about the game.
- New source `topic` (`VideoLists`): up to five searches and ten channels, followed or not, in one list. Newest day first,
  no repeats, no videos hardly anyone watched while there are others, at most three of a channel before the rest. With few
  videos the next longer period fills in; an age the user set is never passed. Lists are kept 20 minutes, four requests at
  a time. "Not interested" and "Don't recommend channel" apply.
- `add_feed` (`FeedBlock`) makes the source, the list and a tab, or a place at the top of Home when the bar is full. The same
  id later changes what the feed finds and leaves its place alone. A feed that finds fewer than five videos is refused.
- A For you rule can take its videos `from` a topic, looking back a year.
- Live runs (`FeedLiveTest`, deepseek-v4.1-flash with real YouTube searches), videos read by hand: nine requests, two of them
  changes to a feed made just before. Broad subjects still let in some headline news, and one Rust video was the game.
  Regression eval 27/28; the miss was a learning path refused because the canned core only has chess videos (6/6 on repeat,
  5/5 with real searches). Not checked on a device.
- Blocked keywords and "leave out" words match whole words and plurals (`TitleWords`), so blocking "AI" no longer hides
  "explained". The other side: "crypto" no longer covers "cryptocurrency"; both have to be named. Words a list must
  contain (`titleContainsAny`) still match inside words, so "bak" finds "baking".

**Not done.** Casting, volume levelling (no loudness data found in the extractor).


## P11 steps 6 to 8 (2026-12-23, on `phase10`)

The last blocks of `docs/p11-survey.md`. Room is version 10.

**Watch statistics.** Real minutes per video and day (`watch_time`), a day ends at 4 in the morning, nothing while
history is paused. Sources `watchDays` and `watchedChannels`, `period` on history, `Stat.measure`, `DayBars`. The
Assistant may not type a number into a text; a number is always a Stat.

**Channel folders.** A collection can hold channels (`collection_channels`). "Add to folder" is in channel menus and on
the channel page. The Collection screen lists the channels and their new videos; layouts from before get that from
Settings, "Channel folders". `filters.channelInCollection` works on every video source. The Assistant names channels,
the app finds their ids.

**Smaller items.**
- `channel.uploaded` and `notify`: a notification for a new upload. `UploadCheckJob` looks about once an hour while the
  app is closed, and is scheduled only while a workflow uses the event.
- `video.skipped` with `count`, and the condition `countAtLeast`. A skip is leaving within the first minute.
- `hideAllCapsTitles` (content rule) and `titleAllCaps` (filter). `showLikeCounts` on the video screen.

Survey: all seven requests behind these blocks build what they say (ops read by hand; table in `docs/p11-survey.md`).

**Live eval** (DeepSeek V4.1 Flash): 101/103 passed, false completion 1/92. Failed: "rename a collection and compact
cards" (did the actions only and claimed both; the cards were already compact; it failed in earlier runs too) and "a
collection and a question" (added extra videos).

**Phone** (vivo, debug build, on a copy of the user's data that was put back afterwards): the database went from version
8 to 10 with every row kept. Worked: Settings "Channel folders", adding a channel to a folder, the folder's channels and
videos, hidden like count, a hidden all-caps title, `video.skipped` with `countAtLeast` 2 (second skip hid the channel),
minutes, streak, bars and top channel. The upload check scheduled itself, found an upload and ran the workflow, then
unscheduled itself when no workflow needed it.

Android blocks notifications for Morphix on that phone, so `notify` failed there. `NotificationsOffDialog` now says so
when an automation with `notify` is added, and opens the Android setting.

**Not checked:** a real notification and its tap, the hourly check with the app process closed, battery use, scrolling
in Subscriptions.

## Scrolling speed (2026-12-23, on `phase10`; checked on the phone)

Scrolling felt laggy for two reasons: the phone (vivo, 144 Hz) held the app at 60 Hz because it never asked for more,
and a debug build cannot be compiled ahead of time by Android.

- **`DisplayRate`** asks for the fastest mode up to 120 Hz. While a video plays and nothing was touched for 4 seconds
  the request is dropped, to save battery.
- **Build type `optimized`** (`:app:assembleOptimized`): R8 without renaming, not debuggable, signed with the debug key so
  it replaces a debug build and keeps the data, debug screens included. `release` has the same rules, without them.

| Late frames (95th percentile) | Before: debug, 60 Hz | After: optimized, 120 Hz |
|---|---|---|
| Home right after opening | 6.5% (27 ms) | 0.2% (6 ms) |
| Home, already scrolled | 2% (14 ms) | 0.1% (6 ms) |
| Library History | 12.8% (40 ms) | 0.9% (11 ms) |
| Video page while playing | not measured | 1.6% (6 ms) |
| Home with the mini player playing | not measured | 1.5% (8 ms) |

Checked with the optimized build: playback, search, comments, download and removal, on-device segment detection, an
Assistant proposal, the Experience debug screen. Not checked: Subscriptions (empty on the phone), battery use.

## P11 step 5 — parts of a video (2026-12-23, on `phase10`)

Plan: `docs/prompts/p11-parts-handover.md`. The block is in. A part is a start, usually an end, and a title.
It can be saved, opened at that second, and finished on its own. This is not a course maker.

- Chapters come from YouTube when there are at least two, otherwise from timestamps in the description.
  The description still shows 12 chips. The `chapters` section is not in the default order.
- A part's item id is `videoId@startMs`. A whole video keeps the video id. Saving a part does not put the
  video in the collection. Room is version 8. Existing rows migrated as whole videos.
- A moment with no collection goes to built-in Moments. The same start twice in one collection is already there.
  Opening a part seeks, including a start of 0. A saved position still inside the part resumes there.
- A part is done at 90% of itself. A seek fills nothing. A sponsor skip counts. Moments stay out of "n of m".
  Pause watch history pauses this too. `part.finished` can play the next item only while that video is still playing.
- A part card shows its title, the video's title and the time range. Save this moment can be undone. Chapters
  can be saved one by one or all at once, and a done chapter is ticked.
- The Assistant saves a chapter list as one `collection.addParts`. Times have to come from a chapters row or
  from the user's words. A menu tick that passes `item.id` is filled with the part's item id.

Survey (DeepSeek V4.1 Flash, five requests, ops read by hand): chapters list and next-lesson both build what
they say. Lessons asks to start the video and does not invent times. Recipe steps makes an empty collection
and tick menus, and says nothing is playing. Moments screen lists Moments and saves the playing moment on pause.

Live eval: 95/98, false completion 3/86 on that run. Repeated three times: "sleep timer and true black" passed
every time; "library tab and auto-hide" passed twice; "rename a collection and compact cards" failed every time
(the rename lands, the cards are already compact, and the judge still wants both in one change). That rename
case was already failing before this block.

Phone: the database upgraded from 7 to 8 and kept Rust learning (12 videos, same order) and Rust saved (1 video).
Notes were already empty. History (32 rows) and the current layout were unchanged. Autoplay next stayed off.
The screen was locked with a fingerprint, so chapters, saving a moment, and playback were not exercised.
Nothing was played. Media volume was put back to 6, and the screen timeout was put back to 30 minutes.

**Review fixes (2026-12-23).** The first version worked out every part again from what was stored on each sample.
Lessons done earlier were announced again (which could jump back to lesson 2), time played while history was
paused was counted later, an untick came back, and a seek after a long pause could count as play.
`PartProgress` now changes only the parts that playback just went through. Also fixed: the last chapter had no
end; the next lesson broke "Sleep at the end of this video"; Moments offered Delete; a `chapters` list did not
follow the playing video and stopped at 50; "the first 5 chapters" saved all of them; the Assistant did not know
the `chapters` section or that a moment needs no time. Live eval 95/98, false completion 0/86; the last
wording changes to the Assistant's text came after that run.

**Phone check (2026-12-23, vivo, a real video with 12 chapters):** chapter list, saving a moment and all chapters,
opening lessons and moments at the right second, ticks only for what was played, next lesson, finishing the last
lesson. It found four problems, now fixed and checked again on the phone:

- Moments showed "0 items" and "0 of 0". The count now includes moments; `finishableCount` is what progress uses,
  and a collection of moments only shows no progress.
- The next lesson in the same video restarted the video, which reset its speed. It is a seek now.
- Tapping a lesson or moment while its video was paused moved to it but did not play.
- A saved part has "Mark as done" / "Mark as not done" in its menu, without a layout change.

Also fixed, by unit test only: a note on a part (`noteField`) was saved for the whole video.

Second phone check the same evening, all as intended: "Sleep at the end of this video" stops after the last lesson
and does not start the next one; nothing played while watch history is paused is counted, also not after it is
switched on again. A skipped sponsor stretch counts as watched only from where it was entered, so jumping into its
last moments no longer ticks a chapter made only of it; playing into it still does.

## P11 step 4 — likes, "finished", and collections that react (2026-12-22, on `phase10`; checked on the phone)

Plan: `docs/p11-likes-and-inbox.md`.

- **Like:** a thumbs-up on the video screen and in every video menu. Likes stay on the phone in the built-in
  collection Liked, which can be renamed but not deleted. A like shapes For you from the next refresh, a little
  more than a finished watch.
- **`video.finished`:** once per play, when at least 90% was reached and the video ended or was left.
  `playback.completed` still means the very end. Starting playback from `video.finished` is refused.
- **Collections as triggers:** `collection.changed` names the video; `changeIs` tells adding from removing; adding
  what is already there, or removing what is not, no longer stops a workflow.
- **Assistant:** knows the above and may not invent videos for a list of the user's own picks.
- **Fixed on the way:** For you never read "Pause learning"; it does now. If it was already on before this version,
  it has no start date and takes effect only after switching it off and on.

Live eval (full, DeepSeek V4.1 Flash): 97/98, false completion 0/86. The one failure, "cooking workspace", passed
three times out of three when repeated.

**Phone check** (vivo, real videos, workflows applied through the Experience debug screen): like and take back from a
card and from the video screen; inbox emptied when the video ended and when it was closed at 92%, once each; moving to
a list that already had the video still emptied the inbox; liked music went to its own list, a liked cat video did
not; a video that is only liked counts as in no collection; adding to a list downloaded the video completely. Found and
fixed: the menu offered Delete for Liked, which the core then refused. The app's data was restored afterwards.

Not checked on the phone: autoplay itself with a liked video ("Autoplay next" is off there; unit tests cover it), the
effect of a like on For you, and modes on mobile data.

Known limits: if the app is swiped away after 90%, `video.finished` may not fire. Liked never counts as a video's
playlist, also when a liked video is started from the Liked list.


## P11 step 2 — feed rules (2026-12-22, on `phase10`; checked on the emulator, not on the phone)

Plan: `docs/p11-feed-rules.md`; survey results: `docs/p11-survey.md`.

- **One gathering, many lists.** For you scores its candidates once and arranges each list from them, so
  several lists on one screen no longer push each other's videos down or overwrite each other's saved
  list. A list's filters choose among every candidate, not the 200 left after the mix.
- **Rules** (`tune_feed`): less (at most 1 in 10), more (at least 4 in 10) or one in N of what matches.
  More and one-in-N also fetch videos. A rule for more that finds nothing is refused.
- **Live values:** `channelSet` (mostWatched, neverWatched, subscribed) and `user.lastFinishedVideo`.
- **Fixed:** blocking one channel hid every video without a channel id.

Checks: 583 tests in the changed modules pass; `assembleDebug` passes; all seven survey requests build what
they say (none did before). Live eval 95/98, false completion 2/86. The three failures were run three more
times on the code before and after this work: "rename a collection and compact cards" fails 2 of 3 on
both, the other two pass every time on both, so no regression was seen. That rename case is a real weak
spot: the model takes a compact Collection screen as "already compact". `spotlessCheck` still fails on
`ProposalPartsTest.kt`, not touched here.

**Emulator check** (the phone was not at hand; real YouTube feed, one watched video, rules applied through
the Experience debug screen, not by the Assistant). Two faults found and fixed:

- After a pull, "less" allowed 2 in the first ten: what was just shown was mixed as a second list with
  shares of its own. The shares now count across the whole list.
- With little watched, most of the list is trending filler, which ignored the rules ("one in 6" could give
  one video in 40) or could break their spacing. The filler now goes through the same mix.

After the fixes: "less Android" went from 9 of 40 (7 in one run of ten) to at most 1 in any ten, and "one in
6 is music" (from a search) filled slots 6, 12 … 36, on the first build, three pulls and a reopen after 3
minutes. A Discover section next to For you left out the watched channel. Core 103, agent 122 and app 32
tests pass.

The phone check with real history passed too (see steps 3 to 6 above).

**Empty Music tab, fixed** (same day). Not an emulator problem: the extractor's music and movie charts ask
charts.youtube.com, which now answers 403, and the extractor turns that into an empty list. 0.27.2 has the
same code. Music now comes from YouTube Music's public "Daily top music videos" playlist for the
phone's country (68 countries, else the global one), and movies from Rotten Tomatoes' new trailers playlist
(`ChartPlaylists.kt`). An empty chart now counts as a failure, so a screen shows an error, not "Nothing here
yet". A new network test loads each category by itself: gaming 49, music 100, movies 100, podcasts 100,
live 15. Run on the PC against YouTube, not on a device yet.

Next: `docs/p11-moments.md` (modes, moments and player actions), approved.

## P11 — emulator check of steps 3 to 6 (2026-12-22, on `phase10`)

API 35 emulator, with a test definition put straight into the app's database (restored afterwards).

- Playback: a link YouTube refused (403) was replaced and the video played on past three minutes.
- Mode: dark theme and a hidden section while it holds; the theme was back at the end minute, the
  section on the next open. Settings lists the mode with its switch.
- `"hold":"day"`: the same three videos after a pull and after restarts.
- Workflows: speed 1.5 and audio only for one matching video, both gone on the next; screen off and
  on ran (that the picture really stops while the screen is off was not observed); on mobile data
  the sleep timer stopped at the end of the video.
- Shuffle: starts a video and queues the other four.
- **Found and fixed:** a video added to a collection from a `hold` list after a restart was saved
  with its id as title. Held rows now count as seen, and any video added by id alone is looked up.

**Phone check** (2026-12-22, vivo I2401, 32 watched videos, test patch applied through Experience debug,
data restored afterwards): all of the above passed, except mobile data, which was not tried (it would cut
the wireless adb connection).

- Stream links: YouTube refused three links in a row (403); the fourth worked and the video played past two minutes.
- Feed rules: "less AI" went from up to 7 in any ten to at most 1; "one in 6 is music" filled every sixth slot.
- Shuffle: one Rust video started and the other 11 were queued; Next played the first queued one.
- Screen off: the video decoder was released while the sound went on, and was back with the screen
  (one sample: the screen came on again within two seconds).
- When a mode ends, a section it hid comes back on reopening the app, not on switching tabs.

Open: the mobile-data workflow on the phone.

## P11 step 3 — modes (2026-12-22, on `phase10`; `docs/p11-moments.md`)

Orders 1 and 2 of the plan are built: moments and modes. A mode changes the theme, shows or hides sections, or
overrides autoplay while its moment holds (hours, days, network, screen), and goes back by itself. It is laid
over the definition and never written into it; nothing is scheduled, so a closed app misses nothing.
- Theme and autoplay follow the clock to the minute (a network change too, so up to a minute late). Sections
  change when a screen is opened, on return to the app, or on a pull, never while scrolling.
- Ops `set_mode` and `remove_mode`; Settings lists modes with a switch and "on now".
- `show` means "only then", also while the mode is switched off.
- Live model (DeepSeek V4.1 Flash): "After 11pm switch to dark mode and stop autoplay" and "On weekday mornings
  show me only short videos, and long ones in the evening" both gave a correct card. The second first
  failed because a request's part counter took ", and" for two separators; fixed.
- Order 3: workflows take two more conditions, `moment` and `videoMatches` (the match of feed rules, read by the
  same code), and two more events, `device.screenOff` and `device.screenOn`, sent only while something plays.
  "Podcast" is looked for in the title, channel and topic; a podcast that says so nowhere is missed.
- Order 4: `player.speed`, `player.audioOnly` with `scope: "video"`, `player.skipSegments` (one `category` per
  action, not a list) and `collection.shuffle`. Shuffling keeps what the user queued by hand in front.
  - The usual speed now has one source, the definition, also for videos that start with no screen open. Before,
    opening the video page reset the speed, and a quality change or a retry did too.
  - A workflow could never use `player.audioOnly` or `settings.set`: the validator did not know their "boolean"
    argument type. Fixed.
  - The "this video only" part lives in the player and has no unit test; it needs the phone.
- Order 5: `"hold":"day"` on a data source keeps its first result until 04:00, across restarts and pull-to-refresh.
  Watch progress still shows on it, a video marked "Not interested" leaves it, and an empty or failed result is
  not kept.
- Order 6: the card says when a mode next starts, what an action's values are, and what skipping segments depends
  on; the same line is not listed twice. An automation for a kind of video that nothing in the history fits is
  reported to the model once, before the card.
- The nine requests: seven right, two partly (podcast channels, likes); see `docs/p11-survey.md`. Live eval 95/98,
  false completion 0/86; the three failures passed when repeated.
- Still to build: nothing of this plan. Still to check: everything here on
  the phone.

**Videos stopping after a minute, "YouTube refused this stream"** (2026-12-22). For some extractions YouTube
hands out links that serve exactly the first 60 seconds and answer 403 after that. It differs between
extractions of one video (3 of 5 bad, then 0 of 5 for another), and the video and audio links share it. Such
a link never recovers. Our retry took the same link from the 30-minute details cache, so all three
retries failed. NewPipe and PipePipe users report the same; NewPipe has no fix released.
- `StreamLinks` + `RefreshingDataSource` (media): a refused link is replaced by the same track of a new
  extraction, under the player and the caches, from the same byte. At most 8 per video in ten minutes.
- When a video starts, one two-byte request past the first minute finds a bad link early.
- The player's own retry now asks for new links. Downloads use the same path.
- Live check on the PC, reading past the first minute: 4 of 14 videos refused before, 0 of 14 after, about
  2 s each. Not checked on a device yet.
- Longer term: YouTube is moving to its SABR protocol with proof-of-origin tokens. NewPipe's SABR work (PR
  1568) is not merged. If new extractions stop giving good links, that is what is needed.
- Not measured: one extraction is 5 requests, and For you may extract up to 33 seeds a day. Whether that
  makes YouTube stricter is unknown.

## P11 step 1 — overclaim guards (2026-12-09, on `phase10`)

`set_props` now edits a list's `data`, `onItemClick` and `itemActions` in place (d2e843e), so a
change no longer removes a list to give it a menu. `ProposalGuards` (2feec6a) refuses frozen
snapshots, the same videos in several new collections, and screens, tabs or nodes removed when the
request asks for no removal. Agent and definition tests pass. Survey re-run and live eval results
are in `docs/p11-survey.md` (full live eval on 2026-12-22: 96/98, false completion 0/86).

## Watch position and "done" (2026-11-25, on `phase10`)

Build state: `./gradlew spotlessCheck test assembleDebug` **passes** (699 tests, 0 failures, 1
skipped).

Reported on the phone: background listening, paused, app reopened about an hour later, and the
video started from the beginning with the timestamp lost. Three causes found in the code:

1. **Starts at 0 that skipped the saved position.** `PlaybackController.play(videoId)` defaulted
   to 0; the `play` action (workflows, Assistant), autoplay of the next queued and the related
   video, and the player's retry used that default. History keeps the latest position (so going
   back works), so a restart at 0 overwrote the real spot after about a second. Now
   `startPositionMs` is nullable and null means "resume from history" (`startPosition`), decided
   only in the controller; the video screen and the queue no longer look it up themselves. Retry
   passes its position only when it is above 0.
2. **A dead player connection was kept for ever.** When Android stops the paused playback
   service, the app's `MediaController` disconnects; the controller kept using it (play did
   nothing, state read as position 0). Now a disconnect is noticed (`MediaController.Listener`):
   the last state stays, a disconnected controller is never read, and play / play-pause reconnects
   and resumes from the saved position.
3. (Not a loss, but the same family) the retry button used the player's position even when a
   failed load reported 0.

Not verified on the phone yet (it needs the background-pause scenario again).

**One meaning of "done" in learning spaces.** The progress bar counted watch history (90 % or the
end), while the Finished list read a `status` field set by a workflow only at the very end, so they
could disagree. `add_space` now uses watch history for both: the Finished list filters
`watchState = completed`, and there is no status field or completion workflow. "auto" is accepted
and adds nothing (progress follows history by itself). The live Rust case accepts either design.

## P10 — topic spaces, and knowing what is possible (2026-11-25, on `phase10`)

Build state: `./gradlew spotlessCheck test assembleDebug` **passes** (692 tests, 0 failures, 1
skipped: the opt-in live eval).

- **`add_space`** (`agent/.../SpaceBlock.kt`). One op the model writes, expanded by the agent into
  ordinary ops and actions before the usual checks: collection type with a status enum, the lessons
  collection filled from a search (default 8, via `collection.addFromQuery`), data sources, a screen
  with one section per chosen part, `add_tab`, and the completion workflow. Sections: progress,
  lessons, recent, saved, finished, explore, auto. Existing collections are reused, never created
  again or refilled. Icon and sections are checked with the valid values in the hint; sections
  written as objects are read. The call is tagged with the request parts its sections answer, so
  only the parts it cannot do stay open (for the Rust request: "topics not yet covered").
- **What can change, in the prompt.** The first run today failed 5 of 8 because the model called
  hide Shorts and bigger cards impossible without reading anything. The prompt now has a short map
  of what the app can change, the catalog's action, event and filter names (generated from the
  catalog), and "impossible only when the map and get_capabilities have no way". Prompt and tool
  specs went from 6.3k to 9.1k characters (about 2.3k tokens a turn).
- **Kept parts left unshown.** A text reply while parts are kept (often the summary written as
  text) is sent back once with a note; if the model still replies in text, the reply ends with
  "(Nothing was shown or changed yet.)".

### Live runs (Groq `openai/gpt-oss-120b`, laptop, fake data)

| Run | Result | Notes |
|---|---|---|
| Full suite, before today's fixes | stopped at 3/8 | 5 refusals or questions without reading |
| 10 cases (the 5 failures, workspaces) | 8/10 | **Rust workspace passes in 3 tool calls**, first time on any model; both failures wrote the summary as text (fixed) |
| Full suite with the map (before the generated names) | 46/78 run (59 %) | daily cap (200k tokens per key) hit after 78 cases; 21 not run |

The 32 real failures of the full run: 9 still called a workflow or filter request impossible (mark
completed on end, a message on pause, unwatched only, under ten minutes, clear the queue): the map
did not name the actions, events and filters, which the generated names now fix (not re-run yet).
3 asked a needless question (download the current video, a collections count, a three-column
grid). About 8 built the wrong thing (a chess screen, a dashboard, a trending music screen, Play
next / Not interested on a For you tab, play a related video as an action instead of a workflow,
sleep at the end of the video). 1 patch decode error on an unknown key.

### Second round (same day): traces of the full run, and a playback bug

Build state: `./gradlew spotlessCheck test assembleDebug` **passes** (695 tests, 0 failures, 1
skipped).

- **Media notification showed "Unknown song / Unknown artist"** (seen on the phone while playing
  in the background). `StreamMediaSourceFactory` built each track from a bare `MediaItem`, and the
  player reports the item of the source it plays (a merged source reports its first track's), so
  the title, channel and artwork set in `MediaItemFactory` never reached the session. Live streams
  were fine (they copy the item). Tracks now keep the original id and metadata
  (`StreamMediaSourceFactory.trackItem`, Robolectric test; the media module gained Robolectric and
  the JUnit vintage engine). Needs a check on the phone.
- **Patch decode errors name the op and the place.** "unknown key 'progress' at path: $" became
  "add_screen: 'progress' is not a field of screen.root.children[0]" with the fields that were sent.
- **Ask only when the request does not say what to build** (a setting without a value, a goal with
  no concrete change, something only the user knows). An open detail gets the obvious default,
  named in the summary. "This video" is the one playing; `download.save` without an id says so.
- **The layout in every request.** One generated line in the system prompt: bottom tabs, and each
  screen's inner tabs ("a tab on Library" is an inner tab, not a bottom tab). Sources and their
  params are generated into the prompt's map; `player.sleepEndOfItem` is described; add_space is
  not for lists of videos the user already has.
- Prompt and tool specs: 9.5k characters (repeated text cut: the addFromQuery example, the
  request-splitting how-to that the tool results now do).

Live, NVIDIA `nemotron-3.5-lightning-30b-a3b`, the 9 cases gpt-oss-120b called impossible: **8/9**,
false completion 0 (with the generated action, event and filter names; the run overlapped this
round's edits). The one failure asked a question instead of building, which the new ask rule
targets.

### Not done

- Re-run of the full suite with the generated names (both Groq keys hit the daily cap today; one
  full suite needs more than one key's 200k tokens per day).
- Phone test.

## P10 redesign — one card, built in checked parts (2026-11-21, on `phase10`)

Build state: `./gradlew spotlessCheck test assembleDebug` **passes** (686 tests, 0 failures,
1 skipped — the opt-in live eval). Not installed on the phone yet.

### Why the first P10 design could not work on small models (measured)

| Per request | Before | After |
|---|---|---|
| System prompt + tool specs | 17.7k chars (~4.5k tokens), resent every turn | 6.3k chars |
| Reads for a workspace (outline, sources, patch, schemas) | ~29k chars of JSON Schema | ~12.7k chars of text |
| First Rust request | ~3.8k tokens | ~1.7k tokens |
| The write | one call with ~6 ops, ~16 actions, 5 requirements | one small call per part |

Groq's free tier allows 8k tokens per minute; the old shape needed ~14k tokens per turn for a
workspace, so it could not fit whatever the model. And one large structured answer fails as a
whole on one mistake, which small models make.

### What changed (agent module only; the card, Apply and Undo are unchanged)

- **One write tool, built in parts.** `propose_changes` adds ops and/or actions for one `part` of
  the request. Each call is checked at once against the definition with the earlier parts applied,
  and kept; a failed call is dropped alone, and the reply lists what is still kept. The call with a
  `summary` shows everything as **one card, one Apply**. `perform_actions` is folded in (still
  accepted from old conversations). Five tools instead of six.
- **Requirements link by part.** A checklist entry is linked to the calls tagged with its id; `by`
  refs still work. Every result numbers the request's parts and lists the open ones, so the model
  moves on instead of polishing one part.
- **A valid part is never thrown away for a checklist problem.** Models send a summary with every
  call; the part is now kept and the reply says the card waits for the remaining parts.
- **Short references.** `get_capabilities` returns text lines generated from the catalog and schema
  (`AgentReference.kt`); the outline is an indented tree. The full JSON Schema of one item is
  still `schema:<Name>`. A test checks the patch reference names every op the engine knows.
- **Shorter prompt** (13.9k → ~4k chars): what to decide, how to build in parts, the honesty
  rules. Op shapes moved to `get_capabilities(patch)`.
- **Code does the bookkeeping:** `add_tab`/`remove_tab` expand to `set_navigation` (no resending
  every tab), `collection.addFromQuery` runs a query and adds its videos with fields (no copying
  ids; the card lists each title).
- **Lenient where small models slip:** ops written into actions (or the reverse) are moved;
  arrays sent as strings with misplaced or missing brackets are repaired; action fields wrapped
  in `args`/`collection` are lifted; `collection.create` accepts `collectionId`.
- **Loop:** 16 steps, 8 reads; older kept calls are left out of what the model is sent (a
  placeholder there was copied by a model); a cut-off or empty reply gets "make only the next
  step" instead of failing; the same refused call twice gets a firmer note and a third time ends
  the request honestly; HTTP 429 is waited out (3 tries); a request too large steps the budget
  down ROOMY → TIGHT (20k chars) → SMALL (15k).
- **gpt-oss** gets `reasoning_effort: low`: at the default it spent all 2,048 output tokens
  planning the whole workspace in hidden reasoning and returned nothing (the phone's "The model
  returned nothing").

### Live runs (Rust workspace, laptop, fake data)

| Model | Result | What it showed |
|---|---|---|
| Groq `gpt-oss-120b` | not finished (daily token cap) | built in parts, but sent summary + a step-named checklist every call → valid parts dropped (fixed) |
| Groq `gpt-oss-20b` | not finished (daily token cap) | empty replies from reasoning to the output limit (fixed); then wrote everything in one call that Groq rejected as malformed JSON (note now asks for one part per call) |
| NVIDIA `nemotron-3.5-lightning-30b-a3b` | not finished (16 steps) | each tool-layer slip above was found here and fixed; in the last run every call was valid and kept, but the model built only collections (one per part, even for "topics not covered") and no screen, sources or workflow |

No model has produced the full card yet. False completion stayed 0: every overclaiming call was
refused, and nothing partial was shown. The remaining gap is planning quality on very small
models, not the tool layer. The next step with the most leverage is a code-expanded workspace
building block (one op for "a tracked topic space" that expands to type, sources, screen and
workflow), so a small model chooses instead of assembles; not built yet.

### Not done

- Phone test of the redesign (the build is not installed; needs the phone and your OK).
- The full live suite (both Groq daily caps were used up on 2026-11-21).

## P10 — the Assistant finishes what was asked (2026-11-20, on `phase10`)

Build state: `./gradlew spotlessCheck test assembleDebug` **passes** (668 tests, 0 failures,
1 skipped — the opt-in live eval). One commit per step: `6016e65` (combined proposal),
`c179625` (requirements), `0b44720` (Rust reference), `8719371` (evals and false completion),
`2de8900` (player cases and the tight budget); review fixes `5776318`, `5782cd2`, `170e15f`,
`258c38d`, `661b24f`, `241a516`, `88698db`.

### Step 1 — one card for a patch and its actions

- `propose_changes` takes an optional `actions` array in the `perform_actions` format. Actions are
  checked against the **previewed** definition, so a collection may use a collection type the same
  patch adds. Id rules are unchanged: videos only from `preview_query`, collections only known or
  created earlier in the list.
- `AgentOutcome` is one `Proposed(proposal?, actions?, note)`. `perform_actions` stays for
  action-only requests. The "do not send both" prompt line is replaced by the combined form.
- Apply commits the definition version first, then runs the actions in order. A failure stops the
  rest, keeps the layout and shows a ✓/✗ line per step. Applied means "Undo reverts the layout; the
  data changes stay". A combined pending change survives process death.
- The scripted model can build a Chess screen and a filled Chess library in one proposal.

### Step 2 — the requirements checklist, checked in code

- Both write tools take `requirements`: `{id, text, status, by, reason}` with status
  `done | unsupported | needs_user`. `by` names 0-based `op:<n>` / `action:<n>` refs (bare numbers
  are accepted); `unsupported` needs a reason.
- Code rejects: a `done` part with no ref or a ref that does not exist, a duplicate id, a bad
  status, an unsupported part without a reason, a multi-part request (it says "and", lists or has
  line breaks) with no checklist, and a summary that claims everything while a part is not done.
  Ops/actions no requirement claims are warnings. Errors return with a hint, like any tool error.
- The card shows the checklist (✓ done, ✕ not possible with the reason, ? needs the user) and it is
  saved with the pending change. A request where nothing can be done stays a plain reply.

### Step 3 — the Rust workspace, end to end

- `RustWorkspace` in the definition **test fixtures** is the hand-written combined proposal:
  a `rust-track` type (`topic` text, `status` enum), a workspace screen with collection progress,
  the track's items, `history` filtered by `q: "rust"`, a saved-tutorials collection, a
  `playback.completed` + `inCollectionOfType` workflow that sets `status=done`, and a Rust tab.
  Actions create both collections and fill them from `preview_query`.
- Tests: the agent tools accept it as one proposal with five requirements (16 actions); the
  workflow runtime sets the status when a tutorial finishes and writes the same value on a repeated
  event; the renderer shows "Tutorials watched: 1 of 3", the recent list and the saved list.
- **Progress comes from item state**, not a counter: `CollectionProgress` counts
  `watchState == Completed` on the rows, so a repeated completion event cannot inflate it; the
  field update is an idempotent set. No change was needed.
- Real gaps (`docs/p10-assistant-gaps.md`): **"topics not yet covered" is unsupported** (no source
  for enum values with no completed item). Per-topic progress needs typed references; the request
  does not require it. One screen, two collections, three sources and one workflow cover the rest,
  so no workspace/grouping entity was added.

### Step 4 — evals that catch false completion

- `Expectation.Combined` checks the definition part and the action part of one card.
  `RequirementCheck` says which parts must be done and which must be unsupported (keywords match
  the requirement's id or text, `|` offers alternatives). `EvalReport` adds **false completion**:
  a done claim for an impossible part, or a silent omission while the change claims success.
  0 % in every live run; unit tests prove both failure modes are caught.
- 16 multi-part cases: the Rust workspace, cooking tab + saved collection + auto-remove, hide
  Shorts + compact cards, a screen + five videos, course completion + next, a cooking workspace,
  one impossible part, a clarification, workflow + collection, changing an existing workspace,
  a Library tab + auto-hide, Rust history + compact, rename + compact, speed + no comments,
  a Go course + screen, sleep timer + true black. One (the Chess case) is scripted; the rest are
  live-only. Three player/settings cases were added (`cancelSleep`, `autoplayNext` off,
  picture-in-picture off).
- Suite: 96 cases. Scripted evals pass. The live numbers are below; the target was not met.

| Profile | Run | Result | Notes |
|---|---|---|---|
| Groq `openai/gpt-oss-120b` | 6 new cases, before the fixes | 3/6 | false completion 0 %; two asked instead of building, Rust used all 8 steps |
| Groq `openai/gpt-oss-120b` | 6 new cases, after the prompt/10-step fix | 4/6 | false completion 0 %; Rust hit the 8k TPM limit |
| Groq `openai/gpt-oss-120b` | Rust + speed, after the video-screen and tight-budget fixes | 1/2 | speed passes; Rust used all 10 steps reading |
| NVIDIA `mistralai/mistral-large-4-1t-a52b` | all 16 new cases, 90 s read timeout | 5/16 (31 %) | false completion 0 %; 9 failures were provider read timeouts (>90 s), 1 asked about a missing Recipes collection, 1 was the real `set_video_screen` bug |
| NVIDIA Mistral | 4 new cases, 240 s timeout | 2/4 | Rust and workflow timed out; speed now passes |
| NVIDIA Mistral | Rust + workflow, 240 s timeout | 0/2 | both read-timed-out |

The brief's targets (≥90 % overall, ≥12/15 new, false completion ≤5 %) are **not met**. On the free
Groq tier the notes are structural: an 8k-tokens-per-minute cap cannot hold a workspace's outline,
sources, schemas, navigation and a combined proposal at once, so the model re-reads until the step
cap. On NVIDIA's free Mistral endpoint most failures are the provider's >90 s read timeout (the P6
note already recorded this); the eval now waits 180 s by default (`MORPHIX_EVAL_TIMEOUT_MS`), which
still timed out. Neither is a clean model score, and the full 96-case live suite was not run.

### Step 5 — small fixes found on the way

- **`set_video_screen` lost `sections` when `player` was present** (`5782cd2`): a real bug, found by
  "start at 1.5x and hide the comments" on both live models. The op merged only the player branch.
  Sections now replace after the player merge; `PatchTest` covers it. The case passes after the fix.
- **Context accounting for a combined proposal** (`170e15f`, `258c38d`): TIGHT (Groq) trims the
  arguments of earlier tool calls before dropping the newest read, and stays at 12k characters;
  ROOMY keeps 16 reads within its 80k cap, because a workspace needs about a dozen and the old
  eight-read cap made the model start over. The loop cap is 10 and the prompt names the read order.
- Three player/settings cases added (see step 4).

### Review fixes (2026-11-20)

Claude Code (Opus) reviewed `phase9...phase10` and found four high-severity defects plus
medium/low issues. All were addressed; the build gate above includes the new tests.

- **H1 — a first-action failure hid the committed layout.** The card now records `layoutApplied`
  and says "Partly done" with the layout kept. A test fails action 0.
- **H2 — a double tap could run the actions twice.** `Applying` is set before the coroutine starts;
  a second tap is ignored. A suspending-core test taps twice and sees one run.
- **H3 — false completion was only measured on proposals that passed.** It is now computed for every
  proposal: a success claim with an expected done/unsupported/needs_user part missing, a failed
  structural check, or an unsupported part marked done. The rate is over change cases. The original
  "two collections, Done" answer is a test and is flagged.
- **H4 — a failed patch plus a successful action call could end as a subset card.** Only one write
  call is allowed per turn; the second is refused before it runs. A test covers it.
- **M1** Apply saves the committed version id and next action index; a resumed Apply does not
  commit the patch again. **M2** an unchanged patch with actions is action-only, Undo wording names
  how to remove a collection, and combined playback is not a bare "Done". **M3** requirement
  warnings are kept on the proposal and shown in the eval detail. **M4** a short follow-up inherits
  the earlier multi-part request; a one-op call with a lone "and" needs no checklist. **M5** the
  overclaim check covers ready/complete/all set and only completion uses "fully". **M6** a
  definition-only case fails on a proposed delete/remove, and an action-only case on a definition
  change. **M7** needs_user expectations are checked; three cases were added. **M8** requirement
  keywords are assigned one-to-one. **M9** the Rust fixture has a Finished list reading
  `status=done`, so the workflow's write is visible; the docs say the progress bar itself comes from
  history. **M10** the tight budget counts the system prompt and tool specs, protects the write call
  whose error is next, and truncates a read too large to fit.
- **L1–L4** a non-object `player` is rejected; the ViewModel takes the action checklist when the
  patch has none; refs on non-done parts are not claims; two eval checks were tightened. The
  missing ViewModel tests were added (action-0 failure, double apply, resumed Apply).

The live false-completion percentages reported above were measured with the old metric and are
**not** meaningful for failing proposals; the live eval was not rerun after the fix.

### Device test (vivo I2401, 2026-11-20/21)

The phone connected over wireless ADB. The P10 build was installed over the existing data and the
Rust request was tried with six profiles. **The done-when is not met**: no model produced the full
workspace. The app never applied a partial card; every test card was discarded, so no data or
definition changed.

| Profile | Probe | Rust workspace on the phone |
|---|---|---|
| Groq `openai/gpt-oss-120b` | pass | asked a clarifying question, then “could not work out a valid change in 10 steps” |
| Groq `openai/gpt-oss-20b` | pass (410 ms) | “Hide Shorts” card in ~12 s; the workspace returned an empty completion (“The model returned nothing”) |
| Groq `llama-3.3-70b-versatile` | “Tools no” | Groq lists it as **Enterprise**; the free key cannot use it, and the probe hides the HTTP error |
| Groq `qwen/qwen3.8-27b` | pass | request not observed cleanly before the profile was switched |
| NVIDIA `mistral-large-4-1t-a52b` | pass (1.7 s) | **read timeout at 90 s** on the large first prompt |
| NVIDIA `nemotron-3.5-lightning-30b-a3b` | pass (15.4 s) | before the checklist rule: a **subset card** (type + collection, one checklist item) — discarded; after the rule: 10-step cap |

The UI itself was verified on the phone: one combined card with a checklist, one Apply/Discard,
the model line, and profile switching. The subset card was exactly the P10 failure mode, and the
new `incomplete_requirements` rule now refuses it (at the cost of small models looping to the cap).

The prompt was revised for small models after these runs: a short “what you can change” map, a
read/step budget, a workspace rule (“progress is completed/total; do not ask how to measure it”),
a compact combined example, and a rule to count and list every part. The code now requires a
checklist for any multi-part request (the one-op exemption is gone) and rejects a checklist with
fewer entries than the request’s parts. Stay-awake was restored to off; the screen timeout was not
changed (1,800,000 ms).

### Not done / deviations

- No clean live pass of the Rust workspace on any profile, for the reasons in the device table.
- The full live suite over the 96 cases was not run (Groq's daily cap, NVIDIA's slowness).
- `assistant-overhaul.md` is untouched (still untracked).
- The combined card and checklist were seen on the phone (a Nemotron subset card, discarded); no
  model produced the full workspace card. The stricter checklist rule came after the successful
  subset card, and the retry hit the 10-step cap instead of proposing a subset.

## P9 — Jump start from YouTube, hand-off from the YouTube app (2026-11-19/20, on `phase9`)

Build state: `./gradlew spotlessCheck test assembleDebug` **passes** (632 tests, 0 failures, 1 skipped).
Plan committed first (`ad3997b`), then one commit per step: `1214a6d` (P9a), `aebe2b9` (P9b + P9c),
`b82499d` (P9d), `4f01b3b` (share carries the position).

### P9a — Takeout import (`data/local`)

- **Streaming reader.** `TakeoutJson` hands over one top-level array element at a time; the 25 MB
  `watch-history.json` is never held in memory. `TakeoutHistory` aggregates it to one row per video
  (watch count, first/last watch, months spread, channel, channel months, saved).
- **Files:** the whole Takeout zip (entries found by their place in the export), or the files
  picked individually. Playlist CSVs (`Video ID, Playlist video creation timestamp`), search
  history (one query per spelling, newest wins) and watch history are recognised; the playlist
  index CSV is ignored, and a subscriptions CSV points at the existing subscriptions importer.
- **What is skipped:** YouTube Music (header or `music.youtube.com`), `playables`, "Used Shorts
  creation tools", entries without a link or time, and removed videos (their title is a URL: they
  keep the id and channel, lose the title).
- **Preview before writing.** Settings › For you › "Start from your YouTube history" opens the
  system picker; the dialog shows watches, distinct videos, channels, rewatches, playlist saves,
  searches, music left out, removed videos and unreadable entries. Import or Cancel.
- **Room v7:** `imported_batch`, `imported_watch` and `imported_search` (`MIGRATION_6_7`, only
  creates tables). Nothing is written to `watch_history`, so History is unchanged.
- Community posts (`/post/...`) and playables in the watch history are skipped, not reported as
  unreadable: the real export has ~1.6k of them.
- Tests: `TakeoutHistoryTest` (10), `ImportedHistoryRepositoryTest` (5, Robolectric with a real zip),
  the v6→v7 migration test, and the schema table check.

### P9b — Starting profile (`core/kernel`)

- `ImportedProfile` derives, from the imported rows only:
  - **channel affinity** — rewatches (`1 + 0.6·ln(count)`), months spread, playlist saves, and a
    channel-level months bonus, so a channel followed for years beats a one-week phase;
  - **interests** — words from titles and channel names, rare words weighted higher, words that
    describe mostly the same videos merged ("rust", not "rust"/"ownership"/"borrowing"); search
    queries lift words the watching already shows but add no interests and no seeds;
  - **seeds** — two per interest, three per channel, 24 at most, so the first feed is varied and
    only a few dozen related lists are fetched. A saved video is a seed too.
- `ForYouFeed` adds the imported seeds after the real ones (18 slots), merges affinity (stronger
  wins), overrides their topic with the imported interest (so the mix balances by interest), adds
  every imported id to the already-watched filter (feed and saved last feed), and labels their
  cards "From your YouTube history".
- Settings › Your interests lists imported interests with "From your YouTube history"; removing
  one mutes its seeds like any other interest.
- Format words ("news", "live", "podcast", "world") are not interests, and a plural folds into its
  singular ("ufos" → "ufo"); both were visible on the real export before they were filtered.
- Interest naming reworked after review (2026-11-20). The first version named interests "Ufo, Cnbc,
  India, War, Disclosure". Now: channel names and a short show tail after the last "|" are left out,
  two-letter capital acronyms are kept ("AI", "EV"; the shared word filter had dropped "AI"
  entirely), common filler words are dropped, a word must hold together (its videos share partner
  words) or it ranks low, related words merge ("agents"/"openai" into AI, "uap"/"disclosure" into
  UFO), a two-word phrase names the interest when at least 30% of its videos use it, and seeds come
  from videos that carry that phrase. On the real export: AI agents, UFO, Shark Tank, Elon Musk,
  Coffee, Ukraine, Stock market, Gaming, Reinforcement learning, Tom Campbell, Joe Rogan, Claude Code.
  Tuned offline through a throwaway test on an aggregated copy of the export in the scratchpad; the
  copy and the test were deleted afterwards.
- Tests: `ImportedProfileTest` (12) and `HandoffTest` (7), plus three `ForYouFeedTest` cases for the
  imported seeds, their exclusion and their fade.

### P9c — Blending

- `ImportedProfile.share` fades with use, not the calendar (review fix, 2026-11-20): `0.5^(W / 25)`
  where W is the full watches in Morphix since the newest import (a half-watched video counts half).
  Time away from the app keeps the jump start. Imported seeds disappear below 0.05 (about 110 full
  watches) and imported interests leave Settings below 0.35 (about 38). Imported channel affinity
  keeps a floor of 0.15, so channels followed for years stay a small permanent signal.
- Real watches, skips, "Not interested" and hidden channels apply as before; a new import, a
  forgotten one or a changed history all rebuild "For you" (`RemoteQueryRunner` watches the import
  batches too).
- "Forget imported history" deletes every batch and its rows; the snackbar's Undo restores it.
  Applying an import offers Undo that removes that whole import.

### P9d — Hand-off from the YouTube app

- **Direct from YouTube: Share → Morphix.** YouTube's share text is `<title> <link>`, so the link
  is matched to YouTube's media session (by YouTube's media id, else the title) and opened at
  YouTube's position. A link with no timestamp for a video Morphix knows resumes from Morphix's own
  history (the video screen already did this; the redundant snackbar offer was removed).
- **Quick Settings tile** "Continue in Morphix" (optional shortcut): reads the active YouTube
  session, pauses YouTube, and opens the same video at the same position. An unsure title match
  shows the top search results instead of guessing. Notification access is the one-time permission;
  Settings › YouTube app explains it and opens the system screen.
- `HandoffMatcher` (normalisation, exact title + channel, choices) and `HandoffResolver` (search,
  retry with the title alone) are pure and tested; the app side (`handoff/`) only reads the session
  and pauses it.

### Device verification (vivo I2401, Android 16)

- **The real Takeout export** (`takeout-20261119T150253Z-1-001.zip`, 19.6 MB) was imported with the
  user's go-ahead from Downloads. Preview: 23,026 watches of 20,359 videos, 4,662 channels,
  234 saved in playlists, 2,103 rewatched, 1,932 searches, 37,589 music entries left out, 1,085
  removed videos. After Import: `imported_watch` = 20,359 rows, one batch; History unchanged.
- **First "For you" after the import**: builds take 5–10 s (18 imported seeds fetch related lists,
  20 of the 48 cached lists are imported videos). The list covers several distinct interests —
  AI/LLM (GGUF vs MLX vs NVFP4), EV/Singapore cars, Apple, cricket, Spanish entertainment, fitness,
  JavaScript — with cards labelled "From your YouTube history" (e.g. Bloomberg Originals). None of
  the checked titles exist in `imported_watch`; imported ids are in the excluded set.
- **Settings › Your interests** shows the imported interests after the first build: Ufo, Cnbc,
  Coffee, India, War, Disclosure, each "From your YouTube history", next to the real ones
  (Technology, Music, Entertainment, Automotive, Comedy).

- **Upgrade of the real head.** The existing install opened at Room v7; `PRAGMA user_version` = 7 and
  `imported_batch` / `imported_watch` / `imported_search` exist. The feed still loaded.
- **Settings** shows "Start from your YouTube history" and the "YouTube app › Continue in Morphix"
  row; the notification-access screen lists Morphix after it was granted.
- **Tile hand-off.** YouTube playing "3 Body Problem Season 2 Teaser Breakdown": YouTube stopped at
  **499,668 ms**; Morphix's session started at **499,668 ms** (inferred from its state) — under a
  second, same video, opened directly (exact title + channel).
- **Share hand-off.** YouTube playing Despacito at **281,611 ms**; after Share (intent) to Morphix
  the video opened at **281,572 ms** — **39 ms** apart. No Quick Settings, no default app.
- The tile was added to the panel with `cmd statusbar add-tile` for the test; it can be removed with
  `cmd statusbar remove-tile`.

### PiP controls

- The picture-in-picture window now has two buttons: background play (headphones) and play/pause.
  The back-10-seconds action and its receiver case are gone.

### Not done / deviations

- The import is still on the phone (reversible with "Forget imported history").
- **"Resume at 12:34" offer** is an automatic resume instead (Morphix history), plus YouTube's
  position for shares. Better than an offer, but not the literal wording in the plan.
- **Default link handling was not changed** (the user does not want Morphix as the default handler
  for youtube.com). Tapped links therefore still open YouTube; Share is the path that works
  without any default. The manifest filters are unchanged.
- Imported interest names are words from titles ("rust", "blender"), not the Assistant's topic
  labels; the AI labeller is not asked about 24k imported videos.
- The import's rows are re-read from Room on each feed build (the derived profile is cached); with
  24k rows that is a few tens of milliseconds on the phone, not measured.

## P8 — search and channel in the definition (2026-11-19, on `phase8`)

Build state: `./gradlew spotlessCheck test assembleDebug` **passes** (576 tests, 0 failures, 1 skipped).

- **The stock definition has `search` and `channel` screens.** The shell opens them instead of
  the native ones whenever the definition has them. `native.search` (the top bar's search button,
  `navigate`) maps to `search`. `openChannel`, channel links and channel taps go to `channel?url=`.
  A definition without them keeps the native screens, which stay as the fallback.
- **New in the definition:**
  - `channel` source: one row; the subscription state is live; the row has the banner.
  - `FilterChips` component: writes a param; options are `{label, value}` (new `PropType.Choices`).
  - `ChannelHeader` component: Subscribe/Unsubscribe; the top bar shows the channel's name.
  - SearchBar `writeOn: submit` and `suggestions`: recent searches and YouTube's suggestions.
    Search history and the usage log are recorded through the app's `SearchAssist`.
  - A screen with an input keeps it on screen while loading or failing.
- **Idle bindings:** a source whose required param is blank is not observed, and its components
  render nothing. Search before any text is the case that needs it.
- **Saved layouts:** Settings › For you offers "Customisable search and channel pages", one
  undoable patch (`SearchAndChannel.upgrade`). It is not offered when the layout already has these
  screens or uses their ids.
- **Fix:** the JSON Schema generator put required props on the node instead of inside `props`.
  It never showed up because no stock component had a required prop.
- **Emulator check** (fresh install, API 35):
  - Search: suggestions, results (channels above videos), chips, paging past 20, recents with
    Remove and Clear.
  - Channel page: banner, name in the top bar, live Subscribe/Subscribed, uploads.
- **Phone** (2026-11-19, vivo, with the user's go-ahead):
  - Applied the Settings offer.
  - The Search tab and channel page work: recents, mkbhd results, channel header.
- **Assistant:** 6 new live eval cases ("search: …", "channel: …"), Layout family, live only.
  Groq gpt-oss-120b: **6/6**. Each case took about 4–5k prompt tokens per call and 3–5 calls.
- **For you freshness** (`e1f793a`). The user saw the same Home feed for days. Cause: a
  deterministic ranking with no memory of what it had shown, little new watching, and related
  lists cached for 3 days.
  - Videos in the first 12 on earlier days and not watched sink (0.4 per day, up to 4 days).
  - A shuffle that changes once a day and holds within the day.
  - Related lists refresh daily.
  - On the phone, a pull to refresh gave a new list.
- **Not done:**
  - The Assistant was not tried on the phone: the phone was in use.
  - The search bar scrolls with the results. YouTube pins it.
  - Opening Search again while a search is on the back stack shows that search: one screen
    instance per params, as for every definition screen.

## P7 — durability, memory, adaptation (2026-11-18, on `phase6-with-flow`)

Build state: `./gradlew spotlessCheck test assembleDebug` **passes** (565 tests, 0 failures, 1 skipped).

- **Resumable Assistant** (`e9bea21`): the session (visible entries, the model's conversation,
  pending patches as JSON, pending data actions) is saved to `filesDir/assistant_session.json`
  after each change, through a temp file and a rename. On restart, pending cards can still be
  applied (validated against the head at that moment). A request cut off mid-answer is reported,
  not re-sent.
- **Memory notes** (`8dc3bc8`): `remember`/`forget` tools, at most 30 notes of 200 characters,
  kept in `assistant_memory.json` and put into the system prompt. Each saved note shows in the chat
  with Forget; the sheet's Memory dialog lists and deletes them.
- **noteField** (`b600147`): a VideoList prop on collection lists. Each card shows an editable note
  saved through `item.setField`.
- **Usage suggestions** (D9): Settings › Suggestions, **off by default**.
  - While it is on, `FileUsageStore` keeps `usage_log.json` on the phone: the days each
    data-bound section was shown (one entry per day), taps on its items, and search texts. Entries
    older than 28 days are dropped. Turning it off deletes the file. Nothing is sent anywhere.
  - Recording hooks: `ScreenController` records the selected tab's sections once per open or tab
    switch, plus item taps and menu actions. `SearchViewModel` records submitted searches.
  - `UsageSuggestions.compute` (runtime/definition) proposes at most 3 changes. Each is a patch
    that must validate:
    - a section shown on at least 5 of the last 14 days but never tapped → remove it;
    - a search made 3 or more times on at least 2 days → add a Home shelf for it.
  - Each card shows its reason with **Apply** (one undoable Manual version) and **Not now**, which
    hides that card for 30 days.
  - The exit test (`UsageSuggestionsTest`) simulates a week of use. It checks that exactly one
    removal is suggested and that nothing changes until the patch is applied.
- Not done: the "channels always skipped" signal. The app does not yet record which channels'
  videos are scrolled past, so there is nothing to base it on.
- A long-lived screen records its sections once per open. If Home stays open across midnight,
  the new day is counted only after the next open or tab switch.

## Housekeeping and YouTube parity (2026-11-18, on `phase6-with-flow`)

Build state: `./gradlew spotlessCheck test assembleDebug` **passes** (550 tests, 0 failures, 1
skipped).

- **Formatter (b7d3a2b).** ktlint's `function-signature` and `class-signature` rules are off (they
  joined wrapped signatures and left `,)`); the phase 6 files are formatted and `spotlessCheck`
  passes.
- **Downloads (5e541fa).** The fresh-link lookup moved from `createDownloader` (the download
  manager's one thread, up to 30 s) into `Downloader.download` on the download's own worker; cancel
  during the lookup still stops it. Not unit-testable on the JVM (`DownloadRequest` needs Android).
- **Parity (8c9ec93).** Search and channel videos have the ⋮ menu (Play next, Add to queue, Add to
  collection). Up next: drag handle to reorder, swipe to remove, "Move to top"; `queue.move`
  catalog action. History rows carry `watchedAt` and video lists take `groupByDate` (on in the
  stock Library History). Settings offers two undoable upgrades when they apply: "Group history by
  day" and "Remove unused demo screens" (Tutorials / Learning tracks, only when no tab or kept
  screen reaches them).

Phone (vivo I2401, build 8c9ec93, 2026-11-18):
- Search result ⋮ shows Play next / Add to queue / Add to collection; Add to queue with nothing
  playing opened the video.
- Up next: dragging the first item below the second reordered it; a swipe removed one
  ("Up next · 1 video").
- Download of "Kotlin in 100 Seconds" from the player settings sheet: foreground notification at
  11 % (no crash), force-stop mid-transfer, relaunch, both tracks completed (itag 137 AVC 1080p +
  251 Opus) in `no_backup/downloads`; listed on the Downloads screen; removed afterwards.
- Settings shows both new offers on the phone's saved layout; **not applied** (the user decides).
- Not checked on the phone: offline playback in airplane mode (it would cut wireless ADB), the
  model profile list and probe (needs a key entered on the phone), date headings (need the offer
  applied).
- Test watches added to the phone's history: "Kotlin Coroutines: Full 4-Hour Course" (Kotlin by
  JetBrains) and "Kotlin in 100 Seconds" (Fireship). Media volume was muted during the session and
  restored to 9; stay-awake restored; screen timeout left at 600000 ms.

## P6 live eval on NVIDIA NIM (2026-11-18, on `phase6-with-flow`)

Build state: `./gradlew test assembleDebug` **passes**. `spotlessCheck` fails on phase 6 files
written before the formatter existed (it ratchets from `master`); not reformatted yet.

- **Provider.** Groq's free keys were out of daily tokens, so the eval ran on NVIDIA NIM
  (`https://integrate.api.nvidia.com/v1`, key `NVIDIA_API_KEY` in `.env`). The main model
  `openai/gpt-oss-120b` is **end-of-life there** (HTTP 410 since 2026-09-03; the docs page still
  lists it). Of the key's chat models, Mistral Large 4, MiniMax M3.1 Flash and Nemotron 3.5
  Lightning made a correct tool call; Kimi K3.1 and GLM 5.3 timed out, Nemotron 3 Ultra asked
  instead of calling the tool.
- **Context budget (456e879).** The Groq workaround (two kept reads, ~3k tokens) applied to every
  provider, so workflows and new screens lost the schemas they had read and ran out of steps
  re-reading them. The agent now keeps 8 reads / ~20k tokens and falls back to the tight budget
  only after a 413 or a context-length 400, retrying the step. A 10-case sample of the hard cases
  went from 5/10 to 10/10 on Mistral and 5/10 to 9/10 on Nemotron.
- **Suite: 69 cases** (22 / 26 / 21). Six new Demo 2 cases for the flow-inspired actions (sleep
  timer, sleep at end of video, audio only, skip sponsors, pause history, download the current
  video). "impossible: downloads" became "impossible: download folder". "typed collection" now asks
  for "Go basics": the canned rows already hold a "Rust basics" course and Mistral rightly said so.

| Model (NVIDIA NIM) | Result | Notes |
|---|---|---|
| `mistralai/mistral-large-4-1t-a52b`, full suite | **63/69 (91 %)** | Demo 1 21/22, Demo 2 24/26, Demo 3 18/21. 4 failures were provider read timeouts (> 90 s), 1 the case bug above, 1 genuine (it offered "play the related video" instead of saying queueing it is impossible). Recheck of 5: `true black` and `typed collection` pass; `message on subscribe` asked about a limitation instead of proposing; 2 timed out again. |
| `nvidia/nemotron-3.5-lightning-30b-a3b`, full suite | 51/69 (74 %) | Fast (~20 s a case) but runs out of steps on custom screens and workflows (Demo 2 15/26). |

The user does not fix a "main model": cloud models are stand-ins that keep changing, and the
long-term goal is a small model on the phone. Read the scores as a benchmark of the tooling: a
strong cloud model clears 90 % (one full run), a small fast one does not yet. Caveats: `gpt-oss-120b` is gone on NVIDIA;
Mistral on NVIDIA's free endpoint is slow (2739 s for 69 cases, ~40 s a case) and sometimes exceeds
the 90 s read timeout, which a phone user would see as "could not be reached".

Still open for the P6 exit: a **local model profile** (the user picks model and machine), and the
profile UI and probe on the phone.

## P6 finish (2026-11-18, on `phase6-finish`)

Build state: `./gradlew test assembleDebug` **passes**. `lint` reports six `@UnstableApi` errors in
`feature/video/FloatingMiniPlayer.kt` (lines 178–180); that file is untouched here and no lint
finding is in `agent`, `app/assistant` or the new files.

- **Request suite: 63 cases**, split by demo family: 22 layout/theme, 20 custom screens/data/
  collections, 21 workflows. Eleven are ambiguous or impossible requests. `EvalSuiteTest` guards
  the shape: at least 60 cases, 18–26 per family, unique names, every start definition valid, and no
  change case that already passes on its start definition.
- **The scripted stand-in no longer pretends.** `EvalCase.scripted` is false for the 38 cases the
  keyword model has no rule for (screens, data sources, workflows); `ScriptedEvalTest` runs the 25
  it can answer plus one scripted-only case, and a real model runs all 63.
- **Prompt and tool hints.** The system prompt now carries the workflow shape (events, conditions,
  action refs), the core action catalog (`queue.*`, `recommendations.*`, …), screen-vs-node shapes
  (`add_screen` vs `insert`, every node needs `"type"`), the item-action node shape and the
  compact-list convention. `PatchCodec` names a missing node `"type"`, a child's path, `insert`
  under `"screens"` and a screen without a root instead of the serialiser's class-discriminator
  text. `get_definition` has a `screens` scope, `schema:DataSource` resolves to `Query`, and the
  scope errors point at `get_definition(navigation)` / `get_capabilities(patch)`.
- **Provider profiles.** `ModelProfileStore` keeps a JSON list (id, name, endpoint, model, a sealed
  key per profile, last probe result) and an active id; null means the scripted model. Adding a
  profile makes it active; selecting or adding one starts a new conversation. The single pre-list
  profile is migrated once. The Model dialog lists profiles, allows add/edit/delete with an explicit
  key removal, and shows the probe result.
- **Capability probe.** `CapabilityProbe` sends a tool call that must carry a valid argument, asks
  for strict JSON, then a 1k/3k/6k prompt ladder; the context figure is a lower bound and a rate
  limit stops the ladder with a note. It runs on add and on re-check, and is injected through
  `CapabilityProber` so tests never touch the network.
- **Plain HTTP for a local endpoint.** The manifest allows cleartext because Ollama/LM Studio on the
  LAN normally use `http://`; the form warns that a key sent that way is readable on the network.
  No other endpoint is affected, and nothing is sent until the user asks the Assistant.
- **Eval runner.** Two keys run as two workers (one budget each, default 6,000 tokens/min), results
  keep case order, and `runParallel` is covered by the scripted test. `MORPHIX_EVAL_TPM` is now the
  budget of each worker, not the whole run.

Live eval (main model `openai/gpt-oss-120b`, 2026-11-18):

| Run | Result | Notes |
|---|---|---|
| Full suite, first run (two workers, 6,000 tokens/min each) | **41/63 (65 %)** | Demo 1 22/22, Demo 2 10/20, Demo 3 9/21. **8 genuine model failures** (6 screen/node shapes, 2 questions), 13 provider 429s and 1 request-too-large 413. |
| Fixed suite, clean reruns | **not completed** | Both Groq keys hit the free tier's **200,000 tokens/day** (the 429 body names TPD; one key was at 199,631/200,000). Every later request 429s. |
| Targeted recheck of the 12 affected cases | **1/12** | `show shorts again` passed after the prompt fix; the other 11 never ran because the daily budget was spent. |

The 8 genuine failures were: six Demo 2 screen/data-source requests where the model built nodes
without `"type"` (it read schemas until the 8-step cap) and two questions it should not have asked
(now the requests name the value). A later run also produced one reply that described a patch in
prose instead of calling `propose_changes`; the prompt now forbids that. All of them are addressed in the prompt/tool hints, `PatchCodec` error text and case
wording (see the section above). The fixes are covered by unit tests and the scripted suite; they
have **not** been measured on the real model.

P6's exit criterion (**≥90 % on the main model**) is therefore **not demonstrated**. It needs a
rerun when the daily budget frees (a key's oldest usage ages out) or a paid tier; a local profile
would avoid the quota but the user deferred it. The per-case report is `docs/p6-live-eval.txt`.

Two related fixes came out of the run: a change must be a `propose_changes` call, not patch JSON in
a reply; and the agent drops older kept reads when a request would exceed the provider's
8,000-tokens/minute ceiling (which returns HTTP 413), while the full conversation stays for the UI.
429/413 errors now quote the provider's TPM/TPD wording.


Device verification (headless `medium_phone_api35`):
- Installed the build over the previous install; the Assistant sheet shows the migrated profile
  (`openai/gpt-oss-120b via api.groq.com`), and the Model dialog lists it with Check/Edit, Add a
  model, the scripted option and the privacy text. Adding a second profile and saving it works.
- **The probe failed on the emulator because cleartext was blocked** (147 ms, "did not call the
  check tool") before `usesCleartextTraffic` was added; the fix is in this branch but the probe has
  not been re-run on a device yet.
- The emulator process died under load before the delete/select checks were finished. The vivo phone
  was offline on Tailscale (last seen 4 h earlier), so nothing here is verified on the phone.

Known limits:
- **No local model profile.** The user deferred it. P6's exit criterion (one cloud and one local
  profile) is therefore **not met**; the profile list, keystore handling, probe and the documented
  local-endpoint path are in place for when a model/machine is chosen.
- The full live score and the recheck are in the table above. Rate-limited cases are runner
  failures, not model failures, and are marked as such.
- `lint` was already failing on the player's `@UnstableApi` use before this work; the brief's gate
  is `test assembleDebug`, which passes.
- The phone was not reachable, so none of the profile UI or the local HTTP path has been seen on the
  real device.
- Conversations are still in memory (P7); one `propose_changes`/`perform_actions` call ends a turn;
  confirmed data actions are not covered by Undo.

## Flow-inspired branch (2026-11-18, on `flow-inspired`)

Build state: `./gradlew spotlessCheck test assembleDebug` **passes**: 516 tests, 0 failures, 1
skipped. Checked on the API 35 emulator only; the vivo was not connected.

What the branch adds, in slices:

- **Playback reliability**: named `PlaybackFailure`, capped recovery (3 × 1.5 s), a 256 MB shared
  stream cache keyed by video id + itag, an in-flight extraction coalescer, and a 40-entry failure log
  with Copy log.
- **Player**: persisted queue, chapter label and previous-chapter long-press, countdown/end-of-video/
  close-app sleep, audio-only mode, a Playback settings page, picture-in-picture switch plus back-10 s
  and play/pause window actions.
- **For you and privacy**: "Why this" reasons, pause history/learning, hidden videos and channels with
  Show again, confirmed Reset For you, history search as a definition-driven `SearchBar`, a definition
  "Your taste" tab, per-channel refresh TTLs, and undoable layout upgrades for existing definitions.
- **Downloads and integrations**: Media3 downloads with a foreground service, a permanent
  non-evicting cache, offline playback, a Downloads screen, read-only SponsorBlock skipping, opt-in
  DeArrow titles, and `scripts/device-test.sh`.
- **Engineering**: Spotless/ktlint with a ratchet and a CI workflow.

Review fixes (2026-11-18, all on `flow-inspired`, not merged):

- Downloads now live in `noBackupFilesDir/downloads` (permanent, not backed up), with a one-time move
  from the old cache folder.
- Progress is polled from the download index every 500 ms while a transfer runs; Media3's callback is
  not a byte stream. The screen moved from "Downloading 0%" to "Downloading 84%" on the emulator.
- Each attempt resolves a fresh stream URL for the saved itag, so an interrupted download does not
  resume against an expired YouTube signature. A unit test covers the resolver and its shared cache.
- Saved quality is capped at 1080p and checked against `MediaCodecList`; a split video+audio pair
  wins over a lower-resolution muxed file. The emulator picked AVC 1080p (itag 137) + Opus (251).
- Fixed a real API 35 crash: the progress notification was given the notification id where Media3
  expects the small-icon resource, so Android killed the download service. It uses a framework
  download icon now.
- Trailing commas are left alone: the ktlint trailing-comma rules are disabled in `.editorconfig`
  and in the Spotless override (Spotless does not apply the per-rule disable from `.editorconfig`).
- Assistant `perform_actions` now proposes sleep, audio-only, download, and allowlisted setting
  actions alongside collection changes; they run through the same confirmation path.
- Comments load in parallel with stream extraction; DeArrow uses the anonymised id prefix and is a
  display overlay, so history keeps the real title; the 30-minute feed pass waits one interval before
  its first run. PiP stays on by default because `master` already auto-entered it.

Emulator check: a 1080p download completed (81 MB), survived a force-stop and an APK reinstall,
moved the progress bar, and played with airplane mode on while comments failed separately. The
notification channel and icon were checked. Not replayed on the phone.

Known limits: no WorkManager scheduler, no storage cap/SAF management, progressive streams only, the
saved quality is the best playable up to 1080p rather than the selected adaptive one, and a queued
download whose itag disappears fails. Local media and a baseline profile are deferred.

The design notes, evidence and per-item limits are in `docs/flow-inspiration.md` and
`docs/flow-claude-review.md`.

## For you as the main feed (2026-11-17, on `phase6-agent`)

Build state: `./gradlew test assembleDebug` **passes**. Checked on the API 35 emulator only; the
phone was not reachable (ADB over Tailscale needs wireless-debugging pairing), so none of this has
been seen on the vivo yet.

- **Stock Home** is now Continue watching + a paginated For you. Latest and Trending sections were
  removed from Home (Latest lives on Subscriptions).
- **Ranking** (`core/kernel` `ForYouRanker`, `ForYouFeed`). Seeds are weighted by engagement and
  recency (14-day half-life), Shorts count less, at most 3 per channel and 15 in all. Candidates
  are voted for by the seeds' related lists and scored on channel affinity, subscriptions,
  freshness, popularity and topic match. Uploads from subscriptions and often-watched channels are
  mixed in; trending only when it matches an interest or a watched channel. The mix limits channel
  repeats and how much one seed or topic can take.
- **Signals stored** (Room v6, `related_cache`): related list, YouTube category and tags per
  watched video, cached for 3 days.
- **AI interest names** with the Assistant's model (Groq). Watch titles, channel names, category
  and tags are sent to it; turn off with Settings → For you → "Name my interests with AI".
- **Feedback** (Room v6, `recommendation_feedback`): "Not interested" and "Don't recommend channel"
  in the card menu, each with an **Undo** snackbar. Settings → For you lists interests (remove /
  restore) and hidden videos and channels.
- **Pull to refresh** rebuilds For you; inputs stay cached inside `ForYouFeed`.
- **Clear watch history** also clears the stored signals and the interest list.
- **Home upgrade for existing layouts.** Settings → For you shows "Make For you Home's main feed"
  when the stored Home is the old one. Apply removes Latest/Trending, puts the stock For you where
  the old one was (or after Continue watching) and is a normal, undoable version
  (`HomeUpgrades.forYouMainFeed`).

To do on the phone: pair ADB, install, then Settings → For you → Apply (not Reset, which would drop
the rest of the layout). Check that the Assistant model is set so interests get names.

Known limits:
- The first For you build after install fetches up to 15 streams (bounded at 25 s); until then the
  section waits.
- Trending is YouTube's default kiosk; it is used only as a filtered source.

### Playback queue (2026-11-17)

- "Play next" and "Add to queue" on every video card menu of definition screens, and on the video
  screen's related videos. With nothing playing, the video opens instead. A snackbar confirms
  with Undo.
- The video screen shows "Up next · N videos" above the related list (tap to play, menu to
  remove, Clear). The player's Next button plays the queue first.
- When a video ends, the first queued video plays, even with "Autoplay next" off; the autoplay
  workflows step aside for that completion (`the queue plays next`).
- Catalog actions `queue.playNext`, `queue.add`, `queue.remove`, `queue.clear`, `queue.skip`, so
  the definition and the Assistant can use them. The queue lives in memory (`media`
  `PlaybackQueue`) and is lost when the app process ends.
- Fixed: snackbars with an Undo button stayed up until tapped (Material's default for an action);
  they now last the long duration, and a new message replaces the old one.
- Emulator: queue from For you and from related, order of Play next vs Add, Next button, and the
  automatic advance at the end of a video were checked.

Phone check (vivo I2401, 2026-11-17): installed over the old build; the Room 5 → 6 upgrade kept
the data. Settings → For you → Apply upgraded the stored Home (offer gone afterwards). Interests
named by the model from real history (Tech Reviews, Music Videos, Vlogging, AI Development). Not
interested + Undo, the five-entry card menu, Play next with nothing playing, Up next order, the
Next button, the automatic advance at the end of a video and the floating mini player all worked.
Fixed after the check: Back to an earlier video page left the player on the later video; the page
now resumes its own video.

For you, less off-topic (after the phone check): YouTube's related lists drift after the first
few entries (a Spanish vlog brought news clips, a kids' cartoon and Indian comedy). Past the
first two entries an item now needs a tie: a word shared with the seed's title or tags, the
seed's channel or one the user watches or follows, the interest words, or a second seed listing
it. A seed whose topic no other seed shares votes at half strength. Replayed on the phone's own
data: the pool went from 200 to 115 and those items left the top 40.

Resume at the exact spot (2026-11-17). Found on the phone: a video always started from 0:00,
because the start position was sent as a separate seek right after the media item, and the
session (which sets items asynchronously) dropped it. The position now travels with the item.
Also fixed: the saved position only ever moved forward (going back was lost); switching videos or
closing the player lost up to 5 s (the controller now reports the exact spot when a video is
replaced or stopped, and progress is saved every 2 s while playing); a video watched to its last
10 s reopened at the end and ended at once (it starts over); and a link's own start time lost to
history. Phone: close and reopen resumed at the saved point. The related-video switch was cut
short by the phone disconnecting; it is covered by a kernel test.

Instant For you at start (2026-11-17). The last For you list is kept on the device (settings
row `for_you_last_feed`, cleared with the related cache) and shown at once, minus what was
watched or dismissed since; the new one is built in the background. A result that arrives in the
background (`QueryState.Data.held`) does not replace the list: when it has videos near its top
the list does not have, a "New videos" pill with their channel avatars appears; tapping it puts
them first and scrolls up. Pull-to-refresh and "Not interested" apply at once. Phone: first For
you card 19.1 s after a cold start before, 2.9 s now; the pill appeared after the rebuild and
tapping it brought its two videos to the top.

Queue limits: search results and channel pages have no queue menu yet; the Up next list is part
of the video screen's Related section, so a layout that hides Related hides it too; no reordering.

## YouTube look, round 1 (2026-11-16, on `phase6-agent`, uncommitted)

Goal: the stock default should look and feel close to the YouTube app. Seen on the emulator only.

- **`feed` card style.** Square thumbnail edge to edge, avatar, title and one grey line of
  channel, views and age. Stock Home lists and the video screen's related list use it.
- **`contrast` colour style.** Plain grey surfaces, white or black controls, and the seed colour
  used unchanged as an accent (`ThemeTokens.accent`: watch progress, seek bar, selected tab).
  `stockTheme()` is contrast with a red seed and follows the system light or dark setting. It is
  written into the default definition, not into `ThemeSpec` defaults, so stored definitions keep
  their meaning.
- **Shell.** Top bar: accent play mark and bold title on a tab's first screen, then Search,
  Assistant and the menu; the Refresh button is gone (pull to refresh). Bottom bar is our own
  (`ShellBottomBar`): no pill, filled icon when selected, short when labels are off.
- **Stock tabs** are Home, Subscriptions (new `subscriptions` screen: avatar strip and the feed)
  and Library, icons only. Search moved to the top bar.
- **Tab rows** are left-packed text with an accent underline; the selected tab's own section
  header is no longer repeated under the row.
- Round 2 (emulator-checked): the video screen info block follows the YouTube watch page: a
  one-line bold title, a "channel  likes  views  age  more" line, avatar + Subscribe pill +
  icon-only Share, Save and a More menu (Copy link, Open in YouTube). There is no like button,
  because there is no account. With both Info and Description sections shown, the description opens
  in a sheet from "more" (or the chapter pill); without Info it stays inline. Player: a time pill,
  a chapter pill (extractor chapters, else ones parsed from the description), gaps in the seek bar at
  chapter starts, an accent knob; the 10 s buttons show only in fullscreen (double tap still seeks).
  Search and pushed definition screens have a back arrow.
- Wide screens: a full-width feed list (cardStyle feed, layout list) splits into 2 columns from
  600 dp and 3 from 840 dp (a phone in landscape), with rounded thumbnails and text aligned to
  them, as YouTube does; portrait is unchanged. Done at render time (`inFeedColumns`), so the
  definition is not touched. Emulator-checked in both orientations.
- Cards and player (emulator-checked): the feed meta line reads "Channel  ▷ 115K  6 months ago" (each
  part kept on one line); a live stream reads "601.6K watching" and its avatar gets an accent ring
  with a LIVE label. Double tap seeks ±10 s, fullscreen goes landscape with the pills and 10 s
  buttons, Back leaves it. Picture-in-picture used to show the whole video screen in the small
  window; it now shows only the video, without controls, and returns to the normal screen.
- Home tabs (emulator-checked): the stock Home root is a tabs container, `home_root`, like the
  YouTube app's top row. The "Home" tab (`home_tab`) holds the old shelves with the same ids. Music,
  Live and Gaming are paginated `trending` feeds (`trending_music` etc.). The validator now allows
  one paginating list per tab. `ScreenController` observes only the selected tab's sources, so the
  other tabs load when first opened and stay warm. Demo patch "subscriptions first", the scripted
  model and evals move sections inside `home_tab`. Live evals on `openai/gpt-oss-120b`: 4/4 for
  the Home cases (subscriptions first, continue watching first, compact, large). Subs stays in the
  bottom bar rather than repeating it as a tab. Music chart rows carry no channel avatar or view
  count, so those cards show a grey avatar placeholder and no views.

## Assistant data actions (2026-11-16, on `phase6-agent`)

Build state: `./gradlew test assembleDebug` **passes**. Seen on the emulator, not yet on the phone.

- **`perform_actions` tool.** The assistant can create, rename and delete collections, add and
  remove videos and set an item field. The actions are checked and listed on a card; nothing runs
  until Confirm. A delete names what is lost. Undo does not cover these: they are data, not the
  definition.
- **Ids must be read, not invented.** A collection id has to come from the user's data or from a
  create in the same call; a video id has to come from a `preview_query` result in the same
  conversation. `preview_query` now returns each sample's id and title and takes a `sample` count
  (up to 25).
- **Collection rows keep their title.** A video added from search, trending or a channel was
  stored as a placeholder showing its bare id until it was watched. The kernel now remembers the
  metadata of the last 500 videos from remote results and stores it when one is added.
- **Evals.** Four collection cases (create; create from a search; add to an existing collection;
  unknown collection). Scripted: all pass. Live on `openai/gpt-oss-120b`: 4/4 for these four; the
  rest of the suite was not rerun.

Known limits:
- **Collections can be managed without the assistant.** A collection row's overflow menu has native
  Rename and Delete (`ManageCollectionDialog`; delete asks first and names the video count). The
  stock collection screen's video menu has "Remove from collection". That last one is an item
  action in the default definition, so an existing install gets it after "Reset to default".
- Checked on the emulator (scripted model): "Make a collection of rust tutorial videos" shows the
  card, Confirm creates it with 5 real search results and their metadata; rename, remove a video
  and delete all work from Library.
- One call to `propose_changes` or `perform_actions` ends the turn, so "add a Courses tab and put
  these videos in it" takes two requests.
- A confirmed list stops at the first rejected step; earlier steps stay done and the card says how
  far it got.

## Look-and-feel pass and schema v5 (2026-11-16, on `phase6-agent`)

Build state: `./gradlew test assembleDebug` **passes**. Checked on the API 35 emulator only; the
vivo phone was not connected, so nothing here has been seen on the real device yet.

- **Video screen.** Pinned player; description as a tinted card; comments as a teaser that opens a
  sheet; related videos as full-width cards directly below; one row of action pills.
- **Stock Home.** Continue watching (tile carousel), For you, Trending, Latest. A fresh install is
  no longer an empty page. History rows have "Remove from history" by default.
- **Trending fixed.** It was showing YouTube's "live" kiosk. It now mixes the gaming, music,
  trailer and podcast charts and takes a `category` parameter.
- **Schema v5.** Theme: `fontFamily`, `colorStyle`, `pureBlack`, `cardSurface`. Navigation:
  `labels` and ten more tab icons. VideoList: `tile` card and `showMenu`. Migration 4 → 5 leaves a
  stored definition unchanged.
- **Cards.** The three-dot menu sits beside the title instead of over it.
- **Shell.** Assistant button in the top bar; filled pill search fields; Library tab icon.
- **Agent.** Prompt and scripted model know the new theme keys; four new eval cases. Live run of
  just those four on `openai/gpt-oss-120b`: 3/4, then 4/4 after pointing the model at the theme for
  card outlines. The full suite was not rerun against the live model.
- **Debug.** Demo patch chips wrap, so all ten are visible; patch 10 is "Editorial look".

Emulator checks: 4 → 5 upgrade of an existing head kept its layout; Reset to default produced the
new Home with real For you and Trending rows; the video screen, comments sheet and related list;
patch 10 (serif, vibrant red, true black, outlined cards, labels on the selected tab only).

To do on the phone: the same checks, and "Reset to default" if you want the new stock Home (your
current layout is kept as it is by the upgrade).

Known limits:
- The old "Trending" section on the phone will now show the mixed charts instead of live streams.
- Only three font families; no bundled or downloadable fonts.
- Search, channel and settings are still native screens outside the definition.

## Post-P6 — making it a usable YouTube app (in progress)

Build state: `./gradlew lint test assembleDebug` **passes** (390 JVM tests, 0 failures, 1 skipped —
the opt-in live eval).

- **Player rebuilt** (`feature/video`): immersive video screen (bottom nav hidden), top gradient with
  back/title/channel/captions/settings, centre play and next, bottom gradient with time, a thin
  custom seek bar, ±10 s, picture-in-picture and fullscreen; one playback-settings dialog for speed,
  quality and captions; double-tap seek, drag-to-seek, brightness (window-local) and volume gestures;
  fullscreen rotates to landscape and hides the system bars; PiP is 16:9.
- Device (vivo I2401): controls, settings, fullscreen rotation, PiP, double-tap (+10 s), drag-seek
  (3:16 → 10:52) and the volume gesture were checked. The media volume was restored to 0 afterwards.
- **Library tab restored** through the assistant, so History, Subscriptions and Collections are
  reachable again.
- **Tutorials and Learn tabs removed** at the user's request. Their screens and data sources are still
  in the definition and can be cleaned up later.
- **Trending feed added.** A new remote `trending` source (YouTube's default kiosk) and a Trending
  section; applied to the phone with demo patches 10–12 (source/section, history action, move above
  Latest). Verified on the device with real rows. The default definition does not include it yet;
  it is a utility patch on this layout.
- **History actions.** The Library History list now has a per-row "Remove from history" item action
  (the existing `history.remove`, `item.id`), verified in the overflow menu without deleting a row.
- **For you.** A local `recommended` source (related videos of the last three watched, unwatched and
  de-duplicated, cached for ten minutes) and a top Home section. Verified on the phone with real
  personalised rows. It hides when there is no history.
- **Clear history asks first.** Settings' Clear watch history now confirms before clearing progress
  and completion; collections and subscriptions are untouched.
- **Video action row.** Share (system sheet), Save (add-to-collection sheet) and More (Open in
  YouTube / Copy link). Verified the share sheet, the menu and the collection sheet on the phone.
- **Chapters.** Timestamp-led description lines become clickable chips above the description
  (`ChaptersTest`); the row stays hidden when a description has fewer than two chapters.
- **Channel header** now shows the channel description under the name/subscriber count.
- **Tab icon fixed.** `AgentTools` now preserves existing tab icons when a navigation patch omits
  them, and the prompt names the icons. The Library tab uses the library icon again.

Known limits:
- Trending, For you and the history item action are **utility patches applied to this layout**, not
  the stock definition. A fresh install gets Continue watching + Latest; the patches are in Settings
  → Experience debug on a debug build (10–13).
- History is a flat compact list of up to 50 rows: no date grouping, search or "pause history".
- Chapters come only from timestamp-led description lines; the seek bar has no chapter markers and
  there is no playback queue, sleep timer or dedicated Shorts player yet.
- The default definition still has Tutorials/Learn screens and data sources on this phone; only the
  tabs were removed.

Next: a playback queue, then a native Shorts player or history date grouping.

## Phase 6 — agent (part A `f96a77c`, part B and eval fixes after it)

Build state: `./gradlew lint test assembleDebug` **passes** (383 JVM tests at the P6 checkpoint;
390 now, 1 skipped — the opt-in live eval).

### What was built

- **`agent` module** (pure Kotlin/JVM; `core/api` + `runtime/definition` only): `ChatModel`, five
  tools (`get_definition`, `get_capabilities`, `list_user_data`, `preview_query`,
  `propose_changes`), the loop with error feedback and an 8-step cap, `PatchDescriber`,
  `ScriptedChatModel` and the eval harness.
- **OpenAI-compatible client** over `HttpURLConnection` (no vendor SDK): base URL or full
  `/chat/completions`, comma-separated keys rotated on 401/429, `Retry-After` honoured. A provider
  that rejects the model's own tool call (HTTP 400) becomes `InvalidToolCallException`, which the
  loop feeds back with the exact tool list.
- **Smaller tool results.** `get_capabilities(patch)` lists ops and schema names;
  `components` is a one-line index; `schema:<Name>` returns one schema. Tool arguments are no longer
  marked required (the provider validated them too strictly). The prompt carries the common ops and
  the product conventions the schema cannot express.
- **Context policy.** The model sees the last two successful read results in full; older ones are
  replaced with a short note. Rejected-proposal errors are always kept.
- **App profile.** The Assistant's **Model** dialog stores endpoint and model, seals the key with an
  AES-GCM key in the Android Keystore, excludes the preferences file from backup/transfer, and falls
  back to the scripted model when unset. One profile for now.
- **Live eval.** Opt-in `MORPHIX_LIVE_EVAL=1`, default definition, empty fake core, wording not
  judged. It paces requests to ~6,000 tokens/minute, reports the provider's `prompt_tokens`, retries
  a 429 at most twice, and writes `agent/build/live-eval.txt` plus progress to
  `agent/build/live-eval-progress.txt`.

### Live eval scores (23 shared cases)

| Profile | Result | Notes |
|---|---|---|
| `qwen/qwen3.8-27b`, before the client/tool fixes | 5/23 | provider rejected invented tool names and missing arguments |
| `qwen/qwen3.8-27b`, after them | 17/23 | remaining failures were one 429, two wrong readings, two loops, one ambiguity |
| `openai/gpt-oss-120b`, full run | **21/23 (91 %)** | the two failures were a question treated as a change request and "rounded corners" mapped to medium |
| same two cases after the final prompt fix | 2/2 | the suite is expected to be 23/23; the full run was not repeated to save provider tokens |

The full per-case lines are in `docs/p6-live-eval.txt` (the run also writes `agent/build/live-eval.txt`);
the two failures at 21/23 were `shorts, ambiguous` and `dark teal rounded`.

### Device verification (vivo I2401, Android 16 / API 36)

- Installed the current build and set the profile to `openai/gpt-oss-120b` on `api.groq.com`.
- **Change card**: "I want bigger cards" asked which lists (the layout has several), then proposed
  "Make video cards large on the Home screen" with `continue_list` and `latest_list`. Apply created
  head `29b44829`, source `agent`, summary in the version row.
- **Undo** from the shell menu restored head `4a6fcd30`; the cards returned to their previous size.
- **Ambiguous**: "change the theme" asked which mode (dark, light, system) and proposed nothing.
- **Impossible**: "let me download videos for offline" explained that Morphix has no offline
  downloads, offered a collection as the closest thing, and proposed nothing.
- Screen timeout was put back to 30,000 ms; "Autoplay next" is off and was not changed.

### Known limits

- One provider profile, entered by hand; no profile list and no capability probe. Only a cloud
  OpenAI-compatible endpoint has been measured, not a local model.
- The suite has 23 cases, not the plan's ~60. It covers Demo 1 well, Demo 2 partly and Demo 3 only
  through a patch target.
- `perform_actions` was added later (see the top section); Demo 2 and Demo 3 by natural language
  need two requests, one for the definition and one for the data.
- The provider tier is ~7,000 input tokens/minute. Bursts still get 429; the app waits for
  `Retry-After` and retries twice, then reports the limit. A long eval therefore takes ~20 minutes.
- Conversations are in memory (survive closing the sheet, not the process); persisted conversations
  are P7.

The Phase 5 record follows.

## Status

Phase 5 (workflows, run log and Demo 3) is implemented and **awaiting review before P6**. The definition now describes behaviour: workflows trigger on core events,
evaluate fixed conditions over the user's collections, fields, history and settings, and run core
actions. Autoplay-next is the default workflow, not kernel code. Every attempt is logged in Room and
shown in a native Workflow runs screen.

Build state: `./gradlew lint test assembleDebug` **passes** (356 JVM tests, 0 failures, after the review fixes).

## What was built

### `core/api` and `core/model`

- `AppEvent.PlaybackCompleted` carries optional `collectionId` and `collectionType`, filled by the
  kernel from the first collection containing the completed video; the event catalog lists both as
  optional.
- `CollectionRepository.firstForVideo` and a matching DAO join return that collection.
- The kernel's `maybeAutoplay` and its related-video playback are gone. The `autoplayNext`
  preference remains and is read by the default workflow.

### `runtime/definition` — schema v3

- `SCHEMA_VERSION = 3`, `Experience.workflows`.
- `Workflow {id, name, enabled, trigger, conditions, actions}`; conditions are
  `inCollectionOfType`, `inCollection`, `fieldEquals`, `watchStateIs`, `settingEnabled`.
- Validation: ids/names/limits, event names, declared collection types, known setting keys,
  single-type field checks, action args, `event.*` refs against the trigger payload, and a
  `workflow_self_trigger` rule. New codes: `unknown_event`, `unknown_setting`,
  `workflow_self_trigger`, `invalid_workflow`.
- Ops `upsert_workflow`, `remove_workflow`.
- Migration 2→3 adds the default autoplay workflow (an author workflow with the same id wins).
- The default definition contains the autoplay workflow: on completion, when `autoplayNext` is on,
  mark completed and play the next item in the collection; a missing collection skips.
- JSON Schema and canonical encoding cover workflows; `docs/experience-schema.md` has schema v3 and
  every demo patch, checked by `DocsSyncTest`.
- Demo 3 patch “Continue the learning track”.

### `runtime/engine`

- `ActionResolver` accepts `event.*` refs.
- `WorkflowRuntime`, app-scoped: one event at a time, latest definition at event time, conditions
  over core queries/settings, ordered actions, depth ≤3, no self re-trigger in a chain, one run per
  workflow per second, and run records for `ran`/`skipped`/`failed`/`blocked`.
- Missing optional event fields skip a run instead of failing it.
- `WorkflowRunStore` port.
- Tests cover every condition, refs, rejection, depth, self-trigger, rate limit, settings, the
  default workflow and the missing-collection skip.

### `data/local` — Room v5

- `workflow_runs` table and DAO; the store keeps the newest 200.
- `MIGRATION_4_5` creates the table; schema v5 is exported and the migration test applies it.

### App

- `WorkflowRuntime` is started at application scope in `MorphixApplication`, so it runs during
  background playback.
- Settings → Workflows → Workflow runs opens the native log viewer (newest first, clear).
- Add-to-collection can choose a declared collection type for a new collection.
- Settings’ autoplay subtitle now describes collection autoplay.

## Device verification (vivo I2401, Android 16 / API 36)

- **2→3 upgrade of the real head.** The stored schema-2 head (`9d352b02…`, Demo 1 + Demo 2 + slim
  video screen, speed 1.5) loaded as `Upgraded(fromVersion=2, previousId=9d352b02…,
  versionId=05f5c437…)`. The new head is schema 3, source `default`, summary "Upgrade to schema 3";
  it kept the Demo 2 tabs and screens, the slim video sections and speed, and added the default
  `autoplayNext` workflow. Room is v5 and `workflow_runs` exists.
- **Fresh install also seeds schema 3 / Room v5** (checked on an API 35 emulator); Workflow runs
  showed the empty state.
- **Demo 3 by hand.** Created a typed Course collection "Rust Fundamentals" through Add to
  collection (type picker), added two videos, and applied patch 9. The patch removed
  `autoplayNext` and installed `track-autoplay`.
- **Completion, progress and next video.** Both track videos got `completedAt`; the track shows
  "2 items · 2 watched"; finishing the first started the second with the screen asleep
  (`mWakefulness=Asleep` while playback continued). Workflow runs showed three `ran` entries for
  `track-autoplay`, e.g. `videoId=vLAegkGGWrM, collectionId=89279405…; 2 actions`, depth 0.
- **P4 still works.** Demo 2's Learn screen opened the Course track through the `collectionId`
  param, progress updated, and the slim video screen still showed only player/info/description.

## Review fixes after P5 (schema v4)

- `playRelated` action, `notInAnyCollection` condition and the `autoplayRelated` default workflow
  restore related-video autoplay for videos outside every collection; migration 3 → 4 adds it.
- `nextVideoId` no longer wraps around; `playNextInCollection` and `playRelated` reject with
  `no_next` when there is nothing to play, and the runtime logs that as a skipped run.
- The workflow loop guard keeps one expectation per event name and is not reset by unrelated
  events; `workflow_cycle` is a validation warning for workflows that can trigger each other.
- Exceptions inside a workflow run are logged as `failed`.
- Run on the device on 2026-11-15: the 3 → 4 upgrade of the real head, a track stopping after its
  last video, and related autoplay. Details in `docs/phase5-report.md`.

## Known limits

- Workflow cause is not carried by core events; a chain is tracked by the event names a run's
  actions can emit plus a five-second window. A user action that emits one of those names inside the
  window is treated as part of the chain and may be logged `blocked`.
- If a video is in several collections, the completion event names the first by position; membership
  conditions still check all collections.
- Workflows cannot be authored in the UI (patches only, until P6).
- `event.percent` and other non-string fields cannot be passed to an action parameter that is not a
  string; the workflow must compute with literals or use a string parameter.

## Next

Stop for review. P6 adds the agent, tools and natural-language editing over this definition and
workflow surface.
