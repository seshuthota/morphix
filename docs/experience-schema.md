# Experience Definition — schema reference (schema v6)

The Experience Definition is the JSON document that describes Morphix's UI: theme, bottom tabs,
content rules, collection types, named data sources, screens built from containers and components,
the native video screen's order and player defaults, and declarative workflows. The runtime
interprets it; nothing in it is code. This page covers **schema version 5**.

Sources of truth, in code (`runtime/definition`):

| What | Where |
|---|---|
| Model | `Experience.kt`, `QuerySpec.kt`, `Workflow.kt` |
| Components, props, defaults | `Registry.kt` (`ComponentRegistry`) |
| Validation rules and limits | `Validator.kt` (`Limits`), `Errors.kt` (`DefinitionErrorCodes`) |
| Patch ops | `Patch.kt` |
| Workflow run log port | `WorkflowRunStore.kt` |
| Migrations | `Codec.kt` (`ExperienceMigrations`) |
| Machine-readable JSON Schema | `JsonSchemaGenerator.experienceSchema()` / `.patchSchema()` |
| Default definition | `DefaultExperience.kt` |
| Demo patches | `DemoPatches.kt` |

`DocsSyncTest` fails if the default definition or any Demo 1, Demo 2 or Demo 3 patch below
stops matching the code.

## Canonical JSON

Definitions and patches are written **without values that equal their schema defaults**: no empty
`params`, filter arrays or `fieldEquals` maps, no default theme, no default `videoScreen`, no
empty `props`, no empty workflow lists. `schemaVersion` is always written. Decoding accepts both the canonical, minimal form and a
fully expanded one; defaults are filled in.

## Top level

| Field | Type | Notes |
|---|---|---|
| `schemaVersion` | int | `4`. Older versions are migrated on load; newer ones are rejected (`schema_too_new`). |
| `theme` | ThemeSpec | The single source of the app theme (Settings theme rows write `set_theme`). |
| `navigation` | `{tabs, startScreen}` | 1–12 tabs. At least one tab, and `startScreen` must be one of their screens. |
| `contentRules` | ContentRules | Merged into discovery sources only. |
| `collectionTypes` | CollectionType[] | Up to 20 typed collection definitions. |
| `dataSources` | map name → Query | Up to 30. Same shape as the P2 core query, except `params` values may be refs. |
| `screens` | Screen[] | Up to 20. Ids must not use the `native.` prefix. |
| `videoScreen` | VideoScreen | Section order/visibility and player defaults for the native video screen. |
| `workflows` | Workflow[] | Up to 20 declarative event → conditions → actions rules. |

### Theme

`mode` system \| light \| dark · `dynamicColor` bool · `seedColor` `#RRGGBB` (used when dynamic
colour is off or unavailable; Material HCT tonal palettes generate the scheme) · `density` compact
\| comfortable · `cornerRadius` none \| small \| medium \| large · `typeScale` small \| default \|
large.

Added in schema v5:

| Field | Values | Default | Effect |
|---|---|---|---|
| `fontFamily` | sans \| serif \| mono | sans | The typeface of every text. All three ship with Android. |
| `colorStyle` | tonal \| vibrant \| expressive \| neutral \| monochrome \| contrast | tonal | How the seed colour becomes a palette. Ignored while `dynamicColor` is on. Without a seed it restyles the stock purple. `contrast` is the video-app look: plain grey surfaces, white or black controls, and the seed colour (red when none is set) used unchanged for accents only. |
| `pureBlack` | bool | false | True black backgrounds while the theme is dark. |
| `cardSurface` | flat \| tonal \| outlined | flat | A tinted panel or an outline behind every video card, on definition and native screens. |

### Navigation

Tab: `id`, `screen` (definition screen id, `native.search` or `native.settings`; when the definition
has a `search` screen, `native.search` opens it, and `openChannel` opens a `channel` screen that
declares a `url` param), `label` (≤20
chars), `icon` home \| search \| library \| star \| favorite \| person \| list \| settings \|
trending \| subscriptions \| history \| explore \| bookmark \| school \| music \| game \| playlist \|
clock (the last ten are new in v5). `startScreen` must be one of the tabs' screens. `labels` always
\| selected \| never (v5, default always) decides what a tab shows in the row at the top:
its name, its icon with the name once it is open, or its icon alone;
`set_navigation` with only `labels` keeps the tabs.

`native.library` existed in schema v1 and is migrated to the default Library screen. Schema 2 and
3 definitions cannot use it (`unknown_native_screen`). Settings, Undo, Version history and Reset are
always reachable from the shell's overflow menu, so the definition does not have to keep a Library
tab.

The row holds the tabs in order, then the start screen's own inner tabs after its first, so that screen has no second
row. Other screens show their inner tabs as chips below it.

### Content rules

`hideShorts` bool · `blockedKeywords` (≤50, each ≤60 chars; whole words in a title, with their plural) · `blockedChannels` channel ids (≤100) ·
`hideAllCapsTitles` bool (titles where at least two words of four letters or more are all capitals, and
they are at least half of such words) · `minDurationSec` (optional, ≤86400). Applied to `feed`, `search`, `channelVideos` and `related`
queries, never to `history` or collections, and on discovery sources they win over a data source's
own filters. A video with an unknown duration fails `minDurationSec`.

### Collection types

`{id, name (≤60), fields: [{key, type, values?}]}`. Type ids and field keys are unique and match
`^[a-zA-Z][a-zA-Z0-9_-]{0,39}$`. `type` is `bool` \| `int` \| `text` \| `enum` \| `timestamp`.
`values` is required on an enum (1–30 unique values, each ≤60 chars) and illegal on any other type.

Validation ties types to uses: a `collections` query's literal `type` param and
`collection.create`'s `collectionType` must name a declared type. When exactly one type is
declared, `item.setField` keys must be its fields and enum values must match; with more than one
type the key is only checked for syntax, because the item's type is not statically known. Removing a
type never deletes collections or their fields (D6).

### Screen params

A screen may declare `params: [{name, required, default?}]` (≤10, unique, id syntax). Values are
passed by `navigate.params`. A data source param and an action arg accept
`{"ref": "screen.param.<name>"}`. A screen's data source that uses a param must be bound only on
screens that declare it. Only an optional param may have a `default` (≤200 characters); it fills the
param when the screen opens without a value, so the source binds from the start. A `SearchBar` or
`FilterChips` with `writes` may only name a defaulted optional param on its screen. `Text.text` is
literal, never a ref.

A bound source whose **required** catalog param resolves to blank text (the `search` source before
anything is typed) is **idle**: it is not observed, and every component bound to it renders nothing
(lists, `EmptyHint`, `ChannelHeader`); a section of idle lists hides.

### Screens and nodes

A screen is `{id, title, params?, root}`; `root` is a container. Nodes:

- **Container** `{"type":"container", id, kind, title?, columns?, children}`
  - `column` — children stacked; `row` — side by side, equal width; `grid` — `columns` 1–4;
    `section` — requires `title` (≤60), hides itself when every child is empty (or still loading);
    `tabs` — a tab row over 2–5 section children, **only legal as a screen root**. The section
    titles are the tab labels and the selected tab is screen state.
- **Component** `{"type":"component", id, component, props, data?, onItemClick?, itemActions?}`

Limits: 40 nodes per screen, depth ≤4, ids match `^[a-zA-Z][a-zA-Z0-9_-]{0,39}$` and are unique across the
whole definition.

### Components

All list props and defaults are also in the generated JSON Schema.

**VideoList** — needs `data` (a video data source).

| Prop | Type | Default |
|---|---|---|
| `layout` | list \| grid \| carousel | list |
| `columns` | 1–4 (grid only) | 2 |
| `cardStyle` | standard \| feed (square thumbnail edge to edge, avatar, title and one line of channel, views and age) \| compact \| large \| tile (v5: thumbnail above, no avatar; 220dp wide in a carousel) | standard |
| `showMenu` | bool (v5) — the three-dot menu beside the title | true |
| `groupByDate` | bool — day headings (Today, Yesterday, Monday, Nov 3) by watch time; history source only, list and grid layouts | false |
| `noteField` | key of a text item field (e.g. `note`): shown under each card and editable by the user via `item.setField`; collection source only | "" |
| `showDuration`, `showViews`, `showUploadDate`, `showChannelName`, `showChannelAvatar`, `showProgress` | bool | true |
| `titleMaxLines` | 1–3 | 2 |
| `thumbnailRatio` | 16:9 \| 4:3 \| 1:1 | 16:9 |
| `maxItems` | 1–50 (ignored when paginating) | 20 |
| `paginate` | bool — at most one per screen (one per tab on a tabs screen), only under column/section, not a carousel | false |
| `whenEmpty` | hide \| message | hide |
| `emptyMessage` | text ≤200 | "Nothing here yet." |
| `emptyAction` | `{label ≤40, action}` | absent |

The paginating list owns the screen's full-page loading, error and empty states. A warning
(`content_after_paginating_list`) is returned when content follows it. `onItemClick` defaults to
`openVideo` with `videoId = {"ref":"item.id"}`; refs: `item.id`, `item.url`, `item.title`,
`item.channelId`, `item.channelUrl`, `item.channelName`, and `item.collectionId` when the bound
source is `collection` or `collectionChannels`. A ref with no value on the row is left out when the action param is
optional, and makes the action fail when it is required.

**ChannelList** — needs `data` (channel rows).

| Prop | Type | Default |
|---|---|---|
| `layout` | list \| carousel | list |
| `showSubscriberCount` | bool | true |
| `paginate` | bool | false |
| `maxItems` | 1–50 | 20 |
| `whenEmpty` | hide \| message | hide |
| `emptyMessage` | text ≤200 | "Nothing here yet." |

Default tap opens the channel (`refs`: `item.id`, `item.channelId`, `item.url`, `item.channelUrl`,
`item.name`).

With `paginate`, a source that returns only channels (search with `kind: channels`) shows them all and
loads more at the end; among other rows `maxItems` still counts. Lists of different rows over one data
source may all set it: they load together.

**PlaylistList** — needs `data` (playlist rows: `search`, or `channelVideos` with `tab: playlists`).

| Prop | Type | Default |
|---|---|---|
| `showChannelName` | bool | true |
| `paginate` | bool, as for ChannelList | false |
| `maxItems` | 1–50 | 20 |
| `whenEmpty` | hide \| message | hide |
| `emptyMessage` | text ≤200 | "Nothing here yet." |

Default tap opens the playlist (`openPlaylist`). Refs: `item.id`, `item.url`, `item.title`,
`item.name`, `item.channelName`, `item.channelUrl`. The user's own lists are `CollectionList`.

**CollectionList** — needs `data` (collection rows).

| Prop | Type | Default |
|---|---|---|
| `layout` | list \| grid | list |
| `columns` | 1–4 (grid only) | 2 |
| `showProgress` | bool | true |
| `showCount` | bool | true |
| `maxItems` | 1–50 | 20 |
| `whenEmpty` | hide \| message | hide |
| `emptyMessage` | text ≤200 | "Nothing here yet." |

A tap runs `onItemClick`; by default it does nothing. Refs: `item.id`, `item.name`,
`item.collectionType`.

**CollectionProgress** — needs `data` (a `collection` source). Draws a bar or ring plus
"n of m watched"; nothing when the collection holds only moments or channels, or is empty. Props: `label` (≤60, default
"Watched"), `style` bar \| ring.

**Stat** — needs `data` (video, channel, collection or day rows). Shows the row count, capped at the
query's limit. Props: `label` (≤60), `icon` star \| play \| channel \| collection \| list, `measure`
count \| watchTime \| streak (default count; the last two only over `watchDays`).

**DayBars** — needs `data` (a `watchDays` source). One bar per day of the period, or per month when it
is longer than 62 days. Props: `label` (≤60).

**Button** — runs one action. Props: `label` (≤40, default "Continue"), `style` filled \| outlined
\| text, `action` (`{action, args}`, **required**).

**EmptyHint** — optional `data`. With data it shows only while that source has loaded and is empty
(not while it is idle); without data it always shows. Props: `title` (≤80), `message` (≤200), `action` (`{label ≤40, action}`, optional).

**SearchBar** — `placeholder` (≤60). By default submitting opens the search screen with the text.
`writes` names a defaulted optional screen param: typing writes the text there after a short pause
(and submitting writes at once), the screen's data sources rebind, and clearing the text restores
the default. The history source's `q` param is the first use. `writeOn` type (default) \| submit:
submit writes only on the keyboard's search key, for remote searches. `suggestions` (bool, default
false) lists recent searches under the field and YouTube's suggestions while typing. The field
starts with the param's current value. A submitted search (any bar without `writes`, or with
`writeOn: submit` or `suggestions`) is saved to recent searches and, when the user opted in, the
usage log.

**FilterChips** — a chip row writing a screen param. Props (both **required**): `writes` (a
defaulted optional param, as for SearchBar) and `options`: 2–8 `{label ≤20, value ≤40}` with
distinct values. The chip whose value equals the param is selected; tapping one rebinds the
screen's sources. `menu` (a name, ≤20) shows one chip that opens the options as a menu instead; its
first option means no choice. `showWhen` (`"kind=all|videos"`) hides the chips while another param of
the screen has a different value. Search uses three menus in a row for the `search` source's
`uploaded` (any \| today \| week \| month \| year), `length` (any \| short \| medium \| long) and
`order` (relevance \| views); YouTube applies them to videos only, so with one set `kind` all means videos.

**ChannelHeader** — requires `data` producing channel rows (the `channel` source); shows the first
row's banner, avatar, name, subscriber count and a Subscribe / Subscribed button (subscribe,
unsubscribe). The screen's top bar shows the channel's name once it has loaded. Props:
`showBanner`, `showSubscriberCount`, `showSubscribeButton`, `showDescription` (all default true).

**Text** — `text` (≤200, literal), `style` title \| body \| caption, `align` start \| center \| end.

**Spacer** — `size` s (8dp) \| m (16dp) \| l (32dp).

### Item actions

`VideoList`, `ChannelList`, `PlaylistList` and `CollectionList` accept `itemActions: [{label, action}]` (at most
three, label ≤40). They appear in each card's overflow menu and resolve `item.*` refs from the
tapped row. Video cards always add the native "Add to collection" entry, and channel rows "Add to
folder".

### Actions

`{"action": "<core action>", "args": {...}}`. Args are literals or `{"ref": "item.…"}` /
`{"ref": "screen.param.…"}`. The action names and their arguments are the P2 core action catalog.

`navigate` takes `screen` (a definition screen id or a tab id) and optional
`params: {name: literal-or-ref}`. `params` must match the target screen's declared params, every
required one must be present, and a non-tab definition screen is pushed on the current tab's back
stack.

### Video screen

```json
{"sections": ["player", "info", "description", "comments", "related"],
 "player": {"defaultSpeed": 1.0, "doubleTapSeekSec": 10, "holdSpeed": 2.0, "shortsPlayer": true},
 "showLikeCounts": true}
```

`showLikeCounts` false hides the count under the title and on comments.

`sections` is an ordered, duplicate-free subset of player \| info \| description \| chapters \|
comments \| related; `player` is required. `chapters` is a list under the player (current chapter
marked, tap to seek) and is not in the default order; the screen hides it when the video has fewer
than two chapters. A chapter that was played to 90% of its own stretch, or ticked by hand, shows a
tick. `player.defaultSpeed` is 0.25–3 and `player.doubleTapSeekSec` is
5–60. `player.shortsPlayer` false opens Shorts like other videos instead of in the full-screen
player that swipes from one to the next. Settings' default-speed row writes `set_video_screen`; a patch during playback changes the
screen without interrupting playback. The 1→2 upgrade and first seed copy the old setting once.

### Folders of channels

A collection can hold channels, videos or both. Its channels do not count as items.

- `collection.addChannel {collectionId, channelId, url?, name?}`, `collection.addChannels {collectionId,
  channels: [{id, url?, name?}]}` and `collection.removeChannel {collectionId, channelId}`. A followed
  channel needs only its id. Liked and Moments take no channels.
- The `collectionChannels` source lists them in the order they were added. `filters.channelInCollection:
  "<collection id>"` keeps the videos of those channels on any video source, and follows the folder as
  it changes. That filter and `inCollection` may be `"screen.param.<name>"`, which is how the stock
  Collection screen shows whichever folder it was opened with.
- `collection.changed` reports `channelAdded` and `channelRemoved`.
- A layout from before this gets the two lists from Settings, "Channel folders".

### A feed about a subject

The `topic` source makes one list from several searches and channels: `searches` (1-5 phrases) and `channels`
(up to 10 ids, URLs or names, followed or not), each one string with `|` between the entries, at least one of
the two. Newest day first, no repeats, no videos hardly anyone watched while there are others, at most three of
one channel before the rest. `uploaded` (today \| week \| month (default) \| year \| any) says how recent; with
few videos the next longer period fills in. `filters.uploadedWithinDays` is a strict limit. "Not interested" and
"Don't recommend channel" apply. A For you rule may take its videos `from` it.

The `feed` source holds the channels the user follows only.

### Watch time

The `watchDays` and `watchedChannels` sources and `history` take `period` today \| week \| month \| year
(the last 1, 7, 30 or 365 days; default week for the first two). A day ends at 4 in the morning. A streak
is days in a row with at least a minute watched. See `docs/p11-watch-statistics.md`.

### Parts

A part is one collection item: a start, usually an end, and a title. Its item id is
`videoId@startMs`. A whole video's item id is the video id. Saving a part does not put that video
in the collection, and shuffle plays only the whole videos.

- `collection.addPart` saves what is playing, at the position now, when `videoId` and `startMs` are
  left out. No collection means the built-in Moments collection (`moments`), created the first time
  one is saved. A moment has no end and can be undone from the message. The same start twice in one
  collection is already done.
- `collection.addParts` saves many parts in one step. A chapters fill uses this, so a long list still
  fits in one card.
- Opening a part starts at its start, and a start of 0 does seek. A saved position that still lies
  inside the part (the end is exclusive) resumes there. A moment opens at its second.
- A part with an end is done when 90% of that part was played. A seek fills nothing; a sponsor skip
  counts, from where the sponsor was entered. Only parts that playback went through change, so jumping past earlier chapters does not
  finish them. Moments stay out of the "n of m" count. What plays while watch history is paused is
  never counted, also not later.
- `part.finished` comes when playback crosses the end of a done part, once per pass. A part that got
  done in this viewing without reaching its end sends it when the video is left. Opening or leaving a
  video says nothing about parts that were done before.
- `part.markDone {collectionId, itemId, done}` ticks a part by hand and does not emit
  `part.finished`. Unticking also forgets that its stretch was played, so it stays unticked until it
  is watched again. A menu that passes `item.id` on a part row is filled with that part's item id.
  In a collection's list every part with an end has "Mark as done" / "Mark as not done" in its menu
  already; a list with its own `part.markDone` entry does not get a second one.
- At the end of a part the video keeps playing. `playNextInCollection` with `afterItemId` plays the
  next item, including a part, and only while that same video is still playing. A part that
  continues within 2 seconds is not seeked again. With "Sleep at the end of this video" on, the next
  item of another video does not start.
- The `chapters` source returns every chapter (up to 500). The last one ends with the video.
  `user.nowPlaying` follows the player: another video gives a new list.

## Workflows

A workflow is one event trigger, fixed conditions and an ordered list of core actions. It never
executes code and cannot loop without end: an event a run is expected to cause, arriving within
five seconds, belongs to that run's chain; a chain stops above depth 3 and never runs the same
workflow twice, whatever other events arrive in between; and a workflow runs at most once per
second. Workflows that can trigger each other get a `workflow_cycle` warning at validation.

```json
{
  "id": "track-autoplay",
  "name": "Continue the learning track",
  "enabled": true,
  "trigger": {"event": "playback.completed"},
  "conditions": [
    {"condition": "inCollectionOfType", "type": "course"}
  ],
  "actions": [
    {"action": "history.markCompleted", "args": {"videoId": {"ref": "event.videoId"}}},
    {"action": "playNextInCollection", "args": {"collectionId": {"ref": "event.collectionId"}}}
  ]
}
```

- `trigger.event` is one event name from the core catalog (`playback.completed`, `screen.opened`,
  `collection.changed`, …).
- `video.finished {videoId}` fires once per play when at least 90% was reached and the video then ended or
  was left. `playback.completed` fires only when playback reaches the very end. Use `video.finished` for
  cleaning up and `playback.completed` for choosing what plays next: an action that starts playback is
  refused on `video.finished`, because the user may already be watching something else.
  `part.finished` is the exception: `playNextInCollection` may run on it, and only while that video
  is still the one playing.
- `channel.uploaded {videoId, title, channelId, channelName}` fires for each video that appears on a
  followed channel after an earlier check of that channel, so following one is not news. Several found
  by one check each run the workflow. With `inCollection`, the channel (or the video) is in that
  collection. While a workflow uses this event, a job looks about once an hour with the app closed;
  Android decides the exact moment and may skip it to save battery.
- `video.skipped {videoId, channelId, channelName, count}` fires when a video is left within its first
  minute (its first quarter, when shorter than four minutes). `count` is how many videos of that channel were left like that in the
  last 30 days; `countAtLeast {count}` tests it. Nothing is sent while watch history is paused.
- `notify {title, text?, videoId?}` shows a phone notification; a tap opens the video.
  If Android blocks notifications for Morphix, the action fails, and adding such an automation shows a dialog that says so.
- `part.finished {videoId, itemId, collectionId, collectionType}` fires once per pass, once for each
  collection that holds the part, when 90% of that part was played and its end was then crossed or
  the video was left. Moments never emit it. On this event `inCollection` means that collection.
  `playNextInCollection {afterItemId: event.itemId}` plays the next item.
- `video.liked` and `video.unliked` carry the `videoId`.
- `collection.changed` carries `collectionId`, `change` and, when one item was added, removed or
  moved, `videoId` and `itemId`. A part's `itemId` is `videoId@startMs`. On this event
  `inCollection` means the collection that changed.
- Conditions (≤10): `inCollectionOfType(type)`, `inCollection(collectionId)`,
  `changeIs(change)` (only with `collection.changed`; for example `itemAdded` or `itemRemoved`),
  `fieldEquals(key, value)`, `watchStateIs(unwatched|inProgress|completed)`,
  `notInAnyCollection` (no fields) and
  `settingEnabled(backgroundPlayback|autoplayNext|captionsEnabled)`.
- Actions (1–5) are core actions. Args accept literals and `event.*` refs for fields of the trigger
  event: `event.videoId`, `event.itemId`, `event.percent`, `event.collectionId`, `event.collectionType`,
  `event.change`, `event.value`, and so on. A `navigate` action also accepts `params` with event
  refs.
- A condition that needs a video is false when the event has no `videoId`; that run is logged as
  skipped.
- `collection.addItem` for a video that is already there, and `collection.removeItem` for one that is not,
  count as done: the remaining actions still run.
- `video.like {videoId, liked}` likes a video or takes the like back. Likes stay on the phone.
- `playNextInCollection` never wraps around. Without `afterItemId` it plays the next whole video
  and skips parts. With `afterItemId` it plays the next item after that one, including a part.
  `playRelated(videoId)` plays the first related video. When either has nothing to play (the last
  item of a collection, no related video, or that video is no longer playing) the run is logged as
  skipped with that reason, not failed.
- The playback queue goes first. When the user has queued videos ("Play next", "Add to queue",
  or the `queue.playNext` / `queue.add` actions), the next one starts as soon as a video ends,
  whatever `autoplayNext` says, and `playNextInCollection` / `playRelated` for that completion are
  skipped with the reason "the queue plays next". The other queue actions are `queue.remove`,
  `queue.clear` and `queue.skip` (play the first queued video now).
- Liked videos are the built-in collection `liked`, made at the first like. It can be shown, sorted and
  shuffled like any other, but not deleted. `notInAnyCollection` and the choice of a video's own
  collection for autoplay ignore it, so liking a video does not change what plays next.
- Saved moments with no collection go to the built-in collection `moments` ("Moments"), made the
  first time one is saved. It can be renamed. Deleting it is refused. A moment is a part with no end.
- Limits: 20 workflows, 5 actions and 10 conditions per workflow.
- Every attempt is logged to `workflow_runs` (newest 200) with `ran`, `skipped`, `failed` or
  `blocked`, a short reason, the event summary and the chain depth. Settings → Workflows →
  Workflow runs shows the log.
- Removing a workflow never deletes user data.

## Patches

A patch is `{"ops": [...]}` (1–50 ops), applied atomically: every op applies and the result validates,
or nothing changes and the structured errors come back. Each committed patch is a new version with
a parent; Undo moves the head back to the parent.

| `op` | Fields | Effect |
|---|---|---|
| `set_props` | `id`, `props` | Merge into a component's props (`null` resets a prop to its default); on a container, `title`/`columns` |
| `insert` | `parentId`, `node`, `index?` | Insert a node (end if no index) |
| `move` | `id`, `parentId`, `index?` | Move a node, possibly to another parent |
| `remove` | `id` | Remove a node (not a screen root) |
| `add_screen` | `screen`, `index?` | Add a screen |
| `remove_screen` | `id` | Remove a screen |
| `set_screen_params` | `screen`, `params` | Replace a screen's param list |
| `set_data_source` | `name`, `query` | Add or replace a data source |
| `tune_feed` | `name`, `rules`?, `remove`? | Add or replace rules (less, more, one in N) of a `recommended` source by id; the rest of the source stays |
| `remove_data_source` | `name` | Remove a data source |
| `set_theme` | `theme` | Merge into the theme (`null` resets a field) |
| `set_navigation` | `navigation` | Merge into navigation; `tabs` replaces the whole list |
| `set_content_rules` | `rules` | Merge into content rules |
| `set_video_screen` | `videoScreen` | Merge; `player` merges key by key, `sections` replaces |
| `upsert_collection_type` | `collectionType` | Add or replace a collection type |
| `remove_collection_type` | `id` | Remove a type; collections and fields are kept |
| `upsert_workflow` | `workflow` | Add or replace a workflow by id |
| `remove_workflow` | `id` | Remove a workflow; user data is untouched |

Errors are `{code, targetId, message, hint}`; warnings have the same shape and never block a
commit. Codes are listed in `Errors.kt` (for example `unknown_target`, `unknown_prop`,
`invalid_enum`, `unknown_collection_type`, `unknown_screen_param`, `unknown_event`,
`workflow_self_trigger`, `unknown_setting`, `multiple_paginating`). The warning codes are
`content_after_paginating_list` and `workflow_cycle`.

## Default definition

Home is a tabs screen, like the YouTube app. Its "Home" tab (`home_tab`) holds Continue watching (a
tile carousel) and For you (`recommended`), the paginated main feed: related videos of what was
watched, subscription uploads and channels watched often, ranked and mixed in the kernel. The
subscriptions feed alone lives on the Subscriptions screen. For you cards carry "Not interested"
(`recommendations.notInterested`) and "Don't recommend channel" (`recommendations.hideChannel`). Music, Live and Gaming are
paginated `trending` feeds for those categories. A tabs screen observes only the selected tab's
sources, so the other tabs load when first opened.
History rows carry a "Remove from history" item action.

Seeded on first start. The only things copied from the old settings are `theme.mode`,
`theme.dynamicColor` and the default speed; afterwards the definition is the only source. "Reset to
default" commits this built-in definition as a new version (so it can be undone). The Library screen
is a `tabs` root: History, Subscriptions and Collections, each one tap from a video, a channel or a
collection detail screen. It also contains the two default autoplay workflows, both on
`playback.completed` and both gated by the `autoplayNext` setting: `autoplayNext` marks the video
completed and plays the next item in its collection (skipped when the video is not in one, and at
the end of the collection); `autoplayRelated` plays the first related video when the video is in no
collection.

```json
{
  "schemaVersion": 6,
  "theme": {
    "dynamicColor": false,
    "seedColor": "#E8303A",
    "colorStyle": "contrast"
  },
  "navigation": {
    "tabs": [
      {
        "id": "home",
        "screen": "home",
        "label": "Home"
      },
      {
        "id": "subscriptions",
        "screen": "subscriptions",
        "label": "Subscriptions",
        "icon": "subscriptions"
      },
      {
        "id": "library",
        "screen": "library",
        "label": "Library",
        "icon": "library"
      }
    ],
    "startScreen": "home"
  },
  "workflows": [
    {
      "id": "autoplayNext",
      "name": "Autoplay next in a collection",
      "trigger": {
        "event": "playback.completed"
      },
      "conditions": [
        {
          "condition": "settingEnabled",
          "key": "autoplayNext"
        }
      ],
      "actions": [
        {
          "action": "history.markCompleted",
          "args": {
            "videoId": {
              "ref": "event.videoId"
            }
          }
        },
        {
          "action": "playNextInCollection",
          "args": {
            "collectionId": {
              "ref": "event.collectionId"
            }
          }
        }
      ]
    },
    {
      "id": "autoplayRelated",
      "name": "Autoplay a related video",
      "trigger": {
        "event": "playback.completed"
      },
      "conditions": [
        {
          "condition": "settingEnabled",
          "key": "autoplayNext"
        },
        {
          "condition": "notInAnyCollection"
        }
      ],
      "actions": [
        {
          "action": "playRelated",
          "args": {
            "videoId": {
              "ref": "event.videoId"
            }
          }
        }
      ]
    }
  ],
  "dataSources": {
    "continueWatching": {
      "source": "history",
      "filters": {
        "watchState": "inProgress"
      },
      "sort": {
        "field": "lastWatchedAt"
      }
    },
    "recommended": {
      "source": "recommended",
      "limit": 50
    },
    "trending": {
      "source": "trending",
      "limit": 50
    },
    "trending_music": {
      "source": "trending",
      "params": {
        "category": "music"
      },
      "limit": 50
    },
    "trending_live": {
      "source": "trending",
      "params": {
        "category": "live"
      },
      "limit": 50
    },
    "trending_gaming": {
      "source": "trending",
      "params": {
        "category": "gaming"
      },
      "limit": 50
    },
    "latest": {
      "source": "feed",
      "sort": {
        "field": "uploadedAt"
      },
      "limit": 50
    },
    "libraryHistory": {
      "source": "history",
      "params": {
        "q": {
          "ref": "screen.param.q"
        }
      },
      "sort": {
        "field": "lastWatchedAt"
      },
      "limit": 50
    },
    "librarySubscriptions": {
      "source": "subscriptions",
      "sort": {
        "field": "name"
      },
      "limit": 100
    },
    "libraryHiddenVideos": {
      "source": "hiddenVideos",
      "limit": 100
    },
    "libraryHiddenChannels": {
      "source": "hiddenChannels",
      "limit": 100
    },
    "libraryCollections": {
      "source": "collections",
      "sort": {
        "field": "position"
      },
      "limit": 100
    },
    "collectionChannels": {
      "source": "collectionChannels",
      "params": {
        "collectionId": {
          "ref": "screen.param.collectionId"
        }
      },
      "limit": 50
    },
    "collectionChannelVideos": {
      "source": "feed",
      "filters": {
        "channelInCollection": "screen.param.collectionId"
      },
      "limit": 30
    },
    "collectionItems": {
      "source": "collection",
      "params": {
        "collectionId": {
          "ref": "screen.param.collectionId"
        }
      },
      "sort": {
        "field": "position"
      },
      "limit": 200
    },
    "searchResults": {
      "source": "search",
      "params": {
        "text": {
          "ref": "screen.param.query"
        },
        "kind": {
          "ref": "screen.param.kind"
        },
        "uploaded": {
          "ref": "screen.param.uploaded"
        },
        "length": {
          "ref": "screen.param.length"
        },
        "order": {
          "ref": "screen.param.order"
        }
      }
    },
    "channelInfo": {
      "source": "channel",
      "params": {
        "channel": {
          "ref": "screen.param.url"
        }
      },
      "limit": 1
    },
    "channelUploads": {
      "source": "channelVideos",
      "params": {
        "channel": {
          "ref": "screen.param.url"
        },
        "tab": {
          "ref": "screen.param.tab"
        }
      }
    }
  },
  "screens": [
    {
      "id": "home",
      "title": "Morphix",
      "root": {
        "type": "container",
        "id": "home_root",
        "kind": "tabs",
        "children": [
          {
            "type": "container",
            "id": "home_tab",
            "kind": "section",
            "title": "Home",
            "children": [
              {
                "type": "container",
                "id": "continue_section",
                "kind": "section",
                "title": "Continue watching",
                "children": [
                  {
                    "type": "component",
                    "id": "continue_list",
                    "component": "VideoList",
                    "props": {
                      "layout": "carousel",
                      "cardStyle": "tile",
                      "showViews": false,
                      "showUploadDate": false,
                      "whenEmpty": "hide"
                    },
                    "data": "continueWatching"
                  }
                ]
              },
              {
                "type": "container",
                "id": "for_you_section",
                "kind": "section",
                "title": "For you",
                "children": [
                  {
                    "type": "component",
                    "id": "for_you_list",
                    "component": "VideoList",
                    "props": {
                      "layout": "list",
                      "cardStyle": "feed",
                      "paginate": true,
                      "whenEmpty": "message",
                      "emptyMessage": "Watch a few videos, import your subscriptions or subscribe from a channel page, and your feed builds from them. Pull to refresh.",
                      "emptyAction": {
                        "label": "Import subscriptions",
                        "action": {
                          "action": "navigate",
                          "args": {
                            "screen": "native.settings"
                          }
                        }
                      }
                    },
                    "data": "recommended",
                    "itemActions": [
                      {
                        "label": "Not interested",
                        "action": {
                          "action": "recommendations.notInterested",
                          "args": {
                            "videoId": {
                              "ref": "item.id"
                            },
                            "channelId": {
                              "ref": "item.channelId"
                            },
                            "title": {
                              "ref": "item.title"
                            }
                          }
                        }
                      },
                      {
                        "label": "Don't recommend channel",
                        "action": {
                          "action": "recommendations.hideChannel",
                          "args": {
                            "channelId": {
                              "ref": "item.channelId"
                            },
                            "channelName": {
                              "ref": "item.channelName"
                            }
                          }
                        }
                      }
                    ]
                  }
                ]
              }
            ]
          },
          {
            "type": "container",
            "id": "music_tab",
            "kind": "section",
            "title": "Music",
            "children": [
              {
                "type": "component",
                "id": "music_list",
                "component": "VideoList",
                "props": {
                  "layout": "list",
                  "cardStyle": "feed",
                  "paginate": true,
                  "whenEmpty": "message",
                  "emptyMessage": "Nothing here right now. Pull to refresh."
                },
                "data": "trending_music"
              }
            ]
          },
          {
            "type": "container",
            "id": "live_tab",
            "kind": "section",
            "title": "Live",
            "children": [
              {
                "type": "component",
                "id": "live_list",
                "component": "VideoList",
                "props": {
                  "layout": "list",
                  "cardStyle": "feed",
                  "paginate": true,
                  "whenEmpty": "message",
                  "emptyMessage": "Nothing here right now. Pull to refresh."
                },
                "data": "trending_live"
              }
            ]
          },
          {
            "type": "container",
            "id": "gaming_tab",
            "kind": "section",
            "title": "Gaming",
            "children": [
              {
                "type": "component",
                "id": "gaming_list",
                "component": "VideoList",
                "props": {
                  "layout": "list",
                  "cardStyle": "feed",
                  "paginate": true,
                  "whenEmpty": "message",
                  "emptyMessage": "Nothing here right now. Pull to refresh."
                },
                "data": "trending_gaming"
              }
            ]
          }
        ]
      }
    },
    {
      "id": "subscriptions",
      "title": "Subscriptions",
      "root": {
        "type": "container",
        "id": "subscriptions_root",
        "kind": "column",
        "children": [
          {
            "type": "component",
            "id": "subscriptions_channels",
            "component": "ChannelList",
            "props": {
              "layout": "carousel",
              "showSubscriberCount": false,
              "maxItems": 30,
              "whenEmpty": "hide"
            },
            "data": "librarySubscriptions"
          },
          {
            "type": "component",
            "id": "subscriptions_feed",
            "component": "VideoList",
            "props": {
              "layout": "list",
              "cardStyle": "feed",
              "paginate": true,
              "whenEmpty": "message",
              "emptyMessage": "Videos from the channels you subscribe to appear here. Pull to refresh."
            },
            "data": "latest"
          }
        ]
      }
    },
    {
      "id": "library",
      "title": "Library",
      "root": {
        "type": "container",
        "id": "library_root",
        "kind": "tabs",
        "children": [
          {
            "type": "container",
            "id": "library_history_section",
            "kind": "section",
            "title": "History",
            "children": [
              {
                "type": "component",
                "id": "library_history_search",
                "component": "SearchBar",
                "props": {
                  "placeholder": "Search your history",
                  "writes": "q"
                }
              },
              {
                "type": "component",
                "id": "library_history_list",
                "component": "VideoList",
                "props": {
                  "layout": "list",
                  "cardStyle": "compact",
                  "showUploadDate": false,
                  "groupByDate": true,
                  "maxItems": 50,
                  "whenEmpty": "message",
                  "emptyMessage": "Videos you watch appear here."
                },
                "data": "libraryHistory",
                "itemActions": [
                  {
                    "label": "Remove from history",
                    "action": {
                      "action": "history.remove",
                      "args": {
                        "videoId": {
                          "ref": "item.id"
                        }
                      }
                    }
                  }
                ]
              }
            ]
          },
          {
            "type": "container",
            "id": "library_subscriptions_section",
            "kind": "section",
            "title": "Subscriptions",
            "children": [
              {
                "type": "component",
                "id": "library_channels",
                "component": "ChannelList",
                "props": {
                  "maxItems": 20,
                  "whenEmpty": "message",
                  "emptyMessage": "Import your subscriptions from Settings."
                },
                "data": "librarySubscriptions"
              }
            ]
          },
          {
            "type": "container",
            "id": "library_collections_section",
            "kind": "section",
            "title": "Collections",
            "children": [
              {
                "type": "component",
                "id": "library_collections",
                "component": "CollectionList",
                "props": {
                  "maxItems": 20,
                  "whenEmpty": "message",
                  "emptyMessage": "Collections you create appear here."
                },
                "data": "libraryCollections",
                "onItemClick": {
                  "action": "navigate",
                  "args": {
                    "screen": "collection",
                    "params": {
                      "collectionId": {
                        "ref": "item.id"
                      }
                    }
                  }
                }
              }
            ]
          },
          {
            "type": "container",
            "id": "library_taste_section",
            "kind": "section",
            "title": "Your taste",
            "children": [
              {
                "type": "component",
                "id": "library_taste_text",
                "component": "Text",
                "props": {
                  "text": "What For you learned. Dismissing a video or channel here never deletes your history or subscriptions.",
                  "style": "caption"
                }
              },
              {
                "type": "container",
                "id": "library_taste_section_stats",
                "kind": "row",
                "children": [
                  {
                    "type": "component",
                    "id": "library_hidden_video_stat",
                    "component": "Stat",
                    "props": {
                      "label": "Hidden videos",
                      "icon": "list"
                    },
                    "data": "libraryHiddenVideos"
                  },
                  {
                    "type": "component",
                    "id": "library_hidden_channel_stat",
                    "component": "Stat",
                    "props": {
                      "label": "Hidden channels",
                      "icon": "channel"
                    },
                    "data": "libraryHiddenChannels"
                  }
                ]
              },
              {
                "type": "component",
                "id": "library_hidden_videos",
                "component": "VideoList",
                "props": {
                  "layout": "list",
                  "cardStyle": "compact",
                  "showUploadDate": false,
                  "whenEmpty": "hide"
                },
                "data": "libraryHiddenVideos",
                "itemActions": [
                  {
                    "label": "Show in For you",
                    "action": {
                      "action": "recommendations.undoNotInterested",
                      "args": {
                        "videoId": {
                          "ref": "item.id"
                        }
                      }
                    }
                  }
                ]
              },
              {
                "type": "component",
                "id": "library_hidden_channels",
                "component": "ChannelList",
                "props": {
                  "maxItems": 50,
                  "whenEmpty": "hide"
                },
                "data": "libraryHiddenChannels",
                "itemActions": [
                  {
                    "label": "Recommend again",
                    "action": {
                      "action": "recommendations.showChannel",
                      "args": {
                        "channelId": {
                          "ref": "item.id"
                        }
                      }
                    }
                  }
                ]
              }
            ]
          }
        ]
      },
      "params": [
        {
          "name": "q",
          "default": ""
        }
      ]
    },
    {
      "id": "collection",
      "title": "Collection",
      "root": {
        "type": "container",
        "id": "collection_root",
        "kind": "column",
        "children": [
          {
            "type": "component",
            "id": "collection_progress",
            "component": "CollectionProgress",
            "props": {
              "label": "Watched"
            },
            "data": "collectionItems"
          },
          {
            "type": "component",
            "id": "collection_channels",
            "component": "ChannelList",
            "props": {
              "maxItems": 50,
              "showSubscriberCount": false,
              "whenEmpty": "hide"
            },
            "data": "collectionChannels",
            "itemActions": [
              {
                "label": "Remove from folder",
                "action": {
                  "action": "collection.removeChannel",
                  "args": {
                    "collectionId": {
                      "ref": "item.collectionId"
                    },
                    "channelId": {
                      "ref": "item.id"
                    }
                  }
                }
              }
            ]
          },
          {
            "type": "container",
            "id": "collection_channel_section",
            "kind": "section",
            "title": "New from these channels",
            "children": [
              {
                "type": "component",
                "id": "collection_channel_videos",
                "component": "VideoList",
                "props": {
                  "cardStyle": "compact",
                  "maxItems": 30,
                  "whenEmpty": "hide"
                },
                "data": "collectionChannelVideos"
              }
            ]
          },
          {
            "type": "component",
            "id": "collection_items",
            "component": "VideoList",
            "props": {
              "layout": "list",
              "cardStyle": "compact",
              "whenEmpty": "message",
              "emptyMessage": "No videos saved here."
            },
            "data": "collectionItems",
            "itemActions": [
              {
                "label": "Remove from collection",
                "action": {
                  "action": "collection.removeItem",
                  "args": {
                    "collectionId": {
                      "ref": "screen.param.collectionId"
                    },
                    "videoId": {
                      "ref": "item.id"
                    }
                  }
                }
              }
            ]
          }
        ]
      },
      "params": [
        {
          "name": "collectionId",
          "required": true
        }
      ]
    },
    {
      "id": "search",
      "title": "Search",
      "root": {
        "type": "container",
        "id": "search_root",
        "kind": "column",
        "children": [
          {
            "type": "component",
            "id": "search_bar",
            "component": "SearchBar",
            "props": {
              "placeholder": "Search YouTube",
              "writes": "query",
              "writeOn": "submit",
              "suggestions": true
            }
          },
          {
            "type": "component",
            "id": "search_kind",
            "component": "FilterChips",
            "props": {
              "writes": "kind",
              "options": [
                {
                  "label": "All",
                  "value": "all"
                },
                {
                  "label": "Videos",
                  "value": "videos"
                },
                {
                  "label": "Channels",
                  "value": "channels"
                },
                {
                  "label": "Playlists",
                  "value": "playlists"
                }
              ]
            }
          },
          {
            "type": "container",
            "id": "search_filters",
            "kind": "row",
            "children": [
              {
                "type": "component",
                "id": "search_uploaded",
                "component": "FilterChips",
                "props": {
                  "writes": "uploaded",
                  "menu": "Date",
                  "showWhen": "kind=all|videos",
                  "options": [
                    {
                      "label": "Any date",
                      "value": "any"
                    },
                    {
                      "label": "Today",
                      "value": "today"
                    },
                    {
                      "label": "This week",
                      "value": "week"
                    },
                    {
                      "label": "This month",
                      "value": "month"
                    },
                    {
                      "label": "This year",
                      "value": "year"
                    }
                  ]
                }
              },
              {
                "type": "component",
                "id": "search_length",
                "component": "FilterChips",
                "props": {
                  "writes": "length",
                  "menu": "Length",
                  "showWhen": "kind=all|videos",
                  "options": [
                    {
                      "label": "Any length",
                      "value": "any"
                    },
                    {
                      "label": "Under 4 min",
                      "value": "short"
                    },
                    {
                      "label": "4 to 20 min",
                      "value": "medium"
                    },
                    {
                      "label": "Over 20 min",
                      "value": "long"
                    }
                  ]
                }
              },
              {
                "type": "component",
                "id": "search_order",
                "component": "FilterChips",
                "props": {
                  "writes": "order",
                  "menu": "Sort",
                  "showWhen": "kind=all|videos",
                  "options": [
                    {
                      "label": "Relevance",
                      "value": "relevance"
                    },
                    {
                      "label": "Most viewed",
                      "value": "views"
                    }
                  ]
                }
              }
            ]
          },
          {
            "type": "component",
            "id": "search_empty",
            "component": "EmptyHint",
            "props": {
              "title": "No results",
              "message": "Nothing matched. Try different words or another filter."
            },
            "data": "searchResults"
          },
          {
            "type": "container",
            "id": "search_channels_section",
            "kind": "section",
            "title": "Channels",
            "children": [
              {
                "type": "component",
                "id": "search_channels",
                "component": "ChannelList",
                "props": {
                  "maxItems": 3,
                  "showSubscriberCount": true,
                  "paginate": true
                },
                "data": "searchResults"
              }
            ]
          },
          {
            "type": "container",
            "id": "search_playlists_section",
            "kind": "section",
            "title": "Playlists",
            "children": [
              {
                "type": "component",
                "id": "search_playlists",
                "component": "PlaylistList",
                "props": {
                  "maxItems": 2,
                  "paginate": true
                },
                "data": "searchResults"
              }
            ]
          },
          {
            "type": "container",
            "id": "search_videos_section",
            "kind": "section",
            "title": "Videos",
            "children": [
              {
                "type": "component",
                "id": "search_videos",
                "component": "VideoList",
                "props": {
                  "cardStyle": "compact",
                  "paginate": true
                },
                "data": "searchResults"
              }
            ]
          }
        ]
      },
      "params": [
        {
          "name": "query",
          "default": ""
        },
        {
          "name": "kind",
          "default": "all"
        },
        {
          "name": "uploaded",
          "default": "any"
        },
        {
          "name": "length",
          "default": "any"
        },
        {
          "name": "order",
          "default": "relevance"
        }
      ]
    },
    {
      "id": "channel",
      "title": "Channel",
      "root": {
        "type": "container",
        "id": "channel_root",
        "kind": "column",
        "children": [
          {
            "type": "component",
            "id": "channel_header",
            "component": "ChannelHeader",
            "data": "channelInfo"
          },
          {
            "type": "component",
            "id": "channel_tabs",
            "component": "FilterChips",
            "props": {
              "writes": "tab",
              "options": [
                {
                  "label": "Videos",
                  "value": "videos"
                },
                {
                  "label": "Shorts",
                  "value": "shorts"
                },
                {
                  "label": "Live",
                  "value": "live"
                },
                {
                  "label": "Playlists",
                  "value": "playlists"
                }
              ]
            }
          },
          {
            "type": "component",
            "id": "channel_playlists",
            "component": "PlaylistList",
            "props": {
              "showChannelName": false,
              "paginate": true
            },
            "data": "channelUploads"
          },
          {
            "type": "component",
            "id": "channel_videos",
            "component": "VideoList",
            "props": {
              "paginate": true,
              "showChannelName": false,
              "showChannelAvatar": false,
              "whenEmpty": "message",
              "emptyMessage": "This channel has nothing here."
            },
            "data": "channelUploads"
          }
        ]
      },
      "params": [
        {
          "name": "url",
          "required": true
        },
        {
          "name": "tab",
          "default": "videos"
        }
      ]
    }
  ]
}
```

## Demo 1 patches

Applied in order on top of the default definition (shell menu → Settings → Experience debug →
chip → Apply). Each one keeps the user's scroll position on Home and can be undone with one tap
from the snackbar.

### 1. Hide Shorts

Shorts disappear from the Latest feed. A Short the user already started still shows in Continue
watching, which is history-backed (content rules never filter history).

```json
{
  "ops": [
    {
      "op": "set_content_rules",
      "rules": {
        "hideShorts": true
      }
    }
  ]
}
```

### 2. Compact list

```json
{
  "ops": [
    {
      "op": "set_props",
      "id": "for_you_list",
      "props": {
        "cardStyle": "compact"
      }
    }
  ]
}
```

### 3. For you first

Moves the For you section above Continue watching.

```json
{
  "ops": [
    {
      "op": "move",
      "id": "for_you_section",
      "parentId": "home_tab",
      "index": 0
    }
  ]
}
```

### 4. Dark teal theme

Dark mode, dynamic colour off, teal seed, large corners. Applied live, without recreating the
activity or interrupting playback.

```json
{
  "ops": [
    {
      "op": "set_theme",
      "theme": {
        "mode": "dark",
        "dynamicColor": false,
        "seedColor": "#00897B",
        "cornerRadius": "large"
      }
    }
  ]
}
```

## Demo 2 patches

Applied in order after Demo 1, by hand in the debug panel, with no AI. They are also offered as
chips.

### 5. Unfinished tutorials

Adds a history-backed data source filtered to in-progress videos whose title contains "tutorial",
a screen for it, and a Tutorials tab. `set_navigation` replaces the whole tab list, so the patch
includes the tabs that must stay.

```json
{
  "ops": [
    {
      "op": "set_data_source",
      "name": "unfinishedTutorials",
      "query": {
        "source": "history",
        "filters": {
          "titleContainsAny": [
            "tutorial"
          ],
          "watchState": "inProgress"
        },
        "sort": {
          "field": "lastWatchedAt"
        },
        "limit": 50
      }
    },
    {
      "op": "add_screen",
      "screen": {
        "id": "tutorials",
        "title": "Unfinished tutorials",
        "root": {
          "type": "container",
          "id": "tutorials_root",
          "kind": "column",
          "children": [
            {
              "type": "component",
              "id": "tutorials_list",
              "component": "VideoList",
              "props": {
                "layout": "list",
                "cardStyle": "compact",
                "showUploadDate": false,
                "whenEmpty": "message",
                "emptyMessage": "Start a tutorial and it will wait here."
              },
              "data": "unfinishedTutorials"
            }
          ]
        }
      }
    },
    {
      "op": "set_navigation",
      "navigation": {
        "tabs": [
          {
            "id": "home",
            "screen": "home",
            "label": "Home",
            "icon": "home"
          },
          {
            "id": "search",
            "screen": "native.search",
            "label": "Search",
            "icon": "search"
          },
          {
            "id": "library",
            "screen": "library",
            "label": "Library",
            "icon": "library"
          },
          {
            "id": "tutorials",
            "screen": "tutorials",
            "label": "Tutorials",
            "icon": "home"
          }
        ]
      }
    }
  ]
}
```

### 6. Learning tracks

Declares a Course collection type, a collection list ordered by progress, and one detail screen that
serves every track through its `collectionId` param. Existing collections appear here; the type is
active for fields and for `collection.create` once the user creates typed collections. The list's
tap passes `item.id` as the param; the detail screen's data source resolves
`screen.param.collectionId` before the query is built.

```json
{
  "ops": [
    {
      "op": "upsert_collection_type",
      "collectionType": {
        "id": "course",
        "name": "Course",
        "fields": [
          {
            "key": "level",
            "type": "enum",
            "values": [
              "beginner",
              "advanced"
            ]
          }
        ]
      }
    },
    {
      "op": "set_data_source",
      "name": "learningTracks",
      "query": {
        "source": "collections",
        "sort": {
          "field": "progress",
          "descending": true
        },
        "limit": 50
      }
    },
    {
      "op": "set_data_source",
      "name": "trackItems",
      "query": {
        "source": "collection",
        "params": {
          "collectionId": {
            "ref": "screen.param.collectionId"
          }
        },
        "sort": {
          "field": "position"
        },
        "limit": 200
      }
    },
    {
      "op": "add_screen",
      "screen": {
        "id": "learn",
        "title": "Learning tracks",
        "root": {
          "type": "container",
          "id": "learn_root",
          "kind": "column",
          "children": [
            {
              "type": "component",
              "id": "learn_list",
              "component": "CollectionList",
              "props": {
                "layout": "list",
                "whenEmpty": "message",
                "emptyMessage": "Create a collection of type Course in Settings to see it here."
              },
              "data": "learningTracks",
              "onItemClick": {
                "action": "navigate",
                "args": {
                  "screen": "learnTrack",
                  "params": {
                    "collectionId": {
                      "ref": "item.id"
                    }
                  }
                }
              }
            }
          ]
        }
      }
    },
    {
      "op": "add_screen",
      "screen": {
        "id": "learnTrack",
        "title": "Track",
        "root": {
          "type": "container",
          "id": "track_root",
          "kind": "column",
          "children": [
            {
              "type": "component",
              "id": "track_progress",
              "component": "CollectionProgress",
              "props": {
                "label": "Watched"
              },
              "data": "trackItems"
            },
            {
              "type": "component",
              "id": "track_list",
              "component": "VideoList",
              "props": {
                "layout": "list",
                "whenEmpty": "message",
                "emptyMessage": "This track has no videos yet."
              },
              "data": "trackItems"
            }
          ]
        },
        "params": [
          {
            "name": "collectionId",
            "required": true
          }
        ]
      }
    },
    {
      "op": "set_navigation",
      "navigation": {
        "tabs": [
          {
            "id": "home",
            "screen": "home",
            "label": "Home",
            "icon": "home"
          },
          {
            "id": "search",
            "screen": "native.search",
            "label": "Search",
            "icon": "search"
          },
          {
            "id": "library",
            "screen": "library",
            "label": "Library",
            "icon": "library"
          },
          {
            "id": "tutorials",
            "screen": "tutorials",
            "label": "Tutorials",
            "icon": "home"
          },
          {
            "id": "learn",
            "screen": "learn",
            "label": "Learn",
            "icon": "list"
          }
        ]
      }
    }
  ]
}
```

### 7. Remove the Library tab

Removes Library from the tabs. The shell's overflow menu still offers Settings, Undo last change,
Version history and Reset to default on every remaining screen.

```json
{
  "ops": [
    {
      "op": "set_navigation",
      "navigation": {
        "tabs": [
          {
            "id": "home",
            "screen": "home",
            "label": "Home",
            "icon": "home"
          },
          {
            "id": "search",
            "screen": "native.search",
            "label": "Search",
            "icon": "search"
          },
          {
            "id": "tutorials",
            "screen": "tutorials",
            "label": "Tutorials",
            "icon": "home"
          },
          {
            "id": "learn",
            "screen": "learn",
            "label": "Learn",
            "icon": "list"
          }
        ]
      }
    }
  ]
}
```

### 8. Slim video screen

Demonstrates `set_video_screen`: only the player, info and description stay. Applying it while a
video is playing changes the section list and player defaults without interrupting playback.

```json
{
  "ops": [
    {
      "op": "set_video_screen",
      "videoScreen": {
        "sections": [
          "player",
          "info",
          "description"
        ]
      }
    }
  ]
}
```

## Demo 3 patches

### 9. Continue the learning track

Demo 3 runs this patch by hand after creating a Course collection with at least two videos. It
removes the default autoplay workflow and replaces it with one that always continues a Course
track. Finish the first video, including with the screen off: the next item starts, the track
progress changes and Workflow runs shows a `ran` entry.

```json
{
  "ops": [
    {
      "op": "remove_workflow",
      "id": "autoplayNext"
    },
    {
      "op": "upsert_workflow",
      "workflow": {
        "id": "track-autoplay",
        "name": "Continue the learning track",
        "trigger": {
          "event": "playback.completed"
        },
        "conditions": [
          {
            "condition": "inCollectionOfType",
            "type": "course"
          }
        ],
        "actions": [
          {
            "action": "history.markCompleted",
            "args": {
              "videoId": {
                "ref": "event.videoId"
              }
            }
          },
          {
            "action": "playNextInCollection",
            "args": {
              "collectionId": {
                "ref": "event.collectionId"
              }
            }
          }
        ]
      }
    }
  ]
}
```

## Look and feel patch (schema v5)

### 10. Editorial look

Uses the schema v5 fields in one patch: a serif typeface, a vibrant red palette on true black,
outlined cards, and tab labels only on the selected tab.

```json
{
  "ops": [
    {
      "op": "set_theme",
      "theme": {
        "mode": "dark",
        "dynamicColor": false,
        "seedColor": "#D32F2F",
        "colorStyle": "vibrant",
        "pureBlack": true,
        "fontFamily": "serif",
        "cardSurface": "outlined"
      }
    },
    {
      "op": "set_navigation",
      "navigation": {
        "labels": "selected"
      }
    }
  ]
}
```

## Migrations

A stored older head decodes through `ExperienceMigrations` and is **committed as a new version**
(source `default`, summary "Upgrade to schema 6"), so the upgrade runs once and can be undone.

- **1 → 2** adds the built-in Library screen and its data sources (with unique ids if the definition
  already used them), adds the per-collection detail screen, repoints a `native.library` tab at the
  new screen, repoints `navigate` actions that targeted `native.library` to `native.settings`, and
  adds the default `videoScreen`. The engine copies the user's old default speed into it once.
- **2 → 3** adds the default autoplay workflow unless the definition already has a workflow with
  that id. Everything else is unchanged.
- **3 → 4** adds the `autoplayRelated` workflow (with the new `notInAnyCollection` condition and
  `playRelated` action) unless a workflow with that id exists or the definition already has 20
  workflows. Everything else, including a removed `autoplayNext`, is left as the user had it.
- **4 → 5** changes nothing in the document. v5 only adds optional fields whose defaults render as
  v4 did; a customised Home is not given the new stock For you and Trending sections.
- **5 → 6** drops `labels: never`. It was the built-in setting for the old bar of icons at the bottom; in the row at the
  top it would leave bare icons. `selected` stays, and `never` can be set again.
