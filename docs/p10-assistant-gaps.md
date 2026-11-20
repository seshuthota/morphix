# P10 — what the Rust workspace case needs, and what is missing

The reference request:

> a Rust learning workspace: learning progress, recently watched Rust videos, saved tutorials,
> topics not yet covered, and progress updated automatically after a tutorial

The hand-written proposal is `RustWorkspace` in
`runtime/definition/src/testFixtures/kotlin/com/morphix/runtime/definition/RustWorkspace.kt`.
It is a normal `Patch` plus a list of `Action`s whose video ids come from `preview_query`.

## Built with existing blocks

| Part of the request | How it is built |
|---|---|
| Learning progress | `CollectionProgress` over the track's items (`collection` source). The count is the items' own `watchState`, which comes from watch history, not a counter, so a repeated completion event cannot inflate it. |
| The track itself | A collection type `rust-track` (`topic` text, `status` enum) and a `rust-learning` collection filled from `preview_query`; the actions set `topic` (basics/advanced) and `status=to_learn`. |
| Recently watched Rust videos | `history` source with the existing optional `q` param (`q: "rust"`), which searches titles and channel names. |
| Saved tutorials | A second collection, `rust-saved`, plus a `collection` source and a list. |
| Automatic progress | A `playback.completed` workflow with `inCollectionOfType(rust-track)` and `item.setField status=done` on `event.collectionId`/`event.videoId`. Setting the same value again is idempotent. The screen's **Finished** list reads `fieldEquals status=done`, so the workflow's write is visible. |
| Reachable screen | `add_screen` plus one tab in `set_navigation`. |

## What the workflow does, and what it does not

The progress bar is driven by history (`watchState`), which the kernel updates when a video
completes. The workflow's `status=done` is shown by the separate **Finished** list; it is not what
moves the bar. With pause-history on, the bar does not move while the workflow still writes the
field. Both are item state, and neither is a workflow counter, so a repeated completion event
cannot inflate them. The fixture sets both fields (`topic`, `status`) to show that typed item fields
are usable.

## Real gaps found

- **"Topics not yet covered" is unsupported.** No source returns the enum values of a collection type
  that have no completed item. A list of the type's enum values would need a new source (or an
  aggregate), not a patch. The Assistant must say so; the reference requirements mark it
  `unsupported` with a reason.
- **A per-topic breakdown is not possible without typed references.** The track can hold a `topic`
  field per video, but "progress by topic" needs grouping or references between items. The request
  as worded does not require it, so no reference type is added in this phase.
- **The workspace screen binds one known collection id.** The Assistant chooses the id when it
  creates the collection, so the data source can name it. A reusable "any collection of type X"
  detail screen needs the existing `collectionId` screen param and a collection list to navigate
  from; it works, but the richer "workspace" is only a screen plus sources and a workflow.
- **No grouping entity was needed.** One screen, two collections, four data sources and one
  workflow cover every supported part of the request in the current model.

These findings are the evidence the plan asked for before considering collection references or a
workspace/experience entity; neither is built in P10.
