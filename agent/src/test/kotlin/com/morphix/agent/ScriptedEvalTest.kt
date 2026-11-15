package com.morphix.agent

import com.morphix.runtime.definition.CardStyleSpec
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
import com.morphix.runtime.definition.defaultExperience
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * The eval harness run against the scripted model. This proves the harness and the tool path; it
 * says nothing about how well a real model would do. The same cases are the seed of the P6 suite.
 */
class ScriptedEvalTest {

    private fun Experience.with(vararg patches: com.morphix.runtime.definition.Patch): Experience =
        patches.fold(this) { e, patch -> (DefinitionPipeline.apply(e, patch) as PatchResult.Applied).experience }

    private fun style(e: Experience) =
        VideoListSpec.of(e.screen(DefaultIds.HOME)!!.root.components().first { it.id == DefaultIds.LATEST_LIST }).cardStyle

    private fun firstSection(e: Experience) =
        (e.screen(DefaultIds.HOME)!!.root as com.morphix.runtime.definition.Node.Container).children.first().id

    private fun changes(check: (Experience) -> Boolean) = Expectation.Changes { _, after -> check(after) }

    private val demo2 = defaultExperience().with(DemoPatches.unfinishedTutorials, DemoPatches.learningTracks)

    private val cases = listOf(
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
        EvalCase("subscriptions first", "Put my subscriptions at the top", changes { firstSection(it) == DefaultIds.LATEST_SECTION }),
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
            changes { it.theme.mode == ThemeMode.Dark && it.theme.seedColor == "#00897B" && !it.theme.dynamicColor && it.theme.cornerRadius == CornerRadius.Large },
        ),
        EvalCase("theme, ambiguous", "change the theme", Expectation.NoChange("colour")),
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
        EvalCase("out of script", "sort my feed by mood", Expectation.NoChange("scripted")),
    )

    @Test
    fun `every scripted case passes`() = runTest {
        val report = AgentEval.run(cases, FakeCore()) { ScriptedChatModel() }
        assertEquals(cases.size, report.passed, report.summary())
    }
}
