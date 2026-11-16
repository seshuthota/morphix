package com.morphix.agent

import com.morphix.core.api.Action
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.runtime.definition.CardStyleSpec
import com.morphix.runtime.definition.CardSurface
import com.morphix.runtime.definition.ColorStyle
import com.morphix.runtime.definition.FontFamilySpec
import com.morphix.runtime.definition.CornerRadius
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.DefinitionPipeline
import com.morphix.runtime.definition.DemoPatches
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.PatchResult
import com.morphix.runtime.definition.ThemeMode
import com.morphix.runtime.definition.VideoListSpec
import com.morphix.runtime.definition.VideoSection
import com.morphix.runtime.definition.components
import com.morphix.runtime.definition.findNode
import com.morphix.runtime.definition.defaultExperience

/**
 * The request suite. Cases assert on the resulting definition, so any model that does the right
 * thing passes however it words its patch. [scriptedOnly] cases depend on the scripted model's own
 * wording and are skipped for a real model.
 */
object EvalCases {


    private fun Experience.with(vararg patches: com.morphix.runtime.definition.Patch): Experience =
        patches.fold(this) { e, patch -> (DefinitionPipeline.apply(e, patch) as PatchResult.Applied).experience }

    private fun style(e: Experience) =
        VideoListSpec.of(e.screen(DefaultIds.HOME)!!.root.components().first { it.id == DefaultIds.LATEST_LIST }).cardStyle

    /** The first shelf of the Home tab. */
    private fun firstSection(e: Experience) =
        (e.findNode(DefaultIds.HOME_TAB)!!.second as com.morphix.runtime.definition.Node.Container).children.first().id

    private fun changes(check: (Experience) -> Boolean) = Expectation.Changes { _, after -> check(after) }

    private val demo2 = defaultExperience().with(DemoPatches.unfinishedTutorials, DemoPatches.learningTracks)

    /** Canned user data and search results for the cases that touch collections. */
    val rows: Map<String, List<Row>> = mapOf(
        Sources.COLLECTIONS to listOf(Row.Collection("weekend", "Weekend", itemCount = 2, completedCount = 0)),
        Sources.SEARCH to (1..6).map { Row.Video("chess$it", "https://youtube.com/watch?v=chess$it", "Chess opening $it") },
    )

    private val searchIds = rows.getValue(Sources.SEARCH).map { (it as Row.Video).id }.toSet()

    private val collectionCases: List<EvalCase> = listOf(
        EvalCase(
            "create a collection",
            "Create a collection called Rainy day",
            Expectation.Actions { actions ->
                actions.size == 1 && (actions.single() as? Action.CollectionCreate)?.name.equals("Rainy day", ignoreCase = true)
            },
        ),
        EvalCase(
            "collection from a search",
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
            "Add chess opening videos to my Weekend collection",
            Expectation.Actions { actions ->
                actions.isNotEmpty() && actions.all { it is Action.CollectionAddItem && it.collectionId == "weekend" && it.videoId in searchIds }
            },
        ),
        EvalCase("add to an unknown collection", "Add chess opening videos to my Holiday collection", Expectation.NoChange("Holiday")),
    )

    val all: List<EvalCase> = collectionCases + listOf(
        EvalCase("hide shorts", "Hide Shorts everywhere", changes { it.contentRules.hideShorts }),
        EvalCase("hide shorts, casual", "i dont want to see shorts", changes { it.contentRules.hideShorts }),
        EvalCase(
            "show shorts again",
            "bring Shorts back",
            changes { !it.contentRules.hideShorts },
            start = defaultExperience().with(DemoPatches.hideShorts),
        ),
        EvalCase("shorts, ambiguous", "what about shorts?", Expectation.NoChange("hidden")),
        EvalCase("shorts already hidden", "hide shorts", Expectation.NoChange("already"), start = defaultExperience().with(DemoPatches.hideShorts)),
        EvalCase("compact list", "Make the feed more compact", changes { style(it) == CardStyleSpec.Compact }),
        EvalCase("large cards", "I want bigger cards", changes { style(it) == CardStyleSpec.Large }),
        EvalCase("subscriptions first", "On Home, put the latest videos from my subscriptions above everything else", changes { firstSection(it) == DefaultIds.LATEST_SECTION }),
        EvalCase(
            "continue watching first",
            "continue watching should be first",
            changes { firstSection(it) == DefaultIds.CONTINUE_SECTION },
            start = defaultExperience().with(DemoPatches.subscriptionsFirst),
        ),
        EvalCase("dark theme", "switch to dark mode", changes { it.theme.mode == ThemeMode.Dark }),
        EvalCase(
            "dark teal rounded",
            "A dark teal theme with rounded corners",
            // Any teal will do: a seed colour is set and the wallpaper palette is off.
            changes { it.theme.mode == ThemeMode.Dark && it.theme.seedColor != null && !it.theme.dynamicColor && it.theme.cornerRadius == CornerRadius.Large },
        ),
        EvalCase("theme, ambiguous", "change the theme", Expectation.NoChange("colour")),
        EvalCase("serif font", "use a serif font everywhere", changes { it.theme.fontFamily == FontFamilySpec.Serif }),
        EvalCase(
            "true black",
            "make it true black for my amoled screen",
            changes { it.theme.pureBlack && it.theme.mode == ThemeMode.Dark },
        ),
        EvalCase("outlined cards", "give the video cards an outline", changes { it.theme.cardSurface == CardSurface.Outlined }),
        EvalCase(
            "vibrant red",
            "a vibrant red colour scheme",
            changes { it.theme.colorStyle == ColorStyle.Vibrant && it.theme.seedColor != null && !it.theme.dynamicColor },
        ),
        EvalCase("speed", "start videos at 1.5x", changes { it.videoScreen.player.defaultSpeed == 1.5f }),
        EvalCase("speed keeps sections", "playback speed 2x please", Expectation.Changes { before, after ->
            after.videoScreen.player.defaultSpeed == 2f && after.videoScreen.sections == before.videoScreen.sections
        }),
        EvalCase("speed, ambiguous", "change the playback speed", Expectation.NoChange("speed")),
        EvalCase("hide comments", "hide the comments under videos", changes {
            VideoSection.Comments !in it.videoScreen.sections && VideoSection.Related in it.videoScreen.sections
        }),
        EvalCase("distraction free", "make the video screen distraction free", changes {
            it.videoScreen.sections == listOf(VideoSection.Player, VideoSection.Info, VideoSection.Description)
        }),
        EvalCase(
            "show comments again",
            "show comments again",
            changes { VideoSection.Comments in it.videoScreen.sections },
            start = defaultExperience().with(DemoPatches.slimVideoScreen),
        ),
        EvalCase("remove a tab", "remove the Library tab", changes { e -> e.navigation.tabs.none { it.id == "library" } }),
        EvalCase(
            "remove a custom tab",
            "get rid of the tutorials tab",
            Expectation.Changes { before, after -> after.navigation.tabs.size == before.navigation.tabs.size - 1 && after.navigation.tabs.none { it.id == "tutorials" } },
            start = demo2,
        ),
        EvalCase("remove an unknown tab", "remove the podcasts tab", Expectation.NoChange("Library")),
        EvalCase("impossible: downloads", "let me download videos for offline", Expectation.NoChange("cannot")),
        EvalCase("impossible: comment", "post a comment for me", Expectation.NoChange("not signed in")),
    )


    /** Only meaningful for the scripted model, which answers anything unknown with its help text. */
    val scriptedOnly = listOf(
        EvalCase("out of script", "sort my feed by mood", Expectation.NoChange("scripted")),
    )
}
