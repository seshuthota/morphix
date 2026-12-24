package com.morphix.runtime.definition

import com.morphix.core.api.Query
import com.morphix.core.api.Sources

/**
 * Sources whose rows the user did not choose. Content rules apply to these only (review R6): the
 * user's own history and collections are never filtered, so a saved Short cannot vanish.
 */
val DISCOVERY_SOURCES: Set<String> = setOf(
    Sources.FEED,
    Sources.SEARCH,
    Sources.CHANNEL_VIDEOS,
    Sources.RELATED,
    Sources.RECOMMENDED,
    Sources.TRENDING,
    Sources.TOPIC,
)

/**
 * The query the runtime actually observes. On a discovery source the rules always win:
 * - `hideShorts` forces `isShort = false` (a source asking for Shorts only becomes empty);
 * - `hideAllCapsTitles` forces `titleAllCaps = false`;
 * - blocked keywords and channels are unioned into `titleContainsNone` / `channelNotIn`;
 * - `minDurationSec` raises `durationMinSec` to at least the rule. Unknown durations fail that
 *   filter (Contract 1), so this rule also hides rows whose duration the provider did not report.
 *
 * Other sources are returned unchanged.
 */
fun ContentRules.applyTo(query: Query): Query {
    if (query.source !in DISCOVERY_SOURCES) return query
    var filters = query.filters
    if (hideShorts) filters = filters.copy(isShort = false)
    if (hideAllCapsTitles) filters = filters.copy(titleAllCaps = false)
    if (blockedKeywords.isNotEmpty()) {
        filters = filters.copy(titleContainsNone = (filters.titleContainsNone + blockedKeywords).distinct())
    }
    if (blockedChannels.isNotEmpty()) {
        filters = filters.copy(channelNotIn = (filters.channelNotIn + blockedChannels).distinct())
    }
    minDurationSec?.takeIf { it > 0 }?.let { floor ->
        val min = maxOf(filters.durationMinSec ?: 0L, floor)
        filters = filters.copy(durationMinSec = min)
    }
    return if (filters == query.filters) query else query.copy(filters = filters)
}
