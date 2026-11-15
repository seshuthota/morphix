package com.morphix.data.local.feed

import com.morphix.core.model.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedPolicyTest {
    private fun video(id: String, uploadedAt: Long?) = VideoItem(
        id = id,
        url = "https://www.youtube.com/watch?v=$id",
        title = id,
        uploadedAt = uploadedAt,
    )

    @Test
    fun `sorts newest first with undated items last`() {
        val records = listOf(
            FeedRecord(video("old", 1_000), fetchedAt = 5_000),
            FeedRecord(video("new", 3_000), fetchedAt = 3_000),
            FeedRecord(video("undated", null), fetchedAt = 9_000),
            FeedRecord(video("middle", 2_000), fetchedAt = 4_000),
        )

        val ordered = FeedPolicy.order(records)

        assertEquals(listOf("new", "middle", "old", "undated"), ordered.map { it.video.id })
    }

    @Test
    fun `deduplicates by video id keeping the best ranked row`() {
        val records = listOf(
            FeedRecord(video("a", 1_000), fetchedAt = 100),
            FeedRecord(video("a", 1_000), fetchedAt = 900),
            FeedRecord(video("b", 2_000), fetchedAt = 100),
        )

        val ordered = FeedPolicy.order(records)

        assertEquals(listOf("b", "a"), ordered.map { it.video.id })
        assertEquals(900L, ordered.last().fetchedAt)
    }

    @Test
    fun `retention drops items older than 45 days`() {
        val now = 10_000_000_000L
        val old = now - FeedPolicy.MAX_AGE_MS - 1
        val rows = listOf(
            FeedItemKey("old", uploadedAt = old, fetchedAt = now),
            FeedItemKey("fresh", uploadedAt = now - 1_000, fetchedAt = now),
            FeedItemKey("undated", uploadedAt = null, fetchedAt = now),
        )

        val retained = FeedPolicy.retainedIds(rows, now)

        assertFalse("old" in retained)
        assertTrue("fresh" in retained)
        assertTrue("undated" in retained)
    }

    @Test
    fun `retention keeps at most the configured number of newest items`() {
        val now = 10_000_000_000L
        val rows = (1..5).map {
            FeedItemKey("v$it", uploadedAt = now - it * 1_000, fetchedAt = now)
        }

        val retained = FeedPolicy.retainedIds(rows, now, maxItems = 2)

        assertEquals(setOf("v1", "v2"), retained)
        assertEquals(listOf("v3", "v4", "v5"), FeedPolicy.staleIds(rows, now, maxItems = 2).sorted())
    }

    @Test
    fun `stale ids include aged and excess rows`() {
        val now = 10_000_000_000L
        val rows = listOf(
            FeedItemKey("expired", uploadedAt = now - FeedPolicy.MAX_AGE_MS - 1, fetchedAt = now),
            FeedItemKey("keep", uploadedAt = now - 1_000, fetchedAt = now),
        )

        assertEquals(listOf("expired"), FeedPolicy.staleIds(rows, now))
    }
}
