package com.morphix.core.kernel

import com.morphix.core.model.HistoryEntry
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
     * The import's weight relative to a fresh watch. It fades with use, not with the calendar: 1
     * right after the import, halving every [HALF_LIFE_WATCHES] full watches in Morphix since then
     * (a half-watched video counts half, see [ForYouRanker.engagement]). Weeks away from the app
     * keep the jump start; a week of real watching visibly outweighs it.
     */
    fun share(importedAt: Long, history: List<HistoryEntry>): Double {
        val watched = history.filter { it.lastWatchedAt > importedAt }.sumOf(ForYouRanker::engagement)
        return 0.5.pow(watched / HALF_LIFE_WATCHES)
    }

    /**
     * The channels the import knows never fade below [AFFINITY_FLOOR]: six years of coming back to a
     * channel stays a small, permanent part of the picture after the jump start is gone.
     */
    fun affinityShare(share: Double): Double = max(share, AFFINITY_FLOOR)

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

    /**
     * One title's interest words, in order: words of three letters or more (as [ForYouRanker.words]
     * keeps them) plus short acronyms written in capitals ("AI", "EV"), which are often the topic
     * itself. Channel names are left out: a channel is already an affinity, and a word like "cnbc"
     * or "bloomberg" names a source, not a taste. [pairs] are two kept words side by side in the
     * title ("cold brew", "shark tank"); [surface] remembers how each was written.
     */
    private class Title(val text: String, val words: Set<String>, val pairs: Set<String>, val surface: Map<String, String>)

    private fun titles(rows: List<ImportedWatch>): Map<String, Title> = rows.associate { row -> row.videoId to title(row.title) }

    private fun title(text: String): Title {
        val kept = withoutShowName(text).split(TOKEN_SPLIT).map { raw ->
            val lower = raw.lowercase()
            val keep = when {
                raw.length == 2 -> raw.all { it.isUpperCase() || it.isDigit() } && raw.any { it.isLetter() } && lower !in SHORT_STOP
                else -> ForYouRanker.words(raw).singleOrNull() == lower && lower !in WEAK_WORDS && lower !in FILLER_WORDS
            }
            if (keep) singular(lower) to raw else null
        }
        val words = kept.mapNotNull { it?.first }.toSet()
        val pairs = kept.zipWithNext().mapNotNull { (a, b) ->
            if (a == null || b == null || a.first == b.first) null else "${a.first} ${b.first}"
        }.toSet()
        val surface = kept.filterNotNull().associate { it.first to it.second }
        return Title(text, words, pairs, surface)
    }

    /**
     * A short tail after the last "|" is usually the show or channel ("... | Reality Check",
     * "... | Lex Fridman Podcast"): a source, not a topic, so it is left out.
     */
    private fun withoutShowName(text: String): String {
        val cut = text.lastIndexOf('|')
        if (cut <= 0) return text
        val tail = text.substring(cut + 1).trim().split(' ').filter { it.isNotBlank() }
        return if (tail.size <= SHOW_NAME_WORDS) text.substring(0, cut) else text
    }

    /** "ufos" and "ufo" are one word; a short or "ss" word is left alone. */
    private fun singular(word: String): String =
        if (word.length > 4 && word.endsWith('s') && !word.endsWith("ss")) word.dropLast(1) else word

    /**
     * The words that split the import into specific interests. A word must appear in several videos
     * (so one odd title is not an interest) but not in most of them (that is a genre, not a taste),
     * and rare words count more than common ones. A word must also hold together: the videos behind
     * it share other words ("coffee" with "brew", "ufo" with "disclosure"), while a word that runs
     * through unrelated videos ("india", "war", "build") is a backdrop, not an interest. Words that
     * mostly describe the same videos merge into the strongest one, and a two-word phrase names
     * the interest when most of its videos use it ("Cold brew", "Shark Tank"). Search queries only
     * lift words the watching already shows: they add no interests of their own and no seeds.
     */
    private fun interests(
        rows: List<ImportedWatch>,
        weights: Map<String, Double>,
        searches: List<ImportedSearch>,
        titles: Map<String, Title>,
    ): List<InterestCandidate> {
        val documents = mutableMapOf<String, Int>()
        val totals = mutableMapOf<String, Double>()
        val byWord = mutableMapOf<String, MutableList<ImportedWatch>>()
        rows.forEach { row ->
            val words = titles[row.videoId]?.words.orEmpty()
            val weight = weights[row.videoId] ?: 0.0
            words.forEach { word ->
                documents[word] = documents.getOrDefault(word, 0) + 1
                totals[word] = totals.getOrDefault(word, 0.0) + weight
                byWord.getOrPut(word) { mutableListOf() } += row
            }
        }
        searches.forEach { query ->
            title(query.text).words.forEach { word ->
                if (word in totals) totals[word] = totals.getOrDefault(word, 0.0) + SEARCH_WEIGHT
            }
        }
        val maxDocuments = max(MIN_INTEREST_VIDEOS, (rows.size * MAX_INTEREST_SHARE).toInt())
        val raw = totals.entries
            .mapNotNull { (word, total) ->
                val seen = documents[word] ?: 0
                if (seen < MIN_INTEREST_VIDEOS || seen > maxDocuments) return@mapNotNull null
                word to total / (1.0 + ln(seen.toDouble()))
            }
            .sortedByDescending { it.second }
            .take(COHESION_POOL)
        val scored = raw
            .map { (word, score) -> word to score * cohesion(word, byWord.getValue(word), titles) }
            .sortedByDescending { it.second }

        // Interests grow by merging: a word joins an accepted one when it is one of that one's
        // closest partners ("agents" with "AI", "uap" with "UFO"), when the accepted word is one of
        // its own, or when they mostly describe the same videos.
        class Group(
            val word: String,
            var score: Double,
            val partners: Set<String>,
            val ids: MutableSet<String>,
            val words: MutableSet<String>
        )
        val groups = mutableListOf<Group>()
        for ((word, score) in scored) {
            val videos = byWord.getValue(word)
            val ids = videos.map { it.videoId }.toSet()
            val partners = partners(word, videos, titles)
            val home = groups.firstOrNull { g ->
                word in g.partners.take(MERGE_PARTNERS) || g.word in partners.take(MERGE_OWN_PARTNERS) ||
                    (g.ids intersect ids).size >= MERGE_OVERLAP * min(g.ids.size, ids.size)
            }
            if (home != null) {
                home.words += word
                home.score += score * MERGED_SCORE
                continue
            }
            if (groups.size >= INTEREST_LIMIT) continue
            groups += Group(word, score, partners.toSet(), ids.toMutableSet(), mutableSetOf(word))
        }
        return groups.sortedByDescending { it.score }.map { g ->
            val videos = byWord.getValue(g.word)
            val label = label(g.word, videos, titles)
            // Seeds come from videos that carry the name: a "Shark Tank" interest should not seed
            // from a video about German tanks.
            val phrase = label.lowercase().split(' ').map(::singular).takeIf { it.size == 2 }?.joinToString(" ")
            val named = if (phrase == null) videos else videos.filter { titles[it.videoId]?.pairs?.contains(phrase) == true }
            InterestCandidate(label, g.score, named.ifEmpty { videos }.sortedByDescending { weights[it.videoId] ?: 0.0 })
        }
    }

    /** The words that most often share a title with [word], most common first. */
    private fun partners(word: String, videos: List<ImportedWatch>, titles: Map<String, Title>): List<String> {
        val counts = mutableMapOf<String, Int>()
        videos.forEach { row ->
            titles[row.videoId]?.words?.forEach { other -> if (other != word) counts[other] = counts.getOrDefault(other, 0) + 1 }
        }
        return counts.entries.sortedByDescending { it.value }.take(MERGE_PARTNERS).map { it.key }
    }

    /**
     * How much the videos behind [word] share other words: the average share of its videos that
     * carry each of its three most common partner words, as a factor from [MIN_COHESION] to 1.
     */
    private fun cohesion(word: String, videos: List<ImportedWatch>, titles: Map<String, Title>): Double {
        val partners = mutableMapOf<String, Int>()
        videos.forEach { row ->
            titles[row.videoId]?.words?.forEach { other -> if (other != word) partners[other] = partners.getOrDefault(other, 0) + 1 }
        }
        val top = partners.values.sortedDescending().take(COHESION_PARTNERS)
        val share = top.sum().toDouble() / (COHESION_PARTNERS * videos.size)
        return (share / COHESION_FULL).coerceIn(MIN_COHESION, 1.0)
    }

    /**
     * The interest's name as the titles write it: a two-word phrase with [word] when enough of its
     * videos use it, else the word itself ("UFO", "Coffee").
     */
    private fun label(word: String, videos: List<ImportedWatch>, titles: Map<String, Title>): String {
        val pairs = mutableMapOf<String, Int>()
        val forms = mutableMapOf<String, Int>()
        videos.forEach { row ->
            val t = titles[row.videoId] ?: return@forEach
            t.pairs.filter { it.split(' ').contains(word) }.forEach { pairs[it] = pairs.getOrDefault(it, 0) + 1 }
            t.surface.forEach { (w, s) ->
                val key = "$w|$s"
                forms[key] = forms.getOrDefault(key, 0) + 1
            }
        }
        fun written(w: String): String {
            val form = forms.filterKeys { it.substringBefore('|') == w }.maxByOrNull { it.value }?.key?.substringAfter('|') ?: w
            return if (form.length > 1 && form.all { it.isUpperCase() || it.isDigit() }) form else form.lowercase()
        }
        val best = pairs.maxByOrNull { it.value }
        val text = if (best != null && best.value >= max(MIN_INTEREST_VIDEOS, (videos.size * PAIR_SHARE).toInt())) {
            best.key.split(' ').joinToString(" ") { written(it) }
        } else {
            written(word)
        }
        return text.replaceFirstChar { it.uppercase() }
    }

    private fun channelKey(row: ImportedWatch): String? = ForYouRanker.channelKey(
        row.channelName,
        row.channelId?.let { "https://www.youtube.com/channel/$it" },
        row.channelId,
    )

    /** Full watches in Morphix that halve the import's weight. */
    const val HALF_LIFE_WATCHES = 25.0
    const val AFFINITY_FLOOR = 0.15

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
    private const val COHESION_POOL = 80
    private const val MERGE_PARTNERS = 8
    private const val MERGE_OWN_PARTNERS = 3
    private const val MERGE_OVERLAP = 0.3
    private const val MERGED_SCORE = 0.5
    private const val COHESION_PARTNERS = 3
    private const val COHESION_FULL = 0.25
    private const val MIN_COHESION = 0.2
    private const val PAIR_SHARE = 0.3
    private const val SHOW_NAME_WORDS = 4
    private val TOKEN_SPLIT = Regex("[^\\p{L}\\p{N}+#]+")

    /** Common English words that say nothing about a topic ("know", "than", "really"). */
    private val FILLER_WORDS = setOf(
        "know", "than", "then", "there", "their", "they", "them", "these", "those", "have", "has", "had",
        "been", "being", "does", "did", "doing", "done", "more", "most", "much", "many", "very", "really",
        "still", "ever", "every", "other", "some", "only", "also", "could", "would", "should", "over",
        "under", "back", "again", "get", "got", "gets", "going", "goes", "thing", "things", "people",
        "year", "years", "life", "real", "good", "bad", "big", "small", "ways", "want", "think", "need",
        "first", "last", "next", "everything", "something", "nothing", "anything", "never", "always",
        "better", "without", "inside", "behind", "while", "which", "were", "our", "his", "her", "him",
        "she", "when", "where", "after", "before", "because", "even", "most", "here", "there", "see",
        "say", "says", "said", "use", "using", "used", "work", "works", "working", "start", "into",
        "between", "against", "through", "until", "why", "really", "actually", "finally", "own", "same",
        "great", "huge", "little", "long", "high", "low", "old", "young", "right", "wrong", "end", "ever",
        "times", "days", "minutes", "hours", "part", "parts", "side", "look", "looks", "let", "lets",
        "come", "comes", "take", "takes", "give", "gives", "keep", "talk", "talks", "tell", "tells",
        "secret", "truth", "future", "story", "stories", "reveals", "revealed", "explains", "ceo", "founder",
        "model", "models", "experience", "lessons", "analysis"
    )

    /** Two-letter capitals that are not topics. */
    private val SHORT_STOP = setOf("us", "uk", "tv", "vs", "ft", "hd", "4k", "ep", "pt", "ok", "mr", "dr", "st", "jr", "ii")

    /**
     * Words that describe how something is published rather than what it is about. A news channel
     * and a live stream are not two tastes.
     */
    private val WEAK_WORDS = setOf(
        "news", "live", "podcast", "podcasts", "world", "today", "tonight", "breaking", "episode",
        "episodes", "interview", "interviews", "clip", "clips", "highlight", "highlights", "update",
        "updates", "stream", "streams", "watch", "commentary", "podcasten", "radio", "show", "shows"
    )
}
