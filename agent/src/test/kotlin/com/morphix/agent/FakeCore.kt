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
import com.morphix.core.api.RuleReport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.flowOf

/** A core with canned rows per source. Records every action so tests can prove none was performed. */
class FakeCore(
    private val rows: Map<String, List<Row>> = emptyMap(),
    /** What the rules of a tuned feed did; none means the core did not say. */
    private val rules: List<RuleReport> = emptyList(),
) : MorphixCore {
    override val catalog: CapabilityCatalog = CapabilityCatalog.Default
    val performed = mutableListOf<Action>()
    val observed = mutableListOf<Query>()

    override fun observe(query: Query): Flow<QueryState> {
        observed += query
        val kept = rows[query.source].orEmpty().filter { matches(it, query) }
        return flowOf(
            QueryState.Loading,
            QueryState.Data(kept.take(query.limit), null, rules = if (query.rules.isEmpty()) emptyList() else rules)
        )
    }

    /** Words in the title or channel, enough to tell a match that fits something from one that does not. */
    override suspend fun videoMatches(videoId: String, match: com.morphix.core.api.RuleMatch): Boolean {
        val row = rows.values.flatten().filterIsInstance<Row.Video>().firstOrNull { it.id == videoId } ?: return false
        val text = "${row.title} ${row.channelName}"
        return match.about.isEmpty() || match.about.any { text.contains(it, ignoreCase = true) }
    }

    /**
     * The common filters and the history search, so a model that narrows a preview sees fewer
     * rows, as in the app. Without this a title filter looks like it does nothing.
     */
    private fun matches(row: Row, query: Query): Boolean {
        val video = row as? Row.Video ?: return true
        val filters = query.filters
        val title = video.title
        val text = query.params["q"] ?: query.params["text"].takeIf { query.source == "history" }
        return (text == null || title.contains(text, true) || video.channelName.orEmpty().contains(text, true)) &&
            (filters.titleContainsAny.isEmpty() || filters.titleContainsAny.any { title.contains(it, true) }) &&
            !com.morphix.core.model.TitleWords.mentionsAny(title, filters.titleContainsNone) &&
            (filters.watchState == null || video.watchState == null || video.watchState == filters.watchState)
    }

    override suspend fun loadMore(query: Query, cursor: String): PageResult =
        PageResult.Failed(PageFailureCodes.INVALID_QUERY, "not paged")

    override suspend fun perform(action: Action): ActionResult {
        performed += action
        return ActionResult.Ok()
    }

    override val events: SharedFlow<AppEvent> = MutableSharedFlow()
}
