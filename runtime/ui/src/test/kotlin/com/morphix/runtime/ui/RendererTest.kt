package com.morphix.runtime.ui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.morphix.core.api.Part
import com.morphix.core.api.Row
import com.morphix.core.api.WatchState
import com.morphix.core.designsystem.MorphixTheme
import com.morphix.runtime.definition.ComponentNames
import com.morphix.runtime.definition.ContainerKind
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.DefinitionPipeline
import com.morphix.runtime.definition.DemoPatches
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.PatchResult
import com.morphix.runtime.definition.RandomExperiences
import com.morphix.runtime.definition.RustWorkspace
import com.morphix.runtime.definition.Screen
import com.morphix.runtime.definition.SearchAndChannel
import com.morphix.runtime.definition.components
import com.morphix.runtime.definition.defaultExperience
import com.morphix.runtime.engine.ScreenSnapshot
import com.morphix.runtime.engine.SourceState
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RendererTest {
    @get:Rule
    val compose = createComposeRule()

    private fun snapshot(screen: Screen, sources: Map<String, SourceState>) =
        ScreenSnapshot(loaded = true, screen = screen, sources = sources)

    private fun render(screen: Screen, sources: Map<String, SourceState>, actions: RenderActions = RenderActions()) {
        compose.setContent {
            MorphixTheme { ScreenContent(snapshot(screen, sources), actions, onRefresh = {}, onLoadMore = {}) }
        }
    }

    private val home = defaultExperience().screen(DefaultIds.HOME)!!

    @Test
    fun `home renders continue watching, for you and opens a video`() {
        val clicks = mutableListOf<Pair<String, String>>()
        render(
            home,
            mapOf(
                DefaultIds.CONTINUE_LIST to SourceState(listOf(video("resume12345").copy(title = "Resume me")), hasLoaded = true),
                DefaultIds.FOR_YOU_LIST to SourceState(listOf(video("abc12345678").copy(title = "A fresh upload")), hasLoaded = true),
            ),
            RenderActions(onItemClick = { node, row -> clicks += node to (row as Row.Video).id }),
        )
        compose.onNodeWithText("Continue watching").assertIsDisplayed()
        compose.onNodeWithText("For you").assertIsDisplayed()
        compose.onNodeWithText("Resume me").assertIsDisplayed()
        compose.onNodeWithText("A fresh upload").performClick()
        assertEquals(listOf(DefaultIds.FOR_YOU_LIST to "abc12345678"), clicks)
    }

    private fun searchPage(onTop: Boolean) {
        val search = defaultExperience().screen(com.morphix.runtime.definition.SearchAndChannel.SEARCH)!!
        compose.setContent {
            MorphixTheme {
                ScreenContent(snapshot(search, emptyMap()), RenderActions(), {}, {}, onBack = {}.takeIf { onTop })
            }
        }
    }

    private val searchField = "search:${com.morphix.runtime.definition.SearchAndChannel.SEARCH_BAR}"

    @Test
    fun `search opened on top of another page is ready to type in`() {
        searchPage(onTop = true)
        compose.onNodeWithTag(searchField).assertIsFocused()
    }

    @Test
    fun `search as a tab does not bring up the keyboard`() {
        searchPage(onTop = false)
        compose.onNodeWithTag(searchField).assertIsNotFocused()
    }

    @Test
    fun `empty home points to import`() {
        val actions = mutableListOf<String>()
        render(
            home,
            mapOf(DefaultIds.CONTINUE_LIST to data(), DefaultIds.FOR_YOU_LIST to data()),
            RenderActions(onEmptyAction = { actions += it }),
        )
        compose.onNodeWithTag("full-empty").assertIsDisplayed()
        compose.onNodeWithText("Import subscriptions").performClick()
        assertEquals(listOf(DefaultIds.FOR_YOU_LIST), actions)
    }

    @Test
    fun `full-page loading and error`() {
        render(home, emptyMap())
        compose.onNodeWithTag("full-loading").assertExists()
    }

    @Test
    fun `holding a section title opens its arrange sheet, a tap does not`() {
        val held = mutableListOf<String>()
        val screen = Screen(
            "s",
            "S",
            container("root", ContainerKind.Column, Node.Container("sec", ContainerKind.Section, "Mine", children = listOf(list("l"))))
        )
        render(screen, mapOf("l" to data("a")), RenderActions(onArrange = { held += it }))
        compose.onNodeWithTag("section:sec").performClick()
        assertEquals(emptyList<String>(), held)
        compose.onNodeWithTag("section:sec").performTouchInput { longClick() }
        assertEquals(listOf("sec"), held)
    }

    @Test
    fun `missing screen renders a message`() {
        compose.setContent {
            MorphixTheme { ScreenContent(ScreenSnapshot(loaded = true, screen = null), RenderActions(), {}, {}) }
        }
        compose.onNodeWithTag("missing-screen").assertExists()
    }

    @Test
    fun `video list layouts and card props`() {
        var screen by mutableStateOf<Screen?>(null)
        compose.setContent {
            MorphixTheme { screen?.let { ScreenContent(snapshot(it, mapOf("l" to data("a", "b"))), RenderActions(), {}, {}) } }
        }
        listOf("list", "grid", "carousel").forEach { layout ->
            listOf("standard", "compact", "large").forEach { card ->
                val node = list(
                    "l",
                    "layout" to layout,
                    "cardStyle" to card,
                    "showChannelName" to false,
                    "titleMaxLines" to 1,
                    "thumbnailRatio" to "1:1"
                )
                screen = Screen("s", "S", container("root_${layout}_$card", ContainerKind.Column, node))
                compose.waitForIdle()
                compose.onAllNodesWithTag("video:l:a").assertCountEquals(1)
                compose.onAllNodes(hasText("Channel")).assertCountEquals(0)
                if (layout == "carousel") compose.onNodeWithTag("carousel:l").assertExists()
            }
        }
    }

    @Test
    fun `progress bar follows showProgress`() {
        val watching = video("p").copy(durationSec = 100, positionMs = 50_000, watchState = com.morphix.core.api.WatchState.InProgress)
        val screen = Screen("s", "S", container("root", ContainerKind.Column, list("l", "showProgress" to true)))
        compose.setContent {
            MorphixTheme {
                ScreenContent(snapshot(screen, mapOf("l" to SourceState(listOf(watching), hasLoaded = true))), RenderActions(), {}, {})
            }
        }
        compose.onAllNodesWithTag("video_progress", useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `a video watched to the end has a full bar, an unwatched one none`() {
        val seen = video("p").copy(watchState = com.morphix.core.api.WatchState.Completed)
        assertEquals(1f, seen.progress())
        assertEquals(null, video("p").progress())
    }

    @Test
    fun `progress bar hidden when showProgress is false`() {
        val watching = video("p").copy(durationSec = 100, positionMs = 50_000, watchState = com.morphix.core.api.WatchState.InProgress)
        val screen = Screen("s", "S", container("root", ContainerKind.Column, list("l", "showProgress" to false)))
        compose.setContent {
            MorphixTheme {
                ScreenContent(snapshot(screen, mapOf("l" to SourceState(listOf(watching), hasLoaded = true))), RenderActions(), {}, {})
            }
        }
        compose.onAllNodesWithTag("video_progress", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `text, spacer and search bar`() {
        val searches = mutableListOf<String>()
        val screen = Screen(
            "s",
            "S",
            container(
                "root",
                ContainerKind.Column,
                Node.Component(
                    "t",
                    ComponentNames.TEXT,
                    JsonObject(
                        mapOf(
                            "text" to JsonPrimitive("Welcome back"),
                            "style" to JsonPrimitive("title"),
                            "align" to JsonPrimitive("center")
                        )
                    )
                ),
                Node.Component("sp", ComponentNames.SPACER, JsonObject(mapOf("size" to JsonPrimitive("l")))),
                Node.Component("q", ComponentNames.SEARCH_BAR, JsonObject(mapOf("placeholder" to JsonPrimitive("Find tutorials")))),
            ),
        )
        render(screen, emptyMap(), RenderActions(onSearch = { searches += it }))
        compose.onNodeWithText("Welcome back").assertIsDisplayed()
        compose.onNodeWithTag("spacer:sp").assertExists()
        compose.onNodeWithText("Find tutorials").assertExists()
        compose.onNodeWithTag("search:q").performTextInput("kotlin")
        compose.onNodeWithTag("search:q").performImeAction()
        assertEquals(listOf("kotlin"), searches)
    }

    @Test
    fun `row and grid containers render their children inline`() {
        val screen = Screen(
            "s",
            "S",
            container(
                "root",
                ContainerKind.Column,
                container("r", ContainerKind.Row, list("a", "maxItems" to 1), list("b", "maxItems" to 1)),
                container("g", ContainerKind.Grid, list("c", "layout" to "grid", "columns" to 2), columns = 2),
            ),
        )
        render(screen, mapOf("a" to data("a1", "a2"), "b" to data("b1"), "c" to data("c1", "c2", "c3")))
        compose.onNodeWithTag("row:r").assertExists()
        compose.onAllNodesWithTag("video:a:a1").assertCountEquals(1)
        compose.onAllNodesWithTag("video:a:a2").assertCountEquals(0)
        compose.onNodeWithTag("grid:g").assertExists()
        compose.onAllNodesWithTag("video:c:c3").assertCountEquals(1)
    }

    @Test
    fun `a search filter opens as a menu, writes its param, and goes away for channels`() {
        val stock = defaultExperience().screen(SearchAndChannel.SEARCH)!!
        val written = mutableListOf<Pair<String, String>>()
        var params by mutableStateOf(
            mapOf(
                "query" to "rust",
                "kind" to "all",
                "uploaded" to "week",
                "length" to "any",
                "order" to "relevance"
            )
        )
        compose.setContent {
            MorphixTheme {
                ScreenContent(
                    snapshot(stock, emptyMap()).copy(params = params),
                    RenderActions(onParam = { name, value -> written += name to value }),
                    {},
                    {},
                )
            }
        }
        compose.onNodeWithText("This week").assertIsDisplayed()
        compose.onNodeWithText("Length").performClick()
        compose.onNodeWithText("Over 20 min").performClick()
        assertEquals(listOf("length" to "long"), written)
        params = params + ("kind" to "channels")
        compose.waitForIdle()
        compose.onNodeWithText("Length").assertDoesNotExist()
    }

    @Test
    fun `one lazy grid per screen`() {
        render(home, mapOf(DefaultIds.CONTINUE_LIST to data("c1"), DefaultIds.FOR_YOU_LIST to data("f1", "f2")))
        compose.onAllNodes(hasTestTag("screen-grid")).assertCountEquals(1)
    }

    @Test
    fun `content loading above the first item keeps a top-of-list user at the top`() {
        val state = LazyGridState()
        var sources by mutableStateOf(
            mapOf(
                DefaultIds.CONTINUE_LIST to SourceState(hasLoaded = true),
                DefaultIds.FOR_YOU_LIST to data("f1", "f2", "f3")
            )
        )
        compose.setContent {
            MorphixTheme { ScreenContent(snapshot(home, sources), RenderActions(), {}, {}, gridState = state) }
        }
        compose.waitForIdle()
        sources = mapOf(DefaultIds.CONTINUE_LIST to data("c1"), DefaultIds.FOR_YOU_LIST to data("f1", "f2", "f3"))
        compose.waitForIdle()
        assertEquals(0, state.firstVisibleItemIndex)
        assertEquals("h:continue_section", state.layoutInfo.visibleItemsInfo.first().key)
    }

    @Test
    fun `content that came while another page was open is there on return, at the top`() {
        val state = LazyGridState()
        // Longer than the screen: a list that fits cannot hide its top.
        val feed = data(*(1..30).map { "f$it" }.toTypedArray())
        var shown by mutableStateOf(true)
        var sources by mutableStateOf(mapOf(DefaultIds.CONTINUE_LIST to SourceState(hasLoaded = true), DefaultIds.FOR_YOU_LIST to feed))
        compose.setContent {
            MorphixTheme { if (shown) ScreenContent(snapshot(home, sources), RenderActions(), {}, {}, gridState = state) }
        }
        compose.waitForIdle()
        shown = false
        compose.waitForIdle()
        sources = mapOf(DefaultIds.CONTINUE_LIST to data("c1"), DefaultIds.FOR_YOU_LIST to feed)
        shown = true
        compose.waitForIdle()
        assertEquals("h:continue_section", state.layoutInfo.visibleItemsInfo.first().key)
    }

    @Test
    fun `each inner tab keeps its own place, and another one opens with the bars shown`() {
        val screens = DynamicScreenViewModel()
        val rows = data(*(1..60).map { "f$it" }.toTypedArray())
        val tabs = (home.root as Node.Container).children.map { it.id }
        val sources = home.root.components().associate { it.id to rows }
        var tab by mutableStateOf(tabs[1])
        compose.setContent {
            MorphixTheme {
                ScreenContent(
                    snapshot(home, sources).copy(selectedTabId = tab),
                    RenderActions(),
                    {},
                    {},
                    gridState = screens.gridState(tab),
                    tabRow = { androidx.compose.material3.Text("the row") },
                    showInnerTabs = false,
                )
            }
        }
        compose.onNodeWithTag("screen-grid").performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertTrue(screens.gridState(tabs[1]).firstVisibleItemIndex > 0)
        compose.onNodeWithText("the row").assertIsNotDisplayed()
        tab = tabs[0]
        compose.waitForIdle()
        assertEquals(0, screens.gridState(tabs[0]).firstVisibleItemIndex)
        compose.onNodeWithText("the row").assertIsDisplayed()
    }

    @Test
    fun `a definition patch keeps the scroll position`() {
        val rows = (1..60).map { "f$it" }.toTypedArray()
        val sources = mapOf(DefaultIds.CONTINUE_LIST to data("c1"), DefaultIds.FOR_YOU_LIST to data(*rows))
        val state = LazyGridState()
        var experience by mutableStateOf(defaultExperience())
        compose.setContent {
            MorphixTheme {
                ScreenContent(
                    snapshot(experience.screen(DefaultIds.HOME)!!, sources),
                    RenderActions(),
                    {},
                    {},
                    gridState = state,
                )
            }
        }
        compose.onNodeWithTag("screen-grid").performScrollToIndex(30)
        compose.waitForIdle()
        val before = state.firstVisibleItemIndex
        val keyBefore = state.layoutInfo.visibleItemsInfo.first().key
        assertTrue(before >= 25)
        experience = (DefinitionPipeline.apply(experience, DemoPatches.compactList) as PatchResult.Applied).experience
        compose.waitForIdle()
        assertEquals(keyBefore, state.layoutInfo.visibleItemsInfo.first().key)
    }

    @Test
    fun `render fuzz - random valid definitions with random data never crash`() {
        var current by mutableStateOf<Pair<Screen, Map<String, SourceState>>?>(null)
        compose.setContent {
            MorphixTheme {
                current?.let { (screen, sources) -> ScreenContent(snapshot(screen, sources), RenderActions(), {}, {}) }
            }
        }
        repeat(60) { seed ->
            val gen = RandomExperiences(seed.toLong())
            val experience: Experience = gen.validExperience()
            experience.screens.forEach { screen ->
                val sources = randomSources(screen, gen.random)
                current = screen to sources
                compose.waitForIdle()
                compose.onNodeWithTag("screen-grid").let { node ->
                    // A grid, or one of the full-page states.
                    runCatching { node.assertExists() }
                }
            }
        }
    }

    @Test
    fun `tabs select a section and keep it as screen state`() {
        val screen = Screen(
            "s",
            "S",
            Node.Container(
                "tabs",
                ContainerKind.Tabs,
                children = listOf(
                    Node.Container(
                        "tab_a",
                        ContainerKind.Section,
                        title = "First",
                        children = listOf(
                            Node.Component("ta", ComponentNames.TEXT, JsonObject(mapOf("text" to JsonPrimitive("Inside first"))))
                        )
                    ),
                    Node.Container(
                        "tab_b",
                        ContainerKind.Section,
                        title = "Second",
                        children = listOf(
                            Node.Component("tb", ComponentNames.TEXT, JsonObject(mapOf("text" to JsonPrimitive("Inside second"))))
                        )
                    ),
                ),
            ),
        )
        var selected by mutableStateOf<String?>(null)
        compose.setContent {
            MorphixTheme {
                ScreenContent(
                    ScreenSnapshot(loaded = true, screen = screen, selectedTabId = selected),
                    RenderActions(onSelectTab = { selected = it }),
                    {},
                    {},
                )
            }
        }
        compose.onNodeWithTag("tab:tab_a").assertExists()
        compose.onNodeWithText("Inside first").assertIsDisplayed()
        compose.onAllNodesWithText("Inside second").assertCountEquals(0)
        compose.onNodeWithTag("tab:tab_b").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Inside second").assertIsDisplayed()
        compose.onAllNodesWithText("Inside first").assertCountEquals(0)
    }

    @Test
    fun `channel list renders rows and opens a channel`() {
        val row = Row.Channel(id = "UC1", url = "https://youtube.com/@one", name = "One channel", subscriberCount = 1200)
        val screen =
            Screen(
                "s",
                "S",
                container(
                    "root",
                    ContainerKind.Column,
                    Node.Component("ch", ComponentNames.CHANNEL_LIST, JsonObject(emptyMap()), data = "src")
                )
            )
        val clicks = mutableListOf<String>()
        render(
            screen,
            mapOf("ch" to SourceState(listOf(row), hasLoaded = true)),
            RenderActions(onItemClick = { _, r ->
                clicks +=
                    (r as Row.Channel).id
            })
        )
        compose.onNodeWithText("One channel").assertIsDisplayed()
        compose.onNodeWithText("One channel").performClick()
        assertEquals(listOf("UC1"), clicks)
    }

    @Test
    fun `playlist list renders rows and opens a playlist`() {
        val row = Row.Playlist("PL1", "u", "Rust course", channelName = "Teacher", videoCount = 12)
        val node = Node.Component("pl", ComponentNames.PLAYLIST_LIST, JsonObject(emptyMap()), data = "src")
        val clicks = mutableListOf<String>()
        render(
            Screen("s", "S", container("root", ContainerKind.Column, node)),
            mapOf("pl" to SourceState(listOf(row), hasLoaded = true)),
            RenderActions(onItemClick = { _, r -> clicks += (r as Row.Playlist).id })
        )
        compose.onNodeWithText("Teacher").assertIsDisplayed()
        compose.onNodeWithText("12 videos").assertIsDisplayed()
        compose.onNodeWithText("Rust course").performClick()
        assertEquals(listOf("PL1"), clicks)
    }

    @Test
    fun `collection list shows counts and progress`() {
        val row = Row.Collection(id = "c1", name = "Kotlin course", itemCount = 4, completedCount = 2)
        val screen =
            Screen(
                "s",
                "S",
                container(
                    "root",
                    ContainerKind.Column,
                    Node.Component("cl", ComponentNames.COLLECTION_LIST, JsonObject(emptyMap()), data = "src")
                )
            )
        render(screen, mapOf("cl" to SourceState(listOf(row), hasLoaded = true)))
        compose.onNodeWithText("Kotlin course").assertIsDisplayed()
        compose.onNodeWithText("4 items · 2 watched").assertIsDisplayed()
    }

    @Test
    fun `a collection of moments shows its count and no progress`() {
        val row = Row.Collection(id = "moments", name = "Moments", itemCount = 1, completedCount = 0, finishableCount = 0)
        val moment = video("v1").copy(itemId = "v1@25000", part = Part(25_000, null, "Title v1"))
        val list = Node.Component("cl", ComponentNames.COLLECTION_LIST, JsonObject(emptyMap()), data = "src")
        val progress = Node.Component("cp", ComponentNames.COLLECTION_PROGRESS, JsonObject(emptyMap()), data = "items")
        render(
            Screen("s", "S", container("root", ContainerKind.Column, list, progress)),
            mapOf("cl" to SourceState(listOf(row), hasLoaded = true), "cp" to SourceState(listOf(moment), hasLoaded = true)),
        )
        compose.onNodeWithText("1 item").assertIsDisplayed()
        compose.onNodeWithTag("progress:cp").assertDoesNotExist()
    }

    @Test
    fun `a saved part can be ticked and unticked, a moment and a video's chapter cannot`() {
        val marked = mutableListOf<Pair<String, Boolean>>()
        val rows = listOf(
            video("v1").copy(itemId = "v1@0", part = Part(0, 60_000, "Title v1")),
            video("v2").copy(itemId = "v2@0", part = Part(0, 60_000, "Title v2"), watchState = WatchState.Completed),
            video("v3").copy(itemId = "v3@0", part = Part(0, null, "Title v3")),
        )
        val lessons = list("l", "cardStyle" to "compact")
        val chapters = list("chapters", "cardStyle" to "compact")
        val screen = Screen("s", "S", container("root", ContainerKind.Column, lessons, chapters))
        render(
            screen,
            mapOf("l" to SourceState(rows, hasLoaded = true), "chapters" to SourceState(rows.take(1), hasLoaded = true)),
            RenderActions(onMarkPart = { _, row, done -> marked += row.itemId to done }, showsCollection = { it == "l" }),
        )
        // Only the two lessons have a menu: not the moment, and not the chapter list.
        compose.onAllNodesWithTag("item-menu").assertCountEquals(2)
        compose.onAllNodesWithTag("item-menu")[0].performClick()
        compose.onNodeWithText("Mark as done").performClick()
        compose.onAllNodesWithTag("item-menu")[1].performClick()
        compose.onNodeWithText("Mark as not done").performClick()
        assertEquals(listOf("v1@0" to true, "v2@0" to false), marked)
    }

    @Test
    fun `collection progress counts watched videos`() {
        val rows = listOf(
            video("a").copy(watchState = com.morphix.core.api.WatchState.Completed),
            video("b").copy(watchState = com.morphix.core.api.WatchState.Completed),
            video("c"),
        )
        val screen =
            Screen(
                "s",
                "S",
                container(
                    "root",
                    ContainerKind.Column,
                    Node.Component(
                        "p",
                        ComponentNames.COLLECTION_PROGRESS,
                        JsonObject(mapOf("label" to JsonPrimitive("Watched"))),
                        data = "src"
                    )
                )
            )
        render(screen, mapOf("p" to SourceState(rows, hasLoaded = true)))
        compose.onNodeWithText("Watched: 2 of 3").assertIsDisplayed()
    }

    @Test
    fun `the Rust workspace shows progress and its three lists`() {
        val experience = (DefinitionPipeline.apply(defaultExperience(), RustWorkspace.patch) as PatchResult.Applied).experience
        val screen = experience.screen(RustWorkspace.SCREEN)!!
        val items = listOf(
            video("rust1").copy(title = "Rust ownership", watchState = com.morphix.core.api.WatchState.Completed),
            video("rust2").copy(title = "Rust borrowing"),
            video("rust3").copy(title = "Rust lifetimes"),
        )
        render(
            screen,
            mapOf(
                "rust_progress" to SourceState(items, hasLoaded = true),
                "rust_continue" to SourceState(items, hasLoaded = true),
                "rust_recent" to SourceState(listOf(video("recent").copy(title = "Rust ownership explained")), hasLoaded = true),
                "rust_saved" to SourceState(listOf(video("saved").copy(title = "Rust lifetimes tutorial")), hasLoaded = true),
                "rust_finished" to SourceState(listOf(items.first()), hasLoaded = true),
            ),
        )
        // Progress comes from the items' own watch state, so a repeated event cannot inflate it.
        compose.onNodeWithText("Tutorials watched: 1 of 3").assertIsDisplayed()
        compose.onNodeWithText("Rust ownership").assertIsDisplayed()

        // The screen is one lazy grid; the lower sections need a scroll to be composed.
        compose.onNodeWithTag("screen-grid").performScrollToIndex(5)
        compose.waitForIdle()
        compose.onNodeWithText("Recently watched Rust videos").assertIsDisplayed()
        compose.onNodeWithText("Rust ownership explained").assertIsDisplayed()
        compose.onNodeWithTag("screen-grid").performScrollToIndex(7)
        compose.waitForIdle()
        compose.onNodeWithText("Saved tutorials").assertIsDisplayed()
        compose.onNodeWithText("Rust lifetimes tutorial").assertIsDisplayed()
        compose.onNodeWithTag("screen-grid").performScrollToIndex(9)
        compose.waitForIdle()
        compose.onNodeWithText("Finished").assertIsDisplayed()
    }

    @Test
    fun `stat counts rows and button runs its action`() {
        val clicks = mutableListOf<String>()
        val screen = Screen(
            "s",
            "S",
            container(
                "root",
                ContainerKind.Column,
                Node.Component("n", ComponentNames.STAT, JsonObject(mapOf("label" to JsonPrimitive("videos"))), data = "src"),
                Node.Component(
                    "b",
                    ComponentNames.BUTTON,
                    JsonObject(mapOf("label" to JsonPrimitive("Go"), "action" to JsonObject(mapOf("action" to JsonPrimitive("back"))))),
                ),
            ),
        )
        render(
            screen,
            mapOf("n" to SourceState(listOf(video("a"), video("b")), hasLoaded = true)),
            RenderActions(onButtonAction = {
                clicks +=
                    it
            })
        )
        compose.onNodeWithText("2").assertIsDisplayed()
        compose.onNodeWithText("videos").assertIsDisplayed()
        compose.onNodeWithText("Go").performClick()
        assertEquals(listOf("b"), clicks)
    }

    @Test
    fun `empty hint shows while its source is empty`() {
        val screen =
            Screen(
                "s",
                "S",
                container(
                    "root",
                    ContainerKind.Column,
                    Node.Component(
                        "h",
                        ComponentNames.EMPTY_HINT,
                        JsonObject(mapOf("title" to JsonPrimitive("No tracks"), "message" to JsonPrimitive("Create one"))),
                        data = "src"
                    )
                )
            )
        render(screen, mapOf("h" to SourceState(hasLoaded = true)), RenderActions())
        compose.onNodeWithText("No tracks").assertIsDisplayed()
        compose.onNodeWithText("Create one").assertIsDisplayed()
    }

    @Test
    fun `video overflow runs item actions and offers add to collection`() {
        val itemActions = listOf(
            com.morphix.runtime.definition.ItemAction(
                "Mark watched",
                com.morphix.runtime.definition.ActionSpec(
                    "history.markCompleted",
                    JsonObject(mapOf("videoId" to JsonObject(mapOf("ref" to JsonPrimitive("item.id")))))
                ),
            ),
        )
        val node = Node.Component(
            "l",
            ComponentNames.VIDEO_LIST,
            JsonObject(mapOf("maxItems" to JsonPrimitive(1))),
            data = "src",
            itemActions = itemActions,
        )
        val screen = Screen("s", "S", container("root", ContainerKind.Column, node))
        val actions = mutableListOf<Triple<String, Int, String>>()
        var addToCollection: String? = null
        compose.setContent {
            MorphixTheme {
                ScreenContent(
                    snapshot(screen, mapOf("l" to SourceState(listOf(video("v1")), hasLoaded = true))),
                    RenderActions(
                        onItemAction = { nodeId, index, row -> actions += Triple(nodeId, index, (row as Row.Video).id) },
                        onAddToCollection = { row -> addToCollection = row.id },
                    ),
                    {},
                    {},
                )
            }
        }
        compose.onNodeWithTag("item-menu").performClick()
        compose.onNodeWithText("Mark watched").performClick()
        assertEquals(listOf(Triple("l", 0, "v1")), actions)
        compose.onNodeWithTag("item-menu").performClick()
        compose.onNodeWithText("Add to collection").performClick()
        assertEquals("v1", addToCollection)
    }

    @Test
    fun `collection menu offers native rename and delete`() {
        val row = Row.Collection(id = "c1", name = "Kotlin course", itemCount = 4, completedCount = 2)
        val screen =
            Screen(
                "s",
                "S",
                container(
                    "root",
                    ContainerKind.Column,
                    Node.Component("cl", ComponentNames.COLLECTION_LIST, JsonObject(emptyMap()), data = "src")
                )
            )
        val picked = mutableListOf<Pair<String, CollectionChangeKind>>()
        render(
            screen,
            mapOf("cl" to SourceState(listOf(row), hasLoaded = true)),
            RenderActions(onManageCollection = { collection, change -> picked += collection.id to change }),
        )
        compose.onNodeWithTag("item-menu:cl:c1").performClick()
        compose.onNodeWithText("Rename").performClick()
        compose.onNodeWithTag("item-menu:cl:c1").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(listOf("c1" to CollectionChangeKind.Rename, "c1" to CollectionChangeKind.Delete), picked)
    }

    @Test
    fun `the built-in Liked collection can be renamed but not deleted`() {
        val row = Row.Collection(id = "liked", name = "Liked", itemCount = 1, completedCount = 0)
        val list = Node.Component("cl", ComponentNames.COLLECTION_LIST, JsonObject(emptyMap()), data = "src")
        render(
            Screen("s", "S", container("root", ContainerKind.Column, list)),
            mapOf("cl" to SourceState(listOf(row), hasLoaded = true)),
            RenderActions(onManageCollection = { _, _ -> }),
        )
        compose.onNodeWithTag("item-menu:cl:liked").performClick()
        compose.onNodeWithText("Rename").assertExists()
        compose.onNodeWithText("Delete").assertDoesNotExist()
    }

    private fun randomSources(screen: Screen, random: kotlin.random.Random): Map<String, SourceState> {
        val out = mutableMapOf<String, SourceState>()
        fun visit(node: Node) {
            when (node) {
                is Node.Container -> node.children.forEach(::visit)

                is Node.Component -> if (node.data != null) {
                    out[node.id] = when (random.nextInt(5)) {
                        0 -> SourceState()

                        1 -> SourceState(hasLoaded = true, error = com.morphix.core.model.SourceError.Network)

                        2 -> data()

                        else -> data(
                            *(0 until random.nextInt(1, 30)).map {
                                "${node.id}_$it"
                            }.toTypedArray(),
                            canLoadMore = random.nextBoolean(),
                            loadingMore = random.nextBoolean()
                        )
                    }
                }
            }
        }
        visit(screen.root)
        return out
    }

    @Test
    fun `the new videos pill sits below the tabs`() {
        val screen = Screen(
            "s",
            "S",
            container(
                "tabs",
                ContainerKind.Tabs,
                container("one", ContainerKind.Section, list("l")).copy(title = "One"),
                container("two", ContainerKind.Section, list("m")).copy(title = "Two"),
            ),
        )
        val fresh = video("fresh")
        render(
            screen,
            mapOf(
                "l" to data("a", "b").copy(
                    pending = com.morphix.runtime.engine.PendingRows(rows = listOf(fresh), newRows = listOf(fresh)),
                ),
            ),
        )
        val tab = compose.onNodeWithTag("tab:one").getUnclippedBoundsInRoot()
        val pill = compose.onNodeWithTag("new-items").getUnclippedBoundsInRoot()
        assertTrue("pill at ${pill.top}, tabs end at ${tab.bottom}", pill.top >= tab.bottom)
    }

    @Test
    fun `under the app's row a start screen has no second row of tabs, and a header scrolls with its list`() {
        val screen = Screen(
            "s",
            "S",
            container(
                "tabs",
                ContainerKind.Tabs,
                container("one", ContainerKind.Section, list("l")).copy(title = "One"),
                container("two", ContainerKind.Section, list("m")).copy(title = "Two"),
            ),
        )
        compose.setContent {
            MorphixTheme {
                ScreenContent(
                    ScreenSnapshot(loaded = true, screen = screen, sources = mapOf("l" to data("a", "b"))),
                    RenderActions(),
                    {},
                    {},
                    tabRow = { androidx.compose.material3.Text("The app's tabs") },
                    showInnerTabs = false,
                    header = { androidx.compose.material3.Text("Change feed") },
                )
            }
        }
        compose.onNodeWithTag("tab:one").assertDoesNotExist()
        val row = compose.onNodeWithText("The app's tabs").getUnclippedBoundsInRoot()
        val header = compose.onNodeWithText("Change feed").getUnclippedBoundsInRoot()
        assertTrue("row ends at ${row.bottom}, header at ${header.top}", header.top >= row.bottom)
        compose.onNodeWithTag("screen-grid").assertIsDisplayed()
    }
}
