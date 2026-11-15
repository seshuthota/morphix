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

enum class CardStyleSpec { Standard, Compact, Large }

enum class ThumbnailRatio(val ratio: Float) { Wide(16f / 9f), Classic(4f / 3f), Square(1f) }

enum class WhenEmpty { Hide, Message }

enum class TextStyleSpec { Title, Body, Caption }

enum class TextAlignSpec { Start, Center, End }

enum class SpacerSize { S, M, L }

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
    val titleMaxLines: Int,
    val thumbnailRatio: ThumbnailRatio,
    val maxItems: Int,
    val paginate: Boolean,
    val whenEmpty: WhenEmpty,
    val emptyMessage: String,
    val emptyAction: LabelledActionSpec?,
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
                    else -> CardStyleSpec.Standard
                },
                showDuration = p.bool("showDuration"),
                showViews = p.bool("showViews"),
                showUploadDate = p.bool("showUploadDate"),
                showChannelName = p.bool("showChannelName"),
                showChannelAvatar = p.bool("showChannelAvatar"),
                showProgress = p.bool("showProgress"),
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
                emptyAction = p.labelledAction("emptyAction"),
            )
        }
    }
}

data class SearchBarSpec(val placeholder: String) {
    companion object {
        fun of(node: Node.Component) =
            SearchBarSpec(PropReader(node, ComponentRegistry.searchBar).string("placeholder"))
    }
}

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
                },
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
            },
        )
    }
}

/** Reads a prop, falling back to the default whenever the stored value is not valid for its type. */
private class PropReader(
    private val node: Node.Component,
    private val descriptor: ComponentDescriptor,
) {
    private fun raw(name: String): JsonElement? = node.props[name]

    private fun default(name: String): JsonElement? = descriptor.prop(name)?.default

    private fun valid(name: String, value: JsonElement?): Boolean {
        val type = descriptor.prop(name)?.type ?: return false
        return value != null && PropChecks.check(type, value) == null
    }

    private fun pick(name: String): JsonElement? =
        raw(name).takeIf { valid(name, it) } ?: default(name)

    fun bool(name: String): Boolean = (pick(name) as? JsonPrimitive)?.booleanOrNull ?: false

    fun int(name: String): Int = (pick(name) as? JsonPrimitive)?.intOrNull ?: 1

    fun string(name: String): String = (pick(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

    fun labelledAction(name: String): LabelledActionSpec? {
        val value = pick(name) as? JsonObject ?: return null
        val label = (value["label"] as? JsonPrimitive)?.contentOrNull ?: return null
        val action = value["action"] as? JsonObject ?: return null
        val actionName = (action["action"] as? JsonPrimitive)?.contentOrNull ?: return null
        val args = action["args"] as? JsonObject ?: JsonObject(emptyMap())
        return LabelledActionSpec(label, ActionSpec(actionName, args))
    }
}
