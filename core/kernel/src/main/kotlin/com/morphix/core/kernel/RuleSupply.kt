package com.morphix.core.kernel

import com.morphix.core.api.FeedRule
import com.morphix.core.api.RuleAmount
import com.morphix.core.api.RuleSource
import com.morphix.core.api.Sources
import com.morphix.core.api.TopicParams
import com.morphix.core.model.VideoItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Fetches videos for rules that ask for more of something: from the rule's own source, its named
 * channels, or a search for its first word. At most [MAX_FETCHES] lists per build; a slow or failed
 * one adds nothing.
 */
internal class RuleSupply(private val lists: VideoLists) {

    /** Rule id → the videos found for it. */
    suspend fun forRules(rules: List<FeedRule>, now: Long, maxAgeMs: Long): Map<String, List<VideoItem>> {
        // Round-robin, so one rule with many channels does not take every fetch.
        val wanted = rules.filter { it.amount != RuleAmount.Less }.map { rule -> sources(rule).map { rule.id to it } }
        val turns = (0 until (wanted.maxOfOrNull { it.size } ?: 0)).flatMap { i -> wanted.mapNotNull { it.getOrNull(i) } }
            .take(MAX_FETCHES)
        return coroutineScope {
            turns.map { (id, source) -> async { id to videos(source, now, maxAgeMs) } }.awaitAll()
        }.groupBy({ it.first }, { it.second }).mapValues { (_, lists) -> lists.flatten().distinctBy { it.id } }
    }

    private fun sources(rule: FeedRule): List<RuleSource> = when {
        rule.from != null -> listOf(rule.from!!)
        rule.match.channels.isNotEmpty() -> rule.match.channels.map { RuleSource(Sources.CHANNEL_VIDEOS, mapOf("channel" to it)) }
        rule.match.about.isNotEmpty() -> listOf(RuleSource(Sources.SEARCH, mapOf("text" to rule.match.about.first())))
        else -> emptyList()
    }

    /** A topic is several lists at once, so it has its own time limits and cache. */
    private suspend fun videos(source: RuleSource, now: Long, maxAgeMs: Long): List<VideoItem> = when (source.source) {
        Sources.TOPIC -> lists.topic(TopicParams.forRule(source.params), withinDays = null, now, maxAgeMs).orEmpty()

        Sources.SEARCH -> lists.fetch(source, now, maxAgeMs).orEmpty().let { found ->
            found.filter { VideoLists.isWatched(it, now) }.ifEmpty { found }
        }

        else -> lists.fetch(source, now, maxAgeMs).orEmpty()
    }

    private companion object {
        const val MAX_FETCHES = 3
    }
}
