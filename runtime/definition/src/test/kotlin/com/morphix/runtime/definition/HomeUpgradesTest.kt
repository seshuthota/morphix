package com.morphix.runtime.definition

import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

class HomeUpgradesTest {

    private fun list(id: String, data: String, vararg props: Pair<String, Any>) = Node.Component(
        id,
        ComponentNames.VIDEO_LIST,
        buildJsonObject {
            props.forEach { (k, v) ->
                if (v is Boolean) {
                    put(k, v)
                } else if (v is Int) {
                    put(k, v)
                } else {
                    put(k, v.toString())
                }
            }
        },
        data = data
    )

    private fun section(id: String, title: String, child: Node) = Node.Container(id, ContainerKind.Section, title, null, listOf(child))

    /** The phone's layout before this change: For you as a short block, then Trending and Latest. */
    private fun oldLayout(): Experience {
        val stock = defaultExperience()
        val patch = Patch(
            listOf(
                PatchOp.SetDataSource("trending", QuerySpec.of(com.morphix.core.api.Sources.TRENDING, limit = 50)),
                PatchOp.Remove(DefaultIds.FOR_YOU_SECTION),
                PatchOp.Insert(
                    DefaultIds.HOME_TAB,
                    section(
                        DefaultIds.FOR_YOU_SECTION,
                        "For you",
                        list(
                            DefaultIds.FOR_YOU_LIST,
                            DefaultIds.FOR_YOU_SOURCE,
                            "layout" to "list",
                            "maxItems" to 10,
                            "whenEmpty" to "hide"
                        )
                    )
                ),
                PatchOp.Insert(
                    DefaultIds.HOME_TAB,
                    section(
                        "trending_section",
                        "Trending",
                        list(
                            "trending_list",
                            "trending",
                            "layout" to "list",
                            "maxItems" to 10
                        )
                    )
                ),
                PatchOp.Insert(
                    DefaultIds.HOME_TAB,
                    section(
                        "latest_section",
                        "Latest",
                        list(
                            "latest_list",
                            DefaultIds.LATEST_SOURCE,
                            "layout" to "list",
                            "paginate" to true
                        )
                    )
                )
            )
        )
        return (DefinitionPipeline.apply(stock, patch) as PatchResult.Applied).experience
    }

    private fun homeChildren(e: Experience) = (e.findNode(DefaultIds.HOME_TAB)!!.second as Node.Container).children.map { it.id }

    @Test
    fun `an old Home gets the For you main feed and keeps the rest`() {
        val old = oldLayout()
        assertEquals(
            listOf(DefaultIds.CONTINUE_SECTION, DefaultIds.FOR_YOU_SECTION, "trending_section", "latest_section"),
            homeChildren(old)
        )
        val patch = HomeUpgrades.forYouMainFeed(old)!!
        val upgraded = assertIs<PatchResult.Applied>(DefinitionPipeline.apply(old, patch)).experience
        assertEquals(listOf(DefaultIds.CONTINUE_SECTION, DefaultIds.FOR_YOU_SECTION), homeChildren(upgraded))
        assertEquals(
            defaultExperience().findNode(DefaultIds.FOR_YOU_SECTION)!!.second,
            upgraded.findNode(DefaultIds.FOR_YOU_SECTION)!!.second
        )
        assertEquals(true, "trending" in upgraded.dataSources, "the trending source itself is kept")
        assertNull(HomeUpgrades.forYouMainFeed(upgraded), "nothing left to do")
    }

    @Test
    fun `a Library without Your taste gets the tab and its sources`() {
        val stock = defaultExperience()
        val old = (
            DefinitionPipeline.apply(stock, Patch(listOf(PatchOp.Remove(DefaultIds.LIBRARY_TASTE_SECTION)))) as PatchResult.Applied
            ).experience.let {
            it.copy(
                dataSources = it.dataSources -
                    setOf(DefaultIds.LIBRARY_HIDDEN_VIDEOS_SOURCE, DefaultIds.LIBRARY_HIDDEN_CHANNELS_SOURCE)
            )
        }
        val library = old.screen(DefaultIds.LIBRARY)!!.root as Node.Container
        assertEquals(3, library.children.size)
        val patch = HomeUpgrades.yourTaste(old)!!
        val upgraded = assertIs<PatchResult.Applied>(DefinitionPipeline.apply(old, patch)).experience
        val tab = upgraded.findNode(DefaultIds.LIBRARY_TASTE_SECTION)!!.second
        assertEquals(stock.findNode(DefaultIds.LIBRARY_TASTE_SECTION)!!.second, tab)
        assertEquals(4, (upgraded.screen(DefaultIds.LIBRARY)!!.root as Node.Container).children.size)
        assertEquals(
            stock.dataSources[DefaultIds.LIBRARY_HIDDEN_VIDEOS_SOURCE],
            upgraded.dataSources[DefaultIds.LIBRARY_HIDDEN_VIDEOS_SOURCE]
        )
        assertEquals(
            stock.dataSources[DefaultIds.LIBRARY_HIDDEN_CHANNELS_SOURCE],
            upgraded.dataSources[DefaultIds.LIBRARY_HIDDEN_CHANNELS_SOURCE]
        )
        assertNull(HomeUpgrades.yourTaste(upgraded), "nothing left to do")
    }

    @Test
    fun `an old Library gets the history search field and its param`() {
        val stock = defaultExperience()
        val removed = (
            DefinitionPipeline.apply(stock, Patch(listOf(PatchOp.Remove(DefaultIds.LIBRARY_HISTORY_SEARCH)))) as PatchResult.Applied
            ).experience
        val old = removed.copy(
            screens = removed.screens.map {
                if (it.id == DefaultIds.LIBRARY) it.copy(params = emptyList()) else it
            },
            dataSources = removed.dataSources.mapValues { (name, spec) ->
                if (name == DefaultIds.LIBRARY_HISTORY_SOURCE) spec.copy(params = emptyMap()) else spec
            }
        )

        val patch = HomeUpgrades.historySearch(old)!!
        val upgraded = assertIs<PatchResult.Applied>(DefinitionPipeline.apply(old, patch)).experience
        assertEquals(
            stock.findNode(DefaultIds.LIBRARY_HISTORY_SEARCH)!!.second,
            upgraded.findNode(DefaultIds.LIBRARY_HISTORY_SEARCH)!!.second
        )
        assertEquals(
            ScreenParam(DefaultIds.HISTORY_QUERY_PARAM, default = ""),
            upgraded.screen(DefaultIds.LIBRARY)!!.param(DefaultIds.HISTORY_QUERY_PARAM)
        )
        assertEquals(
            "${ScreenParamRefs.PREFIX}${DefaultIds.HISTORY_QUERY_PARAM}",
            upgraded.dataSources[DefaultIds.LIBRARY_HISTORY_SOURCE]!!.refs()[DefaultIds.HISTORY_QUERY_PARAM]
        )
        assertNull(HomeUpgrades.historySearch(upgraded), "nothing left to do")
    }

    @Test
    fun `the stock Library already searches history`() {
        assertNull(HomeUpgrades.historySearch(defaultExperience()))
    }

    @Test
    fun `the stock Library already has Your taste`() {
        assertNull(HomeUpgrades.yourTaste(defaultExperience()))
    }

    @Test
    fun `the stock Home needs nothing`() {
        assertNull(HomeUpgrades.forYouMainFeed(defaultExperience()))
    }

    @Test
    fun `a Home without For you gets it after Continue watching, a customised order is kept`() {
        val stock = defaultExperience()
        val custom = (
            DefinitionPipeline.apply(
                stock,
                Patch(
                    listOf(
                        PatchOp.Remove(DefaultIds.FOR_YOU_SECTION),
                        PatchOp.Insert(
                            DefaultIds.HOME_TAB,
                            section(
                                "latest_section",
                                "Latest",
                                list(
                                    "latest_list",
                                    DefaultIds.LATEST_SOURCE,
                                    "layout" to "list",
                                    "paginate" to true
                                )
                            ),
                            0
                        )
                    )
                )
            ) as PatchResult.Applied
            ).experience
        val upgraded = assertIs<PatchResult.Applied>(DefinitionPipeline.apply(custom, HomeUpgrades.forYouMainFeed(custom)!!)).experience
        assertEquals(listOf(DefaultIds.CONTINUE_SECTION, DefaultIds.FOR_YOU_SECTION), homeChildren(upgraded))
    }
}
