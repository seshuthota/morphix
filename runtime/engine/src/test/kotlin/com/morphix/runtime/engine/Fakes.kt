package com.morphix.runtime.engine

import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.AppEvent
import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.PageResult
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.definition.StoredVersion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.flow

class FakeStore : DefinitionVersionStore {
    val versions = LinkedHashMap<String, StoredVersion>()
    var headId: String? = null
    var commits = 0

    override suspend fun head() = headId?.let { versions[it] }
    override suspend fun get(id: String) = versions[id]
    override suspend fun commit(version: StoredVersion) {
        require(version.id !in versions)
        versions[version.id] = version
        headId = version.id
        commits++
    }
    override suspend fun moveHead(id: String): Boolean {
        if (id !in versions) return false
        headId = id
        return true
    }
    override suspend fun list(limit: Int) = versions.values.reversed().take(limit)
}

fun video(id: String, isShort: Boolean = false) = Row.Video(
    id = id,
    url = "https://youtube.com/watch?v=$id",
    title = "Video $id",
    channelUrl = "https://youtube.com/@c$id",
    isShort = isShort,
)

/**
 * A scriptable core. Local sources answer from [local] (a live flow per source name, sliced by
 * limit); remote sources answer from [remotePages] (a list of pages, cursor = page index).
 */
class FakeCore : MorphixCore {
    var matching: (String, com.morphix.core.api.RuleMatch) -> Boolean = { _, _ -> false }
    override suspend fun videoMatches(videoId: String, match: com.morphix.core.api.RuleMatch) = matching(videoId, match)

    override val catalog = CapabilityCatalog.Default
    val local = mutableMapOf<String, MutableStateFlow<List<Row>>>()
    val remotePages = mutableMapOf<String, List<List<Row>>>()
    val observed = mutableListOf<Query>()
    val loadMoreCalls = mutableListOf<Pair<Query, String>>()
    val performed = mutableListOf<Action>()
    var expireNextCursor = false
    var performResult: ActionResult = ActionResult.Ok()
    var performHandler: ((Action) -> ActionResult)? = null

    /** A remote source's whole observation, when a test drives it by hand. */
    val remoteFlows = mutableMapOf<String, Flow<QueryState>>()

    fun localRows(source: String) = local.getOrPut(source) { MutableStateFlow(emptyList()) }

    override fun observe(query: Query): Flow<QueryState> {
        observed += query
        val source = catalog.source(query.source)!!
        return if (source.kind == com.morphix.core.api.SourceKind.Local) {
            flow {
                emit(QueryState.Loading)
                localRows(query.source).collect { rows ->
                    emit(QueryState.Data(rows.filter { matches(query, it) }.take(query.limit)))
                }
            }
        } else {
            remoteFlows[query.source]?.let { return it }
            flow {
                emit(QueryState.Loading)
                val pages = remotePages[query.source].orEmpty()
                val first = pages.firstOrNull().orEmpty()
                emit(QueryState.Data(first, if (pages.size > 1) "1" else null))
            }
        }
    }

    private fun matches(query: Query, row: Row): Boolean {
        val video = row as? Row.Video ?: return true
        query.filters.isShort?.let { if (video.isShort != it) return false }
        return true
    }

    override suspend fun loadMore(query: Query, cursor: String): PageResult {
        loadMoreCalls += query to cursor
        if (expireNextCursor) {
            expireNextCursor = false
            return PageResult.Failed("expired", "gone")
        }
        val pages = remotePages[query.source].orEmpty()
        val index = cursor.toInt()
        val rows = pages.getOrNull(index) ?: return PageResult.Failed("invalid_query", "no page")
        return PageResult.Page(rows, if (index + 1 < pages.size) "${index + 1}" else null)
    }

    override suspend fun perform(action: Action): ActionResult {
        performed += action
        return performHandler?.invoke(action) ?: performResult
    }

    private val eventBus = MutableSharedFlow<AppEvent>(extraBufferCapacity = 64)
    override val events: SharedFlow<AppEvent> = eventBus

    fun emit(event: AppEvent) {
        eventBus.tryEmit(event)
    }
}
