package com.morphix.runtime.engine

import com.morphix.core.api.ActionResult
import com.morphix.core.api.AppEvent
import com.morphix.core.api.CollectionChange
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.core.api.WatchState
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.Refs
import com.morphix.runtime.definition.Workflow
import com.morphix.runtime.definition.WorkflowActionEvents
import com.morphix.runtime.definition.WorkflowCondition
import com.morphix.runtime.definition.WorkflowOutcome
import com.morphix.runtime.definition.WorkflowRunRecord
import com.morphix.runtime.definition.WorkflowRunStore
import com.morphix.runtime.definition.WorkflowSettingsKeys
import com.morphix.runtime.definition.refPath
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Reads the app preference a `settingEnabled` condition asks about. */
fun interface WorkflowSettings {
    suspend fun isEnabled(key: String): Boolean
}

/**
 * The app-scoped workflow engine (plan §4.3). It reacts to core events, evaluates fixed conditions
 * over the user's data and runs core actions through [MorphixCore.perform]. Rules:
 *
 * - one event is processed at a time;
 * - events caused by a run carry depth + 1 and stop above depth 3;
 * - a workflow never re-runs itself within one chain;
 * - at most one run per workflow per second;
 * - every attempt is logged with an outcome and a short reason.
 *
 * It reads the definition at event time, so a patch applies to the next event without restarting.
 */
class WorkflowRuntime(
    private val core: MorphixCore,
    private val currentExperience: () -> Experience?,
    private val runs: WorkflowRunStore,
    private val settings: WorkflowSettings,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private var job: Job? = null
    private val lastRunAt = mutableMapOf<String, Long>()

    private var chainDepth = 0
    private var chainWorkflows = mutableSetOf<String>()
    private var expectedEvents: Set<String> = emptySet()
    private var expectUntil = 0L

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            core.events.collect { event -> runCatching { onEvent(event) } }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun onEvent(event: AppEvent) {
        val experience = currentExperience() ?: return
        val name = eventName(event)
        val possible = experience.workflows.filter { it.enabled && it.trigger.event == name }
        if (possible.isEmpty()) {
            endChain()
            return
        }
        val now = clock()
        val descendant = name in expectedEvents && now <= expectUntil
        val depth = if (descendant) chainDepth + 1 else 0
        if (depth > MAX_DEPTH) {
            possible.forEach { workflow ->
                log(event, workflow, WorkflowOutcome.Blocked, "depth $depth exceeds $MAX_DEPTH", depth)
            }
            endChain()
            return
        }
        if (depth == 0) chainWorkflows.clear()
        chainDepth = depth

        val refs = eventRefs(event)
        val emittedEvents = mutableSetOf<String>()
        possible.forEach { workflow ->
            if (depth > 0 && workflow.id in chainWorkflows) {
                log(event, workflow, WorkflowOutcome.Blocked, "would re-trigger itself in this chain", depth)
                return@forEach
            }
            val previous = lastRunAt[workflow.id]
            if (previous != null && now - previous < RATE_LIMIT_MS) {
                log(event, workflow, WorkflowOutcome.Blocked, "rate limited (one run per second)", depth)
                return@forEach
            }
            val failedCondition = workflow.conditions.firstNotNullOfOrNull { conditionFailure(it, event) }
            if (failedCondition != null) {
                log(event, workflow, WorkflowOutcome.Skipped, failedCondition, depth)
                return@forEach
            }
            val missingRef = missingEventRef(workflow, refs)
            if (missingRef != null) {
                log(event, workflow, WorkflowOutcome.Skipped, "$missingRef has no value for this event", depth)
                return@forEach
            }
            lastRunAt[workflow.id] = now
            val result = runActions(workflow, refs)
            if (result.failure != null) {
                log(event, workflow, WorkflowOutcome.Failed, result.failure, depth)
            } else {
                log(event, workflow, WorkflowOutcome.Ran, "${workflow.actions.size} actions", depth)
            }
            chainWorkflows += workflow.id
            emittedEvents += result.emittedEvents
        }
        expectedEvents = emittedEvents
        expectUntil = if (emittedEvents.isEmpty()) 0L else now + DESCENDANT_WINDOW_MS
        if (emittedEvents.isEmpty()) endChain()
    }

    private fun endChain() {
        expectedEvents = emptySet()
        expectUntil = 0L
        chainDepth = 0
        chainWorkflows.clear()
    }

    /** An optional event field referenced by an action but absent from this event. */
    private fun missingEventRef(workflow: Workflow, refs: Map<String, String>): String? {
        fun scan(value: kotlinx.serialization.json.JsonElement?): String? {
            val obj = value as? kotlinx.serialization.json.JsonObject
            if (obj != null) {
                val ref = refPath(obj)
                if (ref != null && ref.startsWith(Refs.EVENT_PREFIX) && ref !in refs) return ref
                obj.values.forEach { child -> scan(child)?.let { return it } }
            }
            return null
        }
        return workflow.actions.asSequence()
            .flatMap { it.args.values.asSequence() }
            .mapNotNull { scan(it) }
            .firstOrNull()
    }

    private data class ActionRun(val emittedEvents: Set<String>, val failure: String?)

    private suspend fun runActions(workflow: Workflow, refs: Map<String, String>): ActionRun {
        val emitted = mutableSetOf<String>()
        workflow.actions.forEach { spec ->
            val resolution = ActionResolver.resolve(spec, item = null, eventRefs = refs)
            when (resolution) {
                is Resolution.Unresolved ->
                    return ActionRun(emitted, "${spec.action}: ${resolution.reason}")
                is Resolution.Resolved -> when (val result = core.perform(resolution.action)) {
                    is ActionResult.Rejected ->
                        return ActionRun(emitted, "${spec.action}: ${result.message}")
                    is ActionResult.Ok -> emitted += WorkflowActionEvents.byAction[spec.action].orEmpty()
                }
            }
        }
        return ActionRun(emitted, null)
    }

    // -----------------------------------------------------------------------------------------
    // Conditions

    private suspend fun conditionFailure(condition: WorkflowCondition, event: AppEvent): String? {
        val label = label(condition)
        return if (matches(condition, event)) null else "$label is false"
    }

    private suspend fun matches(condition: WorkflowCondition, event: AppEvent): Boolean = when (condition) {
        is WorkflowCondition.InCollectionOfType -> {
            val videoId = videoId(event) ?: return false
            val collections = queryRows(
                Query(Sources.COLLECTIONS, params = mapOf("type" to condition.type), limit = LIMIT),
            ).filterIsInstance<Row.Collection>()
            val eventCollection = (event as? AppEvent.PlaybackCompleted)?.collectionId
            collections.any { collection ->
                collection.id == eventCollection || collectionContains(collection.id, videoId)
            }
        }

        is WorkflowCondition.InCollection -> {
            val videoId = videoId(event) ?: return false
            (event as? AppEvent.PlaybackCompleted)?.collectionId == condition.collectionId ||
                collectionContains(condition.collectionId, videoId)
        }

        is WorkflowCondition.FieldEquals -> {
            val videoId = videoId(event) ?: return false
            val collectionIds = queryRows(Query(Sources.COLLECTIONS, limit = LIMIT))
                .filterIsInstance<Row.Collection>()
                .map { it.id }
            val candidates = (listOfNotNull((event as? AppEvent.PlaybackCompleted)?.collectionId) + collectionIds).distinct()
            candidates.any { id ->
                queryRows(collectionQuery(id)).filterIsInstance<Row.Video>()
                    .any { it.id == videoId && it.fields[condition.key] == condition.value }
            }
        }

        is WorkflowCondition.WatchStateIs -> {
            val videoId = videoId(event) ?: return false
            queryRows(Query(Sources.HISTORY, limit = LIMIT))
                .filterIsInstance<Row.Video>()
                .firstOrNull { it.id == videoId }
                ?.watchState == condition.state
        }

        is WorkflowCondition.SettingEnabled -> settings.isEnabled(condition.key)
    }

    private suspend fun collectionContains(collectionId: String, videoId: String): Boolean =
        queryRows(collectionQuery(collectionId))
            .filterIsInstance<Row.Video>()
            .any { it.id == videoId }

    private fun collectionQuery(collectionId: String) =
        Query(Sources.COLLECTION, params = mapOf("collectionId" to collectionId), limit = LIMIT)

    /** One shot even for a live local source: the first result is the current row set. */
    private suspend fun queryRows(query: Query): List<Row> =
        when (val state = core.observe(query).first { it is QueryState.Data || it is QueryState.Failed }) {
            is QueryState.Data -> state.rows
            is QueryState.Failed -> emptyList()
            QueryState.Loading -> emptyList()
        }

    private fun label(condition: WorkflowCondition): String = when (condition) {
        is WorkflowCondition.InCollectionOfType -> "inCollectionOfType(${condition.type})"
        is WorkflowCondition.InCollection -> "inCollection(${condition.collectionId})"
        is WorkflowCondition.FieldEquals -> "fieldEquals(${condition.key})"
        is WorkflowCondition.WatchStateIs -> "watchStateIs(${condition.state.name.lowercase()})"
        is WorkflowCondition.SettingEnabled -> "settingEnabled(${condition.key})"
    }

    // -----------------------------------------------------------------------------------------
    // Events and logging

    private fun videoId(event: AppEvent): String? = eventRefs(event)["${Refs.EVENT_PREFIX}videoId"]

    private fun log(event: AppEvent, workflow: Workflow, outcome: WorkflowOutcome, reason: String, depth: Int) {
        val record = WorkflowRunRecord(
            id = newId(),
            workflowId = workflow.id,
            workflowName = workflow.name,
            trigger = eventName(event),
            outcome = outcome,
            detail = "${eventDetail(event)}; $reason",
            depth = depth,
            at = clock(),
        )
        scope.launch { runCatching { runs.record(record) } }
    }

    private fun eventName(event: AppEvent): String = when (event) {
        is AppEvent.PlaybackStarted -> "playback.started"
        is AppEvent.PlaybackPaused -> "playback.paused"
        is AppEvent.PlaybackProgress -> "playback.progress"
        is AppEvent.PlaybackCompleted -> "playback.completed"
        is AppEvent.CollectionChanged -> "collection.changed"
        is AppEvent.ItemFieldChanged -> "item.fieldChanged"
        is AppEvent.SubscriptionChanged -> "subscription.changed"
        is AppEvent.FeedRefreshed -> "feed.refreshed"
        is AppEvent.ScreenOpened -> "screen.opened"
    }

    private fun eventDetail(event: AppEvent): String = when (event) {
        is AppEvent.PlaybackStarted -> "videoId=${event.videoId}"
        is AppEvent.PlaybackPaused -> "videoId=${event.videoId}"
        is AppEvent.PlaybackProgress -> "videoId=${event.videoId}, percent=${event.percent}"
        is AppEvent.PlaybackCompleted -> buildString {
            append("videoId=${event.videoId}")
            event.collectionId?.let { append(", collectionId=$it") }
        }
        is AppEvent.CollectionChanged -> "collectionId=${event.collectionId}, change=${event.change.wire()}"
        is AppEvent.ItemFieldChanged -> "videoId=${event.videoId}, collectionId=${event.collectionId}"
        is AppEvent.SubscriptionChanged -> "channelId=${event.channelId}, subscribed=${event.subscribed}"
        is AppEvent.FeedRefreshed -> "itemCount=${event.itemCount}"
        is AppEvent.ScreenOpened -> "screenId=${event.screenId}"
    }

    private fun eventRefs(event: AppEvent): Map<String, String> = buildMap {
        when (event) {
            is AppEvent.PlaybackStarted -> {
                put("event.videoId", event.videoId)
                event.title?.let { put("event.title", it) }
            }
            is AppEvent.PlaybackPaused -> put("event.videoId", event.videoId)
            is AppEvent.PlaybackProgress -> {
                put("event.videoId", event.videoId)
                put("event.percent", event.percent.toString())
            }
            is AppEvent.PlaybackCompleted -> {
                put("event.videoId", event.videoId)
                event.collectionId?.let { put("event.collectionId", it) }
                event.collectionType?.let { put("event.collectionType", it) }
            }
            is AppEvent.CollectionChanged -> {
                put("event.collectionId", event.collectionId)
                put("event.change", event.change.wire())
            }
            is AppEvent.ItemFieldChanged -> {
                put("event.collectionId", event.collectionId)
                put("event.videoId", event.videoId)
                put("event.key", event.key)
                put("event.value", event.value)
            }
            is AppEvent.SubscriptionChanged -> {
                put("event.channelId", event.channelId)
                put("event.subscribed", event.subscribed.toString())
            }
            is AppEvent.FeedRefreshed -> put("event.itemCount", event.itemCount.toString())
            is AppEvent.ScreenOpened -> put("event.screenId", event.screenId)
        }
    }

    private fun CollectionChange.wire(): String = when (this) {
        CollectionChange.Created -> "created"
        CollectionChange.Renamed -> "renamed"
        CollectionChange.Deleted -> "deleted"
        CollectionChange.ItemAdded -> "itemAdded"
        CollectionChange.ItemRemoved -> "itemRemoved"
        CollectionChange.ItemMoved -> "itemMoved"
    }

    private companion object {
        const val MAX_DEPTH = 3
        const val RATE_LIMIT_MS = 1_000L
        const val DESCENDANT_WINDOW_MS = 5_000L
        const val LIMIT = 500
    }
}
