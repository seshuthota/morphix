package com.morphix.core.kernel

import com.morphix.data.local.ImportedHistory
import com.morphix.data.local.imports.ImportedSearch
import com.morphix.data.local.imports.ImportedWatch
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The starting profile from a Takeout import (P9b): what six years of watching says about taste,
 * expressed in the same terms [ForYouRanker] already uses.
 *
 * Takeout has no watch positions and most entries are old, so these never become history. Instead:
 * - channel affinity weighs rewatches and channels watched across many months;
 * - interests are specific words from titles, channel names and search queries ("rust", "blender",
 *   "camera"), never a broad label like "Tech";
 * - seeds are spread over those interests with a cap per interest and per channel, so the first
 *   feed is varied and only a few dozen related lists are fetched.
 *
 * The profile itself has no clock: [ForYouFeed] scales its seeds and affinity by [share], so real
 * watching takes over as the import fades.
 */
internal object ImportedProfile {

    /** An interest the import found, with the share of the import's weight behind it (0..1). */
    data class Interest(val label: String, val share: Double)

    data class Profile(
        /** Base weights 0..1; the caller applies the import's current share. */
        val seeds: List<ForYouRanker.Seed>,
        val affinity: List<ForYouRanker.ChannelAffinity>,
        val interests: List<Interest>,
        /** Seed video id → its interest label and title words, for the ranker. */
        val topics: Map<String, ForYouRanker.SeedTopics>,
        val watchedIds: Set<String>,
    )

    /**
     * The import's weight relative to a fresh watch: 1 right after the import, halving every
     * [HALF_LIFE_DAYS]. Real watches then outweigh it within a week or two of use.
     */
    fun share(importedAt: Long, now: Long): Double {
        val days = max(0L, now - importedAt).toDouble() / DAY_MS
        return 0.5.pow(days / HALF_LIFE_DAYS)
    }

    fun build(history: ImportedHistory, seedCount: Int = MAX_SEEDS): Profile? {
        val rows = history.watches.filter { it.watchCount > 0 || it.saved }
        if (rows.isEmpty()) return null
        val weights = rows.associate { it.videoId to weight(it) }
        val heaviest = weights.values.maxOrNull()?.takeIf { it > 0 } ?: return null

        val affinity = affinity(rows, weights)
        val titles = titles(rows)
        val interests = interests(rows, weights, history.searches, titles)
        val chosen = mutableSetOf<String>()
        val perChannel = mutableMapOf<String, Int>()
        val seeds = ArrayList<ForYouRanker.Seed>(seedCount)
        val topics = mutableMapOf<String, ForYouRanker.SeedTopics>()
        val total = interests.sumOf { it.score }.takeIf { it > 0 } ?: 1.0

        interests.forEach { interest ->
            var perInterest = 0
            for (row in interest.videos) {
                if (seeds.size >= seedCount || perInterest >= SEEDS_PER_INTEREST) break
                if (row.videoId in chosen) continue
                val channel = channelKey(row)
                if (channel != null && perChannel.getOrDefault(channel, 0) >= SEEDS_PER_CHANNEL) continue
                val base = ((weights[row.videoId] ?: 0.0) / heaviest).coerceIn(MIN_SEED_BASE, 1.0)
                seeds += ForYouRanker.Seed(row.videoId, channel, base)
                topics[row.videoId] = ForYouRanker.SeedTopics(
                    category = null,
                    tags = titles[row.videoId]?.words.orEmpty().take(LABEL_WORDS),
                    label = interest.label,
                    title = row.title,
                )
                chosen += row.videoId
                perInterest++
                if (channel != null) perChannel[channel] = perChannel.getOrDefault(channel, 0) + 1
            }
        }
        return Profile(
            seeds = seeds,
            affinity = affinity,
            interests = interests.map { Interest(it.label, it.score / total) },
            topics = topics,
            watchedIds = rows.map { it.videoId }.toSet(),
        )
    }

    /** One accepted interest: its name, its score and the videos behind it, strongest first. */
    private class InterestCandidate(val label: String, val score: Double, val videos: List<ImportedWatch>)

    /**
     * How much one imported video says: a rewatch counts more, a video watched across several
     * months more than a burst, and a playlist save more than a plain watch.
     */
    internal fun weight(row: ImportedWatch): Double {
        val repeats = if (row.watchCount > 1) 1.0 + REWATCH_WEIGHT * ln(row.watchCount.toDouble()) else 1.0
        val spread = 1.0 + SPREAD_WEIGHT * min(row.monthSpread, MAX_SPREAD_MONTHS).toDouble() / MAX_SPREAD_MONTHS
        val saved = if (row.saved) SAVED_WEIGHT else 1.0
        return repeats * spread * saved
    }

    /** Channels the import watched a lot, and across many months, not just in one phase. */
    private fun affinity(rows: List<ImportedWatch>, weights: Map<String, Double>): List<ForYouRanker.ChannelAffinity> {
        class Acc {
            var id: String? = null
            var name: String? = null
            var score = 0.0
        }

        val channels = LinkedHashMap<String, Acc>()
        rows.forEach { row ->
            val key = channelKey(row) ?: return@forEach
            val months = min(row.channelMonths, MAX_SPREAD_MONTHS).toDouble() / MAX_SPREAD_MONTHS
            val acc = channels.getOrPut(key) { Acc() }
            acc.id = acc.id ?: row.channelId
            acc.name = acc.name ?: row.channelName
            acc.score += (weights[row.videoId] ?: 1.0) * (1.0 + CHANNEL_SPREAD_WEIGHT * months)
        }
        val top = channels.values.maxOfOrNull { it.score }?.takeIf { it > 0 } ?: return emptyList()
        return channels.map { (key, acc) ->
            ForYouRanker.ChannelAffinity(key, acc.id, acc.name, acc.score / top)
        }.sortedByDescending { it.score }
    }

    private class Title(val text: String, val words: Set<String>)

    private fun titles(rows: List<ImportedWatch>): Map<String, Title> = rows.associate { row ->
        row.videoId to Title(
            row.title,
            (ForYouRanker.words(row.title) + ForYouRanker.words(row.channelName.orEmpty())).toSet(),
        )
    }

    /**
     * The words that split the import into specific interests. A word must appear in several videos
     * (so one odd title is not an interest) but not in most of them (that is a genre, not a taste),
     * and rare words count more than common ones. Words that mostly describe the same videos ("rust",
     * "ownership", "borrowing") merge into the strongest one, so "Tech" becomes "rust", "home lab"
     * or "camera reviews" rather than a list of near-synonyms. Search queries only lift words the
     * watching already shows: they add no interests of their own and no seeds.
     */
    private fun interests(
        rows: List<ImportedWatch>,
        weights: Map<String, Double>,
        searches: List<ImportedSearch>,
        titles: Map<String, Title>,
    ): List<InterestCandidate> {
        val documents = mutableMapOf<String, Int>()
        val totals = mutableMapOf<String, Double>()
        rows.forEach { row ->
            val words = (ForYouRanker.words(row.title) + ForYouRanker.words(row.channelName.orEmpty())).toSet()
            val weight = weights[row.videoId] ?: 0.0
            words.forEach { word ->
                documents[word] = documents.getOrDefault(word, 0) + 1
                totals[word] = totals.getOrDefault(word, 0.0) + weight
            }
        }
        searches.forEach { query ->
            ForYouRanker.words(query.text).distinct().forEach { word ->
                if (word in totals) totals[word] = totals.getOrDefault(word, 0.0) + SEARCH_WEIGHT
            }
        }
        val maxDocuments = max(MIN_INTEREST_VIDEOS, (rows.size * MAX_INTEREST_SHARE).toInt())
        val scored = totals.entries
            .mapNotNull { (word, total) ->
                val seen = documents[word] ?: 0
                if (word in WEAK_WORDS) return@mapNotNull null
                if (seen < MIN_INTEREST_VIDEOS || seen > maxDocuments) return@mapNotNull null
                word to total / (1.0 + ln(seen.toDouble()))
            }
            .sortedByDescending { it.second }

        val accepted = mutableListOf<InterestCandidate>()
        val acceptedVideos = mutableListOf<Set<String>>()
        for ((word, score) in scored) {
            if (accepted.size >= INTEREST_LIMIT) break
            val videos = rows.filter { titles[it.videoId]?.words?.contains(word) == true }
                .sortedByDescending { weights[it.videoId] ?: 0.0 }
            val ids = videos.map { it.videoId }.toSet()
            // A word that describes mostly the same videos as an accepted one is part of it, and
            // so is a plural of it ("ufo"/"ufos").
            if (acceptedVideos.any { existing -> (existing intersect ids).size * 2 >= ids.size }) continue
            if (accepted.any { it.label == "${word}s" || "${it.label}s" == word }) continue
            accepted += InterestCandidate(word, score, videos)
            acceptedVideos += ids
        }
        return accepted
    }

    private fun channelKey(row: ImportedWatch): String? = ForYouRanker.channelKey(
        row.channelName,
        row.channelId?.let { "https://www.youtube.com/channel/$it" },
        row.channelId,
    )

    /** Right after the import its seeds matter as much as a fresh complete watch. */
    const val HALF_LIFE_DAYS = 14.0

    /** Below this the import no longer proposes seeds; real watching stands alone. */
    const val MIN_SEED_WEIGHT = 0.05
    const val MAX_SEEDS = 24
    private const val SEEDS_PER_INTEREST = 2
    private const val SEEDS_PER_CHANNEL = 3
    private const val INTEREST_LIMIT = 12
    private const val MIN_INTEREST_VIDEOS = 3
    private const val MAX_INTEREST_SHARE = 0.5
    private const val LABEL_WORDS = 12
    private const val REWATCH_WEIGHT = 0.6
    private const val SPREAD_WEIGHT = 0.5
    private const val CHANNEL_SPREAD_WEIGHT = 0.8
    private const val MAX_SPREAD_MONTHS = 12
    private const val SAVED_WEIGHT = 1.4
    private const val MIN_SEED_BASE = 0.25
    private const val SEARCH_WEIGHT = 0.6

    /**
     * Words that describe how something is published rather than what it is about. A news channel
     * and a live stream are not two tastes.
     */
    private val WEAK_WORDS = setOf(
        "news", "live", "podcast", "podcasts", "world", "today", "tonight", "breaking", "episode",
        "episodes", "interview", "interviews", "clip", "clips", "highlight", "highlights", "update",
        "updates", "stream", "streams", "watch", "commentary", "podcasten", "radio", "show", "shows"
    )
    private const val DAY_MS = 24 * 60 * 60 * 1000L
}
