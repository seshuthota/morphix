package com.morphix.data.local.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.runtime.definition.WorkflowOutcome
import com.morphix.runtime.definition.WorkflowRunRecord
import com.morphix.runtime.definition.WorkflowRunStore
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WorkflowRunStoreTest {

    private lateinit var database: MorphixDatabase
    private lateinit var store: RoomWorkflowRunStore

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            MorphixDatabase::class.java,
        ).allowMainThreadQueries().build()
        store = RoomWorkflowRunStore(database.workflowRunDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun run(id: String, outcome: WorkflowOutcome, at: Long) = WorkflowRunRecord(
        id = id,
        workflowId = "wf",
        workflowName = "Workflow",
        trigger = "playback.completed",
        outcome = outcome,
        detail = "detail $id",
        depth = 0,
        at = at,
    )

    @Test
    fun `runs are newest first and survive a round trip`() = runTest {
        store.record(run("a", WorkflowOutcome.Ran, 1))
        store.record(run("b", WorkflowOutcome.Skipped, 2))
        store.record(run("c", WorkflowOutcome.Failed, 3))

        val recent = store.recent(10)
        assertEquals(listOf("c", "b", "a"), recent.map { it.id })
        assertEquals(WorkflowOutcome.Skipped, recent[1].outcome)
        assertEquals("detail b", recent[1].detail)
        store.clear()
        assertEquals(emptyList<WorkflowRunRecord>(), store.recent(10))
    }

    @Test
    fun `the log is pruned to the newest two hundred`() = runTest {
        repeat(WorkflowRunStore.MAX_RUNS + 5) { index ->
            store.record(run("r$index", WorkflowOutcome.Ran, index.toLong()))
        }
        val recent = store.recent(WorkflowRunStore.MAX_RUNS + 10)
        assertEquals(WorkflowRunStore.MAX_RUNS, recent.size)
        assertEquals("r${WorkflowRunStore.MAX_RUNS + 4}", recent.first().id)
        assertEquals("r5", recent.last().id)
    }
}
