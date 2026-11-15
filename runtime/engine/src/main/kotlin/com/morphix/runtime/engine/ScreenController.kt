package com.morphix.runtime.engine

import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.RejectCodes
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.runtime.definition.ActionSpec
import com.morphix.runtime.definition.ComponentRegistry
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.NativeScreens
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.Screen
import com.morphix.runtime.definition.VideoListSpec
import com.morphix.runtime.definition.applyTo
import com.morphix.runtime.definition.components
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Everything the renderer needs for one screen at one moment. Loaded data never lives in props. */
data class ScreenSnapshot(
    val loaded: Boolean = false,
    /** Null when the definition has no screen with this id (a stale tab or deep link). */
    val screen: Screen? = null,
    /** Source state per component node id. */
    val sources: Map<String, SourceState> = emptyMap(),
    val usesFeed: Boolean = false,
    val isRefreshing: Boolean = false,
    val refreshError: String? = null,
)

/** The component → effective query bindings of one screen. Equal plans mean "nothing to re-bind". */
internal data class ScreenPlan(
    val screen: Screen?,
    val bindings: Map<String, Query>,
) {
    val usesFeed: Boolean get() = bindings.values.any { it.source == Sources.FEED }
}

private data class RefreshState(val isRefreshing: Boolean = false, val error: String? = null)

/**
 * The per-screen runtime: binds components to shared data source handles (after the content-rule
 * merge), applies the renderer's refresh rules and dispatches actions. It lives as long as [scope]
 * (the screen's ViewModel) and keeps its handles across definition changes, so a patch never
 * reloads data or resets scroll.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScreenController(
    private val core: MorphixCore,
    experience: Flow<Experience?>,
    val screenId: String,
    private val scope: CoroutineScope,
) {
    private val runtime = QueryRuntime(core, scope)
    private val refresh = MutableStateFlow(RefreshState())

    private val plans: StateFlow<ScreenPlan?> = experience
        .filterNotNull()
        .map { plan(it) }
        .distinctUntilChanged()
        .map { plan ->
            runtime.retain(plan.bindings.values.toSet())
            plan
        }
        .stateIn(scope, SharingStarted.Eagerly, null)

    val snapshot: StateFlow<ScreenSnapshot> = plans
        .filterNotNull()
        .flatMapLatest { plan -> sourceStates(plan).map { plan to it } }
        .combine(refresh) { (plan, sources), refreshState ->
            ScreenSnapshot(
                loaded = true,
                screen = plan.screen,
                sources = sources,
                usesFeed = plan.usesFeed,
                isRefreshing = refreshState.isRefreshing,
                refreshError = refreshState.error,
            )
        }
        .stateIn(scope, SharingStarted.Eagerly, ScreenSnapshot())

    init {
        // Renderer rule: a screen backed by the feed refreshes it when first shown, and again when
        // subscriptions go from none to some (an import while the screen is open).
        scope.launch {
            val first = plans.filterNotNull().first()
            if (first.usesFeed) refresh()
        }
        scope.launch {
            var previous: Boolean? = null
            plans.filterNotNull()
                .map { it.usesFeed }
                .distinctUntilChanged()
                .flatMapLatest { uses ->
                    if (!uses) {
                        emptyFlow()
                    } else {
                        core.observe(Query(Sources.SUBSCRIPTIONS, limit = 1))
                            .map { (it as? QueryState.Data)?.rows?.isNotEmpty() }
                    }
                }
                .filterNotNull()
                .distinctUntilChanged()
                .collect { hasSubscriptions ->
                    if (previous == false && hasSubscriptions) refresh()
                    previous = hasSubscriptions
                }
        }
    }

    private fun sourceStates(plan: ScreenPlan): Flow<Map<String, SourceState>> {
        if (plan.bindings.isEmpty()) return flowOf(emptyMap())
        val entries = plan.bindings.entries.toList()
        val flows = entries.map { (_, query) -> runtime.handle(query).state }
        return combine(flows) { states ->
            entries.indices.associate { entries[it].key to states[it] }
        }
    }

    /**
     * Pull-to-refresh (a renderer rule, not schema): `feed.refresh` when the screen uses the feed,
     * otherwise re-observe the screen's remote sources.
     */
    fun refresh() {
        val plan = plans.value ?: return
        if (plan.usesFeed) {
            if (refresh.value.isRefreshing) return
            refresh.value = RefreshState(isRefreshing = true)
            scope.launch {
                val result = core.perform(Action.FeedRefresh)
                refresh.update {
                    RefreshState(isRefreshing = false, error = (result as? ActionResult.Rejected)?.message)
                }
            }
        } else {
            plan.bindings.values.toSet().forEach { runtime.handle(it).refresh() }
        }
    }

    fun loadMore(nodeId: String) {
        val query = plans.value?.bindings?.get(nodeId) ?: return
        runtime.handle(query).loadMore()
    }

    /** The action a tap on [row] in component [nodeId] runs: `onItemClick` or the default. */
    suspend fun itemClick(nodeId: String, row: Row): ActionResult {
        val node = component(nodeId) ?: return rejected("Unknown component '$nodeId'")
        val spec = node.onItemClick
            ?: ComponentRegistry.component(node.component)?.defaultItemClick
            ?: return rejected("'${node.component}' items are not tappable")
        return dispatch(spec, row)
    }

    suspend fun emptyAction(nodeId: String): ActionResult {
        val node = component(nodeId) ?: return rejected("Unknown component '$nodeId'")
        val action = VideoListSpec.of(node).emptyAction ?: return rejected("No empty action")
        return dispatch(action.action, null)
    }

    /** SearchBar: submitting opens the native search screen with the text. */
    suspend fun search(text: String): ActionResult {
        val query = text.trim()
        if (query.isEmpty()) return rejected("Empty search")
        return core.perform(Action.Navigate(NativeScreens.SEARCH, mapOf("query" to query)))
    }

    suspend fun dispatch(spec: ActionSpec, row: Row?): ActionResult = when (val resolution = ActionResolver.resolve(spec, row)) {
        is Resolution.Resolved -> core.perform(resolution.action)
        is Resolution.Unresolved -> rejected(resolution.reason)
    }

    private fun component(nodeId: String): Node.Component? =
        plans.value?.screen?.root?.components()?.firstOrNull { it.id == nodeId }

    private fun rejected(message: String) = ActionResult.Rejected(RejectCodes.INVALID_ARGUMENT, message)

    internal companion object {
        fun plan(experience: Experience, screenId: String): ScreenPlan {
            val screen = experience.screen(screenId)
            val bindings = linkedMapOf<String, Query>()
            screen?.root?.components()?.forEach { node ->
                val name = node.data ?: return@forEach
                val query = experience.dataSources[name] ?: return@forEach
                bindings[node.id] = experience.contentRules.applyTo(query)
            }
            return ScreenPlan(screen, bindings)
        }
    }

    private fun plan(experience: Experience) = plan(experience, screenId)
}
