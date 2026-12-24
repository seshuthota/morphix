package com.morphix.core.api

import com.morphix.core.model.ChannelTab
import com.morphix.core.model.VideoSearchOptions
import kotlinx.serialization.Serializable

/**
 * A validation problem with a stable [code] the agent can branch on, the [field] it concerns and a
 * one-line [hint] for self-correction. All validation is static; nothing here touches data.
 */
@Serializable
data class QueryError(val code: String, val field: String, val message: String, val hint: String)

/** Codes used by [QueryValidator]. */
object QueryErrorCodes {
    const val MISSING_SOURCE = "missing_source"
    const val UNKNOWN_SOURCE = "unknown_source"
    const val MISSING_PARAM = "missing_param"
    const val UNKNOWN_PARAM = "unknown_param"
    const val INVALID_PARAM = "invalid_param"
    const val INVALID_LIMIT = "invalid_limit"
    const val SORT_REMOTE = "sort_remote"
    const val UNKNOWN_SORT = "unknown_sort"
    const val UNKNOWN_FILTER = "unknown_filter"
    const val FILTER_NOT_ALLOWED = "filter_not_allowed"
    const val INVALID_FILTER = "invalid_filter"
    const val INVALID_RULE = "invalid_rule"
}

/**
 * Catalog-driven query validation (plan §3.2). The catalog decides which filters and sorts a
 * source accepts, so this class has no per-source branches except for the small typed parameter
 * value checks (for example search `kind`).
 */
object QueryValidator {

    private val searchKinds = setOf("all", "videos", "channels", "playlists")
    private val trendingCategories = setOf("all", "gaming", "music", "movies", "podcasts", "live")

    fun validate(query: Query, catalog: CapabilityCatalog = CapabilityCatalog.Default): List<QueryError> {
        val errors = mutableListOf<QueryError>()

        if (query.source.isBlank()) {
            errors += error(
                QueryErrorCodes.MISSING_SOURCE,
                "source",
                "A query needs a source name.",
                "Use one of: ${catalog.sources.joinToString { it.name }}."
            )
            return errors
        }

        val source = catalog.source(query.source)
        if (source == null) {
            errors += error(
                QueryErrorCodes.UNKNOWN_SOURCE,
                "source",
                "Unknown source '${query.source}'.",
                "Use one of: ${catalog.sources.joinToString { it.name }}."
            )
            return errors
        }

        validateParams(query, source, errors)
        validateLimit(query, source, errors)
        validateSort(query, source, errors)
        validateFilters(query, source, errors)
        validateRules(query, source, catalog, errors)

        return errors
    }

    private fun validateParams(query: Query, source: SourceCapability, errors: MutableList<QueryError>) {
        source.requiredParams.forEach { name ->
            if (query.params[name].isNullOrBlank()) {
                errors += error(
                    QueryErrorCodes.MISSING_PARAM,
                    "params.$name",
                    "Source '${source.name}' requires '$name'.",
                    "Add params.$name to the query."
                )
            }
        }

        val known = (source.requiredParams + source.optionalParams).toSet()
        query.params.keys.filterNot { it in known }.forEach { name ->
            errors += error(
                QueryErrorCodes.UNKNOWN_PARAM,
                "params.$name",
                "Source '${source.name}' has no parameter '$name'.",
                if (known.isEmpty()) {
                    "This source takes no parameters."
                } else {
                    "Allowed parameters: ${known.joinToString()}."
                }
            )
        }

        query.params.filterValues { it.startsWith(LiveParams.PREFIX) }.forEach { (name, value) ->
            if (value !in LiveParams.all || name != "videoId") {
                errors += error(
                    QueryErrorCodes.INVALID_PARAM,
                    "params.$name",
                    "'$value' cannot be used for '$name'.",
                    "Live values are ${LiveParams.LAST_FINISHED_VIDEO} and ${LiveParams.NOW_PLAYING}, and only for a videoId."
                )
            }
        }

        if (source.name == Sources.HISTORY) {
            val q = query.params["q"]
            if (q != null && q.length > 100) {
                errors += error(
                    QueryErrorCodes.INVALID_PARAM,
                    "params.q",
                    "The history search is ${q.length} characters; the limit is 100.",
                    "Use a shorter search."
                )
            }
        }

        val period = query.params[WatchPeriod.PARAM]
        if (period != null && WatchPeriod.PARAM in known && WatchPeriod.of(period) == null) {
            errors += error(
                QueryErrorCodes.INVALID_PARAM,
                "params.${WatchPeriod.PARAM}",
                "Unknown period '$period'.",
                "Use ${WatchPeriod.ids.joinToString()}."
            )
        }

        if (source.name == Sources.SEARCH) {
            val kind = query.params["kind"]
            if (!kind.isNullOrBlank() && kind !in searchKinds) {
                errors += error(
                    QueryErrorCodes.INVALID_PARAM,
                    "params.kind",
                    "Unknown search kind '$kind'.",
                    "Use all, videos, channels or playlists."
                )
            }
            VideoSearchOptions.params.forEach { (name, allowed) ->
                val value = query.params[name]
                if (!value.isNullOrBlank() && value !in allowed) {
                    errors += error(
                        QueryErrorCodes.INVALID_PARAM,
                        "params.$name",
                        "Unknown search $name '$value'.",
                        "Use ${allowed.joinToString()}."
                    )
                }
            }
        }

        if (source.name == Sources.TOPIC) {
            TopicParams.problems(query.params).forEach { (param, message, hint) ->
                errors += error(QueryErrorCodes.INVALID_PARAM, "params.$param", message, hint)
            }
        }

        if (source.name == Sources.CHANNEL_VIDEOS && ChannelTab.of(query.params["tab"]) == null) {
            errors += error(
                QueryErrorCodes.INVALID_PARAM,
                "params.tab",
                "Unknown channel tab '${query.params["tab"]}'.",
                "Use ${ChannelTab.entries.joinToString { it.id }}."
            )
        }

        if (source.name == Sources.TRENDING) {
            val category = query.params["category"]
            if (!category.isNullOrBlank() && category !in trendingCategories) {
                errors += error(
                    QueryErrorCodes.INVALID_PARAM,
                    "params.category",
                    "Unknown trending category '$category'.",
                    "Use all, gaming, music, movies, podcasts or live."
                )
            }
        }
    }

    private fun validateLimit(query: Query, source: SourceCapability, errors: MutableList<QueryError>) {
        if (query.limit < 1 || query.limit > source.maxLimit) {
            errors += error(
                QueryErrorCodes.INVALID_LIMIT,
                "limit",
                "limit must be between 1 and ${source.maxLimit} for source '${source.name}'.",
                if (source.kind == SourceKind.Local) {
                    "Local sources are live; observe again with a larger limit to see more."
                } else {
                    "Use a smaller page size and load more pages."
                }
            )
        }
    }

    private fun validateSort(query: Query, source: SourceCapability, errors: MutableList<QueryError>) {
        val sort = query.sort ?: return
        if (source.kind == SourceKind.Remote) {
            errors += error(
                QueryErrorCodes.SORT_REMOTE,
                "sort",
                "Remote source '${source.name}' follows provider order and cannot be sorted.",
                "Remove sort, or filter locally after the query."
            )
            return
        }
        if (sort.field.isBlank()) {
            errors += error(
                QueryErrorCodes.UNKNOWN_SORT,
                "sort.field",
                "sort.field must not be blank.",
                "Allowed sorts: ${allowedSorts(source).joinToString()}."
            )
            return
        }
        val declared = source.sorts.any { it.field == sort.field }
        if (!declared && !(source.allowsFieldSort && sort.field.isNotBlank())) {
            errors += error(
                QueryErrorCodes.UNKNOWN_SORT,
                "sort.field",
                "Source '${source.name}' cannot sort by '${sort.field}'.",
                "Allowed sorts: ${allowedSorts(source).joinToString()}."
            )
        }
        if (source.name == Sources.HISTORY && sort.field == "playedMs" && query.params[WatchPeriod.PARAM] == null) {
            errors += error(
                QueryErrorCodes.UNKNOWN_SORT,
                "sort.field",
                "history knows how long a video was watched only for a period.",
                "Add params.period (${WatchPeriod.ids.joinToString()})."
            )
        }
    }

    private fun validateFilters(query: Query, source: SourceCapability, errors: MutableList<QueryError>) {
        val names = query.filters.activeNames()
        if (names.isEmpty()) return

        if (source.filters.isEmpty()) {
            names.forEach { name ->
                errors += error(
                    QueryErrorCodes.UNKNOWN_FILTER,
                    "filters.$name",
                    "Filter '$name' does not apply to source '${source.name}' (${source.rowTypes.joinToString { it.name }}).",
                    "Source '${source.name}' accepts no video filters."
                )
            }
        } else {
            names.forEach { name ->
                if (!source.allowsFilter(name)) {
                    errors += error(
                        QueryErrorCodes.FILTER_NOT_ALLOWED,
                        "filters.$name",
                        "Source '${source.name}' does not allow '$name'.",
                        "Allowed filters: ${source.filters.joinToString { it.name }}."
                    )
                }
            }
        }

        val filters = query.filters
        if (filters.durationMinSec != null && filters.durationMinSec < 0) {
            errors += error(
                QueryErrorCodes.INVALID_FILTER,
                "filters.durationMinSec",
                "durationMinSec must not be negative.",
                "Use 0 or omit the filter."
            )
        }
        if (filters.durationMaxSec != null && filters.durationMaxSec < 0) {
            errors += error(
                QueryErrorCodes.INVALID_FILTER,
                "filters.durationMaxSec",
                "durationMaxSec must not be negative.",
                "Use a positive number of seconds."
            )
        }
        if (filters.durationMinSec != null && filters.durationMaxSec != null &&
            filters.durationMinSec > filters.durationMaxSec
        ) {
            errors += error(
                QueryErrorCodes.INVALID_FILTER,
                "filters.durationMaxSec",
                "durationMinSec is greater than durationMaxSec.",
                "Swap the bounds."
            )
        }
        if (filters.uploadedWithinDays != null && filters.uploadedWithinDays <= 0) {
            errors += error(
                QueryErrorCodes.INVALID_FILTER,
                "filters.uploadedWithinDays",
                "uploadedWithinDays must be positive.",
                "Use a number of days such as 30."
            )
        }
        if (filters.inCollection != null && filters.inCollection.isBlank()) {
            errors += error(
                QueryErrorCodes.INVALID_FILTER,
                "filters.inCollection",
                "inCollection needs a collection id.",
                "Omit the filter or pass a real id."
            )
        }
        if (filters.channelInCollection != null && filters.channelInCollection.isBlank()) {
            errors += error(
                QueryErrorCodes.INVALID_FILTER,
                "filters.channelInCollection",
                "channelInCollection needs a collection id.",
                "Omit the filter or pass a real id."
            )
        }
        if (filters.titleContainsAny.any { it.isBlank() } || filters.titleContainsNone.any { it.isBlank() }) {
            errors += error(
                QueryErrorCodes.INVALID_FILTER,
                "filters.titleContainsAny",
                "Title terms must not be blank.",
                "Remove blank terms."
            )
        }
        if (filters.fieldEquals.keys.any { it.isBlank() }) {
            errors += error(
                QueryErrorCodes.INVALID_FILTER,
                "filters.fieldEquals",
                "Field keys must not be blank.",
                "Use a field key declared by the collection type."
            )
        }
    }

    private fun validateRules(query: Query, source: SourceCapability, catalog: CapabilityCatalog, errors: MutableList<QueryError>) {
        if (query.rules.isEmpty()) return
        fun wrong(id: String, message: String, hint: String) {
            errors += error(QueryErrorCodes.INVALID_RULE, "rules.$id", message, hint)
        }
        if (source.name != Sources.RECOMMENDED) {
            wrong("", "Source '${source.name}' takes no rules.", "Rules work on For you (${Sources.RECOMMENDED}); use filters here.")
            return
        }
        if (query.rules.size > FeedRule.MAX_RULES) {
            wrong("", "${query.rules.size} rules; the limit is ${FeedRule.MAX_RULES}.", "Join rules with the same amount into one.")
        }
        query.rules.groupBy { it.id }.filterValues { it.size > 1 }.keys.forEach {
            wrong(it, "Two rules have the id '$it'.", "Give each rule its own id.")
        }
        query.rules.forEach { rule ->
            val match = rule.match
            if (rule.id.isBlank()) wrong("", "A rule needs an id.", "Add a short id such as less_news.")
            if ((rule.amount == null) == (rule.every == null)) {
                wrong(rule.id, "A rule has exactly one of amount and every.", "amount less or more, or every 6 for one in six.")
            }
            if (rule.every != null && rule.every !in FeedRule.EVERY) {
                wrong(rule.id, "every must be ${FeedRule.EVERY.first} to ${FeedRule.EVERY.last}.", "One per five others is every 6.")
            }
            if (match.isEmpty && rule.from == null) {
                wrong(rule.id, "The rule matches nothing in particular.", "Give match.about, channels, channelSet, a length or an age.")
            }
            match.problems().forEach { (message, hint) -> wrong(rule.id, message, hint) }
            rule.from?.let { from ->
                if (rule.amount == RuleAmount.Less) {
                    wrong(rule.id, "A rule for less does not need from.", "Remove from.")
                }
                if (from.source !in FeedRule.SOURCES) {
                    wrong(rule.id, "from cannot be '${from.source}'.", "Use one of: ${FeedRule.SOURCES.joinToString()}.")
                } else {
                    validate(Query(from.source, from.params), catalog).forEach { wrong(rule.id, "from: ${it.message}", it.hint) }
                    if (from.source == Sources.CHANNEL_VIDEOS && from.params["tab"] == ChannelTab.Playlists.id) {
                        wrong(rule.id, "from: playlists are not videos.", "Use tab videos, shorts or live.")
                    }
                }
            }
        }
    }

    private fun allowedSorts(source: SourceCapability): List<String> = buildList {
        addAll(source.sorts.map { it.field })
        if (source.allowsFieldSort) add("a declared field key")
    }

    private fun error(code: String, field: String, message: String, hint: String) = QueryError(code, field, message, hint)
}
