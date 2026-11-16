package com.morphix.runtime.definition

import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.core.api.WatchState
import com.morphix.runtime.definition.DefaultIds as Ids
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * The hand-written Demo 1 patches against [defaultExperience]. They are data, not code paths: the
 * debug panel offers them as presets and `docs/experience-schema.md` prints them verbatim.
 */
object DemoPatches {
    /** Step 1 — hide Shorts from discovery sources (feed, search, channel videos, related). */
    val hideShorts = Patch(
        listOf(PatchOp.SetContentRules(buildJsonObject { put("hideShorts", true) })),
    )

    /** Step 2 — Home's feed becomes a compact list. */
    val compactList = Patch(
        listOf(PatchOp.SetProps(Ids.LATEST_LIST, buildJsonObject { put("cardStyle", "compact") })),
    )

    /** Step 3 — subscriptions (the Latest feed section) first. */
    val subscriptionsFirst = Patch(
        listOf(PatchOp.Move(Ids.LATEST_SECTION, Ids.HOME_ROOT, 0)),
    )

    /** Step 4 — a dark teal theme with large corners. */
    val theme = Patch(
        listOf(
            PatchOp.SetTheme(
                buildJsonObject {
                    put("mode", "dark")
                    put("dynamicColor", false)
                    put("seedColor", JsonPrimitive("#00897B"))
                    put("cornerRadius", "large")
                },
            ),
        ),
    )

    /** Demo 2, step 1 — a tab over history, narrowed to unfinished videos about tutorials. */
    val unfinishedTutorials = Patch(
        listOf(
            PatchOp.SetDataSource(
                "unfinishedTutorials",
                QuerySpec.of(
                    Sources.HISTORY,
                    filters = VideoFilters(
                        watchState = WatchState.InProgress,
                        titleContainsAny = listOf("tutorial"),
                    ),
                    sort = SortSpec("lastWatchedAt"),
                    limit = 50,
                ),
            ),
            PatchOp.AddScreen(
                Screen(
                    "tutorials",
                    "Unfinished tutorials",
                    root = Node.Container(
                        "tutorials_root",
                        ContainerKind.Column,
                        children = listOf(
                            Node.Component(
                                "tutorials_list",
                                ComponentNames.VIDEO_LIST,
                                buildJsonObject {
                                    put("layout", "list")
                                    put("cardStyle", "compact")
                                    put("showUploadDate", false)
                                    put("whenEmpty", "message")
                                    put("emptyMessage", "Start a tutorial and it will wait here.")
                                },
                                data = "unfinishedTutorials",
                            ),
                        ),
                    ),
                ),
            ),
            PatchOp.SetNavigation(
                buildJsonObject {
                    put("tabs", tabs(listOf("tutorials")))
                },
            ),
        ),
    )

    /**
     * Demo 2, step 2 — a typed "Course" collection list plus one detail screen that serves every
     * track through its `collectionId` param.
     */
    val learningTracks = Patch(
        listOf(
            PatchOp.UpsertCollectionType(
                CollectionType(
                    id = "course",
                    name = "Course",
                    fields = listOf(
                        CollectionField("level", CollectionFieldType.Enum, listOf("beginner", "advanced")),
                    ),
                ),
            ),
            PatchOp.SetDataSource(
                "learningTracks",
                QuerySpec.of(
                    Sources.COLLECTIONS,
                    sort = SortSpec("progress", descending = true),
                    limit = 50,
                ),
            ),
            PatchOp.SetDataSource(
                "trackItems",
                QuerySpec(
                    source = Sources.COLLECTION,
                    params = mapOf(
                        "collectionId" to buildJsonObject { put("ref", "${ScreenParamRefs.PREFIX}collectionId") },
                    ),
                    sort = SortSpec("position"),
                    limit = 200,
                ),
            ),
            PatchOp.AddScreen(
                Screen(
                    "learn",
                    "Learning tracks",
                    root = Node.Container(
                        "learn_root",
                        ContainerKind.Column,
                        children = listOf(
                            Node.Component(
                                "learn_list",
                                ComponentNames.COLLECTION_LIST,
                                buildJsonObject {
                                    put("layout", "list")
                                    put("whenEmpty", "message")
                                    put("emptyMessage", "Create a collection of type Course in Settings to see it here.")
                                },
                                data = "learningTracks",
                                onItemClick = ActionSpec(
                                    "navigate",
                                    buildJsonObject {
                                        put("screen", JsonPrimitive("learnTrack"))
                                        putJsonObject("params") {
                                            putJsonObject("collectionId") { put("ref", "item.id") }
                                        }
                                    },
                                ),
                            ),
                        ),
                    ),
                ),
            ),
            PatchOp.AddScreen(
                Screen(
                    "learnTrack",
                    "Track",
                    root = Node.Container(
                        "track_root",
                        ContainerKind.Column,
                        children = listOf(
                            Node.Component(
                                "track_progress",
                                ComponentNames.COLLECTION_PROGRESS,
                                buildJsonObject { put("label", "Watched") },
                                data = "trackItems",
                            ),
                            Node.Component(
                                "track_list",
                                ComponentNames.VIDEO_LIST,
                                buildJsonObject {
                                    put("layout", "list")
                                    put("whenEmpty", "message")
                                    put("emptyMessage", "This track has no videos yet.")
                                },
                                data = "trackItems",
                            ),
                        ),
                    ),
                    params = listOf(ScreenParam("collectionId", required = true)),
                ),
            ),
            PatchOp.SetNavigation(
                buildJsonObject {
                    put("tabs", tabs(listOf("tutorials", "learn")))
                },
            ),
        ),
    )

    /** Demo 2, step 3 — the Library tab is gone; the shell menu keeps Settings/Undo/Reset reachable. */
    val removeLibraryTab = Patch(
        listOf(
            PatchOp.SetNavigation(
                buildJsonObject {
                    put("tabs", tabs(listOf("tutorials", "learn"), includeLibrary = false))
                },
            ),
        ),
    )

    /**
     * A video-screen patch: keep only the player, info and description. Applied while a video plays,
     * it reorders the screen without recreating the activity or interrupting playback.
     */
    val slimVideoScreen = Patch(
        listOf(
            PatchOp.SetVideoScreen(
                buildJsonObject {
                    put("sections", buildJsonArray {
                        add(JsonPrimitive("player"))
                        add(JsonPrimitive("info"))
                        add(JsonPrimitive("description"))
                    })
                },
            ),
        ),
    )

    /**
     * Demo 3 — finishing a video in a Course track marks it completed and starts the next one.
     * Replaces the default autoplay workflow so the two cannot both advance the track.
     */
    val continueLearningTrack = Patch(
        listOf(
            PatchOp.RemoveWorkflow(Ids.WORKFLOW_AUTOPLAY),
            PatchOp.UpsertWorkflow(
                Workflow(
                    id = "track-autoplay",
                    name = "Continue the learning track",
                    trigger = WorkflowTrigger("playback.completed"),
                    conditions = listOf(WorkflowCondition.InCollectionOfType("course")),
                    actions = listOf(
                        ActionSpec(
                            "history.markCompleted",
                            buildJsonObject { put("videoId", buildJsonObject { put("ref", "event.videoId") }) },
                        ),
                        ActionSpec(
                            "playNextInCollection",
                            buildJsonObject { put("collectionId", buildJsonObject { put("ref", "event.collectionId") }) },
                        ),
                    ),
                ),
            ),
        ),
    )

    /**
     * The schema v5 look-and-feel fields in one patch: a serif typeface, a vibrant red palette on
     * true black, outlined cards and tab labels only on the selected tab.
     */
    val editorialLook = Patch(
        listOf(
            PatchOp.SetTheme(
                buildJsonObject {
                    put("mode", "dark")
                    put("dynamicColor", false)
                    put("seedColor", JsonPrimitive("#D32F2F"))
                    put("colorStyle", "vibrant")
                    put("pureBlack", true)
                    put("fontFamily", "serif")
                    put("cardSurface", "outlined")
                },
            ),
            PatchOp.SetNavigation(buildJsonObject { put("labels", "selected") }),
        ),
    )

    /** Home, Search, optionally Library and the named Demo 2 screens as tab specs. */
    private fun tabs(extra: List<String>, includeLibrary: Boolean = true): JsonArray {
        val specs = listOf(
            Triple(Ids.TAB_HOME, Ids.HOME, "Home"),
            Triple("search", NativeScreens.SEARCH, "Search"),
            Triple("library", Ids.LIBRARY, "Library"),
            Triple("tutorials", "tutorials", "Tutorials"),
            Triple("learn", "learn", "Learn"),
        )
        val included = buildList {
            add(specs[0]); add(specs[1])
            specs.drop(2).forEach { spec ->
                if ((spec.first == "library" && includeLibrary) || spec.first in extra) add(spec)
            }
        }
        return buildJsonArray {
            included.forEach { (id, screen, label) ->
                add(
                    buildJsonObject {
                        put("id", id)
                        put("screen", screen)
                        put("label", label)
                        put(
                            "icon",
                            when (id) {
                                "search" -> "search"
                                "library" -> "library"
                                "learn" -> "list"
                                else -> "home"
                            },
                        )
                    },
                )
            }
        }
    }

    val all: List<Pair<String, Patch>> = listOf(
        "1. Hide Shorts" to hideShorts,
        "2. Compact list" to compactList,
        "3. Subscriptions first" to subscriptionsFirst,
        "4. Dark teal theme" to theme,
        "5. Unfinished tutorials" to unfinishedTutorials,
        "6. Learning tracks" to learningTracks,
        "7. Remove the Library tab" to removeLibraryTab,
        "8. Slim video screen" to slimVideoScreen,
        "9. Continue the learning track" to continueLearningTrack,
        "10. Editorial look" to editorialLook,
    )
}
