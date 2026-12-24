package com.morphix.core.kernel

import com.morphix.core.api.MorphixJson
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.WatchState
import com.morphix.core.model.WatchDay
import com.morphix.data.local.HeldList
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.RecommendationFeedbackRepository
import com.morphix.data.local.RelatedCacheRepository
import com.morphix.data.local.WatchSnapshot
import java.time.LocalDateTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

/**
 * Queries with a `hold`: the first result of the day is kept on the device and answers every later
 * observation. Which videos are in it does not change; how far each was watched does, and one marked
 * "Not interested" leaves.
 */
internal class HeldLists(
    private val store: RelatedCacheRepository,
    private val history: HistoryRepository,
    private val feedback: RecommendationFeedbackRepository,
    private val now: () -> LocalDateTime = LocalDateTime::now,
) {
    private val lock = Mutex()

    fun observe(query: Query, fetch: (Query) -> Flow<QueryState>): Flow<QueryState> = flow {
        emit(QueryState.Loading)
        // Two screens with the same list must not pick two different ones.
        val kept = lock.withLock { today(query, fetch) }
        if (kept !is QueryState.Data) {
            emit(kept)
            return@flow
        }
        val ids = kept.rows.filterIsInstance<Row.Video>().map { it.id }
        emitAll(
            combine(history.history, feedback.feedback) { _, marks ->
                val watched = history.watchStates(ids)
                QueryState.Data(
                    kept.rows.mapNotNull { row ->
                        if (row !is Row.Video) return@mapNotNull row
                        row.takeIf { it.id !in marks.notInterested && it.channelId !in marks.hiddenChannels }?.watched(watched[row.id])
                    },
                )
            },
        )
    }

    private suspend fun today(query: Query, fetch: (Query) -> Flow<QueryState>): QueryState {
        val day = WatchDay.of(now())
        val key = MorphixJson.encodeToString(query)
        val lists = store.heldLists().filterValues { it.day == day }
        lists[key]?.let { return QueryState.Data(it.rows) }
        // The list saved from last time is not today's.
        val state = fetch(query.copy(hold = null)).first { it is QueryState.Failed || (it is QueryState.Data && !it.saved) }
        if (state !is QueryState.Data) return state
        val rows = state.rows.take(query.limit)
        // Nothing found is not a choice for the day: the next look tries again.
        if (rows.isNotEmpty()) store.saveHeldLists(lists + (key to HeldList(day, rows)))
        return QueryState.Data(rows)
    }
}

/** This row with what the history now says about it. */
internal fun Row.Video.watched(snapshot: WatchSnapshot?): Row.Video = copy(
    watchState = when {
        snapshot?.completedAt != null -> WatchState.Completed

        // A Short that was swiped past is not one to continue.
        !isShort && snapshot != null && snapshot.positionMs > 5_000 -> WatchState.InProgress

        else -> WatchState.Unwatched
    },
    positionMs = snapshot?.positionMs ?: 0L,
)
