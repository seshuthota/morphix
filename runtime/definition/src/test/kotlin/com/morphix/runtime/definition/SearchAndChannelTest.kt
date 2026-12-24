package com.morphix.runtime.definition

import com.morphix.core.model.VideoSearchOptions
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

    /** The stock layout as it was before playlists; with [tabs], the channel page already has its three chips. */
    private fun older(tabs: Boolean): Experience {
        fun Node.without(ids: Set<String>): Node = when (this) {
            is Node.Container -> copy(children = children.filter { it.id !in ids }.map { it.without(ids) })

            is Node.Component -> when {
                component == ComponentNames.FILTER_CHIPS ->
                    copy(props = JsonObject(props + ("options" to JsonArray((props["options"] as JsonArray).dropLast(1)))))

                component == ComponentNames.CHANNEL_LIST -> copy(props = JsonObject(props - "paginate"))

                else -> this
            }
        }
        val gone = setOf(SearchAndChannel.SEARCH_PLAYLISTS_SECTION, SearchAndChannel.CHANNEL_PLAYLISTS) +
            SearchAndChannel.SEARCH_FILTERS + if (tabs) emptySet() else setOf(SearchAndChannel.CHANNEL_TABS)
        val filters = VideoSearchOptions.params.keys
        return stock.copy(
            screens = stock.screens.map { screen ->
                when (screen.id) {
                    SearchAndChannel.SEARCH -> screen.copy(
                        params = screen.params.filter { it.name !in filters },
                        root = screen.root.without(gone)
                    )

                    SearchAndChannel.CHANNEL -> screen.copy(
                        params = screen.params.filter { tabs || it.name != SearchAndChannel.TAB_PARAM },
                        root = screen.root.without(gone)
                    )

                    else -> screen
                }
            },
            dataSources = stock.dataSources.mapValues { (name, query) ->
                when {
                    name == SearchAndChannel.CHANNEL_VIDEOS_SOURCE && !tabs -> query.copy(params = query.params - "tab")
                    name == SearchAndChannel.SEARCH_SOURCE -> query.copy(params = query.params - filters)
                    else -> query
                }
            }
        )
    }

    @Test
    fun `saved search and channel pages gain playlists and tabs, offered once`() {
        assertNull(SearchAndChannel.browse(stock), "the stock pages already have them")
        listOf(false, true).forEach { tabs ->
            val before = older(tabs)
            val upgraded = DefinitionPipeline.apply(before, assertNotNull(SearchAndChannel.browse(before))).applied()
            assertEquals(stock.screen(SearchAndChannel.SEARCH), upgraded.screen(SearchAndChannel.SEARCH))
            assertEquals(stock.screen(SearchAndChannel.CHANNEL), upgraded.screen(SearchAndChannel.CHANNEL))
            assertEquals(stock.dataSources, upgraded.dataSources)
            assertNull(SearchAndChannel.browse(upgraded))
        }
    }

    @Test
    fun `a page without a clear place is left as it is, and the other still gains its part`() {
        val before = older(tabs = false)
        val changed = before.copy(
            screens = before.screens.map { screen ->
                if (screen.id != SearchAndChannel.CHANNEL) {
                    screen
                } else {
                    val root = screen.root as Node.Container
                    screen.copy(root = root.copy(children = root.children.filter { it.id != SearchAndChannel.CHANNEL_VIDEOS }))
                }
            }
        )
        val upgraded = DefinitionPipeline.apply(changed, assertNotNull(SearchAndChannel.browse(changed))).applied()
        assertEquals(changed.screen(SearchAndChannel.CHANNEL), upgraded.screen(SearchAndChannel.CHANNEL))
        assertEquals(stock.screen(SearchAndChannel.SEARCH), upgraded.screen(SearchAndChannel.SEARCH))
        assertNull(SearchAndChannel.browse(upgraded))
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

    @Test
    fun `showWhen names a param of the screen and its values`() {
        fun patch(text: String) =
            Patch(listOf(PatchOp.SetProps("search_length", buildJsonObject { put("showWhen", text) })))
        val shown = DefinitionPipeline.apply(stock, patch("kind = videos | all")).applied()
        val spec = FilterChipsSpec.of(shown.findNode("search_length")!!.second as Node.Component)
        assertTrue(spec.shows(mapOf("kind" to "all")))
        assertTrue(!spec.shows(mapOf("kind" to "channels")))
        listOf("kind", "nope=all").forEach { text ->
            assertTrue(DefinitionErrorCodes.UNKNOWN_SCREEN_PARAM in DefinitionPipeline.apply(stock, patch(text)).rejectedCodes(), text)
        }
    }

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
