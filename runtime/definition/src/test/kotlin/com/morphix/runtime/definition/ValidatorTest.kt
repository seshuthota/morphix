package com.morphix.runtime.definition

import com.morphix.core.api.Query
import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.runtime.definition.DefaultIds as Ids
import com.morphix.runtime.definition.DefinitionErrorCodes as Codes
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ValidatorTest {

    private val base = defaultExperience()
    private val sources = mapOf("feed" to feedQuery)

    // Structural ---------------------------------------------------------------------------------

    @Test
    fun `schema version`() {
        base.copy(schemaVersion = 2).assertError(Codes.SCHEMA_UNSUPPORTED)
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
        val tabs = base.navigation.tabs + (0..2).map { NavTab("x$it", Ids.HOME, "X") }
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
        withHomeRoot(column(Ids.HOME_ROOT, Node.Component("s", ComponentNames.SPACER, props("size" to "xl")))).assertError(Codes.INVALID_ENUM, "s")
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
        withHomeRoot(column(Ids.HOME_ROOT, Node.Container("c", ContainerKind.Column, title = "T"))).assertError(Codes.INVALID_CONTAINER, "c")
        withHomeRoot(column(Ids.HOME_ROOT, Node.Container("r", ContainerKind.Row, columns = 2))).assertError(Codes.INVALID_CONTAINER, "r")
    }

    @Test
    fun `data and item click on components that take none`() {
        withHomeRoot(column(Ids.HOME_ROOT, Node.Component("t", ComponentNames.TEXT, props("text" to "x"), data = Ids.LATEST_SOURCE)))
            .assertError(Codes.UNEXPECTED_DATA, "t")
        withHomeRoot(column(Ids.HOME_ROOT, Node.Component("t", ComponentNames.TEXT, props("text" to "x"), onItemClick = ActionSpec("back"))))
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
            "noText" to Query(Sources.SEARCH),
            "remoteSort" to Query(Sources.SEARCH, params = mapOf("text" to "k"), sort = SortSpec("uploadedAt")),
            "tooBig" to Query(Sources.SEARCH, params = mapOf("text" to "k"), limit = 51),
            "badFilter" to Query(Sources.SUBSCRIPTIONS, filters = VideoFilters(isShort = false)),
            "unknownSource" to Query("trending"),
        )
        cases.forEach { (name, query) ->
            base.copy(dataSources = base.dataSources + (name to query)).assertError(Codes.INVALID_QUERY, name)
        }
    }

    @Test
    fun `content rules are part of the validated query`() {
        // minDurationSec raises the floor above an explicit max: the observed query would be illegal.
        val capped = Query(Sources.FEED, filters = VideoFilters(durationMaxSec = 60))
        base.copy(
            dataSources = base.dataSources + ("short" to capped),
            contentRules = ContentRules(minDurationSec = 120),
        ).assertError(Codes.INVALID_QUERY, "short")
        // The same rule on a history source does not apply and is legal.
        base.copy(
            dataSources = base.dataSources + ("short" to capped.copy(source = Sources.HISTORY)),
            contentRules = ContentRules(minDurationSec = 120),
        ).assertValid()
    }

    @Test
    fun `row type mismatch`() {
        val subs = mapOf("subs" to Query(Sources.SUBSCRIPTIONS))
        withHomeRoot(column(Ids.HOME_ROOT, videoList("l", "subs")), subs).assertError(Codes.ROW_TYPE_MISMATCH, "l")
        val search = mapOf("s" to Query(Sources.SEARCH, params = mapOf("text" to "k")))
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
            sources,
        )
        clickable(ActionSpec("openVideo", buildJsonObject { put("videoId", ref("item.id")) })).assertValid()
        clickable(ActionSpec("openChannel", buildJsonObject { put("url", ref("item.channelUrl")) })).assertValid()
        clickable(ActionSpec("teleport")).assertError(Codes.UNKNOWN_ACTION, "l")
        clickable(ActionSpec("openVideo")).assertError(Codes.MISSING_ARG, "l")
        clickable(ActionSpec("openVideo", buildJsonObject { put("videoId", ref("item.id")); put("speed", 2) })).assertError(Codes.UNKNOWN_ARG, "l")
        clickable(ActionSpec("openVideo", buildJsonObject { put("videoId", ref("item.duration")) })).assertError(Codes.UNKNOWN_REF, "l")
        clickable(ActionSpec("openVideo", buildJsonObject { put("videoId", ref("event.videoId")) })).assertError(Codes.UNKNOWN_REF, "l")
        clickable(ActionSpec("openVideo", buildJsonObject { put("videoId", 42) })).assertError(Codes.INVALID_ARG, "l")
        clickable(ActionSpec("openVideo", buildJsonObject { put("videoId", ref("item.id")); put("startMs", "soon") })).assertError(Codes.INVALID_ARG, "l")
        clickable(ActionSpec("openVideo", buildJsonObject { put("videoId", ref("item.id")); put("startMs", 1000) })).assertValid()
        clickable(ActionSpec("navigate", buildJsonObject { put("screen", "nowhere") })).assertError(Codes.UNKNOWN_SCREEN, "l")
        clickable(ActionSpec("navigate", buildJsonObject { put("screen", NativeScreens.SETTINGS) })).assertValid()
        clickable(ActionSpec("navigate", buildJsonObject { put("screen", Ids.HOME); put("params", buildJsonObject { }) }))
            .assertError(Codes.UNKNOWN_ARG, "l")
    }

    @Test
    fun `empty action has no item refs`() {
        val action = buildJsonObject {
            put("label", "Open")
            put("action", buildJsonObject { put("action", "openVideo"); put("args", buildJsonObject { put("videoId", ref("item.id")) }) })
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
        val tabs = base.navigation.tabs.filterNot { it.screen == NativeScreens.LIBRARY }
        base.copy(navigation = base.navigation.copy(tabs = tabs)).assertValid()
    }

    @Test
    fun `content after a paginating list is a warning, not an error`() {
        val experience = withHomeRoot(
            column(
                Ids.HOME_ROOT,
                videoList("feed_list", "feed", "paginate" to true),
                section("tail", "Tail", text("tail_text", "More")),
            ),
            sources,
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
                Node.Component("space", ComponentNames.SPACER),
            ),
            sources,
        )
        assertTrue(ExperienceValidator.check(experience).warnings.isEmpty())
    }

    @Test
    fun `at most one paginating list per screen`() {
        withHomeRoot(
            column(Ids.HOME_ROOT, videoList("a", "feed", "paginate" to true), videoList("b", "feed", "paginate" to true)),
            sources,
        ).assertError(Codes.MULTIPLE_PAGINATING, Ids.HOME)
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
            theme = base.theme.copy(seedColor = "red"),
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
}
