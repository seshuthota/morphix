package com.morphix.core.kernel

import com.morphix.core.api.Hold
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.core.api.WatchState
import com.morphix.core.model.SourceError
import com.morphix.data.local.WatchSnapshot
import java.time.LocalDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeldListsTest {
    private var time = LocalDateTime.of(2026, 1, 5, 20, 0)
    private var offered: QueryState = data("a", "b", "c", "d")
    private var fetches = 0
    private val history = FakeHistoryRepository()
    private val feedback = FakeFeedbackRepository()
    private val store = FakeRelatedCacheRepository()
    private val query = Query(Sources.RECOMMENDED, limit = 3, hold = Hold.Day)

    private fun data(vararg ids: String) = QueryState.Data(ids.map { Row.Video(id = it, url = "u/$it", title = it) }, cursor = "more")

    private suspend fun look(query: Query = this.query): QueryState =
        // A new instance each time, as after the app was closed.
        HeldLists(store, history, feedback) { time }.observe(query) {
            fetches++
            assertEquals(null, it.hold)
            flowOf(QueryState.Loading, data("old").copy(saved = true), offered)
        }.first { it !is QueryState.Loading }

    private fun QueryState.ids() = (this as QueryState.Data).rows.map { (it as Row.Video).id }

    @Test
    fun `the first result stays until four in the morning`() = runTest {
        assertEquals(listOf("a", "b", "c"), look().ids())
        offered = data("x", "y", "z")
        time = LocalDateTime.of(2026, 1, 6, 3, 59)
        val again = look()
        assertEquals(listOf("a", "b", "c"), again.ids())
        assertEquals("no next page", null, (again as QueryState.Data).cursor)
        assertEquals(1, fetches)

        time = LocalDateTime.of(2026, 1, 6, 4, 0)
        assertEquals(listOf("x", "y", "z"), look().ids())
        assertEquals("yesterday's list is gone", 1, store.held.size)
    }

    @Test
    fun `watching shows on the list and not interested leaves it`() = runTest {
        look()
        history.states["a"] = WatchSnapshot(100_000, 100_000, completedAt = 1)
        feedback.notInterested("b", null, "b")
        val rows = (look() as QueryState.Data).rows.map { it as Row.Video }
        assertEquals(listOf("a", "c"), rows.map { it.id })
        assertEquals(WatchState.Completed, rows.first().watchState)
    }

    @Test
    fun `a failed or empty result is not kept, and other queries have their own list`() = runTest {
        offered = QueryState.Failed(SourceError.Unknown("offline"))
        assertTrue(look() is QueryState.Failed)
        offered = QueryState.Data(emptyList())
        assertEquals(emptyList<String>(), look().ids())
        offered = data("a", "b")
        assertEquals(listOf("a", "b"), look().ids())
        offered = data("x")
        assertEquals(listOf("x"), look(query.copy(limit = 1)).ids())
        assertEquals(listOf("a", "b"), look().ids())
    }
}
