package com.morphix.core.kernel

import com.morphix.core.api.RuleSource
import com.morphix.core.api.Sources
import com.morphix.core.api.TopicParams
import com.morphix.core.model.ChannelTab
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.Subscription
import com.morphix.core.model.VideoItem
import com.morphix.core.model.VideoSearchOptions
import com.morphix.core.model.VideoSearchOptions.Uploaded
import com.morphix.data.youtube.VideoSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Lists of videos fetched to be mixed: what a For you rule asks for ([RuleSupply]) and what a
 * `topic` feed is made from. Each is kept an hour.
 */
class VideoLists(private val videoSource: VideoSource, private val followed: suspend () -> List<Subscription> = { emptyList() }) {
    private val cache = mutableMapOf<RuleSource, Pair<Long, List<VideoItem>>>()
    private val permits = Semaphore(AT_ONCE)

    /** The list, an older one when it cannot be fetched now, or null when there is none at all. */
    internal suspend fun fetch(source: RuleSource, now: Long, maxAgeMs: Long = TTL_MS): List<VideoItem>? {
        val hit = synchronized(cache) { cache[source] }
        if (hit != null && now - hit.first < minOf(TTL_MS, maxAgeMs)) return hit.second
        val found = permits.withPermit {
            try {
                withTimeoutOrNull(TIMEOUT_MS) { load(source) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        } ?: return hit?.second
        synchronized(cache) {
            cache.values.removeAll { now - it.first >= TTL_MS }
            cache[source] = now to found
        }
        return found
    }

    /**
     * A feed about one subject: every search and channel of [params] in one list, the newest day
     * first and within a day what the searches put first. A search for new videos finds many nobody watched, so those count only when there is
     * little else, and when the period asked for has too few, the next longer one fills in (never
     * past [withinDays], which is the user's own limit). Null when nothing could be fetched.
     */
    suspend fun topic(params: Map<String, String>, withinDays: Int?, now: Long, maxAgeMs: Long = TTL_MS): List<VideoItem>? {
        val searches = TopicParams.list(params[TopicParams.SEARCHES]).take(TopicParams.MAX_SEARCHES)
        val channels = TopicParams.list(params[TopicParams.CHANNELS]).take(TopicParams.MAX_CHANNELS)
        val asked = Uploaded.entries.firstOrNull { it.id == params[TopicParams.UPLOADED] }
        var reached = false

        suspend fun all(sources: List<RuleSource>): List<List<VideoItem>> = coroutineScope {
            sources.map { async { fetch(it, now, maxAgeMs) } }.awaitAll()
        }.filterNotNull().also { if (it.isNotEmpty()) reached = true }

        val fromChannels = all(channels.map { RuleSource(Sources.CHANNEL_VIDEOS, mapOf("channel" to it)) })
            .flatMap { it.take(PER_CHANNEL_LIST) }
        val found = LinkedHashMap<String, VideoItem>()
        fromChannels.forEach { found[it.id] = it }
        val picked = found.keys.toSet()

        // The best place a search gave it: the further down, the less it is about the subject.
        val rank = mutableMapOf<String, Int>()
        fun recent(item: VideoItem) = withinDays == null || (item.uploadedAt?.let { now - it <= withinDays * DAY_MS } ?: false)
        fun usable() = found.values.filter { recent(it) && (it.id in picked || isWatched(it, now)) }
        if (searches.isNotEmpty()) {
            for (period in periods(asked, withinDays)) {
                all(searches.map { search(it, period) }).forEach { result ->
                    result.take(maxOf(PER_SEARCH, FROM_SEARCHES / searches.size)).forEachIndexed { at, item ->
                        found.putIfAbsent(item.id, item)
                        rank.merge(item.id, at, ::minOf)
                    }
                }
                if (usable().size >= ENOUGH) break
            }
        }
        if (!reached) return null
        val usable = usable()
        val rest = (found.values - usable.toSet()).filter(::recent).sortedByDescending { it.viewCount ?: 0L }
        val list = (usable + rest.take((FEW - usable.size).coerceAtLeast(0)))
            .sortedWith(
                compareBy<VideoItem> { item -> item.uploadedAt?.let { (now - it) / DAY_MS } ?: Long.MAX_VALUE }
                    .thenBy { rank[it.id] ?: 0 }.thenByDescending { it.viewCount ?: 0L }
            )
        // One busy channel must not take the top of a feed made from searches.
        if (searches.isEmpty()) return list
        val seen = mutableMapOf<String, Int>()
        val (first, later) = list.partition { item ->
            val channel = item.channelId ?: item.channelName ?: return@partition true
            seen.merge(channel, 1, Int::plus)!! <= PER_CHANNEL
        }
        return first + later
    }

    /** The period asked for and the longer ones, up to the first that covers [withinDays]. */
    private fun periods(asked: Uploaded?, withinDays: Int?): List<Uploaded> {
        val covering = withinDays?.let { days -> LENGTHS.firstOrNull { days <= it.second }?.first ?: Uploaded.Any }
        val start = listOfNotNull(asked ?: covering ?: TopicParams.DEFAULT_UPLOADED, covering).minBy { WIDER.indexOf(it) }
        val end = covering ?: Uploaded.Any
        return WIDER.subList(WIDER.indexOf(start), WIDER.indexOf(end) + 1).take(MAX_PERIODS)
    }

    private fun search(text: String, period: Uploaded) = RuleSource(
        Sources.SEARCH,
        if (period == Uploaded.Any) mapOf("text" to text) else mapOf("text" to text, VideoSearchOptions.UPLOADED to period.id),
    )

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
        val known = followed().filter { FeedRules.isNamed(wanted, it.name) }
        (known.firstOrNull { it.name.trim().equals(wanted, ignoreCase = true) } ?: known.firstOrNull())
            ?.let { return "https://www.youtube.com/channel/${it.channelId}" }
        // Only the channel of that name: the first result for a wrong name is somebody else.
        val found = videoSource.search(wanted, SearchFilter.Channels).items.filterIsInstance<SearchResultItem.Channel>()
            .map { it.item }.filter { FeedRules.isNamed(wanted, it.name) }
        return (found.firstOrNull { it.name.trim().equals(wanted, ignoreCase = true) } ?: found.firstOrNull())?.url
    }

    internal companion object {
        const val TTL_MS = 60 * 60 * 1000L

        /** Some people watched it; an unknown count is not a low one, and a new video needs time. */
        fun isWatched(item: VideoItem, now: Long): Boolean {
            val views = item.viewCount ?: return true
            val isNew = item.uploadedAt?.let { now - it < 2 * DAY_MS } == true
            return views >= if (isNew) MIN_VIEWS_NEW else MIN_VIEWS
        }

        private const val MIN_VIEWS = 1_000L
        private const val MIN_VIEWS_NEW = 200L

        /** Enough videos to stop looking further back. */
        private const val ENOUGH = 12

        /** With fewer than this, hardly watched videos are better than none. */
        private const val FEW = 8

        /** A search's first results are about its words, its last ones hardly. */
        private const val PER_SEARCH = 10
        private const val FROM_SEARCHES = 40
        private const val PER_CHANNEL_LIST = 15
        private const val PER_CHANNEL = 3
        private const val MAX_PERIODS = 3
        private const val AT_ONCE = 4
        private const val TIMEOUT_MS = 10_000L
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private val WIDER = listOf(Uploaded.Today, Uploaded.Week, Uploaded.Month, Uploaded.Year, Uploaded.Any)
        private val LENGTHS = listOf(Uploaded.Today to 1, Uploaded.Week to 7, Uploaded.Month to 30, Uploaded.Year to 365)
        private val CHANNEL_ID = Regex("UC[\\w-]{22}")
    }
}
