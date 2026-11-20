package com.morphix.runtime.definition

import com.morphix.core.api.Action
import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The reference multi-part request: "a Rust learning workspace with learning progress, recently
 * watched Rust videos, saved tutorials, topics not yet covered, and progress updated automatically
 * after a tutorial". Hand-written first so the agent, the renderer and the workflow engine can be
 * tested against the same shape.
 *
 * What it can build: a typed Rust track, a workspace screen with progress, the track's items, the
 * Rust videos in history and a saved-tutorials collection, plus a completion workflow. What it
 * cannot: "topics not yet covered" (no source returns enum values that have no completed item).
 */
object RustWorkspace {
    const val TYPE = "rust-track"
    const val TRACK = "rust-learning"
    const val SAVED = "rust-saved"
    const val SCREEN = "rust_workspace"
    const val TAB = "rust"

    val patch: Patch = Patch(
        listOf(
            PatchOp.UpsertCollectionType(
                CollectionType(
                    id = TYPE,
                    name = "Rust track",
                    fields = listOf(
                        CollectionField("topic", CollectionFieldType.Text),
                        CollectionField("status", CollectionFieldType.Enum, listOf("to_learn", "learning", "done")),
                    ),
                ),
            ),
            PatchOp.SetDataSource(
                "rustItems",
                QuerySpec.of(Sources.COLLECTION, params = mapOf("collectionId" to TRACK), sort = SortSpec("position"), limit = 100),
            ),
            PatchOp.SetDataSource(
                "rustRecent",
                QuerySpec.of(Sources.HISTORY, params = mapOf("q" to "rust"), limit = 20),
            ),
            PatchOp.SetDataSource(
                "rustSaved",
                QuerySpec.of(Sources.COLLECTION, params = mapOf("collectionId" to SAVED), sort = SortSpec("position"), limit = 50),
            ),
            PatchOp.SetDataSource(
                "rustDone",
                QuerySpec.of(
                    Sources.COLLECTION,
                    params = mapOf("collectionId" to TRACK),
                    filters = VideoFilters(fieldEquals = mapOf("status" to "done")),
                    sort = SortSpec("position"),
                    limit = 50,
                ),
            ),
            PatchOp.AddScreen(
                Screen(
                    SCREEN,
                    "Rust learning",
                    root = Node.Container(
                        "rust_root",
                        ContainerKind.Column,
                        children = listOf(
                            section("rust_progress_section", "Progress", progress("rust_progress")),
                            section(
                                "rust_continue_section",
                                "Tutorials",
                                videoList("rust_continue", "rustItems", "No Rust tutorials yet."),
                            ),
                            section(
                                "rust_recent_section",
                                "Recently watched Rust videos",
                                videoList("rust_recent", "rustRecent", "No recently watched Rust videos."),
                            ),
                            section(
                                "rust_saved_section",
                                "Saved tutorials",
                                videoList("rust_saved", "rustSaved", "No saved Rust tutorials."),
                            ),
                            section(
                                "rust_finished_section",
                                "Finished",
                                videoList("rust_finished", "rustDone", "Finish a tutorial and it will appear here."),
                            ),
                        ),
                    ),
                ),
            ),
            PatchOp.UpsertWorkflow(
                Workflow(
                    id = "rust-track-status",
                    name = "Update the Rust track when a tutorial finishes",
                    trigger = WorkflowTrigger("playback.completed"),
                    conditions = listOf(WorkflowCondition.InCollectionOfType(TYPE)),
                    actions = listOf(
                        // Idempotent: a repeated completion writes the same status again.
                        ActionSpec(
                            "item.setField",
                            buildJsonObject {
                                put("collectionId", buildJsonObject { put("ref", "event.collectionId") })
                                put("videoId", buildJsonObject { put("ref", "event.videoId") })
                                put("key", "status")
                                put("value", "done")
                            },
                        ),
                    ),
                ),
            ),
            PatchOp.SetNavigation(navigationWithRustTab()),
        ),
    )

    /**
     * The user-data half of the same request. Ids must come from a preview_query result, so they
     * are passed in rather than written into the patch.
     */
    fun actions(tutorialIds: List<String>, savedIds: List<String>): List<Action> = buildList {
        add(Action.CollectionCreate(id = TRACK, name = "Rust learning", type = TYPE))
        tutorialIds.forEach { add(Action.CollectionAddItem(TRACK, it)) }
        tutorialIds.forEachIndexed { index, id ->
            // A simple real use of the two fields: the first half is the basics, the rest advanced.
            add(Action.ItemSetField(TRACK, id, "topic", if (index < tutorialIds.size / 2) "basics" else "advanced"))
            add(Action.ItemSetField(TRACK, id, "status", "to_learn"))
        }
        add(Action.CollectionCreate(id = SAVED, name = "Rust saved tutorials"))
        savedIds.forEach { add(Action.CollectionAddItem(SAVED, it)) }
    }

    /** The part of the request the app cannot do yet, worded for the card. */
    const val UNSUPPORTED_REASON =
        "There is no source for the topics no completed tutorial covers yet, so this list cannot be built."

    private fun section(id: String, title: String, child: Node) = Node.Container(
        id,
        ContainerKind.Section,
        title = title,
        children = listOf(child),
    )

    private fun progress(id: String) = Node.Component(
        id,
        ComponentNames.COLLECTION_PROGRESS,
        buildJsonObject { put("label", "Tutorials watched") },
        data = "rustItems",
    )

    private fun videoList(id: String, data: String, empty: String) = Node.Component(
        id,
        ComponentNames.VIDEO_LIST,
        buildJsonObject {
            put("layout", "list")
            put("whenEmpty", "message")
            put("emptyMessage", empty)
        },
        data = data,
    )

    /** The existing tabs plus one for the workspace, keeping the app's start screen. */
    private fun navigationWithRustTab(): JsonObject {
        val current = DefinitionJson.encodeToJsonElement(Navigation.serializer(), defaultExperience().navigation).jsonObject
        val tabs = (current["tabs"] as? JsonArray).orEmpty()
        return buildJsonObject {
            put(
                "tabs",
                JsonArray(
                    tabs + buildJsonObject {
                        put("id", TAB)
                        put("screen", SCREEN)
                        put("label", "Rust")
                        put("icon", JsonPrimitive("school"))
                    },
                ),
            )
            current["startScreen"]?.let { put("startScreen", it) }
            current["labels"]?.let { put("labels", it) }
        }
    }
}
