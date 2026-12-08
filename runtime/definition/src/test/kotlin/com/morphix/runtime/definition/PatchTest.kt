package com.morphix.runtime.definition

import com.morphix.core.api.Query
import com.morphix.core.api.Sources
import com.morphix.runtime.definition.DefaultIds as Ids
import com.morphix.runtime.definition.DefinitionErrorCodes as Codes
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

class PatchTest {

    private val base = defaultExperience()

    private fun apply(vararg ops: PatchOp) = DefinitionPipeline.apply(base, Patch(ops.toList()))

    private fun Experience.homeChildren() =
        (findNode(Ids.HOME_TAB)!!.second as Node.Container).children.map { it.id }

    // set_props ---------------------------------------------------------------------------------

    @Test
    fun `set_props merges component props`() {
        val result = apply(PatchOp.SetProps(Ids.FOR_YOU_LIST, props("cardStyle" to "compact"))).applied()
        val node = result.findNode(Ids.FOR_YOU_LIST)!!.second as Node.Component
        assertEquals(JsonPrimitive("compact"), node.props["cardStyle"])
        assertEquals(JsonPrimitive(true), node.props["paginate"], "other props are kept")
    }

    @Test
    fun `set_props null resets a prop to its default`() {
        val result = apply(PatchOp.SetProps(Ids.FOR_YOU_LIST, props("cardStyle" to null))).applied()
        val node = result.findNode(Ids.FOR_YOU_LIST)!!.second as Node.Component
        assertNull(node.props["cardStyle"])
        assertEquals(CardStyleSpec.Standard, VideoListSpec.of(node).cardStyle)
    }

    @Test
    fun `set_props sets a list's item menu in place and keeps its props`() {
        val menu = buildJsonArray {
            add(
                buildJsonObject {
                    put("label", "Save to Moments")
                    put(
                        "action",
                        buildJsonObject {
                            put("action", "collection.addItem")
                            put(
                                "args",
                                buildJsonObject {
                                    put("collectionId", "moments")
                                    put("videoId", buildJsonObject { put("ref", "item.id") })
                                },
                            )
                        },
                    )
                },
            )
        }
        val change = buildJsonObject {
            put("itemActions", menu)
            put("cardStyle", "compact")
        }
        val result = apply(PatchOp.SetProps(Ids.FOR_YOU_LIST, change)).applied()
        val node = result.findNode(Ids.FOR_YOU_LIST)!!.second as Node.Component
        assertEquals(listOf("Save to Moments"), node.itemActions.map { it.label })
        assertNull(node.props["itemActions"], "a node field is not a prop")
        assertEquals(JsonPrimitive("compact"), node.props["cardStyle"])
        assertEquals((base.findNode(Ids.FOR_YOU_LIST)!!.second as Node.Component).data, node.data, "the data source stays")
    }

    @Test
    fun `set_props with an unreadable item menu is rejected`() {
        val change = buildJsonObject { put("itemActions", "Save") }
        assertEquals(listOf(Codes.INVALID_MERGE), apply(PatchOp.SetProps(Ids.FOR_YOU_LIST, change)).rejectedCodes())
    }

    @Test
    fun `set_props on a section changes its title`() {
        val result = apply(PatchOp.SetProps(Ids.FOR_YOU_SECTION, props("title" to "Subscriptions"))).applied()
        assertEquals("Subscriptions", (result.findNode(Ids.FOR_YOU_SECTION)!!.second as Node.Container).title)
    }

    @Test
    fun `set_props on a container rejects unknown keys`() {
        assertEquals(listOf(Codes.UNKNOWN_PROP), apply(PatchOp.SetProps(Ids.FOR_YOU_SECTION, props("layout" to "grid"))).rejectedCodes())
    }

    @Test
    fun `set_props missing id`() {
        assertEquals(listOf(Codes.UNKNOWN_TARGET), apply(PatchOp.SetProps("nope", props("a" to 1))).rejectedCodes())
    }

    @Test
    fun `set_props with a bad value fails validation`() {
        assertEquals(listOf(Codes.INVALID_ENUM), apply(PatchOp.SetProps(Ids.FOR_YOU_LIST, props("cardStyle" to "tiny"))).rejectedCodes())
        assertEquals(
            listOf(Codes.PROP_OUT_OF_RANGE),
            apply(PatchOp.SetProps(Ids.FOR_YOU_LIST, props("titleMaxLines" to 9))).rejectedCodes()
        )
        assertEquals(
            listOf(Codes.INVALID_PROP_TYPE),
            apply(PatchOp.SetProps(Ids.FOR_YOU_LIST, props("showViews" to "yes"))).rejectedCodes()
        )
        assertEquals(listOf(Codes.UNKNOWN_PROP), apply(PatchOp.SetProps(Ids.FOR_YOU_LIST, props("title" to "x"))).rejectedCodes())
    }

    // insert --------------------------------------------------------------------------------

    @Test
    fun `insert at an index`() {
        val result = apply(PatchOp.Insert(Ids.HOME_TAB, text("hello", "Hi"), index = 1)).applied()
        assertEquals(listOf(Ids.CONTINUE_SECTION, "hello", Ids.FOR_YOU_SECTION), result.homeChildren())
    }

    @Test
    fun `insert index is clamped`() {
        val end = apply(PatchOp.Insert(Ids.HOME_TAB, text("hello", "Hi"), index = 99)).applied()
        assertEquals("hello", end.homeChildren().last())
        val start = apply(PatchOp.Insert(Ids.HOME_TAB, text("hello", "Hi"), index = -5)).applied()
        assertEquals("hello", start.homeChildren().first())
        val append = apply(PatchOp.Insert(Ids.HOME_TAB, text("hello", "Hi"))).applied()
        assertEquals("hello", append.homeChildren().last())
    }

    @Test
    fun `insert under a missing parent or a component`() {
        assertEquals(listOf(Codes.UNKNOWN_TARGET), apply(PatchOp.Insert("nope", text("t", "x"))).rejectedCodes())
        assertEquals(listOf(Codes.NOT_A_CONTAINER), apply(PatchOp.Insert(Ids.FOR_YOU_LIST, text("t", "x"))).rejectedCodes())
    }

    @Test
    fun `insert with an existing id is rejected`() {
        assertEquals(listOf(Codes.DUPLICATE_ID), apply(PatchOp.Insert(Ids.HOME_ROOT, text(Ids.FOR_YOU_LIST, "x"))).rejectedCodes())
    }

    // move ----------------------------------------------------------------------------------

    @Test
    fun `move reorders sections`() {
        val result = apply(PatchOp.Move(Ids.FOR_YOU_SECTION, Ids.HOME_TAB, 0)).applied()
        assertEquals(listOf(Ids.FOR_YOU_SECTION, Ids.CONTINUE_SECTION), result.homeChildren())
    }

    @Test
    fun `move into another container and clamp`() {
        val result = apply(PatchOp.Move(Ids.CONTINUE_LIST, Ids.FOR_YOU_SECTION, 42)).applied()
        val latest = result.findNode(Ids.FOR_YOU_SECTION)!!.second as Node.Container
        assertEquals(listOf(Ids.FOR_YOU_LIST, Ids.CONTINUE_LIST), latest.children.map { it.id })
    }

    @Test
    fun `move errors`() {
        assertEquals(listOf(Codes.UNKNOWN_TARGET), apply(PatchOp.Move("nope", Ids.HOME_ROOT)).rejectedCodes())
        assertEquals(listOf(Codes.UNKNOWN_TARGET), apply(PatchOp.Move(Ids.FOR_YOU_LIST, "nope")).rejectedCodes())
        assertEquals(listOf(Codes.NOT_A_CONTAINER), apply(PatchOp.Move(Ids.FOR_YOU_SECTION, Ids.CONTINUE_LIST)).rejectedCodes())
        assertEquals(listOf(Codes.CANNOT_REMOVE_ROOT), apply(PatchOp.Move(Ids.HOME_ROOT, Ids.FOR_YOU_SECTION)).rejectedCodes())
    }

    @Test
    fun `move a container into its own child is rejected`() {
        val nested = withHomeRoot(column(Ids.HOME_ROOT, column("outer", column("inner"))))
        val result = DefinitionPipeline.apply(nested, Patch(listOf(PatchOp.Move("outer", "inner"))))
        assertEquals(listOf(Codes.MOVE_INTO_SELF), result.rejectedCodes())
    }

    // remove --------------------------------------------------------------------------------

    @Test
    fun `remove a section and its children`() {
        val result = apply(PatchOp.Remove(Ids.CONTINUE_SECTION)).applied()
        assertEquals(listOf(Ids.FOR_YOU_SECTION), result.homeChildren())
        assertNull(result.findNode(Ids.CONTINUE_LIST))
    }

    @Test
    fun `remove errors`() {
        assertEquals(listOf(Codes.UNKNOWN_TARGET), apply(PatchOp.Remove("nope")).rejectedCodes())
        assertEquals(listOf(Codes.CANNOT_REMOVE_ROOT), apply(PatchOp.Remove(Ids.HOME_ROOT)).rejectedCodes())
    }

    @Test
    fun `set_video_screen rejects a player that is not an object`() {
        assertEquals(
            listOf(Codes.INVALID_MERGE),
            apply(PatchOp.SetVideoScreen(buildJsonObject { put("player", "fast") })).rejectedCodes(),
        )
    }

    @Test
    fun `set_video_screen merges the player and the sections in one op`() {
        val result = apply(
            PatchOp.SetVideoScreen(
                buildJsonObject {
                    put("player", buildJsonObject { put("defaultSpeed", 1.5) })
                    put(
                        "sections",
                        buildJsonArray {
                            listOf("player", "info", "description", "related").forEach { add(JsonPrimitive(it)) }
                        },
                    )
                },
            ),
        ).applied()
        assertEquals(1.5f, result.videoScreen.player.defaultSpeed)
        assertEquals(
            listOf(VideoSection.Player, VideoSection.Info, VideoSection.Description, VideoSection.Related),
            result.videoScreen.sections,
        )
    }

    @Test
    fun `v5 look and feel fields merge and reject unknown values`() {
        val result = apply(
            PatchOp.SetTheme(
                buildJsonObject {
                    put("fontFamily", "serif")
                    put("colorStyle", "vibrant")
                    put("pureBlack", true)
                    put("cardSurface", "outlined")
                },
            ),
            PatchOp.SetNavigation(buildJsonObject { put("labels", "never") }),
            PatchOp.SetProps(
                Ids.FOR_YOU_LIST,
                buildJsonObject {
                    put("cardStyle", "tile")
                    put("showMenu", false)
                }
            ),
        ).applied()
        assertEquals(FontFamilySpec.Serif, result.theme.fontFamily)
        assertEquals(ColorStyle.Vibrant, result.theme.colorStyle)
        assertTrue(result.theme.pureBlack)
        assertEquals(CardSurface.Outlined, result.theme.cardSurface)
        assertEquals(NavLabels.Never, result.navigation.labels)
        // Merging one navigation key keeps the tabs.
        assertEquals(defaultExperience().navigation.tabs, result.navigation.tabs)
        val list = VideoListSpec.of(result.findNode(Ids.FOR_YOU_LIST)!!.second as Node.Component)
        assertEquals(CardStyleSpec.Tile, list.cardStyle)
        assertEquals(false, list.showMenu)

        assertTrue(apply(PatchOp.SetTheme(buildJsonObject { put("fontFamily", "comic") })).rejectedCodes().isNotEmpty())
        assertTrue(apply(PatchOp.SetNavigation(buildJsonObject { put("labels", "sometimes") })).rejectedCodes().isNotEmpty())
    }

    // screens and data sources -------------------------------------------------------------------

    @Test
    fun `add and remove a screen`() {
        val screen = Screen("later", "Watch later", column("later_root", text("later_text", "Soon")))
        val added = apply(PatchOp.AddScreen(screen)).applied()
        assertEquals(
            listOf(
                Ids.HOME,
                Ids.SUBSCRIPTIONS,
                Ids.LIBRARY,
                Ids.COLLECTION_SCREEN,
                SearchAndChannel.SEARCH,
                SearchAndChannel.CHANNEL,
                "later"
            ),
            added.screens.map {
                it.id
            }
        )
        val removed = DefinitionPipeline.apply(added, Patch(listOf(PatchOp.RemoveScreen("later")))).applied()
        assertEquals(
            listOf(Ids.HOME, Ids.SUBSCRIPTIONS, Ids.LIBRARY, Ids.COLLECTION_SCREEN, SearchAndChannel.SEARCH, SearchAndChannel.CHANNEL),
            removed.screens.map {
                it.id
            }
        )
    }

    @Test
    fun `add_screen duplicate and remove_screen missing`() {
        val screen = Screen(Ids.HOME, "Again", column("x_root"))
        assertEquals(listOf(Codes.DUPLICATE_ID), apply(PatchOp.AddScreen(screen)).rejectedCodes())
        assertEquals(listOf(Codes.UNKNOWN_TARGET), apply(PatchOp.RemoveScreen("nope")).rejectedCodes())
    }

    @Test
    fun `removing a tab's screen fails validation unless navigation changes in the same patch`() {
        val codes = apply(PatchOp.RemoveScreen(Ids.HOME)).rejectedCodes()
        assertTrue(Codes.UNKNOWN_SCREEN in codes)
    }

    @Test
    fun `set and remove data sources`() {
        val added = apply(PatchOp.SetDataSource("subs", QuerySpec.of(Sources.FEED, limit = 10))).applied()
        assertTrue("subs" in added.dataSources)
        val removed = DefinitionPipeline.apply(added, Patch(listOf(PatchOp.RemoveDataSource("subs")))).applied()
        assertTrue("subs" !in removed.dataSources)
        assertEquals(listOf(Codes.UNKNOWN_TARGET), apply(PatchOp.RemoveDataSource("nope")).rejectedCodes())
    }

    @Test
    fun `removing a bound data source fails validation`() {
        assertTrue(Codes.UNKNOWN_DATA_SOURCE in apply(PatchOp.RemoveDataSource(Ids.LATEST_SOURCE)).rejectedCodes())
    }

    @Test
    fun `set_data_source with an illegal query fails validation`() {
        val codes = apply(PatchOp.SetDataSource("bad", QuerySpec.of(Sources.SEARCH, limit = 10))).rejectedCodes()
        assertEquals(listOf(Codes.INVALID_QUERY), codes)
    }

    // theme / navigation / content rules ----------------------------------------------------------

    @Test
    fun `set_theme merges fields`() {
        val result = apply(
            PatchOp.SetTheme(
                buildJsonObject {
                    put("mode", "dark")
                    put("seedColor", "#00897B")
                }
            )
        ).applied()
        assertEquals(ThemeMode.Dark, result.theme.mode)
        assertEquals("#00897B", result.theme.seedColor)
        assertEquals(base.theme.dynamicColor, result.theme.dynamicColor)
    }

    @Test
    fun `set_theme bad values`() {
        assertEquals(listOf(Codes.INVALID_MERGE), apply(PatchOp.SetTheme(buildJsonObject { put("mode", "neon") })).rejectedCodes())
        assertEquals(listOf(Codes.INVALID_MERGE), apply(PatchOp.SetTheme(buildJsonObject { put("font", "serif") })).rejectedCodes())
        assertEquals(listOf(Codes.INVALID_VALUE), apply(PatchOp.SetTheme(buildJsonObject { put("seedColor", "teal") })).rejectedCodes())
    }

    @Test
    fun `set_navigation replaces tabs and start screen`() {
        val tabs = kotlinx.serialization.json.Json.parseToJsonElement(
            """[{"id":"library","screen":"library","label":"Library","icon":"library"},
                {"id":"home","screen":"home","label":"Feed","icon":"home"}]""",
        )
        val result = apply(PatchOp.SetNavigation(buildJsonObject { put("tabs", tabs) })).applied()
        assertEquals(listOf("library", "home"), result.navigation.tabs.map { it.id })
        assertEquals(Ids.HOME, result.navigation.startScreen)
    }

    @Test
    fun `set_content_rules merges`() {
        val result = apply(PatchOp.SetContentRules(buildJsonObject { put("hideShorts", true) })).applied()
        assertTrue(result.contentRules.hideShorts)
        assertEquals(
            listOf(Codes.INVALID_MERGE),
            apply(
                PatchOp.SetContentRules(
                    buildJsonObject {
                        put("hideShorts", "yes")
                    }
                )
            ).rejectedCodes()
        )
    }

    // transactions --------------------------------------------------------------------------

    @Test
    fun `a failing op rejects the whole patch and names it`() {
        val result = apply(
            PatchOp.SetContentRules(buildJsonObject { put("hideShorts", true) }),
            PatchOp.Remove("does_not_exist"),
        )
        val rejected = assertIs<PatchResult.Rejected>(result)
        assertEquals("ops[1]:does_not_exist", rejected.errors.single().targetId)
        assertEquals(false, base.contentRules.hideShorts, "input is never mutated")
    }

    @Test
    fun `ops see earlier ops in the same patch`() {
        val result = apply(
            PatchOp.Insert(Ids.HOME_ROOT, section("new_section", "New"), 0),
            PatchOp.Insert("new_section", text("new_text", "Hello")),
            PatchOp.Move(Ids.CONTINUE_LIST, "new_section"),
            PatchOp.Remove(Ids.CONTINUE_SECTION),
        ).applied()
        val section = result.findNode("new_section")!!.second as Node.Container
        assertEquals(listOf("new_text", Ids.CONTINUE_LIST), section.children.map { it.id })
    }

    @Test
    fun `empty and oversized patches`() {
        assertEquals(listOf(Codes.EMPTY_PATCH), DefinitionPipeline.apply(base, Patch(emptyList())).rejectedCodes())
        val many = List(Limits.MAX_PATCH_OPS + 1) { PatchOp.SetContentRules(buildJsonObject { put("hideShorts", true) }) }
        assertEquals(listOf(Codes.LIMIT_EXCEEDED), DefinitionPipeline.apply(base, Patch(many)).rejectedCodes())
    }

    @Test
    fun `item click with a ref`() {
        val result = apply(
            PatchOp.Insert(
                Ids.HOME_TAB,
                Node.Component(
                    "channel_list",
                    ComponentNames.VIDEO_LIST,
                    props("layout" to "carousel"),
                    Ids.LATEST_SOURCE,
                    ActionSpec("openChannel", buildJsonObject { put("url", ref("item.channelUrl")) }),
                ),
            ),
        )
        result.applied()
    }

    @Test
    fun `demo 2 applies in order, adds params and removes the Library tab`() {
        var experience = base
        for (patch in listOf(DemoPatches.unfinishedTutorials, DemoPatches.learningTracks, DemoPatches.removeLibraryTab)) {
            experience = DefinitionPipeline.apply(experience, patch).applied()
            experience.assertValid()
        }
        assertEquals(
            setOf("tutorials", "learn", "learnTrack"),
            experience.screens.map {
                it.id
            }.intersect(setOf("tutorials", "learn", "learnTrack"))
        )
        assertEquals(listOf(Ids.TAB_HOME, "search", "tutorials", "learn"), experience.navigation.tabs.map { it.id })
        assertTrue(experience.navigation.tabs.none { it.screen == NativeScreens.LEGACY_LIBRARY })
        assertEquals(listOf("course"), experience.collectionTypes.map { it.id })
        assertEquals("collectionId", experience.screen("learnTrack")!!.params.single().name)

        val learn = experience.screen("learn")!!.root.components().single()
        val action = learn.onItemClick!!
        assertEquals("learnTrack", (action.args["screen"] as JsonPrimitive).content)
        val params = action.args["params"]!!.jsonObject
        assertEquals("item.id", (params["collectionId"]!!.jsonObject["ref"] as JsonPrimitive).content)
        assertEquals("value", experience.dataSources["trackItems"]!!.forValidation()!!.params["collectionId"])
    }

    @Test
    fun `demo 3 replaces autoplay with a track workflow`() {
        val tutorials = DefinitionPipeline.apply(base, DemoPatches.unfinishedTutorials).applied()
        val withTracks = DefinitionPipeline.apply(tutorials, DemoPatches.learningTracks).applied()
        val experience = DefinitionPipeline.apply(withTracks, DemoPatches.continueLearningTrack).applied()
        experience.assertValid()
        assertEquals(
            listOf("autoplayRelated", "track-autoplay"),
            experience.workflows.map { it.id },
        )
        val workflow = experience.workflows.last()
        assertEquals("track-autoplay", workflow.id)
        assertEquals("playback.completed", workflow.trigger.event)
        assertEquals(WorkflowCondition.InCollectionOfType("course"), workflow.conditions.single())
        assertEquals(
            listOf("history.markCompleted", "playNextInCollection"),
            workflow.actions.map { it.action },
        )
        assertEquals("event.videoId", (workflow.actions[0].args["videoId"]!!.jsonObject["ref"] as JsonPrimitive).content)
        assertEquals("event.collectionId", (workflow.actions[1].args["collectionId"]!!.jsonObject["ref"] as JsonPrimitive).content)
    }
}
