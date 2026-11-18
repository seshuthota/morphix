package com.morphix.core.api

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/**
 * On-device usage for opt-in suggestions (plan P7, D9). Nothing here leaves the phone: the log
 * is read only by the suggestion rules, which turn it into change cards the user confirms.
 */
interface UsageRecorder {
    /** The data-bound components a screen showed (its selected tab's), once per open or tab switch. */
    fun sectionsShown(nodeIds: Collection<String>)

    /** The user tapped an item of [nodeId]. */
    fun itemClicked(nodeId: String)

    fun searched(query: String)

    object None : UsageRecorder {
        override fun sectionsShown(nodeIds: Collection<String>) = Unit

        override fun itemClicked(nodeId: String) = Unit

        override fun searched(query: String) = Unit
    }
}

/**
 * The usage log, as epoch days (days since 1970-01-01, local time). [shownDays] holds each day a
 * component was shown at most once; [clickDays] and [searches] hold one entry per tap or search.
 * Searches are keyed by their trimmed, lower-cased text.
 */
@Serializable
data class UsageLog(
    val shownDays: Map<String, List<Long>> = emptyMap(),
    val clickDays: Map<String, List<Long>> = emptyMap(),
    val searches: Map<String, List<Long>> = emptyMap(),
    /** Suggestion id → the day the user said "Not now"; offered again after a while. */
    val dismissed: Map<String, Long> = emptyMap(),
)

/** The log behind [UsageRecorder], for Settings: what it holds, "Not now", and today's day. */
interface UsageStore : UsageRecorder {
    /** Empty while recording is off; turning it off forgets what was kept. */
    val log: StateFlow<UsageLog>

    /** Today as an epoch day, in local time. */
    fun today(): Long

    /** "Not now" on a suggestion: it is not offered again for a while. */
    fun dismiss(suggestionId: String)
}
