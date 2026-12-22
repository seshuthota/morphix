package com.morphix.core.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** How much of the list a [FeedRule]'s videos take: a share of every stretch, not a hard filter. */
@Serializable
enum class RuleAmount {
    /** At most 1 in 10. */
    @SerialName("less")
    Less,

    /** At least 4 in 10, while there are matching videos. */
    @SerialName("more")
    More
}

/**
 * What a rule is about. Every field given must hold; an unknown length, date or channel does not
 * match, so such a video is neither lifted nor pushed down.
 */
@Serializable
data class RuleMatch(
    /** Whole words or phrases looked for in the title, the channel name and the video's topic. */
    val about: List<String> = emptyList(),
    /** Channel names or ids. */
    val channels: List<String> = emptyList(),
    val channelSet: ChannelSet? = null,
    val durationMinSec: Long? = null,
    val durationMaxSec: Long? = null,
    val uploadedWithinDays: Int? = null
) {
    val isEmpty: Boolean get() = this == RuleMatch()
}

/** Where a rule's videos also come from, next to what the feed finds by itself. */
@Serializable
data class RuleSource(val source: String, val params: Map<String, String> = emptyMap())

/**
 * One rule of a `recommended` query: [match] says which videos, and exactly one of [amount] and
 * [every] (one in N) says how much of the list they take.
 */
@Serializable
data class FeedRule(
    val id: String,
    val match: RuleMatch = RuleMatch(),
    val amount: RuleAmount? = null,
    val every: Int? = null,
    val from: RuleSource? = null
) {
    companion object {
        const val MAX_RULES = 8
        const val MAX_TERMS = 15
        const val MAX_CHANNELS = 10
        val EVERY = 2..20
        val SOURCES = setOf(Sources.SEARCH, Sources.TRENDING, Sources.CHANNEL_VIDEOS)
    }
}

/** What a rule did to a list: how many of its first [of] videos match, with the rule and without. */
@Serializable
data class RuleReport(val id: String, val before: Int, val after: Int, val of: Int, val available: Int)
