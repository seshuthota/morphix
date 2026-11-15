package com.morphix.data.local.imports

import com.morphix.core.model.ChannelSummary

/** A candidate row produced by one of the import parsers. */
data class ImportedChannel(
    val channelId: String?,
    val url: String,
    val name: String?,
    val avatarUrl: String? = null,
)

/** Result of parsing an export file, before de-duplication and channel resolution. */
data class ParseOutcome(
    val channels: List<ImportedChannel> = emptyList(),
    val skipped: Int = 0,
    val failed: Int = 0,
    val errors: List<String> = emptyList(),
    val fatalError: String? = null,
) {
    val isFatal: Boolean get() = fatalError != null
}

/** A subscription that is ready to be written. */
data class PlannedSubscription(
    val channelId: String,
    val url: String,
    val name: String,
    val avatarUrl: String?,
)

/** Outcome of de-duplicating and resolving parsed rows. */
data class ImportPlan(
    val subscriptions: List<PlannedSubscription> = emptyList(),
    val skipped: Int = 0,
    val failed: Int = 0,
    val errors: List<String> = emptyList(),
)

/** Bounded error accumulator so a broken 10k-row export cannot exhaust memory. */
class ErrorLog(private val maxEntries: Int = 50) {
    private val entries = ArrayList<String>()

    fun add(message: String) {
        if (entries.size < maxEntries) entries += message
    }

    fun toList(): List<String> = entries.toList()
}

/** Resolves a channel URL to its full summary; injected so parsing stays testable. */
fun interface ChannelResolver {
    suspend fun resolve(url: String): ChannelSummary?
}
