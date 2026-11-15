package com.morphix.data.local.repo

import com.morphix.data.local.db.WorkflowRunDao
import com.morphix.data.local.db.WorkflowRunEntity
import com.morphix.runtime.definition.WorkflowOutcome
import com.morphix.runtime.definition.WorkflowRunRecord
import com.morphix.runtime.definition.WorkflowRunStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Singleton
class RoomWorkflowRunStore @Inject constructor(
    private val dao: WorkflowRunDao,
) : WorkflowRunStore {
    override suspend fun record(run: WorkflowRunRecord) = withContext(Dispatchers.IO) {
        dao.insertAndPrune(run.toEntity(), WorkflowRunStore.MAX_RUNS)
    }

    override suspend fun recent(limit: Int): List<WorkflowRunRecord> = withContext(Dispatchers.IO) {
        dao.newest(limit.coerceIn(1, WorkflowRunStore.MAX_RUNS)).map { it.toRecord() }
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        dao.clear()
    }

    private fun WorkflowRunRecord.toEntity() = WorkflowRunEntity(
        id = id,
        workflowId = workflowId,
        workflowName = workflowName,
        trigger = trigger,
        outcome = outcome.wire,
        detail = detail,
        depth = depth,
        at = at,
    )

    private fun WorkflowRunEntity.toRecord() = WorkflowRunRecord(
        id = id,
        workflowId = workflowId,
        workflowName = workflowName,
        trigger = trigger,
        outcome = WorkflowOutcome.fromWire(outcome),
        detail = detail,
        depth = depth,
        at = at,
    )
}
