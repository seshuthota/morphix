package com.morphix.data.local.imports

import com.morphix.core.model.ChannelSummary
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportPlannerTest {
    private val idAlpha = "UCaaaaaaaaaaaaaaaaaaaaaa"
    private val idResolved = "UCrrrrrrrrrrrrrrrrrrrrrr"

    @Test
    fun `derives ids from channel urls and skips existing and duplicate rows`() = runTest {
        val candidates = listOf(
            ImportedChannel(null, "https://www.youtube.com/channel/$idAlpha", "Alpha"),
            ImportedChannel(null, "http://m.youtube.com/channel/$idAlpha/", "Alpha again"),
            ImportedChannel(idResolved, "https://www.youtube.com/channel/$idResolved", "Existing"),
        )

        val plan = ImportPlanner.plan(
            candidates = candidates,
            existingChannelIds = setOf(idResolved),
            existingUrls = emptySet(),
            resolve = ChannelResolver { null },
        )

        assertEquals(1, plan.subscriptions.size)
        assertEquals(idAlpha, plan.subscriptions.single().channelId)
        assertEquals(2, plan.skipped)
        assertEquals(0, plan.failed)
    }

    @Test
    fun `resolves handle urls and falls back to the url when resolution fails`() = runTest {
        val candidates = listOf(
            ImportedChannel(null, "https://www.youtube.com/@resolved", "Resolved"),
            ImportedChannel(null, "https://www.youtube.com/@broken", "Broken"),
        )

        val plan = ImportPlanner.plan(
            candidates = candidates,
            existingChannelIds = emptySet(),
            existingUrls = emptySet(),
            resolve = ChannelResolver { url ->
                if (url.endsWith("@resolved")) {
                    ChannelSummary(
                        id = idResolved,
                        url = "https://www.youtube.com/channel/$idResolved",
                        name = "Resolved Channel",
                    )
                } else {
                    null
                }
            },
        )

        assertEquals(2, plan.subscriptions.size)
        assertEquals(idResolved, plan.subscriptions[0].channelId)
        assertEquals("Resolved", plan.subscriptions[0].name)
        assertEquals("https://youtube.com/@broken", plan.subscriptions[1].channelId)
        assertEquals("Broken", plan.subscriptions[1].name)
    }

    @Test
    fun `falls back to the url derived name when the file has none`() = runTest {
        val plan = ImportPlanner.plan(
            candidates = listOf(ImportedChannel(null, "https://www.youtube.com/@nameless", null)),
            existingChannelIds = emptySet(),
            existingUrls = emptySet(),
            resolve = ChannelResolver { null },
        )

        assertEquals("@nameless", plan.subscriptions.single().name)
    }

    @Test
    fun `fails blank urls without throwing`() = runTest {
        val plan = ImportPlanner.plan(
            candidates = listOf(ImportedChannel(null, "   ", "Blank")),
            existingChannelIds = emptySet(),
            existingUrls = emptySet(),
            resolve = ChannelResolver { null },
        )

        assertEquals(0, plan.subscriptions.size)
        assertEquals(1, plan.failed)
        assertTrue(plan.errors.single().contains("missing channel URL"))
    }

    @Test
    fun `normalizes urls for the stored subscription`() = runTest {
        val plan = ImportPlanner.plan(
            candidates = listOf(
                ImportedChannel(null, "HTTP://WWW.YouTube.com/channel/$idAlpha?si=tracking", "Alpha"),
            ),
            existingChannelIds = emptySet(),
            existingUrls = emptySet(),
            resolve = ChannelResolver { null },
        )

        assertEquals(
            "https://youtube.com/channel/$idAlpha",
            plan.subscriptions.single().url,
        )
    }
}
