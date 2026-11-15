package com.morphix.runtime.definition

/** How a workflow attempt ended. `ran` means every action was accepted. */
enum class WorkflowOutcome(val wire: String) {
    Ran("ran"),
    Skipped("skipped"),
    Failed("failed"),
    Blocked("blocked"),
    ;

    companion object {
        fun fromWire(value: String): WorkflowOutcome = entries.firstOrNull { it.wire == value } ?: Skipped
    }
}

/**
 * One workflow attempt. Plain values only: the storage layer never needs the schema classes.
 * [detail] is the short explanation a user or agent reads in the run log.
 */
data class WorkflowRunRecord(
    val id: String,
    val workflowId: String,
    val workflowName: String,
    val trigger: String,
    val outcome: WorkflowOutcome,
    val detail: String,
    val depth: Int,
    val at: Long,
)

/**
 * The port the workflow runtime logs through. `data/local` keeps the newest
 * [MAX_RUNS] records and never deletes other user data.
 */
interface WorkflowRunStore {
    suspend fun record(run: WorkflowRunRecord)

    /** Newest first. */
    suspend fun recent(limit: Int): List<WorkflowRunRecord>

    suspend fun clear()

    companion object {
        const val MAX_RUNS = 200
    }
}
