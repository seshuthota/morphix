package com.morphix.runtime.definition

import com.morphix.core.api.FeedRule
import com.morphix.core.api.Hold
import com.morphix.core.api.LiveParams
import com.morphix.core.api.Query
import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.TopicParams
import com.morphix.core.api.VideoFilters
import com.morphix.core.api.WatchPeriod
import com.morphix.core.model.ChannelTab
import com.morphix.core.model.VideoSearchOptions
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A data source as the definition writes it. Same shape as the core `Query`, except that params
 * accept a reference (`{"ref": "screen.param.collectionId"}`) next to a literal string. The engine
 * resolves the template into a core [Query] for the screen that binds it.
 */
@Serializable
data class QuerySpec(
    val source: String,
    val params: Map<String, JsonElement> = emptyMap(),
    val filters: VideoFilters = VideoFilters(),
    val sort: SortSpec? = null,
    val limit: Int = 20,
    /** For you only; `tune_feed` edits them one by one. */
    val rules: List<FeedRule> = emptyList(),
    /** `day`: the same rows until 04:00. */
    val hold: Hold? = null,
) {
    /** Param or filter name → ref path, for those written as references. */
    fun refs(): Map<String, String> = filterRefs() + params.mapNotNull { (name, value) ->
        refPath(value)?.takeIf { it !in LiveParams.all }?.let {
            name to
                it
        }
    }.toMap()

    /**
     * The collection filters may name a screen param as plain text (`"screen.param.collectionId"`), so
     * one collection screen can show the videos of whichever folder it was opened with.
     */
    private fun filterRefs(): Map<String, String> = listOfNotNull(
        filters.inCollection?.let { "filters.inCollection" to it },
        filters.channelInCollection?.let { "filters.channelInCollection" to it },
    ).filter { ScreenParamRefs.name(it.second) != null }.toMap()

    /** True when the value is neither a string literal nor a `{"ref": ...}` object. */
    fun firstMalformedParam(): Map.Entry<String, JsonElement>? =
        params.entries.firstOrNull { (_, value) -> literal(value) == null && refPath(value) == null }

    /**
     * The core query with every reference resolved through [lookup]. Null when a reference has no
     * value (a screen was opened without a declared or supplied param).
     */
    fun resolve(lookup: (String) -> String?): Query? {
        val out = LinkedHashMap<String, String>(params.size)
        params.forEach { (name, value) ->
            val resolved = literal(value) ?: refPath(value)?.let(lookup) ?: return null
            out[name] = resolved
        }
        val refs = filterRefs()
        val found = refs.mapValues { (_, ref) -> lookup(ref) ?: return null }
        val filters = if (refs.isEmpty()) {
            filters
        } else {
            filters.copy(
                inCollection = found["filters.inCollection"] ?: filters.inCollection,
                channelInCollection = found["filters.channelInCollection"] ?: filters.channelInCollection,
            )
        }
        return Query(source = source, params = out, filters = filters, sort = sort, limit = limit, rules = rules, hold = hold)
    }

    /** A query used for static validation: refs become a value the catalog accepts. */
    fun forValidation(): Query? {
        val out = LinkedHashMap<String, String>(params.size)
        params.forEach { (name, value) ->
            val resolved = literal(value) ?: refPath(value)?.let { placeholder(name, it) } ?: return null
            out[name] = resolved
        }
        return Query(source = source, params = out, filters = filters, sort = sort, limit = limit, rules = rules, hold = hold)
    }

    /** A live value (`user.lastFinishedVideo`) is the core's to fill in, written plainly or as a ref. */
    private fun literal(value: JsonElement): String? = (value as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        ?: refPath(value)?.takeIf { it in LiveParams.all }

    private fun placeholder(param: String, ref: String): String = when {
        param == WatchPeriod.PARAM -> WatchPeriod.Default.id
        param == "tab" && source == Sources.CHANNEL_VIDEOS -> ChannelTab.Videos.id
        source == Sources.SEARCH && param in VideoSearchOptions.params -> VideoSearchOptions.params.getValue(param).first()
        source == Sources.TOPIC && param == TopicParams.UPLOADED -> TopicParams.DEFAULT_UPLOADED.id
        ref.endsWith(".kind") -> "all"
        else -> "value"
    }

    companion object {
        /** Builds a template; used by the default definition and tests. */
        fun of(
            source: String,
            params: Map<String, String> = emptyMap(),
            filters: VideoFilters = VideoFilters(),
            sort: SortSpec? = null,
            limit: Int = 20,
        ): QuerySpec = QuerySpec(
            source = source,
            params = params.mapValues { (_, value) -> JsonPrimitive(value) },
            filters = filters,
            sort = sort,
            limit = limit,
        )
    }
}

/** `screen.param.<name>` — the only ref usable in a data source template. */
object ScreenParamRefs {
    const val PREFIX = "screen.param."

    fun name(ref: String): String? = ref.removePrefix(PREFIX).takeIf { ref.startsWith(PREFIX) && it.isNotEmpty() }
}

/** The ref path when [value] is `{"ref": "..."}` and nothing else, else null. */
fun refPath(value: JsonElement?): String? {
    val obj = value as? JsonObject ?: return null
    if (obj.keys != setOf("ref")) return null
    return (obj["ref"] as? JsonPrimitive)?.takeIf { it.isString }?.content
}

/** The params a screen was opened with. */
typealias ScreenParams = Map<String, String>

/** The effective query for data source [name] on a screen opened with [params], or null. */
fun Experience.query(
    name: String,
    params: ScreenParams,
    contentRules: ContentRules = this.contentRules,
): Query? = dataSources[name]
    ?.resolve { ref -> ScreenParamRefs.name(ref)?.let { params[it] } }
    ?.let { contentRules.applyTo(it) }
