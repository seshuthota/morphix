package com.morphix.runtime.definition

import com.morphix.core.api.Sources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive

class OwnFeedsTest {
    private val list = Node.Component("ai_feed_list", ComponentNames.VIDEO_LIST, data = "ai_feed")
    private val source = QuerySpec(Sources.TOPIC, params = mapOf("searches" to JsonPrimitive("ai papers")), limit = 30)

    private val onATab = defaultExperience().let { e ->
        e.copy(
            dataSources = e.dataSources + ("ai_feed" to source),
            screens =
                listOf(Screen("ai_feed", "AI", Node.Container("ai_feed_root", ContainerKind.Column, children = listOf(list)))) + e.screens,
            navigation = e.navigation.copy(tabs = e.navigation.tabs + NavTab("ai", "ai_feed", "AI")),
        )
    }

    private val onHome = applied(
        defaultExperience(),
        Patch(
            listOf(
                PatchOp.SetDataSource("ai_feed", source),
                PatchOp.Insert(
                    DefaultIds.HOME_ROOT,
                    Node.Container("ai_section", ContainerKind.Section, title = "AI", children = listOf(list))
                ),
            ),
        ),
    )

    private fun applied(on: Experience, patch: Patch?) =
        assertIs<PatchResult.Applied>(DefinitionPipeline.apply(on, assertNotNull(patch))).experience

    @Test
    fun `only a list made from searches counts as the user's own feed`() {
        assertEquals(OwnFeed("AI", "ai_feed", "ai_feed", null), OwnFeeds.of(onATab, "ai_feed"))
        assertEquals("ai_section", OwnFeeds.of(onHome, DefaultIds.HOME, "ai_section")?.sectionId)
        assertNull(OwnFeeds.of(onHome, DefaultIds.HOME, DefaultIds.HOME_TAB))
        assertNull(OwnFeeds.of(onATab, DefaultIds.SUBSCRIPTIONS))
    }

    @Test
    fun `renaming changes the tab and the screen and keeps their places`() {
        val feed = assertNotNull(OwnFeeds.of(onATab, "ai_feed"))
        val after = applied(onATab, OwnFeeds.rename(onATab, feed, " Papers "))
        assertEquals("Papers", after.navigation.tabs.last().label)
        assertEquals("Papers", after.screens.first().title)
        assertEquals(onATab.screens.map { it.id }, after.screens.map { it.id })
        listOf("", "AI", "x".repeat(21)).forEach { assertNull(OwnFeeds.rename(onATab, feed, it)) }
        val section = assertNotNull(OwnFeeds.of(onHome, DefaultIds.HOME, "ai_section"))
        assertEquals(
            "Papers",
            OwnFeeds.of(applied(onHome, OwnFeeds.rename(onHome, section, "Papers")), DefaultIds.HOME, "ai_section")?.title
        )
    }

    @Test
    fun `removing takes the tab, the screen and the source`() {
        assertEquals(
            onATab.copy(
                dataSources = defaultExperience().dataSources,
                screens = defaultExperience().screens,
                navigation = defaultExperience().navigation,
            ),
            applied(onATab, OwnFeeds.remove(onATab, assertNotNull(OwnFeeds.of(onATab, "ai_feed")))),
        )
        assertEquals(
            defaultExperience(),
            applied(onHome, OwnFeeds.remove(onHome, assertNotNull(OwnFeeds.of(onHome, DefaultIds.HOME, "ai_section")))),
        )
        val start = onATab.copy(navigation = onATab.navigation.copy(startScreen = "ai_feed"))
        assertNull(OwnFeeds.remove(start, assertNotNull(OwnFeeds.of(start, "ai_feed"))))
    }

    @Test
    fun `a layout with a bar of icons gets names in the row at the top`() {
        fun upgraded(labels: NavLabels) = assertIs<DecodeResult.Ok<Experience>>(
            ExperienceCodec.decode(
                ExperienceCodec.encode(onATab.copy(schemaVersion = 5, navigation = onATab.navigation.copy(labels = labels))),
            ),
        ).value
        assertEquals(onATab, upgraded(NavLabels.Never))
        assertEquals(NavLabels.Selected, upgraded(NavLabels.Selected).navigation.labels)
        assertTrue(onATab.navigation.labels == NavLabels.Always)
    }
}
