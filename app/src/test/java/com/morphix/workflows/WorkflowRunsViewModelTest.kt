package com.morphix.workflows

import com.morphix.runtime.definition.WorkflowOutcome
import com.morphix.runtime.definition.WorkflowRunRecord
import com.morphix.runtime.definition.WorkflowRunStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WorkflowRunsViewModelTest {

    private class FakeStore : WorkflowRunStore {
        val runs = mutableListOf<WorkflowRunRecord>()

        override suspend fun record(run: WorkflowRunRecord) {
            runs += run
        }

        override suspend fun recent(limit: Int) = runs.take(limit)

        override suspend fun clear() {
            runs.clear()
        }
    }

    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `loads the log and clears it`() = runTest {
        val store = FakeStore()
        store.runs += WorkflowRunRecord(
            id = "r1",
            workflowId = "wf",
            workflowName = "Workflow",
            trigger = "playback.completed",
            outcome = WorkflowOutcome.Ran,
            detail = "2 actions",
            depth = 0,
            at = 1,
        )
        val viewModel = WorkflowRunsViewModel(store)
        assertEquals(1, viewModel.runs.value.size)

        viewModel.clear()
        assertEquals(0, viewModel.runs.value.size)
    }
}
