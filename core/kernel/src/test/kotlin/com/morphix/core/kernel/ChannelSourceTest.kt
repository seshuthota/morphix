package com.morphix.core.kernel

import com.morphix.core.api.Action
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChannelSourceTest {
    @Test
    fun `the channel source is one row whose subscription follows Subscribe and Unsubscribe`() = runTest {
        val kernel = testKernel()
        val query = Query(Sources.CHANNEL, mapOf("channel" to "https://youtube.com/channel/UC1"), limit = 1)
        val seen = mutableListOf<Row.Channel>()
        val job = launch {
            kernel.observe(query).filterIsInstance<QueryState.Data>().take(3).collect { seen += it.rows.single() as Row.Channel }
        }
        testScheduler.advanceUntilIdle()
        val channel = seen.single()
        assertEquals("https://youtube.com/channel/UC1", channel.url)
        assertNull(channel.subscribedAt)

        kernel.perform(Action.Subscribe(channel.id, channel.url, channel.name))
        testScheduler.advanceUntilIdle()
        kernel.perform(Action.Unsubscribe(channel.id))
        testScheduler.advanceUntilIdle()
        job.join()
        assertEquals(listOf(null, 42L, null), seen.map { it.subscribedAt })
    }
}
