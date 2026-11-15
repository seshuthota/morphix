package com.morphix.agent

import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.AppEvent
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.PageFailureCodes
import com.morphix.core.api.PageResult
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.flowOf

/** A core with canned rows per source. Records every action so tests can prove none was performed. */
class FakeCore(private val rows: Map<String, List<Row>> = emptyMap()) : MorphixCore {
    override val catalog: CapabilityCatalog = CapabilityCatalog.Default
    val performed = mutableListOf<Action>()
    val observed = mutableListOf<Query>()

    override fun observe(query: Query): Flow<QueryState> {
        observed += query
        return flowOf(QueryState.Loading, QueryState.Data(rows[query.source].orEmpty().take(query.limit), null))
    }

    override suspend fun loadMore(query: Query, cursor: String): PageResult =
        PageResult.Failed(PageFailureCodes.INVALID_QUERY, "not paged")

    override suspend fun perform(action: Action): ActionResult {
        performed += action
        return ActionResult.Ok()
    }

    override val events: SharedFlow<AppEvent> = MutableSharedFlow()
}
