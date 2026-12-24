package com.morphix.core.kernel

import com.morphix.core.api.FeedRule
import com.morphix.core.api.RuleAmount
import com.morphix.core.api.RuleSource
import com.morphix.core.api.Sources
import com.morphix.core.model.ChannelTab
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.VideoItem
import com.morphix.core.model.VideoSearchOptions
import com.morphix.data.local.SubscriptionRepository
import com.morphix.data.youtube.VideoSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Fetches videos for rules that ask for more of something: from the rule's own source, its named
 * channels, or a search for its first word. At most [MAX_FETCHES] lists per build, kept an hour; a
 * slow or failed one adds nothing.
 */
internal class RuleSupply(private val videoSource: VideoSource, private val subscriptions: SubscriptionRepository) {
    private val cache = mutableMapOf<RuleSource, Pair<Long, List<VideoItem>>>()

    /** Rule id → the videos found for it. */
    suspend fun forRules(rules: List<FeedRule>, now: Long, maxAgeMs: Long): Map<String, List<VideoItem>> {
        // Round-robin, so one rule with many channels does not take every fetch.
        val wanted = rules.filter { it.amount != RuleAmount.Less }.map { rule -> sources(rule).map { rule.id to it } }
        val turns = (0 until (wanted.maxOfOrNull { it.size } ?: 0)).flatMap { i -> wanted.mapNotNull { it.getOrNull(i) } }
            .take(MAX_FETCHES)
        return coroutineScope {
            turns.map { (id, source) -> async { id to fetch(source, now, maxAgeMs) } }.awaitAll()
        }.groupBy({ it.first }, { it.second }).mapValues { (_, lists) -> lists.flatten().distinctBy { it.id } }
    }

    private fun sources(rule: FeedRule): List<RuleSource> = when {
        rule.from != null -> listOf(rule.from!!)
        rule.match.channels.isNotEmpty() -> rule.match.channels.map { RuleSource(Sources.CHANNEL_VIDEOS, mapOf("channel" to it)) }
        rule.match.about.isNotEmpty() -> listOf(RuleSource(Sources.SEARCH, mapOf("text" to rule.match.about.first())))
        else -> emptyList()
    }

    private suspend fun fetch(source: RuleSource, now: Long, maxAgeMs: Long): List<VideoItem> {
        val hit = synchronized(cache) { cache[source] }
        if (hit != null && now - hit.first < minOf(TTL_MS, maxAgeMs)) return hit.second
        val found = withTimeoutOrNull(TIMEOUT_MS) { runCatching { load(source) }.getOrNull() } ?: return hit?.second.orEmpty()
        synchronized(cache) { cache[source] = now to found }
        return found
    }

    private suspend fun load(source: RuleSource): List<VideoItem> = when (source.source) {
        Sources.TRENDING -> videoSource.trending(source.params["category"]).items

        Sources.CHANNEL_VIDEOS -> channelUrl(source.params["channel"].orEmpty())?.let { url ->
            videoSource.channelTab(url, ChannelTab.of(source.params["tab"]) ?: ChannelTab.Videos).items
        }.orEmpty()

        else -> videoSource.searchVideos(source.params["text"].orEmpty(), VideoSearchOptions.of(source.params)).items
            .filterIsInstance<SearchResultItem.Video>().map { it.item }
    }

    /** A URL and an id are used as they are; a name is looked up in the subscriptions, then on YouTube. */
    private suspend fun channelUrl(channel: String): String? {
        val wanted = channel.trim()
        if (wanted.startsWith("http")) return wanted
        if (CHANNEL_ID.matches(wanted)) return "https://www.youtube.com/channel/$wanted"
        val followed = subscriptions.subscriptions.first().filter { FeedRules.isNamed(wanted, it.name) }
        (followed.firstOrNull { it.name.trim().equals(wanted, ignoreCase = true) } ?: followed.firstOrNull())
            ?.let { return "https://www.youtube.com/channel/${it.channelId}" }
        // Only the channel of that name: the first result for a wrong name is somebody else.
        val found = videoSource.search(wanted, SearchFilter.Channels).items.filterIsInstance<SearchResultItem.Channel>()
            .map { it.item }.filter { FeedRules.isNamed(wanted, it.name) }
        return (found.firstOrNull { it.name.trim().equals(wanted, ignoreCase = true) } ?: found.firstOrNull())?.url
    }

    private companion object {
        const val MAX_FETCHES = 3
        const val TTL_MS = 60 * 60 * 1000L
        const val TIMEOUT_MS = 10_000L
        val CHANNEL_ID = Regex("UC[\\w-]{22}")
    }
}
