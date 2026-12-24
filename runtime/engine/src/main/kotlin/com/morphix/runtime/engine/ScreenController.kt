package com.morphix.runtime.engine

import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.RejectCodes
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.core.api.UsageRecorder
import com.morphix.runtime.definition.ActionSpec
import com.morphix.runtime.definition.ButtonSpec
import com.morphix.runtime.definition.ComponentNames
import com.morphix.runtime.definition.ComponentRegistry
import com.morphix.runtime.definition.ContainerKind
import com.morphix.runtime.definition.EmptyHintSpec
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.Mode
import com.morphix.runtime.definition.NativeScreens
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.Refs
import com.morphix.runtime.definition.Screen
import com.morphix.runtime.definition.ScreenParams
import com.morphix.runtime.definition.VideoListSpec
import com.morphix.runtime.definition.components
import com.morphix.runtime.definition.itemActionSpecs
import com.morphix.runtime.definition.query
import com.morphix.runtime.definition.withSections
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
    /** The section id selected in a tabs root, null when the screen has no tabs. */
    val selectedTabId: String? = null,
    /** The screen's params as its sources see them: open-time values, defaults and written values. */
    val params: ScreenParams = emptyMap()
)

/** The component → effective query bindings of one screen. Equal plans mean "nothing to re-bind". */
internal data class ScreenPlan(
    val screen: Screen?,
    val params: ScreenParams,
    val bindings: Map<String, Query>,
    /** Components whose source needs a param that is still blank (search before any text): not observed. */
    val idle: Set<String> = emptySet()
) {
    /** "For you" is built partly from subscription uploads, so it counts as using the feed. */
    val usesFeed: Boolean get() = bindings.values.any { it.source == Sources.FEED || it.source == Sources.RECOMMENDED }
}

private data class RefreshState(val isRefreshing: Boolean = false, val error: String? = null)

/**
 * The per-screen runtime: binds components to shared data source handles (after screen-param
 * resolution and the content-rule merge), applies the renderer's refresh rules and dispatches
 * actions. The [ScreenStateRegistry] owns it and releases it when the screen leaves every stack.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScreenController(
    private val core: MorphixCore,
    experience: Flow<Experience?>,
    val screenId: String,
    private val scope: CoroutineScope,
    val params: ScreenParams = emptyMap(),
    private val usage: UsageRecorder = UsageRecorder.None,
    /** The modes that hold now; asked when the screen opens, is refreshed or comes back. */
    private val activeModes: (Experience) -> List<Mode> = { emptyList() }
) {
    private val runtime = QueryRuntime(core, scope)
    private val refresh = MutableStateFlow(RefreshState())
    private val selectedTab = MutableStateFlow<String?>(null)

    /** Values a SearchBar wrote on this screen instance; they override the open-time params. */
    private val overrides = MutableStateFlow<ScreenParams>(emptyMap())

    private val modeChecks = MutableStateFlow(0)

    /** Sections change with a mode only at a check, never under a user who is scrolling. */
    private val sections = combine(experience.filterNotNull(), modeChecks) { e, _ -> e.withSections(activeModes(e)) }

    private val plans: StateFlow<ScreenPlan?> = combine(sections, overrides) { e, written ->
        plan(e, screenId, params + written) { source -> core.catalog.source(source)?.requiredParams.orEmpty() }
    }
        .distinctUntilChanged()
        .map { plan ->
            runtime.retain(plan.bindings.values.toSet())
            plan
        }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * Only the selected tab's sources are observed, so a tabbed screen does not fetch every tab
     * when it opens. A tab's handles start when it is first shown and are kept while the
     * definition binds them, so switching back is instant.
     */
    val snapshot: StateFlow<ScreenSnapshot> = combine(
        combine(plans.filterNotNull(), selectedTab) { plan, selected -> plan to resolveSelectedTab(plan.screen, selected) }
            .distinctUntilChanged()
            .flatMapLatest { (plan, tab) ->
                val idle = activeIdle(plan, tab).associateWith { SourceState(hasLoaded = true, idle = true) }
                sourceStates(activeBindings(plan, tab)).map { Triple(plan, tab, it + idle) }
            },
        refresh
    ) { (plan, tab, sources), refreshState ->
        ScreenSnapshot(
            loaded = true,
            screen = plan.screen,
            sources = sources,
            usesFeed = plan.usesFeed,
            // The spinner stays until every reloading section has its new list on screen.
            isRefreshing = refreshState.isRefreshing || sources.values.any { it.isRefreshing },
            refreshError = refreshState.error,
            selectedTabId = tab,
            params = plan.params
        )
    }.stateIn(scope, SharingStarted.Eagerly, ScreenSnapshot())

    init {
        // Usage (P7): the data-bound components the selected tab shows, once per open or switch.
        scope.launch {
            combine(plans.filterNotNull(), selectedTab) { plan, selected ->
                activeBindings(plan, resolveSelectedTab(plan.screen, selected)).keys
            }
                .distinctUntilChanged()
                .collect { if (it.isNotEmpty()) usage.sectionsShown(it) }
        }
        // Renderer rule: a screen backed by the feed refreshes it when first shown, and again when
        // subscriptions go from none to some (an import while the screen is open).
        scope.launch {
            val first = plans.filterNotNull().first()
            if (first.usesFeed) refreshFeed()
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
                    if (previous == false && hasSubscriptions) refreshFeed()
                    previous = hasSubscriptions
                }
        }
    }

    private fun sourceStates(bindings: Map<String, Query>): Flow<Map<String, SourceState>> {
        if (bindings.isEmpty()) return flowOf(emptyMap())
        val entries = bindings.entries.toList()
        val flows = entries.map { (_, query) -> runtime.handle(query).state }
        return combine(flows) { states ->
            entries.indices.associate { entries[it].key to states[it] }
        }
    }

    /**
     * Writes a value to an optional, defaulted screen param (a SearchBar's `writes`). Clearing the
     * text removes the override, so the screen falls back to the param's default.
     */
    fun setParam(name: String, value: String) {
        val param = plans.value?.screen?.param(name) ?: return
        if (param.required) return
        overrides.update { current -> if (value.isBlank()) current - name else current + (name to value) }
    }

    /** Selects a section of a tabs root. The selection is screen state, keyed by section id. */
    fun selectTab(sectionId: String) {
        // Not known yet when the row at the top opens a screen that was never shown: kept for when it is.
        val screen = plans.value?.screen
        val root = screen?.root as? Node.Container
        if (screen == null || (root?.kind == ContainerKind.Tabs && root.children.any { it.id == sectionId })) selectedTab.value = sectionId
    }

    /**
     * Pull-to-refresh (a renderer rule, not schema): re-observe the shown remote sources, and
     * `feed.refresh` when the screen uses the feed.
     */
    fun refresh() {
        modeChecks.update { it + 1 }
        val plan = plans.value ?: return
        // Every remote section on screen reloads ("For you", "Trending"); the feed also fetches.
        val tab = resolveSelectedTab(plan.screen, selectedTab.value)
        activeBindings(plan, tab).values.toSet()
            .filter { it.source != Sources.FEED }
            .forEach { runtime.handle(it).refresh() }
        if (plan.usesFeed) refreshFeed()
    }

    private fun refreshFeed() {
        if (plans.value?.usesFeed != true || refresh.value.isRefreshing) return
        refresh.value = RefreshState(isRefreshing = true)
        scope.launch {
            val result = core.perform(Action.FeedRefresh)
            refresh.update {
                RefreshState(isRefreshing = false, error = (result as? ActionResult.Rejected)?.message)
            }
        }
    }

    /** The app came back to the front: stale remote lists fetch again (see [DataSourceHandle.resume]). */
    fun resume(staleAfterMs: Long) {
        modeChecks.update { it + 1 }
        runtime.active().values.forEach { it.resume(staleAfterMs) }
    }

    /** The [count]th time a list should go back to its top, and the inner tab it was asked of. */
    data class ScrollRequest(val count: Int = 0, val tabId: String? = null)

    private val _scrollToTop = kotlinx.coroutines.flow.MutableStateFlow(ScrollRequest())

    /** Changes when the list should go back to its top; the renderer scrolls on each change. */
    val scrollToTop: StateFlow<ScrollRequest> = _scrollToTop

    /**
     * The tab was tapped: whatever waits behind "New videos" is shown and the list goes to its top.
     * [alwaysScroll] scrolls up even with nothing new (a tap on the tab already open).
     */
    fun showLatest(alwaysScroll: Boolean) {
        val waiting = runtime.active().values.any { it.state.value.pending != null }
        applyUpdates()
        if (waiting || alwaysScroll) {
            _scrollToTop.update { ScrollRequest(it.count + 1, resolveSelectedTab(plans.value?.screen, selectedTab.value)) }
        }
    }

    /** "New videos": every section on screen that holds a newer result shows it. */
    fun applyUpdates() {
        runtime.active().values.forEach { it.applyPending() }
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
        usage.itemClicked(nodeId)
        return dispatch(spec, row, nodeId)
    }

    /** One entry of a card's overflow menu. */
    suspend fun itemAction(nodeId: String, index: Int, row: Row): ActionResult {
        val node = component(nodeId) ?: return rejected("Unknown component '$nodeId'")
        val spec = node.itemActionSpecs().getOrNull(index) ?: return rejected("No item action $index on '$nodeId'")
        usage.itemClicked(nodeId)
        return dispatch(spec.action, row, nodeId)
    }

    /** Saves the note a list's `noteField` shows for [row], through `item.setField`. */
    suspend fun setNote(nodeId: String, row: Row.Video, text: String): ActionResult {
        val node = component(nodeId) ?: return rejected("Unknown component '$nodeId'")
        val key = VideoListSpec.of(node).noteField ?: return rejected("List '$nodeId' has no noteField")
        val collectionId = itemRefs(nodeId)[Refs.ITEM_COLLECTION_ID] ?: return rejected("List '$nodeId' is not a collection")
        return core.perform(Action.ItemSetField(collectionId, row.id, key, text.trim(), itemId = row.itemId.ifEmpty { null }))
    }

    /** Whether component [nodeId] is bound to a collection's items. */
    fun showsCollection(nodeId: String): Boolean = Refs.ITEM_COLLECTION_ID in itemRefs(nodeId)

    /** Ticks or unticks a saved part shown in a collection's list. */
    suspend fun markPart(nodeId: String, row: Row.Video, done: Boolean): ActionResult {
        val collectionId = itemRefs(nodeId)[Refs.ITEM_COLLECTION_ID] ?: return rejected("List '$nodeId' is not a collection")
        return core.perform(Action.PartMarkDone(collectionId, row.itemIdentity, done))
    }

    suspend fun emptyAction(nodeId: String): ActionResult {
        val node = component(nodeId) ?: return rejected("Unknown component '$nodeId'")
        val action = when (node.component) {
            ComponentNames.VIDEO_LIST -> VideoListSpec.of(node).emptyAction?.action
            ComponentNames.EMPTY_HINT -> EmptyHintSpec.of(node).action?.action
            else -> null
        } ?: return rejected("No empty action")
        return dispatch(action, null, nodeId)
    }

    suspend fun buttonAction(nodeId: String): ActionResult {
        val node = component(nodeId) ?: return rejected("Unknown component '$nodeId'")
        val action = ButtonSpec.of(node).action ?: return rejected("Button '$nodeId' has no action")
        return dispatch(action, null, nodeId)
    }

    /** ChannelHeader's Subscribe button: follows or unfollows the channel the header shows. */
    suspend fun toggleSubscription(row: Row.Channel): ActionResult = core.perform(
        if (row.subscribedAt != null) {
            Action.Unsubscribe(row.id)
        } else {
            Action.Subscribe(row.id, row.url, row.name, row.avatarUrl, row.subscriberCount)
        }
    )

    /** SearchBar: submitting opens the native search screen with the text. */
    suspend fun search(text: String): ActionResult {
        val query = text.trim()
        if (query.isEmpty()) return rejected("Empty search")
        return core.perform(Action.Navigate(NativeScreens.SEARCH, mapOf("query" to query)))
    }

    suspend fun dispatch(spec: ActionSpec, row: Row?, nodeId: String? = null): ActionResult =
        when (val resolution = ActionResolver.resolve(spec, row, plans.value?.params ?: params, itemRefs(nodeId))) {
            is Resolution.Resolved -> core.perform(resolution.action.withShorts(row, nodeId))
            is Resolution.Unresolved -> rejected(resolution.reason)
        }

    /** Opening a Short takes the Shorts around it in its list along, so the player can swipe through them. */
    private fun Action.withShorts(row: Row?, nodeId: String?): Action {
        if (this !is Action.OpenVideo || startMs != null || row !is Row.Video || !row.isShort || row.id != videoId) return this
        val query = nodeId?.let { plans.value?.bindings?.get(it) }
        val listed = query?.let { runtime.handle(it).state.value.rows }.orEmpty()
            .filterIsInstance<Row.Video>().filter { it.isShort && it.part == null }.map { it.id }.distinct()
        val at = listed.indexOf(row.id)
        if (at < 0) return copy(shorts = listOf(row.id))
        return copy(shorts = listed.drop((at - SHORTS_BEFORE).coerceAtLeast(0)).take(SHORTS_CARRIED))
    }

    /** Refs a row does not carry itself: the collection id of a bound `collection` source. */
    private fun itemRefs(nodeId: String?): Map<String, String> {
        val plan = plans.value ?: return emptyMap()
        val query = nodeId?.let { plan.bindings[it] } ?: return emptyMap()
        if (query.source != Sources.COLLECTION && query.source != Sources.COLLECTION_CHANNELS) return emptyMap()
        val id = query.params["collectionId"] ?: return emptyMap()
        return mapOf(Refs.ITEM_COLLECTION_ID to id)
    }

    private fun component(nodeId: String): Node.Component? = plans.value?.screen?.root?.components()?.firstOrNull { it.id == nodeId }

    private fun rejected(message: String) = ActionResult.Rejected(RejectCodes.INVALID_ARGUMENT, message)

    internal companion object {
        private const val SHORTS_BEFORE = 10
        private const val SHORTS_CARRIED = 50

        /**
         * [requiredParams] names a source's required params (from the catalog). A binding whose
         * required param resolves to blank text is idle rather than a query that cannot succeed.
         */
        fun plan(
            experience: Experience,
            screenId: String,
            params: ScreenParams = emptyMap(),
            requiredParams: (String) -> Collection<String> = { emptyList() }
        ): ScreenPlan {
            val screen = experience.screen(screenId)
            // An optional param's default fills a gap, so a screen opened without it still binds.
            val effective = params + screen?.params.orEmpty()
                .filter { it.default != null && it.name !in params }
                .associate { it.name to it.default.orEmpty() }
            val bindings = linkedMapOf<String, Query>()
            val idle = mutableSetOf<String>()
            screen?.root?.components()?.forEach { node ->
                val name = node.data ?: return@forEach
                val query = experience.query(name, effective) ?: return@forEach
                if (requiredParams(query.source).any { query.params[it].isNullOrBlank() }) idle += node.id else bindings[node.id] = query
            }
            return ScreenPlan(screen, effective, bindings, idle)
        }

        fun activeIdle(plan: ScreenPlan, tab: String?): Set<String> {
            val root = plan.screen?.root as? Node.Container
            if (tab == null || root == null || root.kind != ContainerKind.Tabs) return plan.idle
            val ids = root.children.firstOrNull { it.id == tab }?.components()?.map { it.id }?.toSet().orEmpty()
            return plan.idle intersect ids
        }

        /** The bindings of the selected tab on a tabs screen; every binding otherwise. */
        fun activeBindings(plan: ScreenPlan, tab: String?): Map<String, Query> {
            val root = plan.screen?.root as? Node.Container
            if (tab == null || root == null || root.kind != ContainerKind.Tabs) return plan.bindings
            val ids = root.children.firstOrNull { it.id == tab }?.components()?.map { it.id }?.toSet().orEmpty()
            return plan.bindings.filterKeys { it in ids }
        }

        fun resolveSelectedTab(screen: Screen?, selected: String?): String? {
            val root = screen?.root as? Node.Container ?: return null
            if (root.kind != ContainerKind.Tabs) return null
            return root.children.firstOrNull { it.id == selected }?.id ?: root.children.firstOrNull()?.id
        }
    }
}

/** Identity of one screen instance: the same screen with different params is a different state. */
data class ScreenKey(val screenId: String, val params: ScreenParams = emptyMap())
