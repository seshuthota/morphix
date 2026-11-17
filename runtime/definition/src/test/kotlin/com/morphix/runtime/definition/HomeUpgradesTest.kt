package com.morphix.runtime.definition

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class HomeUpgradesTest {

    private fun list(id: String, data: String, vararg props: Pair<String, Any>) = Node.Component(
        id,
        ComponentNames.VIDEO_LIST,
        buildJsonObject {
            props.forEach { (k, v) -> if (v is Boolean) put(k, v) else if (v is Int) put(k, v) else put(k, v.toString()) }
        },
        data = data,
    )

    private fun section(id: String, title: String, child: Node) = Node.Container(id, ContainerKind.Section, title, null, listOf(child))

    /** The phone's layout before this change: For you as a short block, then Trending and Latest. */
    private fun oldLayout(): Experience {
        val stock = defaultExperience()
        val patch = Patch(
            listOf(
                PatchOp.SetDataSource("trending", QuerySpec.of(com.morphix.core.api.Sources.TRENDING, limit = 50)),
                PatchOp.Remove(DefaultIds.FOR_YOU_SECTION),
                PatchOp.Insert(DefaultIds.HOME_TAB, section(DefaultIds.FOR_YOU_SECTION, "For you", list(DefaultIds.FOR_YOU_LIST, DefaultIds.FOR_YOU_SOURCE, "layout" to "list", "maxItems" to 10, "whenEmpty" to "hide"))),
                PatchOp.Insert(DefaultIds.HOME_TAB, section("trending_section", "Trending", list("trending_list", "trending", "layout" to "list", "maxItems" to 10))),
                PatchOp.Insert(DefaultIds.HOME_TAB, section("latest_section", "Latest", list("latest_list", DefaultIds.LATEST_SOURCE, "layout" to "list", "paginate" to true))),
            ),
        )
        return (DefinitionPipeline.apply(stock, patch) as PatchResult.Applied).experience
    }

    private fun homeChildren(e: Experience) =
        (e.findNode(DefaultIds.HOME_TAB)!!.second as Node.Container).children.map { it.id }

    @Test
    fun `an old Home gets the For you main feed and keeps the rest`() {
        val old = oldLayout()
        assertEquals(listOf(DefaultIds.CONTINUE_SECTION, DefaultIds.FOR_YOU_SECTION, "trending_section", "latest_section"), homeChildren(old))
        val patch = HomeUpgrades.forYouMainFeed(old)!!
        val upgraded = assertIs<PatchResult.Applied>(DefinitionPipeline.apply(old, patch)).experience
        assertEquals(listOf(DefaultIds.CONTINUE_SECTION, DefaultIds.FOR_YOU_SECTION), homeChildren(upgraded))
        assertEquals(
            defaultExperience().findNode(DefaultIds.FOR_YOU_SECTION)!!.second,
            upgraded.findNode(DefaultIds.FOR_YOU_SECTION)!!.second,
        )
        assertEquals(true, "trending" in upgraded.dataSources, "the trending source itself is kept")
        assertNull(HomeUpgrades.forYouMainFeed(upgraded), "nothing left to do")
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
                        PatchOp.Insert(DefaultIds.HOME_TAB, section("latest_section", "Latest", list("latest_list", DefaultIds.LATEST_SOURCE, "layout" to "list", "paginate" to true)), 0),
                    ),
                ),
            ) as PatchResult.Applied
            ).experience
        val upgraded = assertIs<PatchResult.Applied>(DefinitionPipeline.apply(custom, HomeUpgrades.forYouMainFeed(custom)!!)).experience
        assertEquals(listOf(DefaultIds.CONTINUE_SECTION, DefaultIds.FOR_YOU_SECTION), homeChildren(upgraded))
    }
}
