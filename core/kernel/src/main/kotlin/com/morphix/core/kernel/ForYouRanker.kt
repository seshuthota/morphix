package com.morphix.core.kernel

import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.VideoItem
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The "For you" ranking, kept free of I/O so it can be tested directly.
 *
 * 1. [seeds]: every watched video gets a weight from how much of it was watched and how long ago.
 *    The strongest ones (at most a few per channel) are the seeds whose related lists are read.
 * 2. [rank]: candidates come from those related lists, from subscription uploads, and from uploads
 *    of channels watched often. A video related to several seeds scores higher, as does a channel
 *    watched a lot, a fresh upload, a title that matches the words in the seeds' tags, and (a
 *    little) a popular one. Anything in history, Shorts, videos marked "Not interested" and
 *    channels marked "Don't recommend" are dropped; channels of not-interested videos rank lower.
 *    Trending videos only count when they match the interest words or a channel you watch.
 *    Past its first two entries a related list only counts what ties back to the seed or to the
 *    user ([onTopic]), and a seed whose topic no other seed shares counts half.
 * 3. The mix spreads the result out: a channel does not repeat within a few slots, no single seed
 *    and no single topic (the language model's name, else YouTube's category) supplies more than
 *    its share of any stretch, and fresh uploads are spread through the list.
 */
internal object ForYouRanker {

    data class Seed(val videoId: String, val channelKey: String?, val weight: Double)

    /** A channel the user watches, with its share of all watch weight (0..1). */
    data class ChannelAffinity(val key: String, val channelId: String?, val channelName: String?, val score: Double)

    enum class Origin { Related, Subscription, FrequentChannel, Trending, Topic, Rule }

    /**
     * A candidate that did not come from a related list. A [Origin.Topic] one is a recent upload
     * found by searching one of the user's interests: [topic] is that interest and [share] its
     * share of recent watching.
     */
    data class Candidate(val item: VideoItem, val origin: Origin, val topic: String? = null, val share: Double = 0.0)

    /**
     * [group] is the seed that found a related video (or the channel of an upload); [topic] is the
     * YouTube category of that seed, or the group when the category is unknown.
     */
    data class Scored(
        val item: VideoItem,
        val score: Double,
        val origin: Origin,
        val group: String,
        val topic: String = group,
        /** Ties back to the user's own watching or follows, not only to a related list. */
        val tied: Boolean = true
    )

    /** YouTube's category, the uploader's tags and the model's topic name for one seed video. */
    data class SeedTopics(
        val category: String?,
        val tags: List<String>,
        val label: String? = null,
        /** The seed's own title; with [tags] it decides what in its related list is on topic. */
        val title: String = ""
    ) {
        /** The topic used for balancing: the model's name when there is one, else the category. */
        val topic: String? get() = label ?: category
    }

    /**
     * Each topic's share of the seeds' weight, largest first: what "Your interests" shows. Seeds
     * without any topic are left out.
     */
    fun interests(seeds: List<Seed>, topics: Map<String, SeedTopics>, limit: Int = 12): List<Pair<String, Double>> {
        val totals = mutableMapOf<String, Double>()
        seeds.forEach { seed ->
            val topic = topics[seed.videoId]?.topic ?: return@forEach
            totals[topic] = totals.getOrDefault(topic, 0.0) + seed.weight
        }
        val sum = totals.values.sum().takeIf { it > 0 } ?: return emptyList()
        return totals.entries.sortedByDescending { it.value }.take(limit).map { it.key to it.value / sum }
    }

    /**
     * Interest words: the words inside each seed's tags ("rust programming tutorial" gives "rust" and
     * "programming"), counted within the seed so a word its uploader repeats counts more, then
     * weighted by the seed's weight. Words several strong watches share lead. Scaled so the
     * strongest word is 1; short and generic words are dropped.
     */
    fun interestTags(seeds: List<Seed>, topics: Map<String, SeedTopics>, limit: Int = INTEREST_TAGS): Map<String, Double> {
        val totals = mutableMapOf<String, Double>()
        seeds.forEach { seed ->
            val counts = topics[seed.videoId]?.tags.orEmpty()
                .flatMap(::words)
                .groupingBy { it }
                .eachCount()
            val most = counts.values.maxOrNull() ?: return@forEach
            counts.forEach { (word, count) ->
                totals[word] = totals.getOrDefault(word, 0.0) + seed.weight * (0.5 + 0.5 * count / most)
            }
        }
        val top = totals.values.maxOrNull()?.takeIf { it > 0 } ?: return emptyMap()
        return totals.entries.sortedByDescending { it.value }.take(limit).associate { it.key to it.value / top }
    }

    /**
     * What each interest is about, in the user's own watching: the words in the titles, tags and
     * channel names of its watches, each counted once per watch and weighted by the watch, strongest
     * first. Words of the label itself and words that tie anything to anything ("music", "songs")
     * are left out, so "Music" built from a-ha and Rick Astley gives "astley", "rick", "take"...
     */
    fun topicWords(
        seeds: List<Seed>,
        topics: Map<String, SeedTopics>,
        channels: Map<String, String> = emptyMap()
    ): Map<String, List<String>> {
        val totals = mutableMapOf<String, MutableMap<String, Double>>()
        seeds.forEach { seed ->
            val t = topics[seed.videoId] ?: return@forEach
            val label = t.topic ?: return@forEach
            val labelWords = words(label).toSet()
            val seen = (words(t.title) + t.tags.flatMap(::words) + words(channels[seed.videoId].orEmpty())).toSet()
            val bucket = totals.getOrPut(label) { mutableMapOf() }
            seen.filter { it !in labelWords && it !in LOOSE_WORDS }.forEach { word ->
                bucket[word] = bucket.getOrDefault(word, 0.0) + seed.weight
            }
        }
        return totals.mapValues { (_, words) -> words.entries.sortedByDescending { it.value }.map { it.key } }
    }

    /** The search for an interest's recent uploads: its label sharpened by its two strongest words. */
    fun topicQuery(label: String, words: List<String>): String = (listOf(label) + words.take(QUERY_WORDS)).joinToString(" ")

    /** How strongly a title matches the interest words, 0..1. */
    fun topicMatch(title: String, interests: Map<String, Double>): Double {
        if (interests.isEmpty()) return 0.0
        val total = words(title).toSet().sumOf { interests[it] ?: 0.0 }
        return min(total, 1.0)
    }

    internal fun words(text: String): List<String> =
        text.lowercase().split(NON_WORD).filter { it.length >= MIN_TAG_LENGTH && it !in GENERIC_WORDS && !it.all(Char::isDigit) }

    /**
     * How much one watch says about taste: finished counts fully, a quick skip barely counts. A
     * Short (a minute or less) is finished in seconds and YouTube's related list for it is mostly
     * unrelated popular videos, so it counts for a third.
     */
    fun engagement(entry: HistoryEntry): Double {
        val base = watchEngagement(entry)
        return if (entry.durationMs in 1..SHORT_MAX_MS) base * SHORT_FACTOR else base
    }

    private fun watchEngagement(entry: HistoryEntry): Double {
        if (entry.liked) return LIKED_ENGAGEMENT
        if (entry.completedAt != null) return 1.0
        val watched = entry.positionMs
        if (watched < QUICK_SKIP_MS) return 0.1
        if (entry.durationMs <= 0) return 0.5
        val fraction = watched.toDouble() / entry.durationMs
        return (0.2 + 0.8 * fraction).coerceIn(0.2, 1.0)
    }

    /** Halves every [RECENCY_HALF_LIFE_DAYS]. */
    fun recency(lastWatchedAt: Long, now: Long): Double {
        val days = max(0L, now - lastWatchedAt).toDouble() / DAY_MS
        return 0.5.pow(days / RECENCY_HALF_LIFE_DAYS)
    }

    fun weight(entry: HistoryEntry, now: Long): Double = engagement(entry) * recency(entry.lastWatchedAt, now)

    fun channelKey(name: String?, url: String?, id: String? = null): String? = id?.takeIf { it.isNotBlank() }
        ?: url?.let(::channelIdFromUrl)
        ?: url?.takeIf { it.isNotBlank() }?.trimEnd('/')?.lowercase()
        ?: name?.takeIf { it.isNotBlank() }?.lowercase()

    /** `UC…` from a /channel/ URL, null for handles and anything else. */
    fun channelIdFromUrl(url: String): String? = CHANNEL_ID.find(url)?.groupValues?.get(1)

    fun seeds(history: List<HistoryEntry>, now: Long, count: Int = SEED_COUNT, perChannel: Int = SEEDS_PER_CHANNEL): List<Seed> {
        val perChannelUsed = mutableMapOf<String, Int>()
        return history
            .map { Seed(it.videoId, channelKey(it.channelName, it.channelUrl), weight(it, now)) }
            .filter { it.weight >= MIN_SEED_WEIGHT }
            .sortedByDescending { it.weight }
            .filter { seed ->
                val key = seed.channelKey ?: return@filter true
                val used = perChannelUsed.getOrDefault(key, 0)
                if (used >= perChannel) return@filter false
                perChannelUsed[key] = used + 1
                true
            }
            .take(count)
    }

    fun channelAffinity(history: List<HistoryEntry>, now: Long): List<ChannelAffinity> {
        val totals = mutableMapOf<String, Double>()
        val ids = mutableMapOf<String, String?>()
        val names = mutableMapOf<String, String?>()
        history.forEach { entry ->
            val key = channelKey(entry.channelName, entry.channelUrl) ?: return@forEach
            totals[key] = totals.getOrDefault(key, 0.0) + weight(entry, now)
            ids.putIfAbsent(key, entry.channelUrl?.let(::channelIdFromUrl))
            names.putIfAbsent(key, entry.channelName)
        }
        val top = totals.values.maxOrNull()?.takeIf { it > 0 } ?: return emptyList()
        return totals.map { (key, total) -> ChannelAffinity(key, ids[key], names[key], total / top) }
            .sortedByDescending { it.score }
    }

    /**
     * Scores and mixes the candidates. [related] maps a seed id to its related list, in YouTube's
     * order. [subscribed] holds the channel keys of subscriptions.
     */
    fun rank(
        seeds: List<Seed>,
        related: Map<String, List<VideoItem>>,
        uploads: List<Candidate>,
        affinity: List<ChannelAffinity>,
        subscribed: Set<String>,
        excluded: Set<String>,
        now: Long,
        size: Int = POOL_SIZE,
        topics: Map<String, SeedTopics> = emptyMap(),
        hiddenChannels: Set<String> = emptySet(),
        dislikedChannels: Set<String> = emptySet(),
        fatigue: Map<String, Int> = emptyMap()
    ): List<VideoItem> = rankScored(
        seeds, related, uploads, affinity, subscribed, excluded, now, size, topics, hiddenChannels, dislikedChannels, fatigue
    ).map { it.item }

    /** [rank] keeping the origin and seed, for the card's "Why this" line. */
    internal fun rankScored(
        seeds: List<Seed>,
        related: Map<String, List<VideoItem>>,
        uploads: List<Candidate>,
        affinity: List<ChannelAffinity>,
        subscribed: Set<String>,
        excluded: Set<String>,
        now: Long,
        size: Int = POOL_SIZE,
        topics: Map<String, SeedTopics> = emptyMap(),
        hiddenChannels: Set<String> = emptySet(),
        dislikedChannels: Set<String> = emptySet(),
        /** Video id → earlier days it was near the top without being watched. */
        fatigue: Map<String, Int> = emptyMap(),
        /** How far [dailyNoise] may move a score; the feed uses [DAILY_JITTER], tests none. */
        jitter: Double = 0.0,
        /** Seed video id → its channel name, which counts toward [topicWords]. */
        channelNames: Map<String, String> = emptyMap(),
        /** The top of the list built a moment ago: a refresh moves these down. */
        justShown: Set<String> = emptySet()
    ): List<Scored> = arrange(
        score(
            seeds, related, uploads, affinity, subscribed, excluded, now,
            topics, hiddenChannels, dislikedChannels, fatigue, jitter, channelNames
        ),
        now,
        size,
        justShown
    )

    /**
     * One list out of the scored candidates: what it showed a moment ago goes down, then the mix.
     * Several lists (For you, a Discover section) share one [score] and are arranged apart.
     */
    fun arrange(
        scored: List<Scored>,
        now: Long,
        size: Int = POOL_SIZE,
        justShown: Set<String> = emptySet(),
        quotas: List<Quota> = emptyList()
    ): List<Scored> {
        if (quotas.isEmpty()) return arrangePlain(scored, now, size, justShown)
        // What was just shown follows the rest, in the same list: the shares and the channel gap
        // count across the seam, and a video that had to wait for its share gets its turn there.
        val (seen, unseen) = scored.partition { it.item.id in justShown }
        val first = mix(unseen, size, now, quotas)
        val placed = first.map { it.item.id }.toSet()
        return mix(unseen.filter { it.item.id !in placed } + seen, size, now, quotas, start = first)
    }

    /** A trending video that tops up a short list: nothing ties it to the user, so it ranks last. */
    fun filler(item: VideoItem): Scored {
        val group = "channel:${channelKey(item.channelName, item.channelUrl, item.channelId) ?: item.id}"
        return Scored(item, score = 0.0, Origin.Trending, group, topic = group, tied = false)
    }

    private fun arrangePlain(scored: List<Scored>, now: Long, size: Int, justShown: Set<String>): List<Scored> = mix(
        if (justShown.isEmpty()) {
            scored
        } else {
            scored.map { if (it.item.id in justShown) it.copy(score = it.score - JUST_SHOWN_PENALTY) else it }
                .sortedByDescending { it.score }
        },
        size,
        now
    )

    /** Every candidate that may be shown, best first, before any list is made of them. */
    internal fun score(
        seeds: List<Seed>,
        related: Map<String, List<VideoItem>>,
        uploads: List<Candidate>,
        affinity: List<ChannelAffinity>,
        subscribed: Set<String>,
        excluded: Set<String>,
        now: Long,
        topics: Map<String, SeedTopics> = emptyMap(),
        hiddenChannels: Set<String> = emptySet(),
        dislikedChannels: Set<String> = emptySet(),
        fatigue: Map<String, Int> = emptyMap(),
        jitter: Double = 0.0,
        channelNames: Map<String, String> = emptyMap()
    ): List<Scored> {
        val day = Math.floorDiv(now, DAY_MS)
        val interests = interestTags(seeds, topics)
        val topSeed = seeds.maxOfOrNull { it.weight }?.takeIf { it > 0 } ?: 1.0
        val affinityByKey = affinity.associate { it.key to it.score }

        // Relevance: each seed votes for its related videos, earlier positions vote more. A video
        // several seeds point at collects several votes; that overlap is the strongest signal.
        val relevance = mutableMapOf<String, Double>()
        val bestSeed = mutableMapOf<String, Pair<String, Double>>()
        val items = linkedMapOf<String, VideoItem>()
        // Videos that tie back to the user, not just to YouTube's list: only these get the full
        // freshness bonus and the fresh slots, so a related list's popular filler stays low.
        val tied = mutableSetOf<String>()
        val listedBy = mutableMapOf<String, Int>()
        seeds.forEach { seed -> related[seed.videoId].orEmpty().distinctBy { it.id }.forEach { listedBy.merge(it.id, 1, Int::plus) } }
        // A watch whose topic no other seed shares is a one-off: its related list counts for less.
        val topicCounts = seeds.mapNotNull { topics[it.videoId]?.topic }.groupingBy { it }.eachCount()
        seeds.forEach { seed ->
            val seedTopic = topics[seed.videoId]?.topic
            val oneOff = seedTopic != null && seeds.size > 2 && (topicCounts[seedTopic] ?: 0) <= 1
            val factor = if (oneOff) ONE_OFF_FACTOR else 1.0
            val seedWords = topics[seed.videoId]?.let { t -> (words(t.title) + t.tags.flatMap(::words)).toSet() }.orEmpty()
            related[seed.videoId].orEmpty().forEachIndexed { position, item ->
                val isTied = seedWords.isEmpty() || tiedToUser(item, seed, seedWords, listedBy, interests, affinityByKey, subscribed)
                if (position >= RELATED_HEAD && !isTied) return@forEachIndexed
                if (isTied) tied += item.id
                val vote = factor * (seed.weight / topSeed) / (1.0 + position * POSITION_DECAY)
                relevance[item.id] = relevance.getOrDefault(item.id, 0.0) + vote
                val best = bestSeed[item.id]
                if (best == null || vote > best.second) bestSeed[item.id] = seed.videoId to vote
                items.putIfAbsent(item.id, item)
            }
        }
        val origins = mutableMapOf<String, Origin>()
        items.keys.forEach { origins[it] = Origin.Related }
        val topicOf = mutableMapOf<String, Candidate>()
        uploads.forEach { candidate ->
            if (items.putIfAbsent(candidate.item.id, candidate.item) == null) origins[candidate.item.id] = candidate.origin
            if (candidate.topic != null) topicOf.putIfAbsent(candidate.item.id, candidate)
        }
        val topShare = uploads.maxOfOrNull { it.share }?.takeIf { it > 0 } ?: 1.0
        val topicWordLists = topicWords(seeds, topics, channelNames)
        val vocabulary = topicWordLists.mapValues { it.value.take(TOPIC_VOCABULARY).toSet() }
        val vocabularyTop = topicWordLists.mapValues { it.value.take(STRONG_WORDS).toSet() }
        // Words in many results of one interest's search describe the genre ("funny" in a comedy
        // search), not the user: they tie nothing.
        val genreWords = uploads.filter { it.origin == Origin.Topic && it.topic != null }.groupBy { it.topic!! }
            .mapValues { (_, found) ->
                val limit = max(GENRE_MIN_RESULTS, (found.size * GENRE_SHARE).toInt())
                found.flatMap { c -> (words(c.item.title) + words(c.item.channelName.orEmpty())).toSet() }
                    .groupingBy { it }.eachCount().filterValues { it >= limit }.keys
            }

        return items.values
            .filter { it.id !in excluded && !it.isShort }
            .mapNotNull { item ->
                val key = channelKey(item.channelName, item.channelUrl, item.channelId)
                if (key != null && key in hiddenChannels) return@mapNotNull null
                val channel = key?.let { affinityByKey[it] } ?: 0.0
                val isSubscribed = key != null && key in subscribed
                val origin = origins.getValue(item.id)
                val match = topicMatch(item.title, interests)
                // Trending only gets in when it is about something you watch, or from a channel
                // you watch or follow.
                if (origin == Origin.Trending && match < TRENDING_STRONG_MATCH && channel <= 0.0 && !isSubscribed) {
                    return@mapNotNull null
                }
                // A search result for an interest must tie back to what was watched in it: a word
                // from those watches' titles, tags or channels, or a channel the user watches.
                val searchedTopic = topicOf[item.id]?.topic
                if (origin == Origin.Topic && searchedTopic != null && channel <= 0.0 && !isSubscribed) {
                    val words = vocabulary[searchedTopic].orEmpty()
                    // One strong word ("astley"), or two of the rest: "funny" alone ties nothing.
                    val generic = genreWords[searchedTopic].orEmpty()
                    val found = (words(item.title) + words(item.channelName.orEmpty())).toSet().filter { it in words && it !in generic }
                    val strong = vocabularyTop[searchedTopic].orEmpty()
                    val matches = words.isEmpty() || found.size >= 2 || found.any { it in strong }
                    if (!matches) return@mapNotNull null
                }
                val isTied = origin != Origin.Related || item.id in tied
                val score = RELEVANCE_WEIGHT * min(relevance[item.id] ?: 0.0, RELEVANCE_CAP) +
                    CHANNEL_WEIGHT * channel +
                    (if (isSubscribed) SUBSCRIBED_BONUS else 0.0) +
                    FRESH_WEIGHT * (if (isTied) 1.0 else UNTIED_FRESH_FACTOR) * freshness(item.uploadedAt, now) +
                    POPULARITY_WEIGHT * popularity(item.viewCount) +
                    TOPIC_WEIGHT * match -
                    (if (key != null && key in dislikedChannels) DISLIKED_CHANNEL_PENALTY else 0.0) -
                    FATIGUE_PENALTY * min(fatigue[item.id] ?: 0, MAX_FATIGUE_DAYS) +
                    (if (jitter > 0.0) jitter * dailyNoise(item.id, day) else 0.0) +
                    TOPIC_SEARCH_WEIGHT * ((topicOf[item.id]?.share ?: 0.0) / topShare) -
                    (if (origin == Origin.Related && isStale(item.uploadedAt, now)) STALE_PENALTY else 0.0)
                // Related videos group by the seed that found them and take its category as their
                // topic; uploads group by channel.
                val seed = bestSeed[item.id]?.first
                val searched = topicOf[item.id]?.topic
                val group = seed?.let { "seed:$it" } ?: searched?.let { "topic:$it" } ?: "channel:${key ?: item.id}"
                val topic = (seed?.let { topics[it]?.topic } ?: searched)?.let { "topic:$it" } ?: group
                Scored(item, score, origin, group, topic, isTied)
            }
            .sortedByDescending { it.score }
    }

    /** Older than a year: a related list's evergreen pick, not something new. */
    private fun isStale(uploadedAt: Long?, now: Long): Boolean = uploadedAt != null && now - uploadedAt > STALE_AFTER_DAYS * DAY_MS

    /**
     * Whether something ties a related video to the user: it shares a word with the seed's title or
     * tags, comes from the seed's channel or a channel the user watches or follows, matches the
     * interest words, or another seed lists it too. Past its first few entries a related list drifts
     * into whatever is popular (news clips, kids' cartoons, unrelated shows), so a deeper entry
     * needs a tie to count at all; even near the top, one without a tie gets little freshness bonus.
     */
    private fun tiedToUser(
        item: VideoItem,
        seed: Seed,
        seedWords: Set<String>,
        listedBy: Map<String, Int>,
        interests: Map<String, Double>,
        affinity: Map<String, Double>,
        subscribed: Set<String>
    ): Boolean {
        if ((listedBy[item.id] ?: 0) > 1) return true
        val key = channelKey(item.channelName, item.channelUrl, item.channelId)
        if (key != null && (key == seed.channelKey || (affinity[key] ?: 0.0) > 0.0 || key in subscribed)) return true
        val titleWords = words(item.title)
        if (titleWords.any { it in seedWords }) return true
        return topicMatch(item.title, interests) >= TRENDING_MIN_MATCH
    }

    /**
     * Greedy mix: take the best candidate that does not break a rule. A channel waits [CHANNEL_GAP]
     * slots before it repeats; in any [GROUP_WINDOW] slots one seed fills at most [GROUP_SHARE] and
     * one topic (YouTube category) at most [TOPIC_SHARE] (both relaxed when nothing else is left). Every [UPLOAD_EVERY]th slot prefers an upload. When only
     * a channel that just appeared is left, the feed ends there rather than repeat it.
     *
     * [quotas] (the list's rules) go before every preference here except the channel gap: a slot
     * that is due to a rule goes to its best video, and a video over its share waits or stays out.
     *
     * The result begins with [start], a list already mixed, and goes on from it.
     */
    fun mix(
        scored: List<Scored>,
        size: Int,
        now: Long? = null,
        quotas: List<Quota> = emptyList(),
        start: List<Scored> = emptyList()
    ): List<Scored> {
        val remaining = scored.toMutableList()
        val out = start.toMutableList()
        val placed = start.mapTo(mutableListOf()) { it.item.id }
        val groupLimit = max(1, (GROUP_WINDOW * GROUP_SHARE).toInt())
        val topicLimit = max(1, (GROUP_WINDOW * TOPIC_SHARE).toInt())
        while (out.size < size && remaining.isNotEmpty()) {
            val recentChannels = out.takeLast(CHANNEL_GAP).map { channelOf(it) }.toSet()
            val window = out.takeLast(GROUP_WINDOW - 1)
            fun possible(s: Scored): Boolean = channelOf(s) !in recentChannels && quotas.all { it.allows(s.item.id, placed) }
            fun allowed(s: Scored): Boolean = possible(s) &&
                window.count { it.group == s.group } < groupLimit &&
                window.count { it.topic == s.topic } < topicLimit
            val wantUpload = (out.size + 1) % UPLOAD_EVERY == 0 && out.takeLast(UPLOAD_EVERY - 1).none { it.origin != Origin.Related }
            // Every other slot goes to something uploaded this week, when there is one.
            val wantFresh = now != null && out.size % 2 == 0
            val due = quotas.filter { it.due(placed) }.sortedByDescending { it.exact }
            val pick = due.firstNotNullOfOrNull { quota ->
                fun wanted(s: Scored) = s.item.id in quota.ids
                remaining.firstOrNull { wanted(it) && allowed(it) } ?: remaining.firstOrNull { wanted(it) && possible(it) }
            } ?: (
                if (wantFresh) {
                    remaining.firstOrNull { it.tied && it.origin != Origin.Trending && isFresh(it.item.uploadedAt, now!!) && allowed(it) }
                } else {
                    null
                }
                )
                ?: (if (wantUpload) remaining.firstOrNull { it.origin != Origin.Related && allowed(it) } else null)
                ?: remaining.firstOrNull(::allowed)
                ?: remaining.firstOrNull(::possible)
                ?: break
            remaining.remove(pick)
            out += pick
            placed += pick.item.id
        }
        return out
    }

    private fun isFresh(uploadedAt: Long?, now: Long): Boolean = uploadedAt != null && now - uploadedAt <= FRESH_SLOT_DAYS * DAY_MS

    private fun channelOf(s: Scored): String = channelKey(s.item.channelName, s.item.channelUrl, s.item.channelId) ?: s.item.id

    /**
     * A fixed value in [-1, 1] per video and day: near-equal videos change places from one day to
     * the next, but the order holds all day, so the list does not move while it is being used.
     */
    fun dailyNoise(videoId: String, day: Long): Double {
        // SplitMix64 over (video, day): neighbouring days give unrelated values.
        var z = videoId.hashCode().toLong() * -0x61c8864680b583ebL + day * 0x5DEECE66DL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        z = z xor (z ushr 31)
        return (z ushr 11).toDouble() / (1L shl 53) * 2 - 1
    }

    /** 1 for today, halving every week; 0.3 when the date is unknown. */
    fun freshness(uploadedAt: Long?, now: Long): Double {
        if (uploadedAt == null) return UNKNOWN_FRESHNESS
        val days = max(0L, now - uploadedAt).toDouble() / DAY_MS
        return 0.5.pow(days / FRESH_HALF_LIFE_DAYS)
    }

    /** 0 at 1K views or fewer, 1 at 10M or more, on a log scale. */
    fun popularity(views: Long?): Double {
        if (views == null || views <= 0) return 0.0
        return ((log10(views.toDouble()) - 3.0) / 4.0).coerceIn(0.0, 1.0)
    }

    const val SEED_COUNT = 15
    const val SEEDS_PER_CHANNEL = 3
    const val POOL_SIZE = 200
    private const val MIN_SEED_WEIGHT = 0.02
    private const val QUICK_SKIP_MS = 30_000L
    private const val SHORT_MAX_MS = 65_000L
    private const val SHORT_FACTOR = 0.3
    private const val RECENCY_HALF_LIFE_DAYS = 14.0
    private const val FRESH_HALF_LIFE_DAYS = 7.0
    private const val UNKNOWN_FRESHNESS = 0.3
    private const val POSITION_DECAY = 0.15
    private const val RELEVANCE_CAP = 2.5
    private const val RELEVANCE_WEIGHT = 1.0
    private const val CHANNEL_WEIGHT = 0.5
    private const val SUBSCRIBED_BONUS = 0.25
    private const val FRESH_WEIGHT = 0.9
    private const val POPULARITY_WEIGHT = 0.1
    private const val TOPIC_WEIGHT = 0.4
    private const val TRENDING_MIN_MATCH = 0.3

    /** Trending is what everyone watches: it needs a clear match with your interest words. */
    private const val TRENDING_STRONG_MATCH = 0.6

    /** A like says a little more than a finished watch, which is 1. */
    private const val LIKED_ENGAGEMENT = 1.5
    private const val DISLIKED_CHANNEL_PENALTY = 0.4

    /** A recent upload found by searching an interest, scaled by that interest's share. */
    private const val TOPIC_SEARCH_WEIGHT = 0.6
    private const val STALE_PENALTY = 0.6
    private const val QUERY_WORDS = 2
    private const val JUST_SHOWN_PENALTY = 1.5
    private const val UNTIED_FRESH_FACTOR = 0.2
    private const val TOPIC_VOCABULARY = 25
    private const val STRONG_WORDS = 5
    private const val GENRE_SHARE = 0.25
    private const val GENRE_MIN_RESULTS = 3

    /** Words in nearly every title of a kind: they tie a search result to nothing in particular. */
    private val LOOSE_WORDS = setOf(
        "music", "song", "songs", "lyrics", "lyric", "audio", "live", "remastered", "4k", "hd", "remix",
        "episode", "episodes", "review", "reviews", "news", "update", "podcast", "show", "official", "full",
        "part", "vs", "day", "today", "week", "2024", "2025", "2026", "first", "time", "world", "more"
    )
    private const val STALE_AFTER_DAYS = 365
    private const val FRESH_SLOT_DAYS = 7

    /** Per earlier day a video was offered near the top and not watched, up to [MAX_FATIGUE_DAYS]. */
    private const val FATIGUE_PENALTY = 0.4
    private const val MAX_FATIGUE_DAYS = 4
    const val DAILY_JITTER = 0.15
    private const val TOPIC_SHARE = 0.5

    /** Entries of a related list that count without a tie to the user (see [onTopic]). */
    private const val RELATED_HEAD = 2

    /** Vote factor of a seed whose topic no other seed shares. */
    private const val ONE_OFF_FACTOR = 0.5
    private const val INTEREST_TAGS = 40
    private const val MIN_TAG_LENGTH = 3
    private val GENERIC_WORDS = setOf(
        "the", "and", "for", "with", "how", "you", "your", "what", "why", "this", "that", "from", "into",
        "video", "videos", "youtube", "new", "best", "easy", "learn", "tutorial", "tutorials", "guide",
        "beginner", "beginners", "full", "course", "explained", "shorts", "short", "viral", "trending",
        "tips", "tricks", "official", "vlog", "channel", "subscribe", "like", "make", "made", "way", "top",
        "about", "not", "just", "all", "can", "are", "was", "will", "one", "out", "now", "here", "who", "its"
    )
    private val NON_WORD = Regex("[^\\p{L}\\p{N}+#]+")
    private const val CHANNEL_GAP = 3
    private const val GROUP_WINDOW = 10
    private const val GROUP_SHARE = 0.4
    private const val UPLOAD_EVERY = 5
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private val CHANNEL_ID = Regex("/channel/(UC[\\w-]{22})")
}
