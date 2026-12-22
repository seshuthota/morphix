package com.morphix.core.kernel

import com.morphix.core.api.FeedRule
import com.morphix.core.api.RuleAmount
import com.morphix.core.api.RuleMatch
import com.morphix.core.model.VideoItem

/**
 * A rule as the mix applies it: of any [window] videos in a row at most [max] and at least [min]
 * are in [ids]. [exact] places one at every [window]th slot and nowhere else.
 */
internal data class Quota(
    val ids: Set<String>,
    val window: Int,
    val min: Int = 0,
    val max: Int = Int.MAX_VALUE,
    val exact: Boolean = false
) {
    /** Whether [id] may stand at the slot after [out]. */
    fun allows(id: String, out: List<String>): Boolean {
        if (id !in ids) return true
        if (exact) return (out.size + 1) % window == 0
        return max == Int.MAX_VALUE || out.takeLast(window - 1).count { it in ids } < max
    }

    /** Whether the slot after [out] should go to one of [ids], spread evenly through the window. */
    fun due(out: List<String>): Boolean {
        if (exact) return (out.size + 1) % window == 0
        if (min == 0) return false
        val slots = minOf(out.size + 1, window)
        return out.takeLast(slots - 1).count { it in ids } < (min * slots + window - 1) / window
    }
}

/** Which videos a [FeedRule] is about, and what share of the list they get. */
internal object FeedRules {

    fun quota(rule: FeedRule, ids: Set<String>): Quota = when {
        rule.every != null -> Quota(ids, window = rule.every!!, exact = true)
        rule.amount == RuleAmount.Less -> Quota(ids, WINDOW, max = LESS)
        else -> Quota(ids, WINDOW, min = MORE)
    }

    /**
     * [topic] is what For you knows the video is about. [found] is true for a video fetched for
     * this rule: it is about the subject and from the channel it was fetched for.
     */
    fun matches(rule: FeedRule, item: VideoItem, topic: String?, found: Boolean, channels: ChannelMatcher?, now: Long): Boolean =
        if (rule.match.isEmpty) found else matches(rule.match, item, topic, found, channels, now)

    fun matches(match: RuleMatch, item: VideoItem, topic: String?, found: Boolean, channels: ChannelMatcher?, now: Long): Boolean {
        match.durationMinSec?.let { if ((item.durationSec ?: return false) < it) return false }
        match.durationMaxSec?.let { if ((item.durationSec ?: return false) > it) return false }
        match.uploadedWithinDays?.let { if (now - (item.uploadedAt ?: return false) > it * DAY_MS) return false }
        if (match.channelSet != null && channels?.accepts(item.channelId, item.channelName) != true) return false
        if (found) return true
        if (match.channels.isNotEmpty() && match.channels.none { isChannel(it, item) }) return false
        if (match.about.isEmpty()) return true
        val text = listOfNotNull(item.title, item.channelName, topic).joinToString(" \n ")
        return pattern(match.about).containsMatchIn(text)
    }

    private fun isChannel(wanted: String, item: VideoItem): Boolean =
        wanted == item.channelId || isNamed(wanted, item.channelName.orEmpty())

    /** "Kurzgesagt" names "Kurzgesagt – In a Nutshell": people leave out what follows the name. */
    fun isNamed(wanted: String, name: String): Boolean {
        val short = wanted.trim()
        val full = name.trim()
        return short.isNotEmpty() && full.startsWith(short, ignoreCase = true) && full.getOrNull(short.length)?.isLetterOrDigit() != true
    }

    /** "war" is in "War in space" and "wars", not in "software". */
    fun mentions(text: String, term: String): Boolean = pattern(listOf(term)).containsMatchIn(text)

    private fun pattern(terms: List<String>): Regex = patterns.getOrPut(terms) {
        val any = terms.joinToString("|") { Regex.escape(it.trim()) }
        Regex("(?<![\\p{L}\\p{N}])(?:$any)s?(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
    }

    /** One pattern per rule's words, not per video. */
    private val patterns = java.util.concurrent.ConcurrentHashMap<List<String>, Regex>()

    const val WINDOW = 10
    const val LESS = 1
    const val MORE = 4

    /** How far down a list a [com.morphix.core.api.RuleReport] looks. */
    const val REPORTED = 20
    private const val DAY_MS = 24L * 60 * 60 * 1000
}
