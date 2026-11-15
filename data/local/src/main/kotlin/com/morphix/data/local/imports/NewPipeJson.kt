package com.morphix.data.local.imports

import com.morphix.core.model.Subscription
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Reads and writes NewPipe's subscription export format:
 * `{"subscriptions":[{"service_id":0,"url":"...","name":"..."}]}`.
 */
object NewPipeJson {
    private val encoder = Json { encodeDefaults = true }
    private val parser = Json { ignoreUnknownKeys = true; isLenient = true }

    @Serializable
    internal data class Envelope(val subscriptions: List<Entry> = emptyList())

    @Serializable
    internal data class Entry(
        val service_id: Int = 0,
        val url: String = "",
        val name: String = "",
    )

    fun export(subscriptions: List<Subscription>): String = encoder.encodeToString(
        Envelope.serializer(),
        Envelope(
            subscriptions
                .sortedWith(compareBy({ it.name.lowercase() }, { it.channelId }))
                .map { Entry(service_id = 0, url = it.url, name = it.name) },
        ),
    )

    fun parse(content: String): ParseOutcome {
        val text = content.removePrefix("\uFEFF").trim()
        if (text.isEmpty()) return ParseOutcome(fatalError = "The file is empty")

        val root = runCatching { parser.parseToJsonElement(text) }.getOrElse {
            return ParseOutcome(fatalError = "The file is not valid JSON")
        }
        val rootObject = root as? JsonObject
            ?: return ParseOutcome(fatalError = "The file is not a NewPipe subscription export")
        val entries = rootObject["subscriptions"] as? JsonArray
            ?: return ParseOutcome(fatalError = "The file has no \"subscriptions\" list")

        val errors = ErrorLog()
        val channels = ArrayList<ImportedChannel>(entries.size)
        var skipped = 0
        var failed = 0
        entries.forEachIndexed { index, element ->
            val entry = element as? JsonObject
            if (entry == null) {
                failed++
                errors.add("Entry ${index + 1}: not a subscription object")
                return@forEachIndexed
            }
            val serviceId = entry.serviceId()
            if (serviceId != 0) {
                skipped++
                errors.add("Entry ${index + 1}: unsupported service_id $serviceId")
                return@forEachIndexed
            }
            val url = entry.string("url")?.trim().orEmpty()
            if (url.isEmpty()) {
                failed++
                errors.add("Entry ${index + 1}: missing channel URL")
                return@forEachIndexed
            }
            channels += ImportedChannel(
                channelId = null,
                url = url,
                name = entry.string("name")?.trim()?.takeIf { it.isNotEmpty() },
            )
        }
        return ParseOutcome(channels, skipped, failed, errors.toList())
    }

    /** A missing service_id is treated as YouTube; non-numeric values are "unknown service". */
    private fun JsonObject.serviceId(): Int {
        val primitive = this["service_id"] as? JsonPrimitive ?: return 0
        if (primitive is JsonNull) return 0
        return primitive.contentOrNull?.toIntOrNull() ?: -1
    }

    private fun JsonObject.string(name: String): String? {
        val primitive = this[name] as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.contentOrNull
    }
}
