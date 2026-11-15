# Experience Definition — schema reference (P3)

The Experience Definition is the JSON document that describes Morphix's UI: theme, bottom tabs,
content rules, named data sources and screens built from containers and components. The runtime
interprets it; nothing in it is code. This page covers **schema version 1 as shipped in P3**.
Later concepts from `docs/v2-plan.md` §4 (workflows, collection types, the video screen, a `tabs`
container, screen params, `event.*` refs and their patch ops) are deliberately absent and are
rejected by the validator and the JSON Schema.

Sources of truth, in code (`runtime/definition`):

| What | Where |
|---|---|
| Model | `Experience.kt` |
| Components, props, defaults | `Registry.kt` (`ComponentRegistry`) |
| Validation rules and limits | `Validator.kt` (`Limits`), `Errors.kt` (`DefinitionErrorCodes`) |
| Patch ops | `Patch.kt` |
| Machine-readable JSON Schema | `JsonSchemaGenerator.experienceSchema()` / `.patchSchema()` |
| Default definition | `DefaultExperience.kt` |
| Demo 1 patches | `DemoPatches.kt` |

`DocsSyncTest` fails if the default definition or any Demo 1 patch below stops matching the code.

## Top level

| Field | Type | Notes |
|---|---|---|
| `schemaVersion` | int | `1`. Older versions are migrated on load; newer ones are rejected (`schema_too_new`). |
| `theme` | ThemeSpec | The single source of the app theme (Settings theme rows write `set_theme`). |
| `navigation` | `{tabs, startScreen}` | 1–5 tabs. A `native.library` tab is required (it is the only way to Settings). |
| `contentRules` | ContentRules | Merged into discovery sources only. |
| `dataSources` | map name → Query | Up to 30. Query is the P2 core query (`source`, `params`, `filters`, `sort`, `limit`). |
| `screens` | Screen[] | Up to 20. Ids must not use the `native.` prefix. |

### Theme

`mode` system \| light \| dark · `dynamicColor` bool · `seedColor` `#RRGGBB` (used when dynamic
colour is off or unavailable) · `density` compact \| comfortable · `cornerRadius` none \| small \|
medium \| large · `typeScale` small \| default \| large.

### Navigation

Tab: `id`, `screen` (definition screen id or `native.search` / `native.library` /
`native.settings`), `label` (≤20 chars), `icon` home \| search \| library \| star \| favorite \|
person \| list \| settings. `startScreen` must be one of the tabs' screens.

### Content rules

`hideShorts` bool · `blockedKeywords` (≤50, each ≤60 chars) · `blockedChannels` channel ids (≤100) ·
`minDurationSec` (optional, ≤86400). Applied to `feed`, `search`, `channelVideos` and `related`
queries, never to `history` or collections, and on discovery sources they win over a data source's
own filters. A video with an unknown duration fails `minDurationSec` (feed durations are often
unknown; see `docs/decisions.md`).

### Screens and nodes

A screen is `{id, title, root}`; `root` is a container. Nodes:

- **Container** `{"type":"container", id, kind, title?, columns?, children}`
  - `column` — children stacked; `row` — side by side, equal width; `grid` — `columns` 1–4;
    `section` — requires `title` (≤60), hides itself when every child is empty (or still loading).
- **Component** `{"type":"component", id, component, props, data?, onItemClick?}`

Limits: 40 nodes per screen, depth ≤4, ids match `^[a-zA-Z][a-zA-Z0-9_-]{0,39}$` and are unique across the
whole definition.

### Components

**VideoList** — needs `data` (a video data source).

| Prop | Type | Default |
|---|---|---|
| `layout` | list \| grid \| carousel | list |
| `columns` | 1–4 (grid only) | 2 |
| `cardStyle` | standard \| compact \| large | standard |
| `showDuration`, `showViews`, `showUploadDate`, `showChannelName`, `showChannelAvatar`, `showProgress` | bool | true |
| `titleMaxLines` | 1–3 | 2 |
| `thumbnailRatio` | 16:9 \| 4:3 \| 1:1 | 16:9 |
| `maxItems` | 1–50 (ignored when paginating) | 20 |
| `paginate` | bool — at most one per screen, only under column/section, not a carousel | false |
| `whenEmpty` | hide \| message | hide |
| `emptyMessage` | text ≤200 | "Nothing here yet." |
| `emptyAction` | `{label ≤40, action}` | absent |

The paginating list owns the screen's full-page loading, error and empty states. Pull-to-refresh
refreshes the feed if any data source on the screen reads `feed`, otherwise re-observes the screen's
sources. `onItemClick` defaults to `openVideo` with `videoId = {"ref":"item.id"}`; refs available:
`item.id`, `item.url`, `item.title`, `item.channelId`, `item.channelUrl`.

**SearchBar** — `placeholder` (≤60). Submitting opens `native.search` with the text.

**Text** — `text` (≤200), `style` title \| body \| caption, `align` start \| center \| end.

**Spacer** — `size` s (8dp) \| m (16dp) \| l (32dp).

### Actions

`{"action": "<core action>", "args": {...}}`. Args are literals or `{"ref": "item.…"}`. The
action names and their arguments are the P2 core action catalog; `navigate` with
`{"screen": "<screen id or native id>"}` is the one the default definition uses.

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
| `set_data_source` | `name`, `query` | Add or replace a data source |
| `remove_data_source` | `name` | Remove a data source |
| `set_theme` | `theme` | Merge into the theme (`null` resets a field) |
| `set_navigation` | `navigation` | Merge into navigation |
| `set_content_rules` | `rules` | Merge into content rules |

Errors are `{code, targetId, message, hint}`; codes are listed in `Errors.kt`
(for example `unknown_target`, `unknown_prop`, `invalid_enum`, `required_tab_missing`,
`multiple_paginating`).

## Default definition

Seeded on first start. The only thing copied from the old settings is `theme.mode` and
`theme.dynamicColor`, once; after that the definition is the only source of theme.
"Reset to default" commits this built-in definition as a new version (so it can be undone).

```json
{
  "schemaVersion": 1,
  "theme": {
    "mode": "system",
    "dynamicColor": true,
    "density": "comfortable",
    "cornerRadius": "medium",
    "typeScale": "default"
  },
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
        "screen": "native.library",
        "label": "Library",
        "icon": "library"
      }
    ],
    "startScreen": "home"
  },
  "contentRules": {
    "hideShorts": false,
    "blockedKeywords": [],
    "blockedChannels": []
  },
  "dataSources": {
    "continueWatching": {
      "source": "history",
      "params": {},
      "filters": {
        "titleContainsAny": [],
        "titleContainsNone": [],
        "channelIn": [],
        "channelNotIn": [],
        "watchState": "inProgress",
        "fieldEquals": {}
      },
      "sort": {
        "field": "lastWatchedAt"
      },
      "limit": 20
    },
    "latest": {
      "source": "feed",
      "params": {},
      "filters": {
        "titleContainsAny": [],
        "titleContainsNone": [],
        "channelIn": [],
        "channelNotIn": [],
        "fieldEquals": {}
      },
      "sort": {
        "field": "uploadedAt"
      },
      "limit": 50
    }
  },
  "screens": [
    {
      "id": "home",
      "title": "Morphix",
      "root": {
        "type": "container",
        "id": "home_root",
        "kind": "column",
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
                  "cardStyle": "compact",
                  "showUploadDate": false,
                  "whenEmpty": "hide"
                },
                "data": "continueWatching"
              }
            ]
          },
          {
            "type": "container",
            "id": "latest_section",
            "kind": "section",
            "title": "Latest",
            "children": [
              {
                "type": "component",
                "id": "latest_list",
                "component": "VideoList",
                "props": {
                  "layout": "list",
                  "cardStyle": "standard",
                  "paginate": true,
                  "whenEmpty": "message",
                  "emptyMessage": "Import your subscriptions or subscribe from a channel page to build your feed. Pull to refresh.",
                  "emptyAction": {
                    "label": "Import subscriptions",
                    "action": {
                      "action": "navigate",
                      "args": {
                        "screen": "native.library"
                      }
                    }
                  }
                },
                "data": "latest"
              }
            ]
          }
        ]
      }
    }
  ]
}
```

## Demo 1 patches

Applied in order on top of the default definition (debug panel: Library → Settings → Experience
debug → chip → Apply). Each one keeps the user's scroll position on Home and can be undone with one
tap from the snackbar.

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
      "id": "latest_list",
      "props": {
        "cardStyle": "compact"
      }
    }
  ]
}
```

### 3. Subscriptions first

Moves the Latest section above Continue watching.

```json
{
  "ops": [
    {
      "op": "move",
      "id": "latest_section",
      "parentId": "home_root",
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
