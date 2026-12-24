package com.morphix.runtime.definition

import com.morphix.core.api.Query
import com.morphix.core.api.RuleMatch
import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.runtime.definition.DefaultIds as Ids
import com.morphix.runtime.definition.DefinitionErrorCodes as Codes
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.Test

class ValidatorTest {

    private val base = defaultExperience()
    private val sources = mapOf("feed" to feedQuery)

    // Structural ---------------------------------------------------------------------------------

    @Test
    fun `schema version`() {
        base.copy(schemaVersion = SCHEMA_VERSION + 1).assertError(Codes.SCHEMA_UNSUPPORTED)
    }

    @Test
    fun `screen limit`() {
        val screens = List(Limits.MAX_SCREENS + 1) { Screen("s$it", "S", column("r$it")) }
        base.copy(screens = base.screens + screens).assertError(Codes.LIMIT_EXCEEDED, "screens")
    }

    @Test
    fun `node limit per screen`() {
        val many = (0 until Limits.MAX_NODES_PER_SCREEN).map { text("t$it", "x") }
        withHomeRoot(column(Ids.HOME_ROOT, *many.toTypedArray())).assertError(Codes.LIMIT_EXCEEDED, Ids.HOME)
        withHomeRoot(column(Ids.HOME_ROOT, *many.dropLast(1).toTypedArray())).assertValid()
    }

    @Test
    fun `depth limit`() {
        val ok = column(Ids.HOME_ROOT, column("a", column("b", text("c", "x"))))
        withHomeRoot(ok).assertValid()
        val deep = column(Ids.HOME_ROOT, column("a", column("b", column("c", text("d", "x")))))
        withHomeRoot(deep).assertError(Codes.LIMIT_EXCEEDED, "d")
    }

    @Test
    fun `data source limit`() {
        val many = (0..Limits.MAX_DATA_SOURCES).associate { "q$it" to feedQuery }
        base.copy(dataSources = base.dataSources + many).assertError(Codes.LIMIT_EXCEEDED, "dataSources")
    }

    @Test
    fun `tab limit`() {
        val tabs = base.navigation.tabs + (0..Limits.MAX_TABS).map { NavTab("x$it", Ids.HOME, "X") }
        base.copy(navigation = base.navigation.copy(tabs = tabs)).assertError(Codes.LIMIT_EXCEEDED, "navigation.tabs")
    }

    @Test
    fun `unknown component`() {
        withHomeRoot(column(Ids.HOME_ROOT, Node.Component("x", "Carousel3D"))).assertError(Codes.UNKNOWN_COMPONENT, "x")
    }

    @Test
    fun `bad prop type, range, enum and unknown prop`() {
        fun list(vararg p: Pair<String, Any?>) = withHomeRoot(column(Ids.HOME_ROOT, videoList("l", "feed", *p)), sources)
        list("showViews" to 1).assertError(Codes.INVALID_PROP_TYPE, "l")
        list("columns" to 5).assertError(Codes.PROP_OUT_OF_RANGE, "l")
        list("maxItems" to 0).assertError(Codes.PROP_OUT_OF_RANGE, "l")
        list("layout" to "masonry").assertError(Codes.INVALID_ENUM, "l")
        list("thumbnailRatio" to 1.77).assertError(Codes.INVALID_PROP_TYPE, "l")
        list("cornerRadius" to 8).assertError(Codes.UNKNOWN_PROP, "l")
        list("title" to "Latest").assertError(Codes.UNKNOWN_PROP, "l")
        list("emptyMessage" to "x".repeat(201)).assertError(Codes.PROP_OUT_OF_RANGE, "l")
        list("emptyAction" to props("label" to "Go")).assertError(Codes.INVALID_PROP_TYPE, "l")
        list("layout" to "grid", "columns" to 3, "titleMaxLines" to 3, "thumbnailRatio" to "1:1").assertValid()
    }

    @Test
    fun `text and spacer props`() {
        withHomeRoot(column(Ids.HOME_ROOT, text("t", "x".repeat(201)))).assertError(Codes.PROP_OUT_OF_RANGE, "t")
        withHomeRoot(
            column(Ids.HOME_ROOT, Node.Component("s", ComponentNames.SPACER, props("size" to "xl")))
        ).assertError(Codes.INVALID_ENUM, "s")
        withHomeRoot(column(Ids.HOME_ROOT, Node.Component("b", ComponentNames.SEARCH_BAR, props("placeholder" to "Find")))).assertValid()
    }

    @Test
    fun `duplicate ids`() {
        withHomeRoot(column(Ids.HOME_ROOT, text("dup", "a"), text("dup", "b"))).assertError(Codes.DUPLICATE_ID, "dup")
        val other = Screen("other", "Other", column("other_root", text(Ids.HOME_ROOT, "x")))
        base.copy(screens = base.screens + other).assertError(Codes.DUPLICATE_ID, Ids.HOME_ROOT)
        base.copy(screens = base.screens + base.screens).assertError(Codes.DUPLICATE_ID, Ids.HOME)
        val tabs = base.navigation.tabs + base.navigation.tabs.first()
        base.copy(navigation = base.navigation.copy(tabs = tabs)).assertError(Codes.DUPLICATE_ID, Ids.TAB_HOME)
    }

    @Test
    fun `id syntax and reserved prefix`() {
        withHomeRoot(column(Ids.HOME_ROOT, text("has space", "x"))).assertError(Codes.INVALID_ID)
        withHomeRoot(column(Ids.HOME_ROOT, text("native.text", "x"))).assertError(Codes.RESERVED_ID, "native.text")
        base.copy(dataSources = base.dataSources + ("native.feed" to feedQuery)).assertError(Codes.RESERVED_ID)
        val screen = Screen("native.mine", "Mine", column("mine_root"))
        base.copy(screens = base.screens + screen).assertError(Codes.RESERVED_ID, "native.mine")
    }

    @Test
    fun `container fields`() {
        withHomeRoot(column(Ids.HOME_ROOT, Node.Container("s", ContainerKind.Section))).assertError(Codes.INVALID_CONTAINER, "s")
        withHomeRoot(column(Ids.HOME_ROOT, Node.Container("g", ContainerKind.Grid))).assertError(Codes.INVALID_CONTAINER, "g")
        withHomeRoot(column(Ids.HOME_ROOT, grid("g", 5))).assertError(Codes.INVALID_CONTAINER, "g")
        withHomeRoot(
            column(Ids.HOME_ROOT, Node.Container("c", ContainerKind.Column, title = "T"))
        ).assertError(Codes.INVALID_CONTAINER, "c")
        withHomeRoot(column(Ids.HOME_ROOT, Node.Container("r", ContainerKind.Row, columns = 2))).assertError(Codes.INVALID_CONTAINER, "r")
    }

    @Test
    fun `data and item click on components that take none`() {
        withHomeRoot(column(Ids.HOME_ROOT, Node.Component("t", ComponentNames.TEXT, props("text" to "x"), data = Ids.LATEST_SOURCE)))
            .assertError(Codes.UNEXPECTED_DATA, "t")
        withHomeRoot(
            column(Ids.HOME_ROOT, Node.Component("t", ComponentNames.TEXT, props("text" to "x"), onItemClick = ActionSpec("back")))
        )
            .assertError(Codes.UNEXPECTED_ITEM_CLICK, "t")
    }

    @Test
    fun `theme and content rule values`() {
        base.copy(theme = base.theme.copy(seedColor = "#12345")).assertError(Codes.INVALID_VALUE, "theme.seedColor")
        base.copy(contentRules = ContentRules(blockedKeywords = listOf(" "))).assertError(Codes.INVALID_VALUE)
        base.copy(contentRules = ContentRules(minDurationSec = -1)).assertError(Codes.INVALID_VALUE)
        base.copy(contentRules = ContentRules(blockedKeywords = List(51) { "k$it" })).assertError(Codes.LIMIT_EXCEEDED)
    }

    // Referential --------------------------------------------------------------------------------

    @Test
    fun `missing and unknown data source`() {
        withHomeRoot(column(Ids.HOME_ROOT, videoList("l", null))).assertError(Codes.MISSING_DATA_SOURCE, "l")
        withHomeRoot(column(Ids.HOME_ROOT, videoList("l", "nope"))).assertError(Codes.UNKNOWN_DATA_SOURCE, "l")
    }

    @Test
    fun `query illegal for its source`() {
        val cases = mapOf(
            "noText" to QuerySpec.of(Sources.SEARCH),
            "remoteSort" to QuerySpec.of(Sources.SEARCH, params = mapOf("text" to "k"), sort = SortSpec("uploadedAt")),
            "tooBig" to QuerySpec.of(Sources.SEARCH, params = mapOf("text" to "k"), limit = 51),
            "badFilter" to QuerySpec.of(Sources.SUBSCRIPTIONS, filters = VideoFilters(isShort = false)),
            "unknownSource" to QuerySpec.of("notARealSource")
        )
        cases.forEach { (name, query) ->
            base.copy(dataSources = base.dataSources + (name to query)).assertError(Codes.INVALID_QUERY, name)
        }
    }

    @Test
    fun `content rules are part of the validated query`() {
        // minDurationSec raises the floor above an explicit max: the observed query would be illegal.
        val capped = QuerySpec.of(Sources.FEED, filters = VideoFilters(durationMaxSec = 60))
        base.copy(
            dataSources = base.dataSources + ("short" to capped),
            contentRules = ContentRules(minDurationSec = 120)
        ).assertError(Codes.INVALID_QUERY, "short")
        // The same rule on a history source does not apply and is legal.
        base.copy(
            dataSources = base.dataSources + ("short" to capped.copy(source = Sources.HISTORY)),
            contentRules = ContentRules(minDurationSec = 120)
        ).assertValid()
    }

    @Test
    fun `row type mismatch`() {
        val subs = mapOf("subs" to QuerySpec.of(Sources.SUBSCRIPTIONS))
        withHomeRoot(column(Ids.HOME_ROOT, videoList("l", "subs")), subs).assertError(Codes.ROW_TYPE_MISMATCH, "l")
        val search = mapOf("s" to QuerySpec.of(Sources.SEARCH, params = mapOf("text" to "k")))
        withHomeRoot(column(Ids.HOME_ROOT, videoList("l", "s")), search).assertValid()
    }

    @Test
    fun `unknown screen and native screen`() {
        val tabs = base.navigation.tabs + NavTab("ghost", "ghost_screen", "Ghost")
        base.copy(navigation = base.navigation.copy(tabs = tabs)).assertError(Codes.UNKNOWN_SCREEN, "ghost")
        val native = base.navigation.tabs + NavTab("hist", "native.history", "History")
        base.copy(navigation = base.navigation.copy(tabs = native)).assertError(Codes.UNKNOWN_NATIVE_SCREEN, "hist")
        val settings = base.navigation.tabs + NavTab("settings", NativeScreens.SETTINGS, "Settings", TabIcon.Settings)
        base.copy(navigation = base.navigation.copy(tabs = settings)).assertValid()
        base.copy(navigation = base.navigation.copy(startScreen = "nowhere")).assertError(Codes.UNKNOWN_SCREEN, "navigation.startScreen")
    }

    @Test
    fun `actions and refs`() {
        fun clickable(action: ActionSpec) = withHomeRoot(
            column(Ids.HOME_ROOT, Node.Component("l", ComponentNames.VIDEO_LIST, data = "feed", onItemClick = action)),
            sources
        )
        clickable(ActionSpec("openVideo", buildJsonObject { put("videoId", ref("item.id")) })).assertValid()
        clickable(ActionSpec("openChannel", buildJsonObject { put("url", ref("item.channelUrl")) })).assertValid()
        clickable(ActionSpec("teleport")).assertError(Codes.UNKNOWN_ACTION, "l")
        clickable(ActionSpec("openVideo")).assertError(Codes.MISSING_ARG, "l")
        clickable(
            ActionSpec(
                "openVideo",
                buildJsonObject {
                    put("videoId", ref("item.id"))
                    put("speed", 2)
                }
            )
        ).assertError(Codes.UNKNOWN_ARG, "l")
        clickable(ActionSpec("openVideo", buildJsonObject { put("videoId", ref("item.duration")) })).assertError(Codes.UNKNOWN_REF, "l")
        clickable(ActionSpec("openVideo", buildJsonObject { put("videoId", ref("event.videoId")) })).assertError(Codes.UNKNOWN_REF, "l")
        clickable(ActionSpec("openVideo", buildJsonObject { put("videoId", 42) })).assertError(Codes.INVALID_ARG, "l")
        clickable(
            ActionSpec(
                "openVideo",
                buildJsonObject {
                    put("videoId", ref("item.id"))
                    put("startMs", "soon")
                }
            )
        ).assertError(Codes.INVALID_ARG, "l")
        clickable(
            ActionSpec(
                "openVideo",
                buildJsonObject {
                    put("videoId", ref("item.id"))
                    put("startMs", 1000)
                }
            )
        ).assertValid()
        clickable(ActionSpec("navigate", buildJsonObject { put("screen", "nowhere") })).assertError(Codes.UNKNOWN_SCREEN, "l")
        clickable(ActionSpec("navigate", buildJsonObject { put("screen", NativeScreens.SETTINGS) })).assertValid()
        clickable(
            ActionSpec(
                "navigate",
                buildJsonObject {
                    put("screen", Ids.HOME)
                    put("params", buildJsonObject { })
                }
            )
        )
            .assertValid()
        clickable(
            ActionSpec(
                "navigate",
                buildJsonObject {
                    put("screen", Ids.HOME)
                    put("params", buildJsonObject { put("nope", "x") })
                }
            )
        )
            .assertError(Codes.UNKNOWN_SCREEN_PARAM, "l")
    }

    @Test
    fun `empty action has no item refs`() {
        val action = buildJsonObject {
            put("label", "Open")
            put(
                "action",
                buildJsonObject {
                    put("action", "openVideo")
                    put("args", buildJsonObject { put("videoId", ref("item.id")) })
                }
            )
        }
        withHomeRoot(column(Ids.HOME_ROOT, videoList("l", "feed", "emptyAction" to action)), sources)
            .assertError(Codes.UNKNOWN_REF, "l")
    }

    // Semantic -----------------------------------------------------------------------------------

    @Test
    fun `no tabs`() {
        base.copy(navigation = Navigation(emptyList(), Ids.HOME)).assertError(Codes.NO_TABS)
    }

    @Test
    fun `start screen must be a tab`() {
        val extra = Screen("extra", "Extra", column("extra_root"))
        base.copy(screens = base.screens + extra, navigation = base.navigation.copy(startScreen = "extra"))
            .assertError(Codes.START_SCREEN_NOT_TAB)
    }

    @Test
    fun `a tab set without the library is legal`() {
        val tabs = base.navigation.tabs.filterNot { it.screen == NativeScreens.LEGACY_LIBRARY }
        base.copy(navigation = base.navigation.copy(tabs = tabs)).assertValid()
    }

    @Test
    fun `content after a paginating list is a warning, not an error`() {
        val experience = withHomeRoot(
            column(
                Ids.HOME_ROOT,
                videoList("feed_list", "feed", "paginate" to true),
                section("tail", "Tail", text("tail_text", "More"))
            ),
            sources
        )
        experience.assertValid()
        val report = ExperienceValidator.check(experience)
        assertEquals(listOf(Codes.CONTENT_AFTER_PAGINATING_LIST), report.warnings.map { it.code })
        assertEquals("feed_list", report.warnings.single().targetId)
        assertTrue(report.warnings.single().hint.contains("last"))
    }

    @Test
    fun `decorations after a paginating list are not warned about`() {
        val experience = withHomeRoot(
            column(
                Ids.HOME_ROOT,
                videoList("feed_list", "feed", "paginate" to true),
                text("blank", " "),
                Node.Component("space", ComponentNames.SPACER)
            ),
            sources
        )
        assertTrue(ExperienceValidator.check(experience).warnings.isEmpty())
    }

    @Test
    fun `at most one paginating list per screen`() {
        withHomeRoot(
            column(Ids.HOME_ROOT, videoList("a", "feed", "paginate" to true), videoList("b", "feed", "paginate" to true)),
            sources
        ).assertError(Codes.MULTIPLE_PAGINATING, Ids.HOME)
    }

    @Test
    fun `lists of different rows may page over one source, not over two`() {
        val found = mapOf(
            "found" to QuerySpec("search", params = mapOf("text" to kotlinx.serialization.json.JsonPrimitive("rust"))),
            "other" to QuerySpec("search", params = mapOf("text" to kotlinx.serialization.json.JsonPrimitive("go")))
        )
        fun screen(playlistsFrom: String) = column(
            Ids.HOME_ROOT,
            Node.Component("p", ComponentNames.PLAYLIST_LIST, buildJsonObject { put("paginate", true) }, data = playlistsFrom),
            videoList("v", "found", "paginate" to true)
        )
        val together = withHomeRoot(screen("found"), sources + found)
        together.assertValid()
        assertTrue(ExperienceValidator.check(together).warnings.isEmpty())
        withHomeRoot(screen("other"), sources + found).assertError(Codes.MULTIPLE_PAGINATING, Ids.HOME)
    }

    @Test
    fun `a tabs screen may have one paginating list per tab`() {
        fun tabs(vararg children: Node) = Node.Container(Ids.HOME_ROOT, ContainerKind.Tabs, children = children.toList())
        val one = section("one", "One", videoList("a", "feed", "paginate" to true))
        val two = section("two", "Two", videoList("b", "feed", "paginate" to true))
        withHomeRoot(tabs(one, two), sources).assertValid()
        val crowded = section("two", "Two", videoList("b", "feed", "paginate" to true), videoList("c", "feed", "paginate" to true))
        withHomeRoot(tabs(one, crowded), sources).assertError(Codes.MULTIPLE_PAGINATING, Ids.HOME)
    }

    @Test
    fun `the stock Home has a paginating feed in every tab`() {
        val home = defaultExperience().screen(Ids.HOME)!!.root as Node.Container
        assertEquals(ContainerKind.Tabs, home.kind)
        assertEquals(listOf("Home", "Music", "Live", "Gaming"), home.children.map { (it as Node.Container).title })
        defaultExperience().assertValid()
    }

    @Test
    fun `paginate only where it flattens`() {
        withHomeRoot(column(Ids.HOME_ROOT, row("r", videoList("a", "feed", "paginate" to true))), sources)
            .assertError(Codes.PAGINATE_NOT_FLATTENABLE, "a")
        withHomeRoot(column(Ids.HOME_ROOT, grid("g", 2, videoList("a", "feed", "paginate" to true))), sources)
            .assertError(Codes.PAGINATE_NOT_FLATTENABLE, "a")
        withHomeRoot(column(Ids.HOME_ROOT, videoList("a", "feed", "paginate" to true, "layout" to "carousel")), sources)
            .assertError(Codes.PAGINATE_NOT_FLATTENABLE, "a")
        withHomeRoot(column(Ids.HOME_ROOT, section("s", "S", videoList("a", "feed", "paginate" to true, "layout" to "grid"))), sources)
            .assertValid()
    }

    @Test
    fun `every problem is reported, not just the first`() {
        val broken = base.copy(
            navigation = Navigation(emptyList(), "nowhere"),
            theme = base.theme.copy(seedColor = "red")
        )
        val codes = broken.errors().map { it.code }.toSet()
        assertTrue(setOf(Codes.NO_TABS, Codes.UNKNOWN_SCREEN, Codes.INVALID_VALUE).all { it in codes }, "$codes")
    }

    @Test
    fun `errors carry hints`() {
        val error = withHomeRoot(column(Ids.HOME_ROOT, videoList("l", "feed", "layout" to "x")), sources).errors().single()
        assertEquals(Codes.INVALID_ENUM, error.code)
        assertTrue(error.hint.contains("carousel"))
        assertEquals(JsonPrimitive("x"), JsonPrimitive("x"))
    }

    // Schema v2 ----------------------------------------------------------------------------------

    @Test
    fun `screen params are unique and used only where declared`() {
        val screen = Screen("s", "S", column("s_root", videoList("l", "withParam")), params = listOf(ScreenParam("p"), ScreenParam("p")))
        base.copy(screens = base.screens + screen).assertError(Codes.DUPLICATE_ID)

        val query = QuerySpec(
            source = Sources.COLLECTION,
            params = mapOf("collectionId" to buildJsonObject { put("ref", "screen.param.collectionId") })
        )
        val undeclared = base.copy(
            dataSources = base.dataSources + ("withParam" to query),
            screens = base.screens + Screen("s", "S", column("s_root", videoList("l", "withParam")))
        )
        undeclared.assertError(Codes.UNKNOWN_SCREEN_PARAM, "withParam")

        val declared = undeclared.copy(
            screens = undeclared.screens.map { if (it.id == "s") it.copy(params = listOf(ScreenParam("collectionId", true))) else it }
        )
        declared.assertValid()
    }

    @Test
    fun `only an optional param may have a default`() {
        val screen = Screen(
            "s",
            "S",
            column("s_root", text("t", "x")),
            params = listOf(ScreenParam("p", required = true, default = "x"))
        )
        base.copy(screens = base.screens + screen).assertError(Codes.INVALID_SCREEN_PARAM, "p")

        val fine = screen.copy(params = listOf(ScreenParam("p", default = "x")))
        base.copy(screens = base.screens + fine).assertValid()
    }

    @Test
    fun `a search bar writes only a defaulted optional screen param`() {
        fun screenWith(writes: String, params: List<ScreenParam>) = base.copy(
            screens = base.screens + Screen(
                "s",
                "S",
                column(
                    "s_root",
                    Node.Component(
                        "bar",
                        ComponentNames.SEARCH_BAR,
                        props = buildJsonObject { put("writes", writes) }
                    )
                ),
                params = params
            )
        )

        screenWith("q", listOf(ScreenParam("q", default = ""))).assertValid()
        screenWith("nope", listOf(ScreenParam("q", default = "")))
            .assertError(Codes.UNKNOWN_SCREEN_PARAM, "bar")
        screenWith("q", listOf(ScreenParam("q")))
            .assertError(Codes.INVALID_SCREEN_PARAM, "bar")
        screenWith("q", listOf(ScreenParam("q", required = true, default = "")))
            .assertError(Codes.INVALID_SCREEN_PARAM, "bar")
    }

    @Test
    fun `navigate params must match the target screen`() {
        fun click(action: ActionSpec) = withHomeRoot(
            column(Ids.HOME_ROOT, Node.Component("l", ComponentNames.VIDEO_LIST, data = "feed", onItemClick = action)),
            sources
        )
        click(
            ActionSpec(
                "navigate",
                buildJsonObject {
                    put("screen", Ids.COLLECTION_SCREEN)
                    put("params", buildJsonObject { put("collectionId", "c1") })
                }
            )
        ).assertValid()
        click(
            ActionSpec(
                "navigate",
                buildJsonObject {
                    put("screen", Ids.COLLECTION_SCREEN)
                    put("params", buildJsonObject { put("nope", "x") })
                }
            )
        ).assertError(Codes.UNKNOWN_SCREEN_PARAM, "l")
        click(ActionSpec("navigate", buildJsonObject { put("screen", Ids.COLLECTION_SCREEN) }))
            .assertError(Codes.MISSING_ARG, "l")
        click(
            ActionSpec(
                "navigate",
                buildJsonObject {
                    put("screen", NativeScreens.SETTINGS)
                    put("params", buildJsonObject { put("x", "y") })
                }
            )
        )
            .assertError(Codes.INVALID_ARG, "l")
    }

    @Test
    fun `collection type rules`() {
        val good = CollectionType(
            "course",
            "Course",
            listOf(
                CollectionField("level", CollectionFieldType.Enum, listOf("beginner", "advanced")),
                CollectionField("minutes", CollectionFieldType.Int)
            )
        )
        base.copy(collectionTypes = listOf(good)).assertValid()
        base.copy(collectionTypes = listOf(good, good)).assertError(Codes.DUPLICATE_ID)
        base.copy(
            collectionTypes = listOf(good.copy(fields = listOf(CollectionField("x", CollectionFieldType.Enum))))
        ).assertError(Codes.INVALID_COLLECTION_TYPE)
        base.copy(
            collectionTypes = listOf(good.copy(fields = listOf(CollectionField("x", CollectionFieldType.Text, listOf("a")))))
        ).assertError(Codes.INVALID_COLLECTION_TYPE)
        base.copy(
            collectionTypes = listOf(good.copy(fields = listOf(CollectionField("x", CollectionFieldType.Enum, listOf("a", "a")))))
        ).assertError(Codes.INVALID_COLLECTION_TYPE)

        val unknownType = QuerySpec.of(Sources.COLLECTIONS, params = mapOf("type" to "missing"))
        base.copy(collectionTypes = listOf(good), dataSources = base.dataSources + ("tracks" to unknownType))
            .assertError(Codes.UNKNOWN_COLLECTION_TYPE, "tracks")

        fun action(spec: ActionSpec) = withHomeRoot(
            column(Ids.HOME_ROOT, Node.Component("l", ComponentNames.VIDEO_LIST, data = "feed", onItemClick = spec)),
            sources
        ).copy(collectionTypes = listOf(good))
        val create = ActionSpec(
            "collection.create",
            buildJsonObject {
                put("name", "New")
                put("collectionType", "missing")
            }
        )
        action(create).assertError(Codes.UNKNOWN_COLLECTION_TYPE, "l")
        val createKnown = ActionSpec(
            "collection.create",
            buildJsonObject {
                put("name", "New")
                put("collectionType", "course")
            }
        )
        action(createKnown).assertValid()
        fun setField(key: String, value: String) = ActionSpec(
            "item.setField",
            buildJsonObject {
                put("collectionId", "c1")
                put("videoId", "v1")
                put("key", key)
                put("value", value)
            }
        )
        action(setField("nope", "x")).assertError(Codes.UNKNOWN_COLLECTION_FIELD, "l")
        action(setField("level", "expert")).assertError(Codes.INVALID_ARG, "l")
        action(setField("level", "advanced")).assertValid()
        action(setField("minutes", "not-a-number")).assertError(Codes.INVALID_ARG, "l")
    }

    @Test
    fun `item actions are bounded and use item refs`() {
        fun list(vararg actions: ItemAction, data: String = "feed") = withHomeRoot(
            column(Ids.HOME_ROOT, Node.Component("l", ComponentNames.VIDEO_LIST, data = data, itemActions = actions.toList())),
            sources + ("channels" to QuerySpec.of(Sources.SUBSCRIPTIONS))
        )
        val ok = ItemAction("Open channel", ActionSpec("openChannel", buildJsonObject { put("url", ref("item.channelUrl")) }))
        list(ok).assertValid()
        list(ok, ok, ok, ok).assertError(Codes.LIMIT_EXCEEDED, "l")
        list(
            ItemAction(
                "",
                ActionSpec(
                    "openChannel",
                    buildJsonObject {
                        put("url", ref("item.url"))
                    }
                )
            )
        ).assertError(Codes.INVALID_ITEM_ACTION, "l")
        list(
            ItemAction(
                "Bad",
                ActionSpec(
                    "openVideo",
                    buildJsonObject {
                        put("videoId", ref("item.duration"))
                    }
                )
            )
        ).assertError(Codes.UNKNOWN_REF, "l")

        val collectionId = ItemAction(
            "Add",
            ActionSpec(
                "collection.addItem",
                buildJsonObject {
                    put("collectionId", ref("item.collectionId"))
                    put("videoId", ref("item.id"))
                }
            )
        )
        list(collectionId).assertError(Codes.UNKNOWN_REF, "l")
        val onCollection = base.copy(
            screens = base.screens.map { screen ->
                if (screen.id != Ids.COLLECTION_SCREEN) {
                    screen
                } else {
                    screen.copy(
                        root = column(
                            Ids.COLLECTION_ROOT,
                            Node.Component(
                                Ids.COLLECTION_LIST,
                                ComponentNames.VIDEO_LIST,
                                data = Ids.COLLECTION_ITEMS_SOURCE,
                                itemActions = listOf(collectionId)
                            )
                        )
                    )
                }
            }
        )
        onCollection.assertValid()
    }

    @Test
    fun `tabs are root-only with two to five sections`() {
        fun tabs(vararg children: Node) = Node.Container("tabs", ContainerKind.Tabs, children = children.toList())
        val a = section("a", "A", text("ta", "A"))
        val b = section("b", "B", text("tb", "B"))
        withHomeRoot(column(Ids.HOME_ROOT, tabs(a, b))).assertError(Codes.TABS_NOT_ROOT, "tabs")
        withHomeRoot(tabs(a)).assertError(Codes.INVALID_TABS, "tabs")
        withHomeRoot(
            tabs(a, b, section("c", "C"), section("d", "D"), section("e", "E"), section("f", "F"))
        ).assertError(Codes.INVALID_TABS, "tabs")
        withHomeRoot(tabs(a, text("not_section", "x"))).assertError(Codes.INVALID_TABS, "not_section")
        withHomeRoot(tabs(a, b)).assertValid()
    }

    @Test
    fun `video screen rules`() {
        base.copy(videoScreen = VideoScreenSpec(sections = listOf(VideoSection.Info))).assertError(Codes.MISSING_PLAYER_SECTION)
        base.copy(
            videoScreen = VideoScreenSpec(sections = listOf(VideoSection.Player, VideoSection.Player))
        ).assertError(Codes.DUPLICATE_ID)
        base.copy(videoScreen = VideoScreenSpec(player = PlayerSpec(defaultSpeed = 4f))).assertError(Codes.INVALID_VALUE)
        base.copy(videoScreen = VideoScreenSpec(player = PlayerSpec(doubleTapSeekSec = 2))).assertError(Codes.INVALID_VALUE)
        base.copy(videoScreen = VideoScreenSpec(player = PlayerSpec(holdSpeed = 1f))).assertError(Codes.INVALID_VALUE)
        base.copy(videoScreen = VideoScreenSpec(player = PlayerSpec(holdSpeed = 0f))).assertValid()
        base.copy(videoScreen = VideoScreenSpec(player = PlayerSpec(shortsPlayer = false))).assertValid()
        base.copy(videoScreen = VideoScreenSpec(sections = listOf(VideoSection.Player, VideoSection.Related))).assertValid()
    }

    @Test
    fun `new components validate their data and required props`() {
        val channels = QuerySpec.of(Sources.SUBSCRIPTIONS)
        val withChannelList = withHomeRoot(
            column(Ids.HOME_ROOT, Node.Component("ch", ComponentNames.CHANNEL_LIST, data = "channels")),
            sources + ("channels" to channels)
        )
        withChannelList.assertValid()
        withChannelList.copy(
            dataSources = withChannelList.dataSources + ("channels" to QuerySpec.of(Sources.FEED))
        ).assertError(Codes.ROW_TYPE_MISMATCH, "ch")

        withHomeRoot(column(Ids.HOME_ROOT, Node.Component("b", ComponentNames.BUTTON))).assertError(Codes.MISSING_PROP, "b")
        withHomeRoot(
            column(
                Ids.HOME_ROOT,
                Node.Component(
                    "b",
                    ComponentNames.BUTTON,
                    props(
                        "label" to "Go",
                        "action" to buildJsonObject { put("action", "back") }
                    )
                )
            )
        )
            .assertValid()
        withHomeRoot(column(Ids.HOME_ROOT, Node.Component("h", ComponentNames.EMPTY_HINT, props("title" to "Hi")))).assertValid()
        withHomeRoot(column(Ids.HOME_ROOT, Node.Component("n", ComponentNames.STAT, data = "feed")), sources).assertValid()
        withHomeRoot(
            column(Ids.HOME_ROOT, text("t", "x"), Node.Component("n", ComponentNames.STAT))
        ).assertError(Codes.MISSING_DATA_SOURCE)

        withHomeRoot(column(Ids.HOME_ROOT, Node.Component("p", ComponentNames.COLLECTION_PROGRESS, data = "feed")), sources)
            .assertError(Codes.WRONG_DATA_SOURCE, "p")
        // Watch time and streaks come from days.
        fun stat(measure: String, data: String) = Node.Component("n", ComponentNames.STAT, props("measure" to measure), data = data)
        val watchSources = sources + ("days" to QuerySpec.of("watchDays", params = mapOf("period" to "month")))
        withHomeRoot(
            column(Ids.HOME_ROOT, stat("streak", "days"), Node.Component("b", ComponentNames.DAY_BARS, data = "days")),
            watchSources
        )
            .assertValid()
        withHomeRoot(column(Ids.HOME_ROOT, stat("watchTime", "feed")), watchSources).assertError(Codes.WRONG_DATA_SOURCE, "n")
        withHomeRoot(column(Ids.HOME_ROOT, Node.Component("b", ComponentNames.DAY_BARS, data = "feed")), watchSources)
            .assertError(Codes.ROW_TYPE_MISMATCH, "b")
        // A note edits a collection item's field, so it needs a collection source.
        withHomeRoot(
            column(Ids.HOME_ROOT, Node.Component("l", ComponentNames.VIDEO_LIST, props("noteField" to "note"), data = "feed")),
            sources
        )
            .assertError(Codes.WRONG_DATA_SOURCE, "l")
        defaultExperience().let { stock ->
            (
                DefinitionPipeline.apply(
                    stock,
                    Patch(listOf(PatchOp.SetProps(Ids.COLLECTION_LIST, props("noteField" to "note"))))
                ) as PatchResult.Applied
                )
                .experience.assertValid()
        }
        withHomeRoot(
            column(
                Ids.HOME_ROOT,
                Node.Component("t", ComponentNames.TEXT, props("text" to "x"), itemActions = listOf(ItemAction("x", ActionSpec("back"))))
            )
        ).assertError(Codes.UNEXPECTED_ITEM_ACTION, "t")
        base.copy(videoScreen = VideoScreenSpec(sections = emptyList())).assertError(Codes.INVALID_VIDEO_SCREEN)
        base.copy(
            screens = base.screens.map { if (it.id == Ids.HOME) it.copy(params = listOf(ScreenParam("bad name"))) else it }
        ).assertError(Codes.INVALID_SCREEN_PARAM)
    }

    @Test
    fun `workflow shape and triggers`() {
        val valid = defaultAutoplayWorkflow()
        base.copy(workflows = listOf(valid)).assertValid()
        base.copy(workflows = listOf(valid.copy(name = ""))).assertError(Codes.INVALID_WORKFLOW)
        base.copy(workflows = listOf(valid.copy(actions = emptyList()))).assertError(Codes.INVALID_WORKFLOW)
        base.copy(workflows = listOf(valid, valid)).assertError(Codes.DUPLICATE_ID)
        base.copy(workflows = listOf(valid.copy(id = "bad id"))).assertError(Codes.INVALID_ID)
        base.copy(workflows = listOf(valid.copy(trigger = WorkflowTrigger("nope.happened")))).assertError(Codes.UNKNOWN_EVENT)
        base.copy(
            workflows = listOf(
                valid.copy(
                    conditions = listOf(WorkflowCondition.SettingEnabled("nope"))
                )
            )
        ).assertError(Codes.UNKNOWN_SETTING)
        base.copy(
            workflows = listOf(
                valid.copy(conditions = listOf(WorkflowCondition.InCollectionOfType("missing")))
            )
        ).assertError(Codes.UNKNOWN_COLLECTION_TYPE)
        base.copy(
            workflows = listOf(
                valid.copy(actions = (1..Limits.MAX_WORKFLOW_ACTIONS + 1).map { valid.actions.first() })
            )
        ).assertError(Codes.LIMIT_EXCEEDED)
    }

    @Test
    fun `workflows that can trigger each other are a warning, not an error`() {
        val setField = Workflow(
            id = "tag",
            name = "Tag new items",
            trigger = WorkflowTrigger("collection.changed"),
            actions = listOf(
                ActionSpec(
                    "item.setField",
                    buildJsonObject {
                        put("collectionId", ref("event.collectionId"))
                        put("videoId", "v1")
                        put("key", "status")
                        put("value", "todo")
                    }
                )
            )
        )
        val move = Workflow(
            id = "sink",
            name = "Move changed items down",
            trigger = WorkflowTrigger("item.fieldChanged"),
            actions = listOf(
                ActionSpec(
                    "collection.moveItem",
                    buildJsonObject {
                        put("collectionId", ref("event.collectionId"))
                        put("videoId", ref("event.videoId"))
                        put("position", 0)
                    }
                )
            )
        )
        val looping = base.copy(workflows = listOf(setField, move))
        val report = ExperienceValidator.check(looping)
        assertTrue(report.isValid, report.errors.toString())
        val warning = report.warnings.single { it.code == Codes.WORKFLOW_CYCLE }
        assertEquals("tag", warning.targetId)
        assertTrue(warning.message.contains("tag → sink → tag"), warning.message)

        // A disabled workflow breaks the loop; the default definition has none.
        val broken = base.copy(workflows = listOf(setField, move.copy(enabled = false)))
        assertTrue(ExperienceValidator.check(broken).warnings.none { it.code == Codes.WORKFLOW_CYCLE })
        assertTrue(ExperienceValidator.check(defaultExperience()).warnings.none { it.code == Codes.WORKFLOW_CYCLE })
    }

    @Test
    fun `notInAnyCollection is a field-less condition`() {
        val workflow = defaultRelatedAutoplayWorkflow()
        val json = DefinitionJson.encodeToString(Workflow.serializer(), workflow)
        assertTrue(json.contains("{\"condition\":\"notInAnyCollection\"}"), json)
        assertEquals(workflow, DefinitionJson.decodeFromString(Workflow.serializer(), json))
        base.copy(workflows = listOf(workflow)).assertValid()
    }

    @Test
    fun `workflow event refs and self-trigger`() {
        val complete = defaultAutoplayWorkflow()
        val unknownRef = complete.copy(
            actions = listOf(
                ActionSpec("play", buildJsonObject { put("videoId", ref("event.nope")) })
            )
        )
        base.copy(workflows = listOf(unknownRef)).assertError(Codes.UNKNOWN_REF)

        val knownRef = complete.copy(
            actions = listOf(
                ActionSpec("play", buildJsonObject { put("videoId", ref("event.videoId")) }),
                ActionSpec("history.markCompleted", buildJsonObject { put("videoId", ref("event.videoId")) })
            )
        )
        base.copy(workflows = listOf(knownRef)).assertValid()

        val selfTrigger = Workflow(
            id = "loop",
            name = "Loop",
            trigger = WorkflowTrigger("subscription.changed"),
            actions = listOf(
                ActionSpec(
                    "subscribe",
                    buildJsonObject {
                        put("channelId", "UC1")
                        put("url", "https://youtube.com/@one")
                        put("name", "One")
                    }
                )
            )
        )
        base.copy(workflows = listOf(selfTrigger)).assertError(Codes.WORKFLOW_SELF_TRIGGER)

        val ownEventRef = ActionSpec(
            "navigate",
            buildJsonObject {
                put("screen", Ids.COLLECTION_SCREEN)
                putJsonObject("params") { put("collectionId", buildJsonObject { put("ref", "event.videoId") }) }
            }
        )
        val navigate = complete.copy(actions = listOf(ownEventRef))
        base.copy(workflows = listOf(navigate)).assertValid()
    }

    @Test
    fun `moment and video match conditions are checked`() {
        fun on(event: String, condition: WorkflowCondition) = base.copy(
            workflows = listOf(
                Workflow(
                    "w",
                    "W",
                    trigger = WorkflowTrigger(event),
                    conditions = listOf(condition),
                    actions = listOf(ActionSpec("feed.refresh"))
                )
            )
        )
        val podcasts = WorkflowCondition.VideoMatches(RuleMatch(about = listOf("podcast")))
        on("playback.started", podcasts).assertValid()
        on("feed.refreshed", podcasts).assertError(Codes.INVALID_WORKFLOW)
        on("playback.started", WorkflowCondition.VideoMatches(RuleMatch())).assertError(Codes.INVALID_WORKFLOW)
        on(
            "playback.started",
            WorkflowCondition.VideoMatches(RuleMatch(durationMinSec = 9, durationMaxSec = 3))
        ).assertError(Codes.INVALID_WORKFLOW)
        on("device.screenOff", WorkflowCondition.During(Moment(network = NetworkKind.Mobile))).assertValid()
        on("playback.started", WorkflowCondition.During(Moment())).assertError(Codes.INVALID_WORKFLOW)
        on("playback.started", WorkflowCondition.During(Moment(from = "25:00", to = "06:00"))).assertError(Codes.INVALID_WORKFLOW)
    }

    @Test
    fun `changeIs belongs to collection changes, and copying to another collection is no loop`() {
        fun add(to: String, event: String = "collection.changed", vararg conditions: WorkflowCondition) = base.copy(
            workflows = listOf(
                Workflow(
                    id = "copy",
                    name = "Copy",
                    trigger = WorkflowTrigger(event),
                    conditions = conditions.toList(),
                    actions = listOf(
                        ActionSpec(
                            "collection.addItem",
                            buildJsonObject {
                                put("collectionId", to)
                                put("videoId", buildJsonObject { put("ref", "event.videoId") })
                            }
                        )
                    )
                )
            )
        )
        val added = WorkflowCondition.ChangeIs(com.morphix.core.api.CollectionChange.ItemAdded)
        val inA = WorkflowCondition.InCollection("a")
        add("b", conditions = arrayOf(inA, added)).assertValid()
        add("a", conditions = arrayOf(inA, added)).assertError(Codes.WORKFLOW_SELF_TRIGGER)
        add("b", conditions = arrayOf(added)).assertError(Codes.WORKFLOW_SELF_TRIGGER)
        add("b", event = "video.finished", conditions = arrayOf(added)).assertError(Codes.INVALID_WORKFLOW)
        add("b", event = "video.finished", conditions = arrayOf(inA)).assertValid()
    }

    @Test
    fun `nothing plays on video finished, since the user may have left for another video`() {
        fun next(event: String) = base.copy(
            workflows = listOf(
                Workflow(
                    id = "next",
                    name = "Next",
                    trigger = WorkflowTrigger(event),
                    actions = listOf(
                        ActionSpec("playRelated", buildJsonObject { put("videoId", buildJsonObject { put("ref", "event.videoId") }) })
                    )
                )
            )
        )
        next("video.finished").assertError(Codes.INVALID_WORKFLOW)
        next("playback.completed").assertValid()
        next("part.finished").assertError(Codes.INVALID_WORKFLOW)
    }

    @Test
    fun `part finished may play the next item in the collection`() {
        val experience = base.copy(
            workflows = listOf(
                Workflow(
                    id = "next",
                    name = "Next",
                    trigger = WorkflowTrigger("part.finished"),
                    actions = listOf(
                        ActionSpec(
                            "playNextInCollection",
                            buildJsonObject {
                                put("collectionId", buildJsonObject { put("ref", "event.collectionId") })
                                put("afterItemId", buildJsonObject { put("ref", "event.itemId") })
                            },
                        ),
                    ),
                ),
            ),
        )
        experience.assertValid()
    }

    @Test
    fun `the new conditions read as the reference writes them`() {
        val json = """[{"condition":"moment","when":{"network":"mobile"}},{"condition":"videoMatches","match":{"about":["podcast"]}}]"""
        assertEquals(
            listOf(
                WorkflowCondition.During(Moment(network = NetworkKind.Mobile)),
                WorkflowCondition.VideoMatches(RuleMatch(about = listOf("podcast")))
            ),
            DefinitionJson.decodeFromString<List<WorkflowCondition>>(json)
        )
    }

    @Test
    fun `player actions check their arguments`() {
        fun run(action: String, args: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = base.copy(
            workflows = listOf(
                Workflow(
                    "w",
                    "W",
                    trigger = WorkflowTrigger("device.screenOn"),
                    actions = listOf(ActionSpec(action, buildJsonObject(args)))
                )
            )
        )
        run("player.speed") { put("speed", 1.5) }.assertValid()
        run("player.speed") { put("speed", 2) }.assertValid()
        run("player.speed") { put("speed", 5) }.assertError(Codes.INVALID_ARG)
        run("player.speed") { put("speed", "fast") }.assertError(Codes.INVALID_ARG)
        run("player.audioOnly") { put("enabled", true) }.assertValid()
        run("player.audioOnly") {
            put("enabled", true)
            put("scope", "video")
        }.assertValid()
        run("player.audioOnly") {
            put("enabled", true)
            put("scope", "week")
        }.assertError(Codes.INVALID_ARG)
        run("player.skipSegments") { put("category", "intro") }.assertValid()
        run("player.skipSegments") { put("category", "boring") }.assertError(Codes.INVALID_ARG)
        run("player.sleep") { put("minutes", 0) }.assertError(Codes.INVALID_ARG)
        run("collection.shuffle") { put("collectionId", "c1") }.assertValid()
    }
}
