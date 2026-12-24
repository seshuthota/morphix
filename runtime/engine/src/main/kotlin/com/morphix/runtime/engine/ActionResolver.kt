package com.morphix.runtime.engine

import com.morphix.core.api.Action
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.MorphixJson
import com.morphix.core.api.Row
import com.morphix.runtime.definition.ActionSpec
import com.morphix.runtime.definition.Refs
import com.morphix.runtime.definition.ScreenParamRefs
import com.morphix.runtime.definition.ScreenParams
import com.morphix.runtime.definition.refPath
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

sealed interface Resolution {
    data class Resolved(val action: Action) : Resolution

    data class Unresolved(val reason: String) : Resolution
}

/**
 * Turns a definition [ActionSpec] plus the tapped row and the screen's params into a typed core
 * [Action]. References are looked up on the row (`item.*`) or in the screen params
 * (`screen.param.*`); literals pass through. `navigate.params` is resolved the same way.
 */
object ActionResolver {

    fun resolve(
        spec: ActionSpec,
        item: Row?,
        screenParams: ScreenParams = emptyMap(),
        /** Row refs the row itself does not carry, such as `item.collectionId`. */
        extraItemRefs: Map<String, String> = emptyMap(),
        /** Workflow event fields, keyed by their full ref (`event.videoId`). */
        eventRefs: Map<String, String> = emptyMap(),
    ): Resolution {
        val args = mutableMapOf<String, JsonElement>()
        spec.args.forEach { (key, value) ->
            if (key == "params" && value is JsonObject) {
                val params = mutableMapOf<String, String>()
                value.forEach { (name, paramValue) ->
                    params[name] = resolveText(paramValue, item, screenParams, extraItemRefs, eventRefs)
                        ?: return Resolution.Unresolved("'${refPath(paramValue) ?: name}' has no value here")
                }
                args[key] = JsonObject(params.mapValues { JsonPrimitive(it.value) })
                return@forEach
            }
            val ref = refPath(value)
            if (ref == null) {
                args[key] = value
            } else {
                val resolved = resolveText(value, item, screenParams, extraItemRefs, eventRefs)
                when {
                    resolved != null -> args[key] = JsonPrimitive(resolved)

                    // An optional param whose ref has no value is left out, not an error.
                    isOptional(spec.action, key) -> Unit

                    else -> return Resolution.Unresolved("'$ref' has no value here")
                }
            }
        }
        val json = JsonObject(args + ("type" to JsonPrimitive(spec.action)))
        return runCatching { MorphixJson.decodeFromJsonElement(Action.serializer(), json) }
            .fold(
                onSuccess = { Resolution.Resolved(fillPart(it, item)) },
                onFailure = { Resolution.Unresolved(it.message?.lineSequence()?.first() ?: "cannot build '${spec.action}'") },
            )
    }

    /**
     * A saved layout says `item.id`, which stays the video id. On a part row the start and the
     * item id are filled in here, so every existing open and remove keeps working.
     */
    private fun fillPart(action: Action, item: Row?): Action {
        val video = item as? Row.Video ?: return action
        val part = video.part ?: return action
        return when (action) {
            is Action.OpenVideo -> if (action.startMs == null && action.videoId == video.id) {
                action.copy(startMs = part.startMs, endMs = action.endMs ?: part.endMs)
            } else {
                action
            }

            is Action.CollectionRemoveItem -> if (action.itemId == null && action.videoId == video.id) {
                action.copy(itemId = video.itemIdentity)
            } else {
                action
            }

            is Action.CollectionMoveItem -> if (action.itemId == null && action.videoId == video.id) {
                action.copy(itemId = video.itemIdentity)
            } else {
                action
            }

            is Action.ItemSetField -> if (action.itemId == null && action.videoId == video.id) {
                action.copy(itemId = video.itemIdentity)
            } else {
                action
            }

            // Menus pass item.id, which is the video id. A tick is about this part.
            is Action.PartMarkDone -> if (action.itemId.isBlank() || action.itemId == video.id) {
                action.copy(itemId = video.itemIdentity)
            } else {
                action
            }

            else -> action
        }
    }

    private fun isOptional(action: String, param: String): Boolean =
        CapabilityCatalog.Default.actions.firstOrNull { it.name == action }
            ?.params?.firstOrNull { it.name == param }
            ?.required == false

    /** A literal string, an item ref or a screen-param ref. */
    fun resolveText(
        value: JsonElement,
        item: Row?,
        screenParams: ScreenParams,
        extraItemRefs: Map<String, String> = emptyMap(),
        eventRefs: Map<String, String> = emptyMap(),
    ): String? {
        val ref = refPath(value) ?: return (value as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        if (ref.startsWith(Refs.EVENT_PREFIX)) return eventRefs[ref]
        ScreenParamRefs.name(ref)?.let { return screenParams[it] }
        extraItemRefs[ref]?.let { return it }
        return item?.let { refValue(it, ref) }
    }

    /** `item.*` values of a row; null when the row lacks the field. */
    fun refValue(row: Row, ref: String): String? = when (row) {
        is Row.Video -> when (ref) {
            "item.id" -> row.id
            "item.url" -> row.url
            "item.title" -> row.title
            "item.channelId" -> row.channelId
            "item.channelUrl" -> row.channelUrl
            "item.channelName" -> row.channelName
            else -> null
        }

        is Row.Channel -> when (ref) {
            "item.id", "item.channelId" -> row.id
            "item.url", "item.channelUrl" -> row.url
            "item.name", "item.title" -> row.name
            else -> null
        }

        is Row.Playlist -> when (ref) {
            "item.id" -> row.id
            "item.url" -> row.url
            "item.name", "item.title" -> row.title
            "item.channelName" -> row.channelName
            "item.channelUrl" -> row.channelUrl
            else -> null
        }

        is Row.Collection -> when (ref) {
            "item.id" -> row.id
            "item.name", "item.title" -> row.name
            "item.collectionType" -> row.type
            else -> null
        }

        is Row.Day -> null
    }
}
