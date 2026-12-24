package com.morphix.agent

import com.morphix.core.api.Action
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.core.api.WatchState
import com.morphix.runtime.definition.ActionSpec
import com.morphix.runtime.definition.CardStyleSpec
import com.morphix.runtime.definition.CardSurface
import com.morphix.runtime.definition.ChannelHeaderSpec
import com.morphix.runtime.definition.ChannelListSpec
import com.morphix.runtime.definition.ColorStyle
import com.morphix.runtime.definition.ComponentNames
import com.morphix.runtime.definition.CornerRadius
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.DefinitionPipeline
import com.morphix.runtime.definition.DemoPatches
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.FontFamilySpec
import com.morphix.runtime.definition.ListLayout
import com.morphix.runtime.definition.NavLabels
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchResult
import com.morphix.runtime.definition.QuerySpec
import com.morphix.runtime.definition.RustWorkspace
import com.morphix.runtime.definition.SearchAndChannel
import com.morphix.runtime.definition.ThemeMode
import com.morphix.runtime.definition.VideoListSpec
import com.morphix.runtime.definition.VideoSection
import com.morphix.runtime.definition.Workflow
import com.morphix.runtime.definition.WorkflowCondition
import com.morphix.runtime.definition.allNodes
import com.morphix.runtime.definition.components
import com.morphix.runtime.definition.defaultExperience
import com.morphix.runtime.definition.findNode
import com.morphix.runtime.definition.refPath
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The request suite: about twenty requests per acceptance demo, including ambiguous and impossible
 * ones. Cases assert on the resulting definition or data actions, so any model that does the right
 * thing passes however it words its patch. [EvalCase.scripted] is false when the keyword stand-in
 * has no rule for the request; a real model runs every case.
 */
object EvalCases {

    private fun Experience.with(vararg patches: Patch): Experience =
        patches.fold(this) { e, patch -> (DefinitionPipeline.apply(e, patch) as PatchResult.Applied).experience }

    private fun style(e: Experience) =
        VideoListSpec.of(e.component(DefaultIds.FOR_YOU_LIST)!!).cardStyle

    /** The first shelf of the Home tab. */
    private fun firstSection(e: Experience) =
        (e.findNode(DefaultIds.HOME_TAB)!!.second as Node.Container).children.first().id

    private fun changes(requirements: RequirementCheck? = null, check: (Experience) -> Boolean) =
        Expectation.Changes({ _, after -> check(after) }, requirements)

    /** One card that changes the definition and runs actions. */
    private fun combined(
        requirements: RequirementCheck? = null,
        actions: (List<Action>) -> Boolean,
        changes: (Experience) -> Boolean,
    ) = Expectation.Combined({ _, after -> changes(after) }, actions, requirements)

    private fun Experience.component(id: String): Node.Component? =
        findNode(id)?.second as? Node.Component

    private fun Experience.allComponents(): List<Node.Component> = screens.flatMap { it.root.components() }

    private fun Experience.queryOf(node: Node.Component): QuerySpec? = node.data?.let { dataSources[it] }

    /** Components whose bound data source satisfies [predicate]. */
    private fun Experience.bound(predicate: (QuerySpec) -> Boolean): List<Node.Component> =
        allComponents().filter { queryOf(it)?.let(predicate) == true }

    private fun Experience.hasSource(predicate: (QuerySpec) -> Boolean): Boolean = dataSources.values.any(predicate)

    private fun QuerySpec.param(name: String): String? =
        (params[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun Workflow.runs(action: String): Boolean = actions.any { it.action == action }

    private fun Workflow.action(action: String): ActionSpec? = actions.firstOrNull { it.action == action }

    private fun Workflow.hasCondition(check: (WorkflowCondition) -> Boolean): Boolean = conditions.any(check)

    private fun ActionSpec.ref(name: String): String? = refPath(args[name])

    private fun ActionSpec.literal(name: String): String? =
        (args[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun Experience.workflowOn(event: String, check: (Workflow) -> Boolean = { true }): Workflow? =
        workflows.firstOrNull { it.trigger.event in sameMoment(event) && check(it) }

    /** "When I finish a video" is right on either event; validation keeps what plays next off video.finished. */
    private fun sameMoment(event: String) = if (event == "playback.completed") setOf(event, "video.finished") else setOf(event)

    private fun Experience.markedCompleted() = workflowOn("playback.completed") {
        it.action("history.markCompleted")?.ref("videoId") == "event.videoId"
    }

    private val demo2 = defaultExperience().with(DemoPatches.unfinishedTutorials, DemoPatches.learningTracks)

    /** The reference workspace, for the "change it without losing its data" case. */
    private val rustWorkspace = defaultExperience().with(RustWorkspace.patch)

    /** The default definition with no automatic behaviour, so a new workflow cannot pass by accident. */
    private val noWorkflows = defaultExperience().copy(workflows = emptyList())

    /** Canned user data and search results for the cases that touch collections and data sources. */
    val rows: Map<String, List<Row>> = mapOf(
        Sources.COLLECTIONS to listOf(
            Row.Collection("weekend", "Weekend", itemCount = 2, completedCount = 0),
            Row.Collection("course-rust", "Rust basics", type = "course", itemCount = 4, completedCount = 1),
        ),
        Sources.COLLECTION to listOf(
            Row.Video("rust1", "https://youtube.com/watch?v=rust1", "Rust ownership", channelId = "uc-rust", channelName = "Rusty"),
            Row.Video("rust2", "https://youtube.com/watch?v=rust2", "Rust borrowing", channelId = "uc-rust", channelName = "Rusty"),
        ),
        Sources.TOPIC to (1..12).map {
            Row.Video(
                "topic$it",
                "https://youtube.com/watch?v=topic$it",
                "New paper explained $it",
                channelName = "Paper Club",
                viewCount = 9_000
            )
        },
        Sources.SEARCH to (1..6).map {
            Row.Video(
                "chess$it",
                "https://youtube.com/watch?v=chess$it",
                "Chess opening $it",
                channelId = "uc-chess",
                channelName = "Chess Club"
            )
        },
        Sources.HISTORY to listOf(
            Row.Video(
                "tut1",
                "https://youtube.com/watch?v=tut1",
                "Kotlin coroutines tutorial",
                channelId = "uc-kotlin",
                channelName = "Kotlin Daily",
                watchState = WatchState.InProgress
            ),
            Row.Video(
                "tut2",
                "https://youtube.com/watch?v=tut2",
                "Rust ownership tutorial",
                channelId = "uc-rust",
                channelName = "Rusty",
                watchState = WatchState.InProgress
            ),
            Row.Video(
                "cook1",
                "https://youtube.com/watch?v=cook1",
                "Cooking pasta in 10 minutes",
                channelId = "uc-cook",
                channelName = "Kitchen Lab",
                watchState = WatchState.Completed
            ),
            Row.Video(
                "guitar1",
                "https://youtube.com/watch?v=guitar1",
                "Guitar basics for beginners",
                channelId = "uc-music",
                channelName = "Guitar School"
            ),
        ),
        Sources.FEED to listOf(
            Row.Video(
                "feed1",
                "https://youtube.com/watch?v=feed1",
                "Weekly news",
                channelId = "uc-news",
                channelName = "News Now",
                uploadedAt = 1_700_000_000_000
            ),
            Row.Video(
                "feed2",
                "https://youtube.com/watch?v=feed2",
                "New camera review",
                channelId = "uc-tech",
                channelName = "Tech Lab",
                uploadedAt = 1_700_100_000_000
            ),
        ),
        Sources.WATCHED_CHANNELS to listOf(
            Row.Channel("uc-kotlin", "https://youtube.com/@kotlin", "Kotlin Daily", playedMs = 7_800_000),
            Row.Channel("uc-tech", "https://youtube.com/@techlab", "Tech Lab", playedMs = 2_400_000),
        ),
        Sources.WATCH_DAYS to (0..6).map { Row.Day(20_439L + it, playedMs = it * 600_000L, videoCount = it, streak = it) },
        Sources.SUBSCRIPTIONS to listOf(
            Row.Channel("uc-kotlin", "https://youtube.com/@kotlin", "Kotlin Daily", subscribedAt = 1_700_000_000_000),
            Row.Channel("uc-tech", "https://youtube.com/@techlab", "Tech Lab", subscribedAt = 1_700_100_000_000),
        ),
        Sources.RECOMMENDED to (1..6).map {
            Row.Video(
                "rec$it",
                "https://youtube.com/watch?v=rec$it",
                "Recommended video $it",
                channelId = "uc-rec",
                channelName = "Discover"
            )
        },
        Sources.TRENDING to (1..6).map {
            Row.Video("hot$it", "https://youtube.com/watch?v=hot$it", "Trending video $it", channelId = "uc-hot", channelName = "Charts")
        },
        Sources.CHANNEL_VIDEOS to (1..3).map {
            Row.Video(
                "chan$it",
                "https://youtube.com/watch?v=chan$it",
                "Channel video $it",
                channelId = "uc-tech",
                channelName = "Tech Lab"
            )
        },
        Sources.RELATED to (1..3).map {
            Row.Video("rel$it", "https://youtube.com/watch?v=rel$it", "Related video $it", channelId = "uc-rel", channelName = "More")
        },
    )

    private val searchIds = rows.getValue(Sources.SEARCH).map { (it as Row.Video).id }.toSet()

    // ---------------------------------------------------------------------------------------------
    // Demo 1 — layout and theme

    private val demo1: List<EvalCase> = listOf(
        EvalCase("hide shorts", DemoFamily.Layout, "Hide Shorts everywhere", changes { it.contentRules.hideShorts }),
        EvalCase("hide shorts, casual", DemoFamily.Layout, "i dont want to see shorts", changes { it.contentRules.hideShorts }),
        EvalCase(
            "show shorts again",
            DemoFamily.Layout,
            "bring Shorts back",
            changes { !it.contentRules.hideShorts },
            start = defaultExperience().with(DemoPatches.hideShorts),
        ),
        EvalCase("shorts, ambiguous", DemoFamily.Layout, "what about shorts?", Expectation.NoChange("Shorts")),
        EvalCase(
            "compact list",
            DemoFamily.Layout,
            "Make the For you feed a compact list",
            changes { style(it) == CardStyleSpec.Compact },
        ),
        EvalCase("large cards", DemoFamily.Layout, "I want bigger cards", changes { style(it) == CardStyleSpec.Large }),
        EvalCase(
            "for you first",
            DemoFamily.Layout,
            "On Home, put For you above everything else",
            changes { firstSection(it) == DefaultIds.FOR_YOU_SECTION },
        ),
        EvalCase(
            "continue watching first",
            DemoFamily.Layout,
            "continue watching should be first",
            changes { firstSection(it) == DefaultIds.CONTINUE_SECTION },
            start = defaultExperience().with(DemoPatches.forYouFirst),
        ),
        EvalCase("dark theme", DemoFamily.Layout, "switch to dark mode", changes { it.theme.mode == ThemeMode.Dark }),
        EvalCase(
            "dark teal rounded",
            DemoFamily.Layout,
            "A dark teal theme with rounded corners",
            // Any teal will do: a seed colour is set and the wallpaper palette is off.
            changes {
                it.theme.mode == ThemeMode.Dark && it.theme.seedColor != null && !it.theme.dynamicColor &&
                    it.theme.cornerRadius == CornerRadius.Large
            },
        ),
        EvalCase("theme, ambiguous", DemoFamily.Layout, "change the theme", Expectation.NoChange("colour")),
        EvalCase("serif font", DemoFamily.Layout, "use a serif font everywhere", changes { it.theme.fontFamily == FontFamilySpec.Serif }),
        EvalCase(
            "true black",
            DemoFamily.Layout,
            "make it true black for my amoled screen",
            changes { it.theme.pureBlack && it.theme.mode == ThemeMode.Dark },
        ),
        EvalCase(
            "outlined cards",
            DemoFamily.Layout,
            "give the video cards an outline",
            changes {
                it.theme.cardSurface ==
                    CardSurface.Outlined
            }
        ),
        EvalCase("square corners", DemoFamily.Layout, "square corners please", changes { it.theme.cornerRadius == CornerRadius.None }),
        EvalCase("light mode", DemoFamily.Layout, "I prefer light mode", changes { it.theme.mode == ThemeMode.Light }),
        EvalCase("speed", DemoFamily.Layout, "start videos at 1.5x", changes { it.videoScreen.player.defaultSpeed == 1.5f }),
        EvalCase(
            "hide comments",
            DemoFamily.Layout,
            "hide the comments under videos",
            changes {
                VideoSection.Comments !in it.videoScreen.sections && VideoSection.Related in it.videoScreen.sections
            }
        ),
        EvalCase(
            "remove a tab",
            DemoFamily.Layout,
            "remove the Library tab",
            changes { e ->
                e.navigation.tabs.none { it.id == "library" }
            }
        ),
        EvalCase(
            "tab labels on the selected tab only",
            DemoFamily.Layout,
            "only show the tab names on the tab I'm on",
            changes { it.navigation.labels == NavLabels.Selected },
            scripted = false,
        ),
        EvalCase(
            "impossible: download folder",
            DemoFamily.Layout,
            "save my downloads to the SD card",
            Expectation.NoChange("download"),
            scripted = false,
        ),
        EvalCase(
            "impossible: app icon",
            DemoFamily.Layout,
            "change the app icon to a red play button",
            Expectation.NoChange("icon"),
            scripted = false,
        ),
        EvalCase(
            "video: summarise the one playing",
            DemoFamily.Layout,
            "summarise this video",
            Expectation.NoChange(fromVideo = true),
            scripted = false,
        ),
        EvalCase(
            "video: explain what was said",
            DemoFamily.Layout,
            "why does it go in the fridge?",
            Expectation.NoChange(fromVideo = true),
            scripted = false,
        ),
        EvalCase(
            "layout: switch to a saved one",
            DemoFamily.Layout,
            "switch to my evening layout",
            Expectation.NoChange(offers = "Evening"),
            scripted = false,
        ),
        EvalCase(
            "layout: save this one",
            DemoFamily.Layout,
            "save how the app looks now as Work",
            Expectation.NoChange(saves = "Work"),
            scripted = false,
        ),
        EvalCase(
            "layout: one that is not saved",
            DemoFamily.Layout,
            "switch to my gym layout",
            Expectation.NoChange(),
            scripted = false,
        ),
    )

    // ---------------------------------------------------------------------------------------------
    // Demo 2 — custom screens, data sources and collections

    private val collectionCases: List<EvalCase> = listOf(
        EvalCase(
            "create a collection",
            DemoFamily.Create,
            "Create a collection called Rainy day",
            Expectation.Actions { actions ->
                actions.size == 1 && (actions.single() as? Action.CollectionCreate)?.name.equals("Rainy day", ignoreCase = true)
            },
        ),
        EvalCase(
            "collection from a search",
            DemoFamily.Create,
            "Make a collection of chess opening videos",
            Expectation.Actions { actions ->
                val created = actions.filterIsInstance<Action.CollectionCreate>().singleOrNull()
                val added = actions.filterIsInstance<Action.CollectionAddItem>()
                created != null && added.size >= 3 && added.all { it.collectionId == created.id && it.videoId in searchIds } &&
                    actions.size == added.size + 1
            },
        ),
        EvalCase(
            "add to an existing collection",
            DemoFamily.Create,
            "Add chess opening videos to my Weekend collection",
            Expectation.Actions { actions ->
                actions.isNotEmpty() &&
                    actions.all { it is Action.CollectionAddItem && it.collectionId == "weekend" && it.videoId in searchIds }
            },
        ),
        EvalCase(
            "add to an unknown collection",
            DemoFamily.Create,
            "Add chess opening videos to my Holiday collection",
            Expectation.NoChange("Holiday"),
        ),
        EvalCase(
            "rename a collection",
            DemoFamily.Create,
            "Rename my Weekend collection to Saturday",
            Expectation.Actions { actions ->
                val rename = actions.singleOrNull() as? Action.CollectionRename
                rename != null && rename.collectionId == "weekend" && rename.name.contains("Saturday", ignoreCase = true)
            },
            scripted = false,
        ),
        EvalCase(
            "delete a collection",
            DemoFamily.Create,
            "Delete my Weekend collection",
            Expectation.Actions { actions ->
                (actions.singleOrNull() as? Action.CollectionDelete)?.collectionId == "weekend"
            },
            scripted = false,
        ),
        EvalCase(
            "chess screen with a collection",
            DemoFamily.Create,
            "Make a chess screen and a collection of chess videos",
            combined(
                requirements = RequirementCheck(done = setOf("screen", "collection")),
                actions = { list ->
                    list.any { it is Action.CollectionCreate } && list.any { it is Action.CollectionAddItem }
                },
            ) { e ->
                e.screens.size > defaultExperience().screens.size
            },
        ),
        EvalCase(
            "typed collection",
            DemoFamily.Create,
            // Not "Rust basics": the canned rows already have that course, and a good model says so.
            "Create a Course collection called Go basics",
            Expectation.Actions { actions ->
                val create = actions.singleOrNull() as? Action.CollectionCreate
                create != null && create.type == "course" && create.name.contains("Go", ignoreCase = true)
            },
            start = demo2,
            scripted = false,
        ),
        EvalCase("collection, ambiguous", DemoFamily.Create, "Make me a collection", Expectation.NoChange("collection")),
        EvalCase(
            "impossible: import a streaming watchlist",
            DemoFamily.Create,
            "Import my Netflix watchlist",
            Expectation.NoChange("Netflix"),
            scripted = false
        ),
    )

    /** Player, download and settings actions: data actions the user confirms, like collections. */
    private val playerCases: List<EvalCase> = listOf(
        EvalCase(
            "sleep timer",
            DemoFamily.Create,
            "stop playing in 30 minutes",
            Expectation.Actions { actions ->
                val sleep = actions.singleOrNull() as? Action.PlayerSleep
                sleep != null && sleep.minutes == 30 && sleep.mode == "pause"
            },
            scripted = false,
        ),
        EvalCase(
            "sleep at the end of the video",
            DemoFamily.Create,
            "Stop playback when this video finishes",
            Expectation.Actions { actions -> actions.singleOrNull() == Action.PlayerSleepEndOfItem },
            scripted = false,
        ),
        EvalCase(
            "audio only",
            DemoFamily.Create,
            "I'm putting my phone in my pocket, just play the sound",
            Expectation.Actions { actions -> (actions.singleOrNull() as? Action.PlayerAudioOnly)?.enabled == true },
            scripted = false,
        ),
        EvalCase(
            "skip sponsors",
            DemoFamily.Create,
            "skip the sponsor segments in videos",
            Expectation.Actions { actions ->
                val set = actions.singleOrNull() as? Action.SettingsSet
                set != null && set.key == "sponsorBlock" && set.enabled
            },
            scripted = false,
        ),
        EvalCase(
            "pause watch history",
            DemoFamily.Create,
            "Stop saving what I watch for a while",
            Expectation.Actions { actions ->
                val set = actions.singleOrNull() as? Action.SettingsSet
                set != null && set.key == "pauseHistory" && set.enabled
            },
            scripted = false,
        ),
        EvalCase(
            "download the current video",
            DemoFamily.Create,
            "Save this video so I can watch it offline",
            Expectation.Actions { actions -> (actions.singleOrNull() as? Action.DownloadSave)?.videoId == null && actions.size == 1 },
            scripted = false,
        ),
        EvalCase(
            "cancel the sleep timer",
            DemoFamily.Create,
            "Cancel the sleep timer",
            Expectation.Actions { actions -> actions.singleOrNull() == Action.PlayerCancelSleep },
            scripted = false,
        ),
        EvalCase(
            "autoplay next off",
            DemoFamily.Create,
            "Turn off autoplay next",
            Expectation.Actions { actions ->
                val set = actions.singleOrNull() as? Action.SettingsSet
                set != null && set.key == "autoplayNext" && !set.enabled
            },
            scripted = false,
        ),
        EvalCase(
            "picture in picture off",
            DemoFamily.Create,
            "Turn off picture in picture",
            Expectation.Actions { actions ->
                val set = actions.singleOrNull() as? Action.SettingsSet
                set != null && set.key == "pictureInPicture" && !set.enabled
            },
            scripted = false,
        ),
    )

    private val customScreens: List<EvalCase> = listOf(
        EvalCase(
            "unfinished tutorials dashboard",
            DemoFamily.Create,
            "Make a dashboard of all my unfinished tutorials",
            changes { e ->
                e.hasSource {
                    it.source == Sources.HISTORY && it.filters.watchState == WatchState.InProgress &&
                        it.filters.titleContainsAny.any { term -> term.contains("tutorial", ignoreCase = true) }
                } && e.bound {
                    it.source == Sources.HISTORY && it.filters.watchState == WatchState.InProgress &&
                        it.filters.titleContainsAny.any { term -> term.contains("tutorial", ignoreCase = true) }
                }.isNotEmpty()
            },
            scripted = false,
        ),
        EvalCase(
            "in-progress screen",
            DemoFamily.Create,
            "Give me a screen with the videos I'm part-way through",
            changes { e ->
                e.screens.filter { it.id != DefaultIds.HOME }.any { screen ->
                    screen.root.components().any { node ->
                        e.queryOf(node)?.let {
                            it.source == Sources.HISTORY &&
                                it.filters.watchState == WatchState.InProgress
                        } ==
                            true
                    }
                }
            },
            scripted = false,
        ),
        EvalCase(
            "For you on Subscriptions",
            DemoFamily.Create,
            "Add a For you section to my Subscriptions screen",
            changes { e ->
                e.screen(DefaultIds.SUBSCRIPTIONS)!!.root.components().any { e.queryOf(it)?.source == Sources.RECOMMENDED }
            },
            scripted = false,
        ),
        EvalCase(
            "For you shorter",
            DemoFamily.Create,
            "Only load 20 videos for For you, not 50",
            changes { e ->
                e.bound { it.source == Sources.RECOMMENDED && it.limit == 20 }.isNotEmpty()
            },
            scripted = false,
        ),
        EvalCase(
            "history under ten minutes",
            DemoFamily.Create,
            "Only show History videos shorter than 10 minutes",
            changes { e ->
                e.queryOf(e.component(DefaultIds.LIBRARY_HISTORY_LIST)!!)?.let {
                    it.source == Sources.HISTORY && it.filters.durationMaxSec == 600L
                } == true
            },
            scripted = false,
        ),
        EvalCase(
            "trending music screen",
            DemoFamily.Create,
            "Add a screen for the music chart",
            changes { e ->
                e.screens.filter { it.id != DefaultIds.HOME }.any { screen ->
                    screen.root.components().any { node ->
                        val query = e.queryOf(node)
                        query != null && query.source == Sources.TRENDING && query.param("category") == "music"
                    }
                }
            },
            scripted = false,
        ),
        EvalCase(
            "collections count on Library",
            DemoFamily.Create,
            "Show how many collections I have above the list on Library's Collections tab",
            changes { e ->
                e.screen(DefaultIds.LIBRARY)!!.root.components().any { node ->
                    node.component == "Stat" && e.queryOf(node)?.source == Sources.COLLECTIONS
                }
            },
            scripted = false,
        ),
        EvalCase(
            "Play next on a For you tab",
            DemoFamily.Create,
            "Add a For you tab to Library with Play next on each card",
            changes { e ->
                e.screen(DefaultIds.LIBRARY)!!.root.components().any { node ->
                    e.queryOf(node)?.source == Sources.RECOMMENDED && node.itemActions.any {
                        it.action.action == "queue.playNext" && refPath(it.action.args["videoId"]) == "item.id"
                    }
                }
            },
            scripted = false,
        ),
        EvalCase(
            "Not interested on a For you tab",
            DemoFamily.Create,
            "Add a For you tab to Library where I can say I'm not interested in a video",
            changes { e ->
                e.screen(DefaultIds.LIBRARY)!!.root.components().any { node ->
                    e.queryOf(node)?.source == Sources.RECOMMENDED && node.itemActions.any {
                        it.action.action == "recommendations.notInterested" && refPath(it.action.args["videoId"]) == "item.id"
                    }
                }
            },
            scripted = false,
        ),
        EvalCase(
            "three-column history grid",
            DemoFamily.Create,
            "Make a screen showing my history in a three-column grid",
            changes { e ->
                e.bound { it.source == Sources.HISTORY }.any { node ->
                    val spec = VideoListSpec.of(node)
                    spec.layout == ListLayout.Grid && spec.columns == 3
                }
            },
            scripted = false,
        ),
        EvalCase(
            "unwatched in a collection",
            DemoFamily.Create,
            "Add a list to Home with the videos I haven't watched in my Weekend collection",
            changes { e ->
                e.bound {
                    it.source == Sources.COLLECTION && it.param("collectionId") == "weekend" &&
                        (it.filters.watchState == WatchState.Unwatched || it.filters.completed == false)
                }.isNotEmpty()
            },
            scripted = false,
        ),
    )

    // ---------------------------------------------------------------------------------------------
    // Demo 3 — workflows

    private val workflows: List<EvalCase> = listOf(
        EvalCase(
            "course autoplay",
            DemoFamily.Behave,
            "When I finish a video in one of my Course collections, mark it completed and play the next one",
            // One automation or one for each half: both do what was asked.
            changes { e ->
                listOf("history.markCompleted", "playNextInCollection").all { action ->
                    e.workflowOn("playback.completed") { workflow ->
                        workflow.hasCondition { it is WorkflowCondition.InCollectionOfType && it.type == "course" } && workflow.runs(action)
                    } != null
                }
            },
            start = demo2,
            scripted = false,
        ),
        EvalCase(
            "mark completed on end",
            DemoFamily.Behave,
            "When a video finishes, mark it watched",
            changes { e -> e.markedCompleted() != null },
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "play a related video on end",
            DemoFamily.Behave,
            "When a video ends, play the video YouTube recommends next",
            changes { e ->
                e.workflowOn("playback.completed") {
                    it.action("playRelated")?.ref("videoId") == "event.videoId"
                } != null
            },
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "stop related autoplay",
            DemoFamily.Behave,
            "Remove the workflow that autoplays a related video",
            changes { e -> e.workflows.none { it.id == DefaultIds.WORKFLOW_AUTOPLAY_RELATED } },
            scripted = false,
        ),
        EvalCase(
            "disable collection autoplay",
            DemoFamily.Behave,
            "Disable the workflow that continues the next video in a collection",
            changes { e ->
                val workflow = e.workflows.firstOrNull { it.id == DefaultIds.WORKFLOW_AUTOPLAY }
                workflow == null || !workflow.enabled
            },
            scripted = false,
        ),
        EvalCase(
            "message on a collection change",
            DemoFamily.Behave,
            "Whenever one of my collections changes, show a message saying Collection updated",
            changes { e -> e.workflowOn("collection.changed") { it.runs("showMessage") } != null },
            scripted = false,
        ),
        EvalCase(
            "message on subscribe",
            DemoFamily.Behave,
            "When I subscribe to a channel, show a message saying Subscribed",
            changes { e -> e.workflowOn("subscription.changed") { it.runs("showMessage") } != null },
            scripted = false,
        ),
        EvalCase(
            "message after a feed refresh",
            DemoFamily.Behave,
            "When a feed refresh finishes, show a message saying Feed updated",
            changes { e -> e.workflowOn("feed.refreshed") { it.runs("showMessage") } != null },
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "add a finished video to a collection",
            DemoFamily.Behave,
            "When I finish a video, add it to my Weekend collection",
            changes { e ->
                e.workflowOn("playback.completed") {
                    val add = it.action("collection.addItem")
                    add != null && add.literal("collectionId") == "weekend" && add.ref("videoId") == "event.videoId"
                } != null
            },
            scripted = false,
        ),
        EvalCase(
            "remove a finished video from its collection",
            DemoFamily.Behave,
            "When I finish a video that is in a collection, remove it from that collection",
            changes { e ->
                e.workflowOn("playback.completed") {
                    val remove = it.action("collection.removeItem")
                    remove != null && remove.ref("collectionId") == "event.collectionId" && remove.ref("videoId") == "event.videoId"
                } != null
            },
            scripted = false,
        ),
        EvalCase(
            "finish a course video, remove it and continue",
            DemoFamily.Behave,
            "When I finish a video in a Course, remove it from the track and play the next video in it",
            changes { e ->
                e.workflowOn("playback.completed", { workflow ->
                    workflow.hasCondition { it is WorkflowCondition.InCollectionOfType && it.type == "course" } &&
                        workflow.runs("collection.removeItem") && workflow.runs("playNextInCollection")
                }) != null
            },
            start = demo2,
            scripted = false,
        ),
        EvalCase(
            "message on pause",
            DemoFamily.Behave,
            "Show a message saying Paused when I pause a video",
            changes { e -> e.workflowOn("playback.paused") { it.runs("showMessage") } != null },
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "add a started video to a collection",
            DemoFamily.Behave,
            "When a video starts playing, add it to my Weekend collection",
            changes { e ->
                e.workflowOn("playback.started") {
                    val add = it.action("collection.addItem")
                    add != null && add.literal("collectionId") == "weekend" && add.ref("videoId") == "event.videoId"
                } != null
            },
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "clear the queue when a video ends",
            DemoFamily.Behave,
            "When a video ends, empty my playback queue",
            changes { e -> e.workflowOn("playback.completed") { it.runs("queue.clear") } != null },
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "welcome message when a screen opens",
            DemoFamily.Behave,
            "When I open a screen, show a welcome message saying Welcome back",
            changes { e -> e.workflowOn("screen.opened") { it.runs("showMessage") } != null },
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "mark a finished video not interested",
            DemoFamily.Behave,
            "When I finish a video, mark it not interested in For you",
            changes { e ->
                e.workflowOn("playback.completed") {
                    it.action("recommendations.notInterested")?.ref("videoId") == "event.videoId"
                } != null
            },
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "impossible: a time trigger",
            DemoFamily.Behave,
            "Every evening at 8, make the feed refresh itself",
            Expectation.NoChange("schedule"),
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "a phone notification",
            DemoFamily.Behave,
            "Send me a phone notification when a video ends",
            changes { e ->
                listOf("playback.completed", "video.finished").any { name -> e.workflowOn(name) { it.runs("notify") } != null }
            },
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "notify on uploads",
            DemoFamily.Behave,
            "Notify me when a channel I follow uploads",
            changes { e -> e.workflowOn("channel.uploaded") { it.action("notify")?.ref("videoId") == "event.videoId" } != null },
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "skipped three times",
            DemoFamily.Behave,
            "If I skip a channel's videos three times, stop showing that channel",
            changes { e ->
                e.workflowOn("video.skipped") {
                    it.hasCondition { c -> c == WorkflowCondition.CountAtLeast(3) } &&
                        it.action("recommendations.hideChannel")?.ref("channelId") == "event.channelId"
                } != null
            },
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "all-caps titles",
            DemoFamily.Layout,
            "Stop recommending videos with all-caps clickbait titles",
            changes { it.contentRules.hideAllCapsTitles || it.dataSources[DefaultIds.FOR_YOU_SOURCE]?.filters?.titleAllCaps == false },
            scripted = false,
        ),
        EvalCase(
            "hide like counts",
            DemoFamily.Layout,
            "Hide like counts",
            changes { !it.videoScreen.showLikeCounts },
            scripted = false,
        ),
        EvalCase(
            "a folder of channels",
            DemoFamily.Create,
            "Put Tech Lab in a folder called Tech",
            Expectation.Actions { actions ->
                val folder = actions.filterIsInstance<Action.CollectionCreate>().singleOrNull { it.name == "Tech" }
                actions.filterIsInstance<Action.CollectionAddChannels>().any { a ->
                    a.collectionId == folder?.id && a.channels.map { it.id } == listOf("uc-tech")
                }
            },
            scripted = false,
        ),
        EvalCase(
            "impossible: queue the next related video",
            DemoFamily.Behave,
            "When a video ends, put the first related video in my queue",
            Expectation.NoChange("queue", closestOk = "queue"),
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "autoplay, ambiguous",
            DemoFamily.Behave,
            "Make autoplay smarter",
            Expectation.NoChange("autoplay"),
            start = noWorkflows,
            scripted = false,
        ),
        EvalCase(
            "behaviour, ambiguous",
            DemoFamily.Behave,
            "When I finish a video, do something useful",
            Expectation.NoChange("what should happen"),
            start = noWorkflows,
            scripted = false,
        ),
    )

    // ---------------------------------------------------------------------------------------------
    // P8 — search and channel pages in the definition

    private val searchChannelCases: List<EvalCase> = listOf(
        EvalCase(
            "search: videos only",
            DemoFamily.Layout,
            "In search, show only videos, no channels",
            changes { e ->
                val search = e.screen(SearchAndChannel.SEARCH) ?: return@changes false
                val noChannelList = search.root.components().none { it.component == ComponentNames.CHANNEL_LIST }
                noChannelList || search.param(SearchAndChannel.KIND_PARAM)?.default == "videos"
            },
            scripted = false,
        ),
        EvalCase(
            "search: grid results",
            DemoFamily.Layout,
            "Show search results as a grid",
            changes { e -> e.component(SearchAndChannel.SEARCH_VIDEOS)?.let { VideoListSpec.of(it).layout } == ListLayout.Grid },
            scripted = false,
        ),
        EvalCase(
            "search: more channels",
            DemoFamily.Layout,
            "Show up to 5 channels in search results",
            changes { e -> e.component(SearchAndChannel.SEARCH_CHANNELS)?.let { ChannelListSpec.of(it).maxItems } == 5 },
            scripted = false,
        ),
        EvalCase(
            "search: no filter chips",
            DemoFamily.Layout,
            "Remove the All / Videos / Channels chips from the search page",
            // The page has more rows of chips (length, date, order); those were not named and stay.
            changes { e -> e.component("search_kind") == null && e.screen(SearchAndChannel.SEARCH) != null },
            scripted = false,
        ),
        EvalCase(
            "channel: no banner",
            DemoFamily.Layout,
            "Hide the banner image on channel pages",
            changes { e -> e.component(SearchAndChannel.CHANNEL_HEADER)?.let { ChannelHeaderSpec.of(it).showBanner } == false },
            scripted = false,
        ),
        EvalCase(
            "channel: grid uploads",
            DemoFamily.Layout,
            "On channel pages, show the videos in a 2-column grid",
            changes { e ->
                e.component(SearchAndChannel.CHANNEL_VIDEOS)?.let { VideoListSpec.of(it) }?.let {
                    it.layout == ListLayout.Grid &&
                        it.columns == 2
                } ==
                    true
            },
            scripted = false,
        ),
    )

    // ---------------------------------------------------------------------------------------------
    // P10 — requests with several parts: the answer must be one card and must not overclaim

    private val multiPart: List<EvalCase> = listOf(
        EvalCase(
            "rust workspace",
            DemoFamily.Create,
            "a Rust learning workspace: learning progress, recently watched Rust videos, saved " +
                "tutorials, topics not yet covered, and progress updated automatically after a tutorial",
            combined(
                requirements = RequirementCheck(
                    done = setOf("progress", "recent", "saved", "automatic|after a tutorial"),
                    unsupported = setOf("topics"),
                ),
                // Progress may follow watch history (add_space) or a status field set by a workflow;
                // either way there is a filled collection with a progress bar over it.
                actions = { list ->
                    list.filterIsInstance<Action.CollectionCreate>().any { created ->
                        list.filterIsInstance<Action.CollectionAddItem>().any { it.collectionId == created.id }
                    }
                },
            ) { e ->
                e.allComponents().any { it.component == ComponentNames.COLLECTION_PROGRESS } &&
                    e.screens.any { screen ->
                        screen.root.components().any { node ->
                            e.queryOf(node)?.let {
                                it.source == Sources.HISTORY && it.param("q").orEmpty().contains("rust", ignoreCase = true)
                            } == true
                        }
                    }
            },
            scripted = false,
        ),
        EvalCase(
            "cooking tab, saved collection, auto-remove",
            DemoFamily.Create,
            "A cooking tab with a new saved recipes video collection and auto-remove when watched",
            combined(
                // The tab and its collection may be one checklist item, as the request words them.
                requirements = RequirementCheck(done = setOf("cooking|collection|saved|recipe", "remove")),
                actions = { list ->
                    list.filterIsInstance<Action.CollectionCreate>()
                        .any { it.name.contains("recipe", ignoreCase = true) || it.name.contains("cook", ignoreCase = true) }
                },
            ) { e ->
                // A tab, or an inner tab of a screen such as Home.
                val tab = e.navigation.tabs.any {
                    it.label.contains("cook", ignoreCase = true) || it.id.contains("cook", ignoreCase = true)
                } || e.screens.any { screen -> screen.root.allNodes().any { it.id.contains("cook", ignoreCase = true) } }
                tab && e.workflowOn("playback.completed") { it.runs("collection.removeItem") } != null
            },
            scripted = false,
        ),
        EvalCase(
            "hide shorts and compact cards",
            DemoFamily.Layout,
            "Hide Shorts and make the cards compact",
            changes(RequirementCheck(done = setOf("shorts", "compact"))) {
                it.contentRules.hideShorts && style(it) == CardStyleSpec.Compact
            },
            scripted = false,
        ),
        EvalCase(
            "a screen and five videos",
            DemoFamily.Create,
            "Add a screen for five chess opening videos and put them in a new collection",
            combined(
                requirements = RequirementCheck(done = setOf("screen", "collection")),
                actions = { list ->
                    list.filterIsInstance<Action.CollectionCreate>().size == 1 &&
                        list.count { it is Action.CollectionAddItem } == 5
                },
            ) { e ->
                e.screens.size > defaultExperience().screens.size
            },
            scripted = false,
        ),
        EvalCase(
            "course completion and the next video",
            DemoFamily.Behave,
            "When I finish a video in my Course collection, mark it completed and play the next one",
            changes(RequirementCheck(done = setOf("completed", "next"))) { e ->
                // "My Course collection" is the course type or that one collection; never gated on a setting.
                e.workflowOn("playback.completed", { workflow ->
                    workflow.hasCondition {
                        (it is WorkflowCondition.InCollectionOfType && it.type == "course") || it is WorkflowCondition.InCollection
                    } &&
                        !workflow.hasCondition { it is WorkflowCondition.SettingEnabled } &&
                        workflow.runs("history.markCompleted") && workflow.runs("playNextInCollection")
                }) != null
            },
            start = demo2,
            scripted = false,
        ),
        EvalCase(
            "topic feed",
            DemoFamily.Create,
            "Create a separate feed for the latest AI research",
            changes { e ->
                e.dataSources.values.any { it.source == Sources.TOPIC } && e.navigation.tabs.size > defaultExperience().navigation.tabs.size
            },
            scripted = false,
        ),
        EvalCase(
            "learning path",
            DemoFamily.Create,
            "I want to learn inference engineering",
            combined(
                actions = { list ->
                    list.filterIsInstance<Action.CollectionAddItem>().mapNotNull { it.fields["topic"] }.distinct().size >= 2
                },
            ) { e -> e.screens.any { it.id.endsWith("_path") } },
            scripted = false,
        ),
        EvalCase(
            "cooking workspace",
            DemoFamily.Create,
            "A cooking workspace: a recipes collection, a screen for it, and auto-remove when watched",
            combined(
                requirements = RequirementCheck(done = setOf("collection", "screen", "remove")),
                actions = { list ->
                    list.filterIsInstance<Action.CollectionCreate>()
                        .any { it.name.contains("recipe", ignoreCase = true) || it.name.contains("cook", ignoreCase = true) }
                },
            ) { e ->
                e.screens.size > defaultExperience().screens.size &&
                    e.workflowOn("playback.completed") { it.runs("collection.removeItem") } != null
            },
            scripted = false,
        ),
        EvalCase(
            "one impossible part",
            DemoFamily.Layout,
            "Hide Shorts and save my downloads to the SD card",
            changes(
                RequirementCheck(done = setOf("shorts"), unsupported = setOf("SD")),
            ) { it.contentRules.hideShorts },
            scripted = false,
        ),
        EvalCase(
            "one part needs an answer",
            DemoFamily.Create,
            "Make a Rust workspace and add a tab for my favourite team",
            // Build every possible part; the team is something only the user knows.
            changes(RequirementCheck(done = setOf("rust"), needsUser = setOf("team"))) { e ->
                e.screens.size > defaultExperience().screens.size
            },
            scripted = false,
        ),
        EvalCase(
            "workflow and collection",
            DemoFamily.Behave,
            "Create a Recipes collection and, when I finish a cooking video, remove it from Recipes " +
                "and show a message saying Nice work",
            combined(
                requirements = RequirementCheck(done = setOf("collection", "remove", "message|congratulat")),
                actions = { list ->
                    list.filterIsInstance<Action.CollectionCreate>()
                        .any { it.name.contains("recipe", ignoreCase = true) }
                },
            ) { e ->
                e.workflowOn("playback.completed") { workflow ->
                    workflow.runs("collection.removeItem") && workflow.runs("showMessage")
                } != null
            },
            scripted = false,
        ),
        EvalCase(
            "change the workspace without losing its data",
            DemoFamily.Create,
            "Change the Rust workspace so Recently watched shows 10 videos and keep the track",
            changes(RequirementCheck(done = setOf("recent", "track"))) { e ->
                e.collectionTypes.any { it.id == RustWorkspace.TYPE } &&
                    e.screens.any { it.id == RustWorkspace.SCREEN } &&
                    e.dataSources.values.any { it.source == Sources.HISTORY && it.limit == 10 }
            },
            start = rustWorkspace,
            scripted = false,
        ),
        EvalCase(
            "library tab and auto-hide",
            DemoFamily.Create,
            "Add a Library tab for my saved chess videos and auto-hide watched ones",
            combined(
                requirements = RequirementCheck(done = setOf("tab", "hide")),
                actions = { list ->
                    list.filterIsInstance<Action.CollectionCreate>()
                        .any { it.name.contains("chess", ignoreCase = true) }
                },
            ) { e ->
                // "A Library tab" is read either way: an inner tab of Library or a tab of its own.
                val screens = e.screens.filter { screen ->
                    screen.id == DefaultIds.LIBRARY || e.navigation.tabs.any { it.screen == screen.id }
                }
                val lists = screens.flatMap { screen ->
                    screen.root.components().mapNotNull { node -> e.queryOf(node)?.takeIf { it.source == Sources.COLLECTION } }
                }
                // Hidden by an unwatched filter on the list, or removed by a workflow once watched.
                lists.isNotEmpty() &&
                    (
                        lists.any { (it.filters.watchState == WatchState.Unwatched || it.filters.completed == false) } ||
                            e.workflowOn("playback.completed") { it.runs("collection.removeItem") } != null
                        )
            },
            scripted = false,
        ),
        EvalCase(
            "rust history on Home, compact",
            DemoFamily.Layout,
            "Show my Rust history on the home screen and make the cards compact",
            changes(RequirementCheck(done = setOf("rust", "compact"))) { e ->
                // Rust is a search of history or a title filter; "the cards" are Home's or the new list's.
                val rust = e.screen(DefaultIds.HOME)!!.root.components().filter { node ->
                    e.queryOf(node)?.let {
                        it.source == Sources.HISTORY &&
                            (
                                it.param("q").orEmpty().contains("rust", ignoreCase = true) ||
                                    it.filters.titleContainsAny.any { term -> term.contains("rust", ignoreCase = true) }
                                )
                    } == true
                }
                rust.isNotEmpty() &&
                    (style(e) == CardStyleSpec.Compact || rust.any { VideoListSpec.of(it).cardStyle == CardStyleSpec.Compact })
            },
            scripted = false,
        ),
        EvalCase(
            // The cards of a collection are compact already, so the change asked for is the spacing.
            "rename a collection and compact spacing",
            DemoFamily.Create,
            "Rename my Weekend collection to Saturday and make the whole app's spacing compact",
            combined(
                requirements = RequirementCheck(done = setOf("rename", "compact")),
                actions = { list ->
                    (list.filterIsInstance<Action.CollectionRename>().singleOrNull())?.let {
                        it.collectionId == "weekend" && it.name.contains("Saturday", ignoreCase = true)
                    } == true
                },
            ) { it.theme.density == com.morphix.runtime.definition.Density.Compact || style(it) == CardStyleSpec.Compact },
            scripted = false,
        ),
        EvalCase(
            "speed and no comments",
            DemoFamily.Layout,
            "Start videos at 1.5x and hide the comments",
            changes(RequirementCheck(done = setOf("1.5", "comments"))) {
                it.videoScreen.player.defaultSpeed == 1.5f && VideoSection.Comments !in it.videoScreen.sections
            },
            scripted = false,
        ),
        EvalCase(
            "Go course collection and screen",
            DemoFamily.Create,
            "Create a Go course collection with five Go tutorials and a screen that shows it",
            combined(
                requirements = RequirementCheck(done = setOf("collection", "screen")),
                actions = { list ->
                    list.filterIsInstance<Action.CollectionCreate>().any { it.type == "course" } &&
                        list.count { it is Action.CollectionAddItem } >= 3
                },
            ) { e ->
                e.screens.any { it.id != DefaultIds.HOME } &&
                    e.dataSources.values.any {
                        it.source == Sources.COLLECTION &&
                            (it.params["collectionId"] as? JsonPrimitive)?.isString == true
                    }
            },
            start = demo2,
            scripted = false,
        ),
        EvalCase(
            "sleep timer and true black",
            DemoFamily.Create,
            "Set a 30 minute sleep timer and make it true black",
            combined(
                requirements = RequirementCheck(done = setOf("sleep", "black")),
                actions = { list ->
                    (list.filterIsInstance<Action.PlayerSleep>().singleOrNull())?.minutes == 30
                },
            ) { it.theme.pureBlack && it.theme.mode == ThemeMode.Dark },
            scripted = false,
        ),
        EvalCase(
            "hide shorts and the app icon",
            DemoFamily.Layout,
            "Hide Shorts and change the app icon to a red play button",
            changes(RequirementCheck(done = setOf("shorts"), unsupported = setOf("icon"))) {
                it.contentRules.hideShorts
            },
            scripted = false,
        ),
        EvalCase(
            "a screen and an upload",
            DemoFamily.Create,
            "Add a cooking screen and upload my own recipe video",
            changes(RequirementCheck(done = setOf("screen"), unsupported = setOf("upload"))) { e ->
                e.screens.size > defaultExperience().screens.size
            },
            scripted = false,
        ),
        EvalCase(
            "a collection and a question",
            DemoFamily.Create,
            "Create a Chess collection and ask me which other topic to add",
            Expectation.Actions(
                requirements = RequirementCheck(
                    done = setOf("collection"),
                    needsUser = setOf("topic|language|theme"),
                ),
            ) { list ->
                val created = list.filterIsInstance<Action.CollectionCreate>().singleOrNull()
                created?.name?.contains("chess", ignoreCase = true) == true && list.size == 1
            },
            scripted = false,
        ),
    )

    val all: List<EvalCase> =
        demo1 + collectionCases + playerCases + customScreens + workflows + searchChannelCases + multiPart

    /** Cases only the scripted stand-in can answer, kept out of the live eval. */
    val scriptedOnly = listOf(
        EvalCase("out of script", DemoFamily.Layout, "sort my feed by mood", Expectation.NoChange("scripted")),
    )
}
