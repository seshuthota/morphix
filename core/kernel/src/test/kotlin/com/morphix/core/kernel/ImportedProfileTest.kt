package com.morphix.core.kernel

import com.morphix.core.model.HistoryEntry
import com.morphix.data.local.ImportedBatch
import com.morphix.data.local.ImportedHistory
import com.morphix.data.local.imports.ImportedSearch
import com.morphix.data.local.imports.ImportedWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportedProfileTest {

    private fun video(
        id: String,
        title: String,
        channelName: String,
        channelId: String = "UC$channelName".replace(" ", ""),
        watchCount: Int = 1,
        monthSpread: Int = 1,
        channelMonths: Int = 1,
        saved: Boolean = false,
    ) = ImportedWatch(
        videoId = id,
        title = title,
        channelId = channelId,
        channelName = channelName,
        watchedAt = 1_700_000_000_000,
        watchCount = watchCount,
        monthSpread = monthSpread,
        channelMonths = channelMonths,
        saved = saved,
    )

    private fun history(
        rows: List<ImportedWatch>,
        searches: List<String> = emptyList(),
        importedAt: Long = 0L,
    ) = ImportedHistory(
        batches = listOf(ImportedBatch("batch", importedAt, rows.size, 0, 0, searches.size)),
        watches = rows,
        searches = searches.map { ImportedSearch(it, 0L) },
    )

    @Test
    fun `interests are specific words and seeds spread over them`() {
        val rows = buildList {
            repeat(4) { add(video("rust$it", "Rust ownership and borrowing $it", "RustHub")) }
            repeat(4) { add(video("blender$it", "Blender geometry nodes tutorial $it", "BlenderHub")) }
            repeat(4) { add(video("camera$it", "Camera reviews: portrait lenses $it", "CameraHub")) }
        }

        val profile = ImportedProfile.build(history(rows))!!

        val labels = profile.interests.map { it.label }
        assertTrue("rust is an interest: $labels", "Rust ownership" in labels)
        assertTrue("blender is an interest: $labels", "Blender geometry" in labels)
        assertTrue("camera is an interest: $labels", "Camera reviews" in labels)
        assertEquals(
            "near-synonyms merge into one interest",
            setOf("Rust ownership", "Blender geometry", "Camera reviews"),
            profile.topics.values.map { it.label }.toSet()
        )
        assertEquals(6, profile.seeds.size)
        assertEquals(3, profile.seeds.mapNotNull { it.channelKey }.toSet().size)
        assertEquals("every imported video joins the already-watched filter", 12, profile.watchedIds.size)
        assertTrue(profile.seeds.all { it.weight in 0.25..1.0 })
        // Titles are kept for the "Why this" line and the seed's words.
        assertEquals("Rust ownership and borrowing 0", profile.topics.getValue("rust0").title)
    }

    @Test
    fun `format words are not interests and a plural folds into its singular`() {
        val rows = buildList {
            repeat(4) { add(video("ufo$it", "UFO sighting news live $it", "Sky Watch")) }
            repeat(4) { add(video("coffee$it", "Coffee brewing tips $it", "Coffee Lab")) }
        }

        val profile = ImportedProfile.build(history(rows))!!

        val labels = profile.interests.map { it.label }
        assertTrue("ufo is an interest: $labels", "UFO sighting" in labels)
        assertTrue("coffee is an interest: $labels", "Coffee brewing" in labels)
        assertTrue("news is not: $labels", labels.none { "news" in it.lowercase() })
        assertTrue("live is not: $labels", labels.none { "live" in it.lowercase() })
        assertTrue("a plural folds into the singular: $labels", labels.none { "ufos" in it.lowercase() })
    }

    @Test
    fun `a channel is capped and an interest keeps two seeds`() {
        val rows = (0 until 6).map { video("rust$it", "Rust talk $it", "OneRustChannel") } +
            (0 until 6).map { video("other$it", "Blender nodes $it", "BlenderChannel") }

        val profile = ImportedProfile.build(history(rows))!!

        assertEquals("at most two seeds per interest and three per channel", 4, profile.seeds.size)
        assertEquals(2, profile.seeds.count { it.channelKey == "UCOneRustChannel" })
        assertEquals(2, profile.seeds.count { it.channelKey == "UCBlenderChannel" })
    }

    @Test
    fun `a channel watched across many months outranks a one-month burst`() {
        val steady = (0 until 4).map { video("steady$it", "Home lab tour $it", "Steady Channel", channelMonths = 12) }
        val burst = (0 until 4).map { video("burst$it", "Home lab tour $it", "Burst Channel", channelMonths = 1) }

        val profile = ImportedProfile.build(history(steady + burst))!!
        val top = profile.affinity.first()

        assertEquals("Steady Channel", top.channelName)
        assertEquals(1.0, top.score, 0.001)
    }

    @Test
    fun `rewatches, spread and saves weigh more than a plain watch`() {
        val plain = ImportedProfile.weight(video("a", "A", "C"))
        val rewatched = ImportedProfile.weight(video("b", "B", "C", watchCount = 4))
        val spread = ImportedProfile.weight(video("c", "C", "C", monthSpread = 6))
        val saved = ImportedProfile.weight(video("d", "D", "C", saved = true))

        assertTrue(rewatched > plain)
        assertTrue(spread > plain)
        assertTrue(saved > plain)
    }

    @Test
    fun `the import share halves every 25 full watches and ignores the calendar`() {
        val start = 1_000_000_000_000L
        val day = 24 * 60 * 60 * 1000L
        fun full(
            i: Int,
            at: Long
        ) = HistoryEntry("v$i", "T", durationMs = 600_000, positionMs = 600_000, lastWatchedAt = at, completedAt = at)

        assertEquals("nothing watched yet", 1.0, ImportedProfile.share(start, emptyList()), 0.001)
        assertEquals(0.5, ImportedProfile.share(start, (0 until 25).map { full(it, start + day) }), 0.001)
        assertEquals(0.25, ImportedProfile.share(start, (0 until 50).map { full(it, start + 90 * day) }), 0.001)
        assertEquals(
            "watches before the import do not count",
            1.0,
            ImportedProfile.share(
                start,
                (0 until 50).map {
                    full(it, start - day)
                }
            ),
            0.001
        )
        assertEquals("channels keep a floor", ImportedProfile.AFFINITY_FLOOR, ImportedProfile.affinityShare(0.0), 0.001)
    }

    @Test
    fun `interests ignore channel names and generic words, and name themselves by a phrase`() {
        val rows = buildList {
            repeat(4) { add(video("brew$it", "Cold brew coffee at home $it", "CNBC Make It")) }
            repeat(4) { add(video("ai$it", "AI agents with memory, building $it", "CNBC Make It")) }
            repeat(4) { add(video("mix$it", "India ${listOf("cricket", "weather", "trains", "elections")[it]} $it", "Daily $it")) }
        }

        val labels = ImportedProfile.build(history(rows))!!.interests.map { it.label }

        assertTrue("the channel name is not an interest: $labels", labels.none { it.contains("cnbc", ignoreCase = true) })
        assertTrue("a two-word phrase names an interest: $labels", "Cold brew" in labels)
        assertTrue("a capital acronym is kept: $labels", "AI agents" in labels)
        assertTrue("a word across unrelated videos ranks last: $labels", labels.indexOf("India") in listOf(-1, labels.lastIndex))
    }

    @Test
    fun `searches lift a word the watching already shows and add no interests of their own`() {
        val rows = listOf(
            video("rust1", "Rust ownership", "Rust Channel"),
            video("rust2", "Rust async", "Rust Channel"),
            video("rust3", "Rust errors", "Rust Channel"),
            video("cook1", "Bread baking", "Cooking Channel"),
            video("cook2", "Bread starter", "Cooking Channel"),
            video("cook3", "Bread oven", "Cooking Channel"),
        )

        val plain = ImportedProfile.build(history(rows))!!
        val searched = ImportedProfile.build(history(rows, searches = listOf("rust async", "home lab")))

        assertEquals("a search-only word is not an interest", plain.interests.map { it.label }, searched!!.interests.map { it.label })
        val before = plain.interests.single { it.label == "Rust" }.share
        val after = searched.interests.single { it.label == "Rust" }.share
        assertTrue("the searched word gains weight", after > before)
    }

    @Test
    fun `a search that matches nothing adds nothing`() {
        val rows = (0 until 4).map { video("rust$it", "Rust compiler $it", "Rust Channel") }

        val plain = ImportedProfile.build(history(rows))!!
        val searched = ImportedProfile.build(history(rows, searches = listOf("home lab")))

        assertEquals(plain.interests.map { it.label }, searched!!.interests.map { it.label })
        assertEquals(plain.seeds.map { it.videoId }, searched.seeds.map { it.videoId })
    }

    @Test
    fun `videos without titles still count as watched and add channels`() {
        val rows = listOf(
            video("gone1", "", "Removed Channel", channelMonths = 3),
            video("gone2", "", "Removed Channel", channelMonths = 3),
        )

        val profile = ImportedProfile.build(history(rows))!!

        assertTrue(profile.seeds.isEmpty())
        assertEquals(setOf("gone1", "gone2"), profile.watchedIds)
        assertEquals("Removed Channel", profile.affinity.single().channelName)
    }

    @Test
    fun `an empty import has no profile`() {
        assertNull(ImportedProfile.build(history(emptyList())))
    }
}
