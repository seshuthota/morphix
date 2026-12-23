package com.morphix.core.kernel

import com.morphix.core.api.ChannelSet
import com.morphix.core.api.LiveParams
import com.morphix.core.api.Query
import com.morphix.core.api.VideoFilters
import com.morphix.core.model.HistoryEntry
import com.morphix.data.local.CollectionRepository
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.ImportedHistory
import com.morphix.data.local.ImportedHistoryRepository
import com.morphix.data.local.SubscriptionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** The Takeout import as a starting profile, derived again only when the import changes. */
internal class StartingProfile(private val repository: ImportedHistoryRepository?) {
    private var key: String? = null
    private var profile: ImportedProfile.Profile? = null

    suspend fun history(): ImportedHistory? = runCatching { repository?.history() }.getOrNull()

    @Synchronized
    fun of(imported: ImportedHistory?): ImportedProfile.Profile? {
        val current = imported?.batches?.joinToString("|") { it.id + ":" + it.importedAt }
        if (current != key) {
            key = current
            profile = imported?.let { ImportedProfile.build(it) }
        }
        return profile
    }

    companion object {
        /** Real watching and the import, per channel: the stronger of the two wins. */
        fun affinity(
            history: List<HistoryEntry>,
            imported: ImportedHistory?,
            profile: ImportedProfile.Profile?,
            now: Long
        ): List<ForYouRanker.ChannelAffinity> {
            val watched = ForYouRanker.channelAffinity(history, now)
            if (profile == null) return watched
            val share = ImportedProfile.affinityShare(imported?.importedAt?.let { ImportedProfile.share(it, history) } ?: 0.0)
            val base = profile.affinity.map { it.copy(score = it.score * share) }
            if (base.isEmpty()) return watched
            return (watched + base).groupBy { it.key }.map { (_, group) ->
                val best = group.maxByOrNull { it.score }!!
                best.copy(
                    channelId = group.firstNotNullOfOrNull { it.channelId },
                    channelName = group.firstNotNullOfOrNull { it.channelName }
                )
            }.sortedByDescending { it.score }
        }
    }
}

/**
 * The channels of one [ChannelSet] right now. Not every row carries a channel id (a handle URL has
 * none), so names count too. A row whose channel is unknown is in no set.
 */
internal data class ChannelMatcher(val ids: Set<String>, val names: Set<String>, val inside: Boolean) {
    fun accepts(channelId: String?, channelName: String?): Boolean {
        val name = channelName?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (channelId == null && name == null) return false
        return (channelId in ids || name in names) == inside
    }
}

/**
 * What a query can say about the user that changes as they watch: channel sets and the last
 * finished video. The kernel works them out, so a definition never holds a copy of today's values.
 */
internal class LiveValues(
    private val history: HistoryRepository,
    private val subscriptions: SubscriptionRepository?,
    private val starting: StartingProfile,
    private val importChanges: Flow<Any> = flowOf(Unit),
    private val clock: () -> Long = System::currentTimeMillis,
    private val collections: CollectionRepository? = null
) {
    fun channels(set: ChannelSet): Flow<ChannelMatcher> = when (set) {
        ChannelSet.Subscribed -> (subscriptions?.subscriptions ?: flowOf(emptyList()))
            .map { list -> matcher(list.map { it.channelId to it.name }, inside = true) }

        else -> combine(history.history, importChanges) { entries, _ -> watchedChannels(set, entries) }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    /** What the channel filters of [filters] accept, all of them together; null when it has none. */
    fun channels(filters: VideoFilters): Flow<((channelId: String?, channelName: String?) -> Boolean)>? {
        val matchers = listOfNotNull(
            filters.channelSet?.let { channels(it) },
            filters.channelInCollection?.let { folder(it) },
        )
        if (matchers.isEmpty()) return null
        return combine(matchers) { all -> { id, name -> all.all { it.accepts(id, name) } } }
    }

    private fun folder(collectionId: String): Flow<ChannelMatcher> = (collections?.channels(collectionId) ?: flowOf(emptyList()))
        .map { list -> matcher(list.map { it.id to it.name }, inside = true) }
        .distinctUntilChanged()

    private suspend fun watchedChannels(set: ChannelSet, entries: List<HistoryEntry>): ChannelMatcher {
        val imported = starting.history()
        if (set == ChannelSet.MostWatched) {
            val top = StartingProfile.affinity(entries, imported, starting.of(imported), clock()).take(MOST_WATCHED)
            return matcher(top.map { it.channelId to it.channelName }, inside = true)
        }
        val watched = entries.map { it.channelUrl?.let(ForYouRanker::channelIdFromUrl) to it.channelName } +
            // A video only saved to a playlist was not watched.
            imported?.watches.orEmpty().filter { it.watchCount > 0 }.map { it.channelId to it.channelName }
        return matcher(watched, inside = false)
    }

    private fun matcher(channels: List<Pair<String?, String?>>, inside: Boolean) = ChannelMatcher(
        ids = channels.mapNotNull { it.first?.takeIf(String::isNotBlank) }.toSet(),
        names = channels.mapNotNull { it.second?.trim()?.lowercase()?.takeIf(String::isNotEmpty) }.toSet(),
        inside = inside
    )

    /**
     * [query] with its live params replaced by their values now, again on every change. Null while
     * there is no value (nothing finished yet).
     */
    fun resolve(query: Query): Flow<Query?> {
        if (query.params.values.none { it == LiveParams.LAST_FINISHED_VIDEO }) return flowOf(query)
        return history.history
            .map { entries -> entries.filter { it.completedAt != null }.maxByOrNull { it.completedAt ?: 0L }?.videoId }
            .distinctUntilChanged()
            .map { last ->
                last?.let { id ->
                    query.copy(params = query.params.mapValues { (_, value) -> if (value == LiveParams.LAST_FINISHED_VIDEO) id else value })
                }
            }
    }

    suspend fun resolveNow(query: Query): Query? = resolve(query).first()

    companion object {
        /** How many channels "the channels I watch most" means. */
        const val MOST_WATCHED = 10
    }
}
