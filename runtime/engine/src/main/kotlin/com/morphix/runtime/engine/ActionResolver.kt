package com.morphix.runtime.engine

import com.morphix.core.api.Action
import com.morphix.core.api.MorphixJson
import com.morphix.core.api.Row
import com.morphix.runtime.definition.ActionSpec
import com.morphix.runtime.definition.ExperienceValidator
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

sealed interface Resolution {
    data class Resolved(val action: Action) : Resolution

    data class Unresolved(val reason: String) : Resolution
}

/**
 * Turns a definition [ActionSpec] plus the tapped row into a typed core [Action]. References are
 * looked up on the row; literals pass through. The JSON shape is the catalog's, so decoding with
 * `MorphixJson` is the single source of truth for argument names.
 */
object ActionResolver {

    fun resolve(spec: ActionSpec, item: Row?): Resolution {
        val args = mutableMapOf<String, JsonElement>()
        spec.args.forEach { (key, value) ->
            val ref = ExperienceValidator.refOf(value)
            if (ref == null) {
                args[key] = value
            } else {
                val resolved = item?.let { refValue(it, ref) }
                    ?: return Resolution.Unresolved("'$ref' has no value for this item")
                args[key] = JsonPrimitive(resolved)
            }
        }
        val json = JsonObject(args + ("type" to JsonPrimitive(spec.action)))
        return runCatching { MorphixJson.decodeFromJsonElement(Action.serializer(), json) }
            .fold(
                onSuccess = { Resolution.Resolved(it) },
                onFailure = { Resolution.Unresolved(it.message?.lineSequence()?.first() ?: "cannot build '${spec.action}'") },
            )
    }

    /** `item.*` values of a row; null when the row lacks the field. */
    fun refValue(row: Row, ref: String): String? = when (row) {
        is Row.Video -> when (ref) {
            "item.id" -> row.id
            "item.url" -> row.url
            "item.title" -> row.title
            "item.channelId" -> row.channelId
            "item.channelUrl" -> row.channelUrl
            else -> null
        }
        is Row.Channel -> when (ref) {
            "item.id", "item.channelId" -> row.id
            "item.url", "item.channelUrl" -> row.url
            "item.title" -> row.name
            else -> null
        }
        is Row.Collection -> when (ref) {
            "item.id" -> row.id
            "item.title" -> row.name
            else -> null
        }
    }
}
