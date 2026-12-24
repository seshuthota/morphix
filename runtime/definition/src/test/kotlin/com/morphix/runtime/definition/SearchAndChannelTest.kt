package com.morphix.runtime.definition

import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

class SearchAndChannelTest {
    private val stock = defaultExperience()

    /** A definition saved before P8: no search or channel screen, no sources for them. */
    private val saved = stock.copy(
        screens = stock.screens.filter { it.id != SearchAndChannel.SEARCH && it.id != SearchAndChannel.CHANNEL },
        dataSources = stock.dataSources.filterKeys { it !in SearchAndChannel.dataSources }
    )

    @Test
    fun `a saved layout gains both screens as one valid patch, offered once`() {
        assertNull(SearchAndChannel.upgrade(stock), "the stock layout already has them")
        val patch = assertNotNull(SearchAndChannel.upgrade(saved))
        val upgraded = DefinitionPipeline.apply(saved, patch).applied()
        assertEquals(stock.screen(SearchAndChannel.SEARCH), upgraded.screen(SearchAndChannel.SEARCH))
        assertEquals(stock.screen(SearchAndChannel.CHANNEL), upgraded.screen(SearchAndChannel.CHANNEL))
        assertNull(SearchAndChannel.upgrade(upgraded))
    }

    @Test
    fun `the upgrade stays away from a layout that uses those ids for something else`() {
        val taken = saved.copy(dataSources = saved.dataSources + (SearchAndChannel.SEARCH_SOURCE to QuerySpec.of("feed")))
        assertNull(SearchAndChannel.upgrade(taken))
    }

    @Test
    fun `a saved channel page gains the tab chips above its list, offered once`() {
        assertNull(SearchAndChannel.channelTabs(stock), "the stock page already has them")
        val page = stock.screen(SearchAndChannel.CHANNEL)!!
        val root = page.root as Node.Container
        val before = stock.copy(
            screens = stock.screens.map {
                if (it.id != page.id) {
                    it
                } else {
                    it.copy(
                        params = it.params.filter { param -> param.name != SearchAndChannel.TAB_PARAM },
                        root = root.copy(children = root.children.filter { child -> child.id != SearchAndChannel.CHANNEL_TABS })
                    )
                }
            },
            dataSources = stock.dataSources.mapValues { (name, query) ->
                if (name == SearchAndChannel.CHANNEL_VIDEOS_SOURCE) query.copy(params = query.params - "tab") else query
            }
        )
        val upgraded = DefinitionPipeline.apply(before, assertNotNull(SearchAndChannel.channelTabs(before))).applied()
        assertEquals(page, upgraded.screen(SearchAndChannel.CHANNEL))
        assertEquals(stock.dataSources, upgraded.dataSources)
        assertNull(SearchAndChannel.channelTabs(upgraded))
    }

    private fun chips(options: JsonArray, writes: String = SearchAndChannel.KIND_PARAM): Patch = Patch(
        listOf(
            PatchOp.SetProps(
                SearchAndChannel.SEARCH_KIND,
                buildJsonObject {
                    put("writes", writes)
                    put("options", options)
                }
            )
        )
    )

    private fun option(label: String, value: String): JsonObject = buildJsonObject {
        put("label", label)
        put("value", value)
    }

    @Test
    fun `filter chips need 2 to 8 distinct options and a defaulted optional param`() {
        val two = buildJsonArray {
            add(option("All", "all"))
            add(option("Videos", "videos"))
        }
        DefinitionPipeline.apply(stock, chips(two)).applied()

        assertTrue(
            DefinitionErrorCodes.PROP_OUT_OF_RANGE in
                DefinitionPipeline.apply(stock, chips(buildJsonArray { add(option("All", "all")) })).rejectedCodes()
        )
        val duplicate = buildJsonArray {
            add(option("All", "all"))
            add(option("Everything", "all"))
        }
        assertTrue(DefinitionErrorCodes.PROP_OUT_OF_RANGE in DefinitionPipeline.apply(stock, chips(duplicate)).rejectedCodes())
        val badShape = JsonArray(listOf(JsonPrimitive("all"), JsonPrimitive("videos")))
        assertTrue(DefinitionErrorCodes.INVALID_PROP_TYPE in DefinitionPipeline.apply(stock, chips(badShape)).rejectedCodes())
        assertTrue(
            DefinitionErrorCodes.UNKNOWN_SCREEN_PARAM in DefinitionPipeline.apply(stock, chips(two, writes = "sort")).rejectedCodes()
        )
    }
}
