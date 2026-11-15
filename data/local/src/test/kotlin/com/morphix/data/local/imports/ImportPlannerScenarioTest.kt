package com.morphix.data.local.imports

import com.morphix.core.model.ChannelSummary
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ImportPlannerScenarioTest {
    private val marquesId = "UCBJycsmduvYEL83R_U4JriQ"
    private val marquesUrl = "https://www.youtube.com/channel/$marquesId"

    @Test
    fun `handle entry is imported when the existing subscription is a different channel`() = runTest {
        val candidates = listOf(
            ImportedChannel(channelId = null, url = marquesUrl, name = "Marques Brownlee"),
            ImportedChannel(
                channelId = null,
                url = "https://www.youtube.com/@NewPipe",
                name = "NewPipe",
            ),
        )
        val plan = ImportPlanner.plan(
            candidates = candidates,
            existingChannelIds = setOf(marquesId),
            existingUrls = setOf(marquesUrl),
            resolve = ChannelResolver {
                ChannelSummary(
                    id = "UCcdz_d7x4dFbWRePzmzjYcw",
                    url = "https://www.youtube.com/@NeWPiPe",
                    name = "NeW PiPe",
                )
            },
        )
        assertEquals(1, plan.subscriptions.size)
        assertEquals("UCcdz_d7x4dFbWRePzmzjYcw", plan.subscriptions.single().channelId)
        assertEquals(1, plan.skipped)
        assertEquals(0, plan.failed)
    }

    @Test
    fun `handle entry is imported even when resolution fails`() = runTest {
        val candidates = listOf(
            ImportedChannel(channelId = null, url = marquesUrl, name = "Marques Brownlee"),
            ImportedChannel(
                channelId = null,
                url = "https://www.youtube.com/@NewPipe",
                name = "NewPipe",
            ),
        )
        val plan = ImportPlanner.plan(
            candidates = candidates,
            existingChannelIds = setOf(marquesId),
            existingUrls = setOf(marquesUrl),
            resolve = ChannelResolver { null },
        )
        assertEquals(1, plan.subscriptions.size)
        assertEquals("https://youtube.com/@NewPipe", plan.subscriptions.single().channelId)
        assertEquals(1, plan.skipped)
    }
}
