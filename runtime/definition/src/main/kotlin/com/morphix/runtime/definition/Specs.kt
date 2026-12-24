package com.morphix.runtime.definition

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/*
 * Typed views of component props for the renderer and engine. They are **total**: a value that is
 * missing or malformed falls back to the descriptor default, so even an unvalidated node renders.
 * Validation is what keeps bad values out; these readers only guarantee no crash.
 */

enum class ListLayout { List, Grid, Carousel }

enum class CardStyleSpec { Standard, Compact, Large, Tile, Feed }

enum class ThumbnailRatio(val ratio: Float) { Wide(16f / 9f), Classic(4f / 3f), Square(1f) }

enum class WhenEmpty { Hide, Message }

enum class TextStyleSpec { Title, Body, Caption }

enum class TextAlignSpec { Start, Center, End }

enum class SpacerSize { S, M, L }

enum class CollectionListLayout { List, Grid }

enum class ProgressStyle { Bar, Ring }

enum class ButtonStyle { Filled, Outlined, Text }

data class LabelledActionSpec(val label: String, val action: ActionSpec)

data class VideoListSpec(
    val layout: ListLayout,
    val columns: Int,
    val cardStyle: CardStyleSpec,
    val showDuration: Boolean,
    val showViews: Boolean,
    val showUploadDate: Boolean,
    val showChannelName: Boolean,
    val showChannelAvatar: Boolean,
    val showProgress: Boolean,
    val showMenu: Boolean,
    val groupByDate: Boolean,
    /** The item field whose values become headings; null when off. */
    val groupByField: String?,
    val numberGroups: Boolean,
    /** The text item field shown and edited under each card; null when off. */
    val noteField: String?,
    val titleMaxLines: Int,
    val thumbnailRatio: ThumbnailRatio,
    val maxItems: Int,
    val paginate: Boolean,
    val whenEmpty: WhenEmpty,
    val emptyMessage: String,
    val emptyAction: LabelledActionSpec?
) {
    companion object {
        fun of(node: Node.Component): VideoListSpec {
            val p = PropReader(node, ComponentRegistry.videoList)
            return VideoListSpec(
                layout = when (p.string("layout")) {
                    "grid" -> ListLayout.Grid
                    "carousel" -> ListLayout.Carousel
                    else -> ListLayout.List
                },
                columns = p.int("columns"),
                cardStyle = when (p.string("cardStyle")) {
                    "compact" -> CardStyleSpec.Compact
                    "large" -> CardStyleSpec.Large
                    "tile" -> CardStyleSpec.Tile
                    "feed" -> CardStyleSpec.Feed
                    else -> CardStyleSpec.Standard
                },
                showDuration = p.bool("showDuration"),
                showViews = p.bool("showViews"),
                showUploadDate = p.bool("showUploadDate"),
                showChannelName = p.bool("showChannelName"),
                showChannelAvatar = p.bool("showChannelAvatar"),
                showProgress = p.bool("showProgress"),
                showMenu = p.bool("showMenu"),
                groupByDate = p.bool("groupByDate"),
                groupByField = p.string("groupByField").trim().takeIf { it.isNotEmpty() },
                numberGroups = p.bool("numberGroups"),
                noteField = p.string("noteField").trim().takeIf { it.isNotEmpty() },
                titleMaxLines = p.int("titleMaxLines"),
                thumbnailRatio = when (p.string("thumbnailRatio")) {
                    "4:3" -> ThumbnailRatio.Classic
                    "1:1" -> ThumbnailRatio.Square
                    else -> ThumbnailRatio.Wide
                },
                maxItems = p.int("maxItems"),
                paginate = p.bool("paginate"),
                whenEmpty = if (p.string("whenEmpty") == "message") WhenEmpty.Message else WhenEmpty.Hide,
                emptyMessage = p.string("emptyMessage"),
                emptyAction = p.labelledAction("emptyAction")
            )
        }
    }
}

data class SearchBarSpec(
    val placeholder: String,
    val writes: String?,
    /** With [writes]: rewrite the param only on submit, not while typing. */
    val writeOnSubmit: Boolean = false,
    val suggestions: Boolean = false
) {
    companion object {
        fun of(node: Node.Component): SearchBarSpec {
            val p = PropReader(node, ComponentRegistry.searchBar)
            return SearchBarSpec(
                p.string("placeholder"),
                p.string("writes").takeIf { it.isNotBlank() },
                writeOnSubmit = p.string("writeOn") == "submit",
                suggestions = p.bool("suggestions")
            )
        }
    }
}

data class Choice(val label: String, val value: String)

data class FilterChipsSpec(
    val writes: String?,
    val options: List<Choice>,
    /** The name on a single chip that opens [options] as a menu; blank for a row of chips. */
    val menu: String = "",
    /** The param to look at and the values it may have; null shows the chips always. */
    val showWhen: Pair<String, List<String>>? = null
) {
    fun shows(params: Map<String, String>): Boolean = showWhen == null || params[showWhen.first] in showWhen.second

    companion object {
        fun of(node: Node.Component): FilterChipsSpec {
            val p = PropReader(node, ComponentRegistry.filterChips)
            return FilterChipsSpec(
                p.string("writes").takeIf { it.isNotBlank() },
                p.choices("options"),
                p.string("menu").trim(),
                p.string("showWhen").takeIf { it.isNotBlank() }?.let { text ->
                    text.substringBefore('=').trim() to text.substringAfter('=', "").split('|').map { it.trim() }.filter { it.isNotEmpty() }
                }
            )
        }
    }
}

data class ChannelHeaderSpec(
    val showBanner: Boolean,
    val showSubscriberCount: Boolean,
    val showSubscribeButton: Boolean,
    val showDescription: Boolean
) {
    companion object {
        fun of(node: Node.Component): ChannelHeaderSpec {
            val p = PropReader(node, ComponentRegistry.channelHeader)
            return ChannelHeaderSpec(
                p.bool("showBanner"),
                p.bool("showSubscriberCount"),
                p.bool("showSubscribeButton"),
                p.bool("showDescription")
            )
        }
    }
}

data class ChannelListSpec(
    val layout: ListLayout,
    val showSubscriberCount: Boolean,
    val paginate: Boolean,
    val maxItems: Int,
    val whenEmpty: WhenEmpty,
    val emptyMessage: String
) {
    companion object {
        fun of(node: Node.Component): ChannelListSpec {
            val p = PropReader(node, ComponentRegistry.channelList)
            return ChannelListSpec(
                layout = if (p.string("layout") == "carousel") ListLayout.Carousel else ListLayout.List,
                showSubscriberCount = p.bool("showSubscriberCount"),
                paginate = p.bool("paginate"),
                maxItems = p.int("maxItems"),
                whenEmpty = if (p.string("whenEmpty") == "message") WhenEmpty.Message else WhenEmpty.Hide,
                emptyMessage = p.string("emptyMessage")
            )
        }
    }
}

data class PlaylistListSpec(
    val showChannelName: Boolean,
    val paginate: Boolean,
    val maxItems: Int,
    val whenEmpty: WhenEmpty,
    val emptyMessage: String
) {
    companion object {
        fun of(node: Node.Component): PlaylistListSpec {
            val p = PropReader(node, ComponentRegistry.playlistList)
            return PlaylistListSpec(
                showChannelName = p.bool("showChannelName"),
                paginate = p.bool("paginate"),
                maxItems = p.int("maxItems"),
                whenEmpty = if (p.string("whenEmpty") == "message") WhenEmpty.Message else WhenEmpty.Hide,
                emptyMessage = p.string("emptyMessage")
            )
        }
    }
}

/** How a list that asks to load more rows at its end lays them out; null when it does not ask. */
fun Node.Component.pagingLayout(): ListLayout? = when (component) {
    ComponentNames.VIDEO_LIST -> VideoListSpec.of(this).let { spec -> spec.layout.takeIf { spec.paginate } }
    ComponentNames.CHANNEL_LIST -> ChannelListSpec.of(this).let { spec -> spec.layout.takeIf { spec.paginate } }
    ComponentNames.PLAYLIST_LIST -> ListLayout.List.takeIf { PlaylistListSpec.of(this).paginate }
    else -> null
}

data class CollectionListSpec(
    val layout: CollectionListLayout,
    val columns: Int,
    val showProgress: Boolean,
    val showCount: Boolean,
    val maxItems: Int,
    val whenEmpty: WhenEmpty,
    val emptyMessage: String
) {
    companion object {
        fun of(node: Node.Component): CollectionListSpec {
            val p = PropReader(node, ComponentRegistry.collectionList)
            return CollectionListSpec(
                layout = if (p.string("layout") == "grid") CollectionListLayout.Grid else CollectionListLayout.List,
                columns = p.int("columns"),
                showProgress = p.bool("showProgress"),
                showCount = p.bool("showCount"),
                maxItems = p.int("maxItems"),
                whenEmpty = if (p.string("whenEmpty") == "message") WhenEmpty.Message else WhenEmpty.Hide,
                emptyMessage = p.string("emptyMessage")
            )
        }
    }
}

data class CollectionProgressSpec(val label: String, val style: ProgressStyle) {
    companion object {
        fun of(node: Node.Component): CollectionProgressSpec {
            val p = PropReader(node, ComponentRegistry.collectionProgress)
            return CollectionProgressSpec(
                label = p.string("label"),
                style = if (p.string("style") == "ring") ProgressStyle.Ring else ProgressStyle.Bar
            )
        }
    }
}

enum class StatMeasure { Count, WatchTime, Streak }

data class StatSpec(val label: String, val icon: String, val measure: StatMeasure = StatMeasure.Count) {
    companion object {
        fun of(node: Node.Component): StatSpec {
            val p = PropReader(node, ComponentRegistry.stat)
            return StatSpec(
                label = p.string("label"),
                icon = p.string("icon"),
                measure = when (p.string("measure")) {
                    "watchTime" -> StatMeasure.WatchTime
                    "streak" -> StatMeasure.Streak
                    else -> StatMeasure.Count
                }
            )
        }
    }
}

data class DayBarsSpec(val label: String) {
    companion object {
        fun of(node: Node.Component) = DayBarsSpec(PropReader(node, ComponentRegistry.dayBars).string("label"))
    }
}

data class ButtonSpec(val label: String, val style: ButtonStyle, val action: ActionSpec?) {
    companion object {
        fun of(node: Node.Component): ButtonSpec {
            val p = PropReader(node, ComponentRegistry.button)
            return ButtonSpec(
                label = p.string("label"),
                style = when (p.string("style")) {
                    "outlined" -> ButtonStyle.Outlined
                    "text" -> ButtonStyle.Text
                    else -> ButtonStyle.Filled
                },
                action = p.action("action")
            )
        }
    }
}

data class EmptyHintSpec(val title: String, val message: String, val action: LabelledActionSpec?) {
    companion object {
        fun of(node: Node.Component): EmptyHintSpec {
            val p = PropReader(node, ComponentRegistry.emptyHint)
            return EmptyHintSpec(
                title = p.string("title"),
                message = p.string("message"),
                action = p.labelledAction("action")
            )
        }
    }
}

/** The overflow-menu actions of a list card. Validation bounds the count and the label length. */
fun Node.Component.itemActionSpecs(): List<LabelledActionSpec> = itemActions.map { LabelledActionSpec(it.label, it.action) }

data class TextSpec(val text: String, val style: TextStyleSpec, val align: TextAlignSpec) {
    companion object {
        fun of(node: Node.Component): TextSpec {
            val p = PropReader(node, ComponentRegistry.text)
            return TextSpec(
                text = p.string("text"),
                style = when (p.string("style")) {
                    "title" -> TextStyleSpec.Title
                    "caption" -> TextStyleSpec.Caption
                    else -> TextStyleSpec.Body
                },
                align = when (p.string("align")) {
                    "center" -> TextAlignSpec.Center
                    "end" -> TextAlignSpec.End
                    else -> TextAlignSpec.Start
                }
            )
        }
    }
}

data class SpacerSpec(val size: SpacerSize) {
    companion object {
        fun of(node: Node.Component) = SpacerSpec(
            when (PropReader(node, ComponentRegistry.spacer).string("size")) {
                "s" -> SpacerSize.S
                "l" -> SpacerSize.L
                else -> SpacerSize.M
            }
        )
    }
}

/** Reads a prop, falling back to the default whenever the stored value is not valid for its type. */
private class PropReader(private val node: Node.Component, private val descriptor: ComponentDescriptor) {
    private fun raw(name: String): JsonElement? = node.props[name]

    private fun default(name: String): JsonElement? = descriptor.prop(name)?.default

    private fun valid(name: String, value: JsonElement?): Boolean {
        val type = descriptor.prop(name)?.type ?: return false
        return value != null && PropChecks.check(type, value) == null
    }

    private fun pick(name: String): JsonElement? = raw(name).takeIf { valid(name, it) } ?: default(name)

    fun bool(name: String): Boolean = (pick(name) as? JsonPrimitive)?.booleanOrNull ?: false

    fun int(name: String): Int = (pick(name) as? JsonPrimitive)?.intOrNull ?: 1

    fun string(name: String): String = (pick(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

    fun choices(name: String): List<Choice> = (pick(name) as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val label = (obj["label"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        val value = (obj["value"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        Choice(label, value)
    }

    fun labelledAction(name: String): LabelledActionSpec? {
        val value = pick(name) as? JsonObject ?: return null
        val label = (value["label"] as? JsonPrimitive)?.contentOrNull ?: return null
        val action = value["action"] as? JsonObject ?: return null
        val actionName = (action["action"] as? JsonPrimitive)?.contentOrNull ?: return null
        val args = action["args"] as? JsonObject ?: JsonObject(emptyMap())
        return LabelledActionSpec(label, ActionSpec(actionName, args))
    }

    fun action(name: String): ActionSpec? {
        val value = pick(name) as? JsonObject ?: return null
        val actionName = (value["action"] as? JsonPrimitive)?.contentOrNull ?: return null
        val args = value["args"] as? JsonObject ?: JsonObject(emptyMap())
        return ActionSpec(actionName, args)
    }
}
