package com.morphix.core.kernel

import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.VideoItem
import com.morphix.data.local.FeedRepository
import com.morphix.data.local.ImportedHistory
import com.morphix.data.local.ImportedHistoryRepository
import com.morphix.data.local.Interest
import com.morphix.data.local.InterestProfileStore
import com.morphix.data.local.InterestSource
import com.morphix.data.local.RecommendationFeedback
import com.morphix.data.local.RelatedCacheRepository
import com.morphix.data.local.SubscriptionRepository
import com.morphix.data.local.VideoSignals
import com.morphix.data.youtube.VideoSource
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** One ranked card and the short "Why this" line that belongs with it. */
internal data class RankedVideo(val item: VideoItem, val reason: String?)

/**
 * One list made from the For you candidates: For you itself, or a filtered one such as a Discover
 * section. [key] tells lists apart, so what one has shown never moves videos in another. [accept]
 * gives the ids that pass the list's filters; null takes everything.
 */
internal class ForYouList(val key: String = MAIN, val accept: (suspend (List<VideoItem>) -> Set<String>)? = null) {
    companion object {
        const val MAIN = ""
    }
}

/**
 * Gathers the "For you" candidates and hands them to [ForYouRanker]. The candidates are gathered
 * and scored once ([Pool]) and each [ForYouList] is arranged from them. Related lists are kept on the
 * device ([RelatedCacheRepository]), so after the first run only newly watched videos cost a
 * network call. Uploads of channels the user watches often but does not follow (RSS, or the
 * channel's Videos tab now that YouTube's RSS is gone) and the trending page are cached in memory
 * for an hour. The user's "Not interested" and "Don't recommend channel" feedback is applied here.
 */
internal class ForYouFeed(
    private val videoSource: VideoSource,
    private val relatedCache: RelatedCacheRepository,
    private val feedRepository: FeedRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val labeler: InterestLabeler = InterestLabeler.None,
    private val interestProfile: InterestProfileStore? = null,
    /** The Takeout import, when there is one: a starting profile, never history. */
    private val importedHistory: ImportedHistoryRepository? = null,
    private val labelsEnabled: suspend () -> Boolean = { true },
    private val learningEnabled: suspend () -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
    /** Where the trending fetch runs, apart from the build that waits for it. */
    fetchContext: CoroutineContext = Dispatchers.IO
) {
    private val channelUploads = mutableMapOf<String, Pair<Long, List<VideoItem>>>()

    @Volatile private var trendingCache: Pair<Long, List<VideoItem>>? = null
    private var trendingFetch: Deferred<List<VideoItem>?>? = null
    private val fetchScope = CoroutineScope(SupervisorJob() + fetchContext)

    /** The cache age this build accepts: the hour TTLs, or [FRESH_TTL_MS] when fresh is asked for. */
    @Volatile private var ttl = Long.MAX_VALUE
    private val topicCache = mutableMapOf<String, Pair<Long, List<VideoItem>>>()

    /** What one list put near its top: in the last few builds, and all of [day]. */
    private class Shown(val at: Long, val recent: Set<String>, val day: Long, val today: Set<String>)

    /** Per [ForYouList.key]: what a refresh of that list moves down. */
    private val shownBy = mutableMapOf<String, Shown>()

    /** The day this process first built a list, and what had been near a top that day before it. */
    private var shownBefore: Pair<Long, Set<String>>? = null

    /** What a [Pool] was gathered from; the same inputs a moment later give the same pool. */
    private data class PoolInputs(
        val history: List<HistoryEntry>,
        val feedback: RecommendationFeedback,
        val feed: List<VideoItem>,
        val subscribed: Set<String>,
        val imports: List<String>
    )

    /** The scored candidates every list is made from, and what naming their reasons takes. */
    private class Pool(
        val inputs: PoolInputs,
        val builtAt: Long,
        val fresh: Boolean,
        val scored: List<ForYouRanker.Scored>,
        val trending: List<VideoItem>,
        val excluded: Set<String>,
        val watched: Set<String>,
        val titles: Map<String, String>,
        val importedSeeds: Set<String>
    )

    private var pool: Pool? = null

    /** One build at a time: lists on one screen share the first one's pool. */
    private val building = Mutex()

    /** The derived starting profile, rebuilt only when the import changes. */
    private var importedKey: String? = null
    private var importedProfile: ImportedProfile.Profile? = null

    suspend fun build(
        history: List<HistoryEntry>,
        feedback: RecommendationFeedback = RecommendationFeedback(),
        /** Asked for (pull-to-refresh, back to the app): network lists older than [FRESH_TTL_MS] are fetched again. */
        fresh: Boolean = false,
        list: ForYouList = ForYouList()
    ): List<RankedVideo> = building.withLock {
        val imported = runCatching { importedHistory?.history() }.getOrNull()
        val inputs = PoolInputs(
            history,
            feedback,
            feedRepository.feed.first().take(SUBSCRIPTION_UPLOADS),
            subscriptionRepository.subscriptions.first().map { it.channelId }.toSet(),
            imported?.batches.orEmpty().map { it.id + ":" + it.importedAt }
        )
        val ready = pool?.takeIf { it.inputs == inputs && clock() - it.builtAt in 0 until POOL_TTL_MS && (it.fresh || !fresh) }
            ?: gather(inputs, imported, fresh).also { pool = it }
        arrange(ready, list)
    }

    /** Gathers and scores everything that may be shown, for every list. */
    private suspend fun gather(inputs: PoolInputs, imported: ImportedHistory?, fresh: Boolean): Pool {
        val history = inputs.history
        val feedback = inputs.feedback
        val started = clock()
        ttl = if (fresh) FRESH_TTL_MS else Long.MAX_VALUE
        FeedLog.d("build: start, ${history.size} watches")
        val now = clock()
        // The Takeout import, if any, is a base layer: its seeds and channels fade as real
        // watching grows (P9c), and its videos never come back as recommendations.
        val profile = startingProfile(imported)
        val importedShare = imported?.importedAt?.let { ImportedProfile.share(it, history) } ?: 0.0
        val importedSeeds = profile?.seeds.orEmpty()
            .map { it.copy(weight = it.weight * importedShare) }
            .filter { it.weight >= ImportedProfile.MIN_SEED_WEIGHT }
        val importedTopics = profile?.topics.orEmpty()
        val candidates = ForYouRanker.seeds(history, now, count = ForYouRanker.SEED_COUNT * 2)
        val affinity = mergedAffinity(
            ForYouRanker.channelAffinity(history, now),
            profile?.affinity.orEmpty().map { it.copy(score = it.score * ImportedProfile.affinityShare(importedShare)) }
        )
        FeedLog.d("build: profile ready at ${clock() - started} ms")
        val subscribed = inputs.subscribed

        // Real watching gets the seed slots first; the import fills the rest, so a week of use
        // visibly outweighs it.
        val slots = candidates.take(ForYouRanker.SEED_COUNT) + importedSeeds.take(IMPORTED_SEEDS)

        // A removed interest stops feeding the feed: its seeds are dropped and the next strongest
        // watches take their place (fetched in a second pass, then checked again).
        fun topicKnown(signals: Map<String, VideoSignals>, id: String): String? =
            importedTopics[id]?.label ?: signals[id]?.let(::topicOf)
        fun muted(signals: Map<String, VideoSignals>, seed: ForYouRanker.Seed) =
            topicKnown(signals, seed.videoId)?.let { it in feedback.mutedTopics } == true
        var signals = withLabels(seedSignals(slots.map { it.videoId }), history, importedTopics.keys)
        var seeds = slots.filterNot { muted(signals, it) }
        val unfetched = seeds.map { it.videoId }.filter { it !in signals }
        if (unfetched.isNotEmpty()) {
            signals = signals + withLabels(seedSignals(unfetched), history, importedTopics.keys)
            seeds = seeds.filterNot { muted(signals, it) }
        }
        FeedLog.d("build: ${seeds.size} seeds ready at ${clock() - started} ms")
        val titles = history.associate { it.videoId to it.title } +
            imported?.watches.orEmpty().associate { it.videoId to it.title }
        val topics = signals.mapValues { (id, s) ->
            ForYouRanker.SeedTopics(s.category, s.tags, s.topic, titles[id].orEmpty())
        }.toMutableMap()
        importedTopics.forEach { (id, topic) -> if (id in topics) topics[id] = topic }
        val interests = ForYouRanker.interests(seeds.filter { it.videoId !in importedTopics }, topics)
        interestProfile?.publish(
            interests.map { (label, share) -> Interest(label, share, InterestSource.Watching) } +
                publishedImportedInterests(profile, seeds, importedTopics, importedShare)
        )

        val uploads = mutableListOf<ForYouRanker.Candidate>()
        inputs.feed
            .forEach { uploads += ForYouRanker.Candidate(it, ForYouRanker.Origin.Subscription) }
        frequentChannelUploads(affinity, subscribed + feedback.hiddenChannels, now)
            .forEach { uploads += ForYouRanker.Candidate(it, ForYouRanker.Origin.FrequentChannel) }
        FeedLog.d("build: ${uploads.size} channel uploads at ${clock() - started} ms")
        val trending = trending(now)
        FeedLog.d("build: ${trending.size} trending at ${clock() - started} ms")
        trending.forEach { uploads += ForYouRanker.Candidate(it, ForYouRanker.Origin.Trending) }
        // What watching says you like decides the topics; what is new decides the videos.
        val channelNames = history.associate { it.videoId to it.channelName.orEmpty() } +
            imported?.watches.orEmpty().associate { it.videoId to it.channelName.orEmpty() }
        val topicWords = ForYouRanker.topicWords(seeds, topics, channelNames)
        val searches = interests.filter { it.first !in feedback.mutedTopics }.take(TOPIC_QUERIES)
            .map { (label, share) -> Triple(label, share, ForYouRanker.topicQuery(label, topicWords[label].orEmpty())) }
        topicUploads(searches, now)
            .forEach { (label, share, item) -> uploads += ForYouRanker.Candidate(item, ForYouRanker.Origin.Topic, label, share) }

        FeedLog.d("build: topic searches done at ${clock() - started} ms")
        // What was offered near the top on earlier days and not watched makes room for the rest.
        val today = Math.floorDiv(now, DAY_MS)
        val importedIds = profile?.watchedIds.orEmpty()
        val watched = history.map { it.videoId }.toSet() + importedIds
        val fatigue = shownDays(today, watched)
            .mapValues { (_, days) -> days.count { it < today } }.filterValues { it > 0 }
        val excluded = watched + feedback.notInterested
        val scored = ForYouRanker.score(
            seeds = seeds,
            related = signals.mapValues { it.value.related },
            uploads = uploads,
            affinity = affinity,
            subscribed = subscribed,
            excluded = excluded,
            now = now,
            topics = topics,
            hiddenChannels = feedback.hiddenChannels,
            dislikedChannels = feedback.notInterestedChannels,
            fatigue = fatigue,
            jitter = ForYouRanker.DAILY_JITTER,
            channelNames = channelNames
        )
        FeedLog.d("build: ${scored.size} candidates in ${clock() - started} ms")
        return Pool(inputs, now, fresh, scored, trending, excluded, watched, titles, importedTopics.keys)
    }

    /** The days each video was near the top of a list, recent ones only, without what was watched. */
    private suspend fun shownDays(today: Long, watched: Set<String>): Map<String, List<Long>> =
        runCatching { relatedCache.shownDays() }.getOrDefault(emptyMap())
            .mapValues { (_, days) -> days.filter { it > today - SHOWN_KEEP_DAYS } }
            .filter { (id, days) -> days.isNotEmpty() && id !in watched }

    /** Makes one list from the pool and remembers what it put near its top. */
    private suspend fun arrange(pool: Pool, list: ForYouList): List<RankedVideo> {
        val now = clock()
        val feedback = pool.inputs.feedback
        val today = Math.floorDiv(now, DAY_MS)
        val shown = shownDays(today, pool.watched)
        val before = shownBefore ?: (today to shown.filterValues { today in it }.keys).also { shownBefore = it }
        // What the last few builds put at the top goes to the bottom on the next one (pull-to-
        // refresh, back to the app), so each brings up the next videos instead of the same list.
        // After a restart that memory is gone; what was near the top today stands in for it.
        val last = shownBy[list.key]
        val justShown = when {
            last != null && now - last.at < REFRESH_WINDOW_MS -> last.recent
            last != null -> last.today.takeIf { last.day == today }.orEmpty()
            before.first == today -> before.second intersect shown.keys
            else -> emptySet()
        }
        val passing = list.accept?.invoke(pool.scored.map { it.item })
        val candidates = if (passing == null) pool.scored else pool.scored.filter { it.item.id in passing }
        val ranked = ForYouRanker.arrange(candidates, now, justShown = justShown)
        val (unseen, seen) = ranked.partition { it.item.id !in justShown }
        val personal = (unseen + seen).map { scored ->
            RankedVideo(scored.item, reasonFor(scored, pool.titles, pool.importedSeeds))
        }
        // The ranker keeps only trending that matches what you watch. With little or nothing
        // watched yet (a new install, cleared data) that leaves an empty or near-empty feed, so
        // the rest is filled with trending as it is, behind everything personal.
        // A list that is short because of its own filters is not filled.
        val result = if (passing != null && pool.scored.size >= STARTER_MIN) {
            personal
        } else {
            val fill = list.accept?.invoke(pool.trending)?.let { ids -> pool.trending.filter { it.id in ids } } ?: pool.trending
            personal + starterFill(
                personal,
                fill,
                excluded = pool.excluded,
                hiddenChannels = feedback.hiddenChannels + feedback.notInterestedChannels
            )
        }
        runCatching { relatedCache.saveLastFeed(result.map { it.item }, list.key) }
        val top = result.take(SHOWN_TOP).map { it.item.id }
        val kept = last?.takeIf { now - it.at < REFRESH_WINDOW_MS }?.recent.orEmpty()
        // Once nearly everything has had its turn, start over.
        val recent = (kept + top).takeIf { it.size < result.size * 3 / 4 } ?: top.toSet()
        shownBy[list.key] = Shown(now, recent, today, last?.takeIf { it.day == today }?.today.orEmpty() + top)
        FeedLog.d("build: list '${list.key}' has ${result.size}, top ${result.take(3).map { it.item.title.take(30) }}")
        val updated = shown.toMutableMap()
        top.forEach { id -> updated[id] = (updated[id].orEmpty() + today).distinct() }
        runCatching { relatedCache.saveShownDays(updated) }
        return result
    }

    /**
     * Trending videos that top up a feed shorter than [STARTER_MIN]: no Shorts, nothing watched or
     * dismissed, no hidden channel, and one video per channel so a single chart does not take over.
     */
    private fun starterFill(
        personal: List<RankedVideo>,
        trending: List<VideoItem>,
        excluded: Set<String>,
        hiddenChannels: Set<String>
    ): List<RankedVideo> {
        if (personal.size >= STARTER_MIN) return emptyList()
        val have = personal.map { it.item.id }.toMutableSet()
        val channels = mutableSetOf<String>()
        return trending.filter { item ->
            val key = ForYouRanker.channelKey(item.channelName, item.channelUrl, item.channelId)
            !item.isShort && item.id !in excluded && (key == null || key !in hiddenChannels) &&
                have.add(item.id) && (key == null || channels.add(key))
        }.take(STARTER_MIN - personal.size).map { RankedVideo(it, "Trending") }
    }

    /** The derived import profile, kept until the import changes. */
    private fun startingProfile(imported: ImportedHistory?): ImportedProfile.Profile? {
        if (imported == null) {
            importedKey = null
            importedProfile = null
            return null
        }
        val key = imported.batches.joinToString("|") { it.id + ":" + it.importedAt }
        if (key != importedKey) {
            importedKey = key
            importedProfile = ImportedProfile.build(imported)
        }
        return importedProfile
    }

    /** Real watching and the import, per channel: the stronger of the two wins. */
    private fun mergedAffinity(
        watched: List<ForYouRanker.ChannelAffinity>,
        imported: List<ForYouRanker.ChannelAffinity>
    ): List<ForYouRanker.ChannelAffinity> {
        if (imported.isEmpty()) return watched
        return (watched + imported).groupBy { it.key }.map { (_, group) ->
            val best = group.maxByOrNull { it.score }!!
            best.copy(
                channelId = group.firstNotNullOfOrNull { it.channelId },
                channelName = group.firstNotNullOfOrNull { it.channelName }
            )
        }.sortedByDescending { it.score }
    }

    /**
     * The imported interests that still have a seed in the feed. One the user never touches fades
     * out with its seeds; a muted one is already gone.
     */
    private fun publishedImportedInterests(
        profile: ImportedProfile.Profile?,
        seeds: List<ForYouRanker.Seed>,
        topics: Map<String, ForYouRanker.SeedTopics>,
        share: Double
    ): List<Interest> {
        if (profile == null || share < PUBLISHED_IMPORTED_SHARE) return emptyList()
        val live = seeds.mapNotNull { topics[it.videoId]?.label }.toSet()
        return profile.interests
            .filter { it.label in live && it.share > 0 }
            .map { Interest(it.label, it.share, InterestSource.Imported) }
    }

    private fun reasonFor(
        scored: ForYouRanker.Scored,
        titles: Map<String, String>,
        importedSeeds: Set<String>
    ): String? = when (scored.origin) {
        ForYouRanker.Origin.Subscription -> "From your subscriptions"

        ForYouRanker.Origin.FrequentChannel -> "From a channel you watch"

        ForYouRanker.Origin.Trending -> "Trending"

        ForYouRanker.Origin.Topic -> scored.topic.removePrefix("topic:").let { "New in $it" }

        ForYouRanker.Origin.Related -> {
            val seed = scored.group.removePrefix("seed:").takeIf { scored.group.startsWith("seed:") }
            val title = seed?.let { titles[it] }?.takeIf { it.isNotBlank() }
            when {
                seed != null && seed in importedSeeds -> "From your YouTube history"
                title == null -> "Because you watched a related video"
                title.length > 60 -> "Because you watched ${title.take(57)}…"
                else -> "Because you watched $title"
            }
        }
    }

    /**
     * The list the last [build] of [list] produced, kept on the device, minus what has been watched or
     * dismissed since. Shown at start while a new one is built.
     */
    suspend fun lastFeed(
        history: List<HistoryEntry>,
        feedback: RecommendationFeedback,
        list: String = ForYouList.MAIN
    ): List<VideoItem> {
        val imported = runCatching { importedHistory?.history() }.getOrNull()
        val gone = history.map { it.videoId }.toSet() + feedback.notInterested + imported?.watchedIds.orEmpty()
        return runCatching { relatedCache.lastFeed(list) }.getOrDefault(emptyList())
            .filter { item ->
                item.id !in gone &&
                    ForYouRanker.channelKey(item.channelName, item.channelUrl, item.channelId) !in feedback.hiddenChannels
            }
    }

    /**
     * Cached entries first; missing ones are fetched a few at a time, and the wait is bounded. One
     * stream extraction gives the related list, the category and the tags together.
     */
    private suspend fun seedSignals(videoIds: List<String>): Map<String, VideoSignals> {
        val cached = relatedCache.get(videoIds, RELATED_MAX_AGE_MS)
        val missing = videoIds.filter { it !in cached }
        if (missing.isEmpty()) return cached
        val fetched = mutableMapOf<String, VideoSignals>()
        val gate = Semaphore(FETCH_PARALLELISM)
        withTimeoutOrNull(FETCH_BUDGET_MS) {
            coroutineScope {
                missing.map { videoId ->
                    async {
                        gate.withPermit {
                            val details = runCatching { videoSource.streamDetails(videoId) }.getOrNull()
                            if (details != null) {
                                val signals = VideoSignals(details.related, details.category, details.tags)
                                synchronized(fetched) { fetched[videoId] = signals }
                                runCatching { relatedCache.put(videoId, signals) }
                            }
                        }
                    }
                }.awaitAll()
            }
        }
        return cached + synchronized(fetched) { fetched.toMap() }
    }

    /**
     * Recent uploads for each interest: a YouTube search for its name, two pages, keeping what was
     * uploaded in the last [TOPIC_MAX_AGE_DAYS] days. Cached an hour per interest; a slow or failed
     * search adds nothing.
     */
    private suspend fun topicUploads(searches: List<Triple<String, Double, String>>, now: Long): List<Triple<String, Double, VideoItem>> =
        coroutineScope {
            searches.map { (label, share, query) ->
                async {
                    val hit = synchronized(topicCache) { topicCache[query] }
                    val items = if (hit != null && now - hit.first < minOf(TOPIC_TTL_MS, ttl)) {
                        hit.second
                    } else {
                        val found = withTimeoutOrNull(TOPIC_TIMEOUT_MS) {
                            runCatching {
                                val first = videoSource.search(query, SearchFilter.Videos)
                                val pages = if (first.hasMore) listOf(first, first.nextPage()) else listOf(first)
                                pages.flatMap { page -> page.items.filterIsInstance<SearchResultItem.Video>().map { it.item } }
                            }.getOrNull()
                        }
                        val recent = found.orEmpty().filter { item ->
                            !item.isShort && item.uploadedAt?.let { now - it <= TOPIC_MAX_AGE_DAYS * DAY_MS } == true
                        }
                        if (found != null) synchronized(topicCache) { topicCache[query] = now to recent }
                        recent
                    }
                    items.map { Triple(label, share, it) }
                }
            }.awaitAll().flatten()
        }

    private suspend fun frequentChannelUploads(
        affinity: List<ForYouRanker.ChannelAffinity>,
        subscribed: Set<String>,
        now: Long
    ): List<VideoItem> {
        val channels = affinity
            .filter { it.channelId != null && it.channelId !in subscribed && it.score >= MIN_CHANNEL_AFFINITY }
            .take(FREQUENT_CHANNELS)
        return channels.flatMap { channel ->
            val id = channel.channelId!!
            val hit = synchronized(channelUploads) { channelUploads[id] }
            if (hit != null && now - hit.first < minOf(CHANNEL_TTL_MS, ttl)) return@flatMap hit.second
            val items = withTimeoutOrNull(CHANNEL_TIMEOUT_MS) {
                runCatching { videoSource.channelFeed(id, channel.channelName.orEmpty()).map { it.video } }
                    .recoverCatching { videoSource.channelVideos("https://www.youtube.com/channel/$id").items }
                    .getOrNull()
            } ?: return@flatMap hit?.second.orEmpty()
            val recent = items.take(UPLOADS_PER_CHANNEL)
            synchronized(channelUploads) { channelUploads[id] = now to recent }
            recent
        }
    }

    private fun topicOf(signals: VideoSignals): String? = signals.topic ?: signals.category

    /**
     * Asks the labeller to name the topic of seeds that have none yet, at most once per video
     * (labels are stored with the cached signals). Failures and timeouts leave them unlabelled.
     */
    private suspend fun withLabels(
        signals: Map<String, VideoSignals>,
        history: List<HistoryEntry>,
        knownTopics: Set<String> = emptySet()
    ): Map<String, VideoSignals> {
        if (labeler === InterestLabeler.None || !labelsEnabled()) return signals
        val missing = signals.filter { (id, s) -> s.topic == null && id !in knownTopics }
        if (missing.isEmpty()) return signals
        val byId = history.associateBy { it.videoId }
        val inputs = missing.map { (videoId, s) ->
            LabelInput(videoId, byId[videoId]?.title.orEmpty(), byId[videoId]?.channelName, s.category, s.tags.take(LABEL_TAGS))
        }
        val known = (signals.values.mapNotNull { it.topic } + interestProfile?.interests?.value.orEmpty().map { it.label }).distinct()
        val labels = withTimeoutOrNull(LABEL_TIMEOUT_MS) {
            runCatching { labeler.label(inputs, known) }.getOrNull()
        }.orEmpty()
            .mapValues { it.value.trim().take(MAX_LABEL_LENGTH) }
            .filter { (id, label) -> id in missing && label.isNotEmpty() }
        if (labels.isEmpty()) return signals
        runCatching { relatedCache.setTopics(labels) }
        return signals.mapValues { (id, s) -> labels[id]?.let { s.copy(topic = it) } ?: s }
    }

    /**
     * The first trending page, at most once an hour. The fetch runs apart from the build: a slow
     * network gives up waiting after [TRENDING_WAIT_MS] (a blocking extractor call ignores a plain
     * timeout), and the fetch still lands in the cache for the next build.
     */
    private suspend fun trending(now: Long): List<VideoItem> {
        trendingCache?.let { (at, items) -> if (now - at < minOf(TRENDING_TTL_MS, ttl)) return items }
        val fetch = synchronized(this) {
            trendingFetch?.takeIf { it.isActive } ?: fetchScope.async {
                runCatching { videoSource.trending(null).items }
                    .onFailure { FeedLog.d("trending failed: ${it.javaClass.simpleName}: ${it.message}") }
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                    ?.also { trendingCache = clock() to it }
            }.also { trendingFetch = it }
        }
        return withTimeoutOrNull(TRENDING_WAIT_MS) { fetch.await() } ?: trendingCache?.second.orEmpty()
    }

    internal companion object {
        const val TRENDING_TTL_MS = 60 * 60 * 1000L

        const val TRENDING_WAIT_MS = 12_000L

        /** A feed shorter than this is topped up with trending ([starterFill]). */
        const val STARTER_MIN = 40
        const val LABEL_TIMEOUT_MS = 20_000L
        const val LABEL_TAGS = 10
        const val MAX_LABEL_LENGTH = 40

        /** A seed's related list is fetched again daily, so YouTube's newer suggestions come in. */
        const val RELATED_MAX_AGE_MS = 24L * 60 * 60 * 1000

        /** The first screenfuls of the feed: what counts as offered. */
        const val SHOWN_TOP = 12
        const val SHOWN_KEEP_DAYS = 14
        private const val DAY_MS = 24L * 60 * 60 * 1000
        const val FETCH_PARALLELISM = 4
        const val FETCH_BUDGET_MS = 25_000L
        const val SUBSCRIPTION_UPLOADS = 60
        const val FREQUENT_CHANNELS = 8
        const val TOPIC_QUERIES = 6

        /** How long a pool serves other lists: long enough for every list of one screen. */
        const val POOL_TTL_MS = 30_000L
        const val REFRESH_WINDOW_MS = 6 * 60 * 60 * 1000L
        const val FRESH_TTL_MS = 10 * 60 * 1000L
        const val TOPIC_MAX_AGE_DAYS = 30
        const val TOPIC_TTL_MS = 60 * 60 * 1000L
        const val TOPIC_TIMEOUT_MS = 10_000L
        const val MIN_CHANNEL_AFFINITY = 0.15

        /** Seed slots the Takeout import may fill; real watches always get theirs first. */
        const val IMPORTED_SEEDS = 18

        /** Below this share of a fresh watch, imported interests stop being listed in Settings. */
        const val PUBLISHED_IMPORTED_SHARE = 0.35
        const val UPLOADS_PER_CHANNEL = 5
        const val CHANNEL_TTL_MS = 60 * 60 * 1000L
        const val CHANNEL_TIMEOUT_MS = 8_000L
    }
}
