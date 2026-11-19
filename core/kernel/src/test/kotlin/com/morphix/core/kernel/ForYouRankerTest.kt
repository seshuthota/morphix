package com.morphix.core.kernel

import com.morphix.core.model.HistoryEntry
import com.morphix.core.model.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForYouRankerTest {

    private val now = 100L * DAY

    private fun watched(id: String, channel: String, daysAgo: Double = 0.0, completed: Boolean = true, positionMs: Long = 600_000) =
        HistoryEntry(
            videoId = id,
            title = id,
            channelName = channel,
            channelUrl = "https://youtube.com/channel/UC${channel.padEnd(22, 'x')}",
            durationMs = 600_000,
            positionMs = positionMs,
            lastWatchedAt = now - (daysAgo * DAY).toLong(),
            completedAt = if (completed) 1L else null
        )

    private fun video(id: String, channel: String, views: Long? = 10_000, uploadedDaysAgo: Double? = 30.0) = VideoItem(
        id = id,
        url = "https://youtube.com/watch?v=$id",
        title = id,
        channelId = "UC${channel.padEnd(22, 'x')}",
        channelName = channel,
        viewCount = views,
        uploadedAt = uploadedDaysAgo?.let { now - (it * DAY).toLong() }
    )

    @Test
    fun `a finished recent watch outweighs a quick skip and an old one`() {
        val finished = ForYouRanker.weight(watched("a", "c"), now)
        val skipped = ForYouRanker.weight(watched("b", "c", completed = false, positionMs = 10_000), now)
        val old = ForYouRanker.weight(watched("d", "c", daysAgo = 28.0), now)
        assertTrue(finished > skipped * 5)
        assertEquals(0.25, old, 0.01)
    }

    @Test
    fun `a finished Short counts much less than a finished video`() {
        val short = watched("s", "c").copy(durationMs = 45_000, positionMs = 45_000)
        assertTrue(ForYouRanker.weight(short, now) < 0.5 * ForYouRanker.weight(watched("v", "c"), now))
    }

    @Test
    fun `seeds reach past the last three videos and cap each channel`() {
        val history = (1..6).map { watched("cook$it", "cooking", daysAgo = it * 0.01) } +
            (1..4).map { watched("rust$it", "rust", daysAgo = 1.0 + it) }
        val seeds = ForYouRanker.seeds(history, now)
        assertEquals(3, seeds.count { it.videoId.startsWith("cook") })
        assertEquals(3, seeds.count { it.videoId.startsWith("rust") })
    }

    @Test
    fun `a video related to several seeds ranks first and history is excluded`() {
        val seeds = ForYouRanker.seeds(listOf(watched("s1", "a"), watched("s2", "b")), now)
        val related = mapOf(
            "s1" to listOf(video("only1", "x"), video("both", "y"), video("s2", "b")),
            "s2" to listOf(video("only2", "z"), video("both", "y"))
        )
        val ranked = ForYouRanker.rank(seeds, related, emptyList(), emptyList(), emptySet(), setOf("s1", "s2"), now)
        assertEquals("both", ranked.first().id)
        assertFalse(ranked.any { it.id == "s2" })
    }

    @Test
    fun `the scored result keeps the origin and the seed that found the video`() {
        val seeds = ForYouRanker.seeds(listOf(watched("s1", "a")), now)
        val related = mapOf("s1" to listOf(video("r1", "x")))
        val scored = ForYouRanker.rankScored(
            seeds,
            related,
            emptyList(),
            emptyList(),
            emptySet(),
            emptySet(),
            now
        )
        val first = scored.first { it.item.id == "r1" }
        assertEquals(ForYouRanker.Origin.Related, first.origin)
        assertEquals("seed:s1", first.group)
    }

    @Test
    fun `a synthetic two-week history replays within the mix floors`() {
        val history = listOf("rust", "cooking", "guitar", "ai").flatMapIndexed { index, channel ->
            listOf(
                watched("$channel-old", channel, daysAgo = 4.0 + index),
                watched("$channel-new", channel, daysAgo = 0.2 + index * 0.1),
                watched("$channel-mid", channel, daysAgo = 2.0 + index * 0.5)
            )
        }
        val seeds = ForYouRanker.seeds(history, now)
        val channels = listOf("alpha", "beta", "gamma", "delta")
        val related = seeds.mapIndexed { seedIndex, seed ->
            seed.videoId to (1..12).map { i ->
                video("${seed.videoId}-$i", channels[(seedIndex + i) % channels.size])
            }
        }.toMap()

        fun run() = ForYouRanker.rankScored(
            seeds,
            related,
            emptyList(),
            emptyList(),
            emptySet(),
            emptySet(),
            now
        )
        val first = run()
        val second = run()
        assertEquals("the same inputs replay the same feed", first.map { it.item.id }, second.map { it.item.id })
        assertEquals("no video repeats", first.size, first.map { it.item.id }.toSet().size)
        first.windowed(3).forEach { window ->
            assertEquals("a channel waits three slots", 3, window.map { it.item.channelId }.toSet().size)
        }
        first.windowed(10).forEach { window ->
            window.groupingBy { it.group }.eachCount().values.forEach { count ->
                assertTrue("one seed supplies at most 4 of 10", count <= 4)
            }
        }
        assertTrue(first.isNotEmpty())
        assertTrue(first.all { it.origin == ForYouRanker.Origin.Related && it.group.startsWith("seed:") })
    }

    @Test
    fun `one binge does not take over the feed`() {
        val history = (1..3).map { watched("cook$it", "cooking$it") } + watched("rust", "rust", daysAgo = 3.0)
        val seeds = ForYouRanker.seeds(history, now)
        val related = seeds.associate { seed ->
            seed.videoId to (1..10).map { video("${seed.videoId}-r$it", "${seed.videoId}-ch$it") }
        }
        val ranked = ForYouRanker.rank(seeds, related, emptyList(), emptyList(), emptySet(), emptySet(), now)
        val firstTen = ranked.take(10)
        assertTrue("rust shows up near the top", firstTen.any { it.id.startsWith("rust-") })
        // No seed supplies more than 4 of any 10 slots.
        ranked.windowed(10).forEach { window ->
            window.groupBy { it.id.substringBefore("-r") }.values.forEach { assertTrue(it.size <= 4) }
        }
    }

    @Test
    fun `a channel does not repeat back to back`() {
        val seeds = ForYouRanker.seeds(listOf(watched("s", "a")), now)
        // YouTube lists them together; the mix pulls them apart.
        val related = mapOf("s" to (1..8).map { video("v$it", if (it <= 2) "same" else "other$it") })
        val ranked = ForYouRanker.rank(seeds, related, emptyList(), emptyList(), emptySet(), emptySet(), now)
        assertEquals(8, ranked.size)
        val positions = ranked.withIndex().filter { it.value.channelName == "same" }.map { it.index }
        assertTrue("same channel at $positions", positions[1] - positions[0] > 3)
    }

    @Test
    fun `the feed ends instead of repeating one channel`() {
        val seeds = ForYouRanker.seeds(listOf(watched("s", "a")), now)
        val related = mapOf("s" to listOf(video("x1", "other")) + (1..4).map { video("v$it", "same") })
        val ranked = ForYouRanker.rank(seeds, related, emptyList(), emptyList(), emptySet(), emptySet(), now)
        ranked.zipWithNext().forEach { (a, b) -> assertTrue(a.channelName != b.channelName) }
    }

    @Test
    fun `words shared by strong watches lead the interest profile`() {
        val seeds = ForYouRanker.seeds(listOf(watched("a", "c1"), watched("b", "c2"), watched("old", "c3", daysAgo = 30.0)), now)
        val topics = mapOf(
            "a" to ForYouRanker.SeedTopics("Science & Technology", listOf("rust axum", "Rust web development", "tutorial")),
            "b" to ForYouRanker.SeedTopics("Science & Technology", listOf("rust lang", "learn rust", "Tokio")),
            "old" to ForYouRanker.SeedTopics("Howto & Style", listOf("pizza dough"))
        )
        val interests = ForYouRanker.interestTags(seeds, topics)
        assertEquals(1.0, interests.getValue("rust"), 0.001)
        assertFalse("generic words are dropped", "tutorial" in interests || "learn" in interests)
        assertTrue(interests.getValue("pizza") < interests.getValue("axum"))
        assertEquals(1.0, ForYouRanker.topicMatch("Build a REST API in Rust!", interests), 0.001)
        assertEquals(0.0, ForYouRanker.topicMatch("Trusty old router", interests), 0.001)
    }

    @Test
    fun `deep related entries need a tie to the seed or the user`() {
        val seeds = ForYouRanker.seeds(listOf(watched("s", "techchan")), now)
        val topics =
            mapOf("s" to ForYouRanker.SeedTopics("Science & Technology", listOf("ipad mini", "oled"), title = "iPad mini OLED review"))
        val related = mapOf(
            "s" to listOf(
                video("head1", "x1"),
                video("head2", "x2"),
                video("cartoon", "kids").copy(title = "Cartoon compilation episode 12"),
                video("news", "newsdesk").copy(title = "Leaders meet at the summit"),
                video("match", "reviewer").copy(title = "iPad mini 8 long-term review"),
                video("samechannel", "techchan").copy(title = "Studio tour")
            )
        )
        val ranked = ForYouRanker.rank(seeds, related, emptyList(), emptyList(), emptySet(), emptySet(), now, topics = topics)
            .map { it.id }.toSet()
        assertEquals(setOf("head1", "head2", "match", "samechannel"), ranked)
    }

    @Test
    fun `a one-off watch counts less than a topic watched several times`() {
        val history = listOf(
            watched("t1", "tech1"),
            watched("t2", "tech2"),
            watched("t3", "tech3"),
            watched("odd", "vlogs")
        )
        val seeds = ForYouRanker.seeds(history, now)
        val topics = mapOf(
            "t1" to ForYouRanker.SeedTopics("Science & Technology", emptyList(), "Tech Reviews"),
            "t2" to ForYouRanker.SeedTopics("Science & Technology", emptyList(), "Tech Reviews"),
            "t3" to ForYouRanker.SeedTopics("Science & Technology", emptyList(), "Tech Reviews"),
            "odd" to ForYouRanker.SeedTopics("Entertainment", emptyList(), "Vlogging")
        )
        val related = mapOf(
            "t1" to listOf(video("techpick", "other1")),
            "odd" to listOf(video("vlogpick", "other2"))
        )
        val ranked = ForYouRanker.rank(seeds, related, emptyList(), emptyList(), emptySet(), emptySet(), now, topics = topics)
        assertEquals(listOf("techpick", "vlogpick"), ranked.map { it.id })
    }

    @Test
    fun `an upload matching your tags beats one that does not`() {
        val seeds = ForYouRanker.seeds(listOf(watched("s", "a")), now)
        val topics = mapOf("s" to ForYouRanker.SeedTopics("Science & Technology", listOf("rust")))
        val uploads = listOf(
            ForYouRanker.Candidate(video("cats", "sub1").copy(title = "Funny cats compilation"), ForYouRanker.Origin.Subscription),
            ForYouRanker.Candidate(video("rusty", "sub2").copy(title = "Rust async in 10 minutes"), ForYouRanker.Origin.Subscription)
        )
        val ranked = ForYouRanker.rank(seeds, emptyMap(), uploads, emptyList(), emptySet(), emptySet(), now, topics = topics)
        assertEquals(listOf("rusty", "cats"), ranked.map { it.id })
    }

    @Test
    fun `one category fills at most half of any ten slots while others are left`() {
        val history = (1..3).map { watched("tech$it", "tech$it") } + (1..2).map { watched("cook$it", "cook$it", daysAgo = 5.0) }
        val seeds = ForYouRanker.seeds(history, now)
        val topics = seeds.associate { seed ->
            seed.videoId to
                ForYouRanker.SeedTopics(if (seed.videoId.startsWith("tech")) "Science & Technology" else "Howto & Style", emptyList())
        }
        val related = seeds.associate { seed ->
            seed.videoId to (1..10).map { video("${seed.videoId}-r$it", "${seed.videoId}-ch$it") }
        }
        val ranked = ForYouRanker.rank(seeds, related, emptyList(), emptyList(), emptySet(), emptySet(), now, topics = topics)
        ranked.take(20).windowed(10).forEach { window ->
            assertTrue(window.count { it.id.startsWith("tech") } <= 5)
        }
    }

    @Test
    fun `hidden channels are dropped and disliked channels sink`() {
        val seeds = ForYouRanker.seeds(listOf(watched("s", "a")), now)
        val related = mapOf("s" to listOf(video("h", "hidden"), video("d", "disliked"), video("ok", "fine")))
        val ranked = ForYouRanker.rank(
            seeds, related, emptyList(), emptyList(), emptySet(), emptySet(), now,
            hiddenChannels = setOf(video("x", "hidden").channelId!!),
            dislikedChannels = setOf(video("x", "disliked").channelId!!)
        )
        assertEquals(listOf("ok", "d"), ranked.map { it.id })
    }

    @Test
    fun `trending only gets in when it matches your interests or channels`() {
        val seeds = ForYouRanker.seeds(listOf(watched("s", "a")), now)
        val topics = mapOf("s" to ForYouRanker.SeedTopics("Science & Technology", listOf("rust")))
        val trending = listOf(
            video("t1", "pop").copy(title = "Celebrity gossip roundup"),
            video("t2", "dev").copy(title = "Rust 2.0 announced"),
            video("t3", "a").copy(title = "Unrelated title from a channel you watch")
        ).map { ForYouRanker.Candidate(it, ForYouRanker.Origin.Trending) }
        val affinity = ForYouRanker.channelAffinity(listOf(watched("s", "a")), now)
        val ranked = ForYouRanker.rank(seeds, emptyMap(), trending, affinity, emptySet(), emptySet(), now, topics = topics)
        assertEquals(setOf("t2", "t3"), ranked.map { it.id }.toSet())
    }

    @Test
    fun `fresh subscription uploads are mixed in and shorts are dropped`() {
        val seeds = ForYouRanker.seeds(listOf(watched("s", "a")), now)
        val related = mapOf("s" to (1..12).map { video("r$it", "ch$it") })
        val uploads = listOf(
            ForYouRanker.Candidate(video("fresh", "sub", uploadedDaysAgo = 0.5), ForYouRanker.Origin.Subscription),
            ForYouRanker.Candidate(video("short", "sub2").copy(isShort = true), ForYouRanker.Origin.Subscription)
        )
        val ranked = ForYouRanker.rank(seeds, related, uploads, emptyList(), setOf("UC" + "sub".padEnd(22, 'x')), emptySet(), now)
        assertTrue(ranked.take(5).any { it.id == "fresh" })
        assertFalse(ranked.any { it.id == "short" })
    }

    @Test
    fun `a video offered for days without a watch makes room for the next`() {
        val seeds = ForYouRanker.seeds(listOf(watched("s", "a")), now)
        val related = mapOf("s" to (1..6).map { video("v$it", "ch$it") })
        val fresh = ForYouRanker.rank(seeds, related, emptyList(), emptyList(), emptySet(), emptySet(), now)
        assertEquals("v1", fresh.first().id)
        val tired = ForYouRanker.rank(seeds, related, emptyList(), emptyList(), emptySet(), emptySet(), now, fatigue = mapOf("v1" to 3))
        assertTrue("v1 moved down: ${tired.map { it.id }}", tired.indexOfFirst { it.id == "v1" } > 1)
        assertEquals(fresh.toSet(), tired.toSet())
    }

    @Test
    fun `the daily shuffle holds all day and changes the next day`() {
        val seeds = (1..4).map { ForYouRanker.Seed("s$it", "seedch$it", 1.0) }
        // Many near-equal candidates: four seeds, each listing videos of distinct channels.
        val related = seeds.associate { seed -> seed.videoId to (1..8).map { video("${seed.videoId}-v$it", "${seed.videoId}-ch$it") } }
        fun order(at: Long) = ForYouRanker.rank(
            seeds,
            related,
            emptyList(),
            emptyList(),
            emptySet(),
            emptySet(),
            at
        ).map { it.id }
        fun shuffled(at: Long) = ForYouRanker.rankScored(
            seeds,
            related,
            emptyList(),
            emptyList(),
            emptySet(),
            emptySet(),
            at,
            jitter = ForYouRanker.DAILY_JITTER
        ).map { it.item.id }
        assertEquals("tests and other callers get no noise", order(now), order(now + 3 * DAY))
        assertEquals("same day, same order", shuffled(now), shuffled(now + DAY / 3))
        assertTrue("a new day reorders", shuffled(now) != shuffled(now + DAY))
        assertEquals(shuffled(now).toSet(), shuffled(now + DAY).toSet())
    }

    @Test
    fun `a month without watching still leads with this week's uploads`() {
        val later = now + 30 * DAY
        // The last watch was a month ago, and its related lists are full of years-old favourites.
        val seeds = ForYouRanker.seeds(listOf(watched("s1", "a", daysAgo = 30.0)), later)
        val related = mapOf("s1" to (1..10).map { video("old$it", "oldch$it", views = 5_000_000, uploadedDaysAgo = -30.0 + 800 + it) })
        val topic = (1..10).map {
            ForYouRanker.Candidate(video("new$it", "newch$it", uploadedDaysAgo = -30.0 + it % 5), ForYouRanker.Origin.Topic, "Space", 1.0)
        }
        val feed = ForYouRanker.rankScored(seeds, related, topic, emptyList(), emptySet(), emptySet(), later)
        val top = feed.take(6)
        assertTrue("top: ${top.map { it.item.id }}", top.count { it.item.id.startsWith("new") } >= 4)
        assertEquals("new", feed.first().item.id.take(3))
        assertEquals("topic:Space", feed.first { it.origin == ForYouRanker.Origin.Topic }.topic)
    }

    @Test
    fun `an old related video ranks below a fresh one from the same list`() {
        val seeds = ForYouRanker.seeds(listOf(watched("s1", "a")), now)
        val related = mapOf("s1" to listOf(video("old", "x", uploadedDaysAgo = 900.0), video("fresh", "y", uploadedDaysAgo = 2.0)))
        val ranked = ForYouRanker.rank(seeds, related, emptyList(), emptyList(), emptySet(), emptySet(), now)
        assertEquals(listOf("fresh", "old"), ranked.map { it.id })
    }

    @Test
    fun `a topic search result must share words with what was watched in that topic`() {
        val seeds = listOf(ForYouRanker.Seed("s1", "a", 1.0), ForYouRanker.Seed("s2", "b", 1.0))
        val topics = mapOf(
            "s1" to ForYouRanker.SeedTopics(null, listOf("rick astley", "80s"), "Music", "Rick Astley - Never Gonna Give You Up"),
            "s2" to ForYouRanker.SeedTopics(null, listOf("a-ha", "synthpop"), "Music", "a-ha - Take On Me")
        )
        assertEquals(
            listOf("Music rick astley"),
            listOf(ForYouRanker.topicQuery("Music", ForYouRanker.topicWords(seeds, topics).getValue("Music")))
        )
        fun searched(id: String, title: String) =
            ForYouRanker.Candidate(video(id, "ch$id", uploadedDaysAgo = 1.0).copy(title = title), ForYouRanker.Origin.Topic, "Music", 1.0)
        val ranked = ForYouRanker.rank(
            seeds,
            emptyMap(),
            listOf(
                searched("tied", "Rick Astley live in London"),
                searched("synth", "Synthpop and 80s classics"),
                searched("onefar", "Best 80s workout"),
                searched("loose", "90s Hindi Love Songs Music Jukebox")
            ),
            emptyList(),
            emptySet(),
            emptySet(),
            now,
            topics = topics
        ).map { it.id }
        assertEquals(setOf("tied", "synth"), ranked.toSet())
    }

    @Test
    fun `a related list's fresh filler does not jump ahead of fresh videos tied to the watch`() {
        val seeds = listOf(ForYouRanker.Seed("s1", "a", 1.0))
        val topics = mapOf("s1" to ForYouRanker.SeedTopics(null, listOf("electric car"), "Cars", "China's electric cars"))
        val related = mapOf(
            "s1" to listOf(
                video("filler", "x", uploadedDaysAgo = 0.2).copy(title = "Pyramid black magic travel vlog"),
                video("old", "y", uploadedDaysAgo = 200.0).copy(title = "Best sedans of the decade"),
                video("tied", "z", uploadedDaysAgo = 1.0).copy(title = "Electric car deals this week")
            )
        )
        val scored = ForYouRanker.rankScored(seeds, related, emptyList(), emptyList(), emptySet(), emptySet(), now, topics = topics)
        assertEquals("tied", scored.first().item.id)
        assertFalse(scored.first { it.item.id == "filler" }.tied)
    }

    @Test
    fun `a word most results of a search share describes the genre and ties nothing`() {
        val seeds = listOf(ForYouRanker.Seed("s1", "a", 1.0))
        val topics = mapOf("s1" to ForYouRanker.SeedTopics(null, listOf("funny", "late night", "mullin"), "Comedy", "Trump and Mullin"))
        fun searched(id: String, title: String) =
            ForYouRanker.Candidate(video(id, "ch$id", uploadedDaysAgo = 1.0).copy(title = title), ForYouRanker.Origin.Topic, "Comedy", 1.0)
        val ranked = ForYouRanker.rank(
            seeds,
            emptyMap(),
            listOf(
                searched("p1", "Funny prank part one"),
                searched("p2", "Funny village drama"),
                searched("p3", "Funny uncle clip"),
                searched("p4", "Funny best moments"),
                searched("tied", "Mullin on late night")
            ),
            emptyList(),
            emptySet(),
            emptySet(),
            now,
            topics = topics
        ).map { it.id }
        assertEquals(listOf("tied"), ranked)
    }
}

private const val DAY = 24 * 60 * 60 * 1000L
