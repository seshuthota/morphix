package com.morphix.runtime.engine

import com.morphix.core.api.ActionResult
import com.morphix.core.api.AppEvent
import com.morphix.core.api.CollectionChange
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.Query
import com.morphix.core.api.QueryState
import com.morphix.core.api.RejectCodes
import com.morphix.core.api.Row
import com.morphix.core.api.Sources
import com.morphix.core.api.WatchState
import com.morphix.core.model.BuiltInCollections
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.ModeText
import com.morphix.runtime.definition.MomentContext
import com.morphix.runtime.definition.Refs
import com.morphix.runtime.definition.Workflow
import com.morphix.runtime.definition.WorkflowActionEvents
import com.morphix.runtime.definition.WorkflowCondition
import com.morphix.runtime.definition.WorkflowOutcome
import com.morphix.runtime.definition.WorkflowRunRecord
import com.morphix.runtime.definition.WorkflowRunStore
import com.morphix.runtime.definition.WorkflowSettingsKeys
import com.morphix.runtime.definition.refPath
import java.time.LocalDateTime
import java.util.UUID
import kotlinx.coroutines.CancellationException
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
 * - an event a run is expected to cause, arriving within five seconds, carries depth + 1 and
 *   stops above depth 3; unrelated events in between do not reset this;
 * - a workflow never re-runs within one chain;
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
    private val now: () -> MomentContext = { MomentContext(LocalDateTime.now()) },
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private var job: Job? = null
    private val lastRunAt = mutableMapOf<String, Long>()

    /**
     * What a finished run makes the runtime expect: an event with that name arriving before
     * [until] is treated as caused by that run, at [depth] + 1, and may not re-run [workflows].
     */
    private class Expectation(val depth: Int, val workflows: Set<String>, val until: Long)

    /** Open expectations by event name. Unrelated events never clear them; they only expire. */
    private val expectations = mutableMapOf<String, Expectation>()

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            core.events.collect { event ->
                try {
                    onEvent(event)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A broken event must not stop the runtime; workflow errors are logged per run.
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun onEvent(event: AppEvent) {
        val experience = currentExperience() ?: return
        val name = eventName(event)
        val now = clock()
        expectations.values.removeAll { it.until < now }
        val possible = experience.workflows.filter { it.enabled && it.trigger.event == name }
        if (possible.isEmpty()) return

        val parent = expectations[name]
        val depth = if (parent == null) 0 else parent.depth + 1
        if (depth > MAX_DEPTH) {
            possible.forEach { workflow ->
                log(event, workflow, WorkflowOutcome.Blocked, "depth $depth exceeds $MAX_DEPTH", depth, now)
            }
            return
        }
        val chain = parent?.workflows.orEmpty()

        val refs = eventRefs(event)
        val ran = mutableSetOf<String>()
        val emittedEvents = mutableSetOf<String>()
        possible.forEach { workflow ->
            if (workflow.id in chain) {
                log(event, workflow, WorkflowOutcome.Blocked, "would re-trigger itself in this chain", depth, now)
                return@forEach
            }
            // Several uploads found by one check are separate things to act on, not one thing repeating.
            val rateKey = if (event is AppEvent.ChannelUploaded) "${workflow.id}:${event.videoId}" else workflow.id
            val previous = lastRunAt[rateKey]
            if (previous != null && now - previous < RATE_LIMIT_MS) {
                log(event, workflow, WorkflowOutcome.Blocked, "rate limited (one run per second)", depth, now)
                return@forEach
            }
            try {
                val failedCondition = workflow.conditions.firstNotNullOfOrNull { conditionFailure(it, event) }
                if (failedCondition != null) {
                    log(event, workflow, WorkflowOutcome.Skipped, failedCondition, depth, now)
                    return@forEach
                }
                val missingRef = missingEventRef(workflow, refs)
                if (missingRef != null) {
                    log(event, workflow, WorkflowOutcome.Skipped, "$missingRef has no value for this event", depth, now)
                    return@forEach
                }
                lastRunAt.values.removeAll { now - it >= RATE_LIMIT_MS }
                lastRunAt[rateKey] = now
                ran += workflow.id
                val result = runActions(workflow, refs)
                emittedEvents += result.emittedEvents
                when {
                    result.failure != null -> log(event, workflow, WorkflowOutcome.Failed, result.failure, depth, now)
                    result.nothingNext != null -> log(event, workflow, WorkflowOutcome.Skipped, result.nothingNext, depth, now)
                    else -> log(event, workflow, WorkflowOutcome.Ran, "${workflow.actions.size} actions", depth, now)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log(event, workflow, WorkflowOutcome.Failed, "error: ${e.message ?: e.javaClass.simpleName}", depth, now)
            }
        }

        if (emittedEvents.isEmpty()) return
        val until = now + DESCENDANT_WINDOW_MS
        emittedEvents.forEach { emitted ->
            val open = expectations[emitted]
            expectations[emitted] = Expectation(
                depth = maxOf(depth, open?.depth ?: 0),
                workflows = chain + ran + open?.workflows.orEmpty(),
                until = until,
            )
        }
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

    /**
     * [failure] ends the run as failed. [nothingNext] ends it as skipped: a play-next action had
     * nothing to play (end of a collection, no related video), which is expected, not an error.
     */
    private data class ActionRun(
        val emittedEvents: Set<String>,
        val failure: String? = null,
        val nothingNext: String? = null,
    )

    private suspend fun runActions(workflow: Workflow, refs: Map<String, String>): ActionRun {
        val emitted = mutableSetOf<String>()
        workflow.actions.forEach { spec ->
            val resolution = ActionResolver.resolve(spec, item = null, eventRefs = refs)
            when (resolution) {
                is Resolution.Unresolved ->
                    return ActionRun(emitted, failure = "${spec.action}: ${resolution.reason}")

                is Resolution.Resolved -> when (val result = core.perform(resolution.action)) {
                    is ActionResult.Rejected -> when (result.code) {
                        // Already as asked: the rest of the workflow still runs.
                        RejectCodes.ALREADY_DONE -> Unit

                        RejectCodes.NO_NEXT -> return ActionRun(emitted, nothingNext = "${spec.action}: ${result.message}")

                        else -> return ActionRun(emitted, failure = "${spec.action}: ${result.message}")
                    }

                    is ActionResult.Ok -> emitted += WorkflowActionEvents.byAction[spec.action].orEmpty()
                }
            }
        }
        return ActionRun(emitted)
    }

    // -----------------------------------------------------------------------------------------
    // Conditions

    private suspend fun conditionFailure(condition: WorkflowCondition, event: AppEvent): String? {
        val label = label(condition)
        return if (matches(condition, event)) null else "$label is false"
    }

    private suspend fun matches(condition: WorkflowCondition, event: AppEvent): Boolean = when (condition) {
        is WorkflowCondition.InCollectionOfType -> {
            if (event is AppEvent.PartFinished) return event.collectionType == condition.type
            val videoId = videoId(event) ?: return false
            val collections = queryRows(
                Query(Sources.COLLECTIONS, params = mapOf("type" to condition.type), limit = LIMIT),
            ).filterIsInstance<Row.Collection>()
            val eventCollection = namedCollection(event)
            collections.any { collection ->
                collection.id == eventCollection || collectionContains(collection.id, videoId)
            }
        }

        is WorkflowCondition.InCollection -> {
            // A change is about its own collection, whatever else the video is in.
            if (event is AppEvent.CollectionChanged) return event.collectionId == condition.collectionId
            if (event is AppEvent.PartFinished) return event.collectionId == condition.collectionId
            channelId(event)?.let { if (folderContains(condition.collectionId, it)) return true }
            val videoId = videoId(event) ?: return false
            namedCollection(event) == condition.collectionId ||
                collectionContains(condition.collectionId, videoId)
        }

        is WorkflowCondition.ChangeIs -> (event as? AppEvent.CollectionChanged)?.change == condition.change

        is WorkflowCondition.CountAtLeast -> event is AppEvent.VideoSkipped && event.count >= condition.count

        is WorkflowCondition.FieldEquals -> {
            val videoId = videoId(event) ?: return false
            val collectionIds = queryRows(Query(Sources.COLLECTIONS, limit = LIMIT))
                .filterIsInstance<Row.Collection>()
                .map { it.id }
            val candidates = (listOfNotNull(namedCollection(event)) + collectionIds).distinct()
            candidates.any { id ->
                queryRows(collectionQuery(id)).filterIsInstance<Row.Video>()
                    .any { it.itemIdentity == videoId && it.fields[condition.key] == condition.value }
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

        WorkflowCondition.NotInAnyCollection -> {
            val videoId = videoId(event) ?: return false
            // The kernel names the first collection of a finished video; none named means none.
            if (event is AppEvent.PlaybackCompleted || event is AppEvent.VideoFinished) {
                namedCollection(event) == null
            } else {
                queryRows(Query(Sources.COLLECTIONS, limit = LIMIT))
                    .filterIsInstance<Row.Collection>()
                    .filter { it.id != BuiltInCollections.LIKED }
                    .none { collectionContains(it.id, videoId) }
            }
        }

        is WorkflowCondition.During -> condition.moment.holds(now())

        is WorkflowCondition.VideoMatches -> videoId(event)?.let { core.videoMatches(it, condition.match) } == true
    }

    /** The collection the kernel named for a video that ended. */
    private fun namedCollection(event: AppEvent): String? = when (event) {
        is AppEvent.PlaybackCompleted -> event.collectionId
        is AppEvent.VideoFinished -> event.collectionId
        is AppEvent.PartFinished -> event.collectionId
        else -> null
    }

    private fun channelId(event: AppEvent): String? = when (event) {
        is AppEvent.ChannelUploaded -> event.channelId
        is AppEvent.VideoSkipped -> event.channelId
        else -> null
    }

    private suspend fun folderContains(collectionId: String, channelId: String): Boolean =
        queryRows(Query(Sources.COLLECTION_CHANNELS, params = mapOf("collectionId" to collectionId), limit = LIMIT))
            .any { it is Row.Channel && it.id == channelId }

    private suspend fun collectionContains(collectionId: String, videoId: String): Boolean =
        queryRows(collectionQuery(collectionId))
            .filterIsInstance<Row.Video>()
            .any { it.itemIdentity == videoId }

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
        is WorkflowCondition.ChangeIs -> "changeIs(${condition.change.wire()})"
        is WorkflowCondition.CountAtLeast -> "countAtLeast(${condition.count})"
        is WorkflowCondition.FieldEquals -> "fieldEquals(${condition.key})"
        is WorkflowCondition.WatchStateIs -> "watchStateIs(${condition.state.name.lowercase()})"
        is WorkflowCondition.SettingEnabled -> "settingEnabled(${condition.key})"
        WorkflowCondition.NotInAnyCollection -> "notInAnyCollection"
        is WorkflowCondition.During -> "moment(${ModeText.moment(condition.moment)})"
        is WorkflowCondition.VideoMatches -> "videoMatches"
    }

    // -----------------------------------------------------------------------------------------
    // Events and logging

    private fun videoId(event: AppEvent): String? = eventRefs(event)["${Refs.EVENT_PREFIX}videoId"]

    private fun log(
        event: AppEvent,
        workflow: Workflow,
        outcome: WorkflowOutcome,
        reason: String,
        depth: Int,
        at: Long,
    ) {
        val record = WorkflowRunRecord(
            id = newId(),
            workflowId = workflow.id,
            workflowName = workflow.name,
            trigger = eventName(event),
            outcome = outcome,
            detail = "${eventDetail(event)}; $reason",
            depth = depth,
            at = at,
        )
        scope.launch { runCatching { runs.record(record) } }
    }

    private fun eventName(event: AppEvent): String = when (event) {
        is AppEvent.PlaybackStarted -> "playback.started"
        is AppEvent.PlaybackPaused -> "playback.paused"
        is AppEvent.PlaybackProgress -> "playback.progress"
        is AppEvent.PlaybackCompleted -> "playback.completed"
        is AppEvent.VideoFinished -> "video.finished"
        is AppEvent.PartFinished -> "part.finished"
        is AppEvent.VideoLiked -> "video.liked"
        is AppEvent.VideoUnliked -> "video.unliked"
        is AppEvent.CollectionChanged -> "collection.changed"
        is AppEvent.ItemFieldChanged -> "item.fieldChanged"
        is AppEvent.SubscriptionChanged -> "subscription.changed"
        is AppEvent.FeedRefreshed -> "feed.refreshed"
        is AppEvent.ScreenOpened -> "screen.opened"
        is AppEvent.ScreenOff -> "device.screenOff"
        is AppEvent.ScreenOn -> "device.screenOn"
        is AppEvent.ChannelUploaded -> "channel.uploaded"
        is AppEvent.VideoSkipped -> "video.skipped"
    }

    private fun eventDetail(event: AppEvent): String = when (event) {
        is AppEvent.PlaybackStarted -> "videoId=${event.videoId}"

        is AppEvent.PlaybackPaused -> "videoId=${event.videoId}"

        is AppEvent.PlaybackProgress -> "videoId=${event.videoId}, percent=${event.percent}"

        is AppEvent.PlaybackCompleted -> buildString {
            append("videoId=${event.videoId}")
            event.collectionId?.let { append(", collectionId=$it") }
        }

        is AppEvent.VideoFinished -> buildString {
            append("videoId=${event.videoId}")
            event.collectionId?.let { append(", collectionId=$it") }
        }

        is AppEvent.PartFinished -> buildString {
            append("videoId=${event.videoId}, itemId=${event.itemId}, collectionId=${event.collectionId}")
        }

        is AppEvent.VideoLiked -> "videoId=${event.videoId}"

        is AppEvent.VideoUnliked -> "videoId=${event.videoId}"

        is AppEvent.CollectionChanged -> buildString {
            append("collectionId=${event.collectionId}, change=${event.change.wire()}")
            event.videoId?.let { append(", videoId=$it") }
            event.itemId?.let { append(", itemId=$it") }
        }

        is AppEvent.ItemFieldChanged -> "videoId=${event.videoId}, collectionId=${event.collectionId}"

        is AppEvent.SubscriptionChanged -> "channelId=${event.channelId}, subscribed=${event.subscribed}"

        is AppEvent.FeedRefreshed -> "itemCount=${event.itemCount}"

        is AppEvent.ScreenOpened -> "screenId=${event.screenId}"

        is AppEvent.ScreenOff -> "videoId=${event.videoId}"

        is AppEvent.ScreenOn -> "videoId=${event.videoId}"

        is AppEvent.ChannelUploaded -> "videoId=${event.videoId}, channelId=${event.channelId}"

        is AppEvent.VideoSkipped -> "videoId=${event.videoId}, channelId=${event.channelId}, count=${event.count}"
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

            is AppEvent.VideoFinished -> {
                put("event.videoId", event.videoId)
                event.collectionId?.let { put("event.collectionId", it) }
                event.collectionType?.let { put("event.collectionType", it) }
            }

            is AppEvent.PartFinished -> {
                put("event.videoId", event.videoId)
                put("event.itemId", event.itemId)
                put("event.collectionId", event.collectionId)
                event.collectionType?.let { put("event.collectionType", it) }
            }

            is AppEvent.VideoLiked -> put("event.videoId", event.videoId)

            is AppEvent.VideoUnliked -> put("event.videoId", event.videoId)

            is AppEvent.CollectionChanged -> {
                put("event.collectionId", event.collectionId)
                put("event.change", event.change.wire())
                event.videoId?.let { put("event.videoId", it) }
                event.itemId?.let { put("event.itemId", it) }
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

            is AppEvent.ScreenOff -> put("event.videoId", event.videoId)

            is AppEvent.ScreenOn -> put("event.videoId", event.videoId)

            is AppEvent.ChannelUploaded -> {
                put("event.videoId", event.videoId)
                put("event.title", event.title)
                put("event.channelId", event.channelId)
                put("event.channelName", event.channelName)
            }

            is AppEvent.VideoSkipped -> {
                put("event.videoId", event.videoId)
                event.channelId?.let { put("event.channelId", it) }
                event.channelName?.let { put("event.channelName", it) }
                put("event.count", event.count.toString())
            }
        }
    }

    private fun CollectionChange.wire(): String = when (this) {
        CollectionChange.Created -> "created"
        CollectionChange.Renamed -> "renamed"
        CollectionChange.Deleted -> "deleted"
        CollectionChange.ItemAdded -> "itemAdded"
        CollectionChange.ItemRemoved -> "itemRemoved"
        CollectionChange.ItemMoved -> "itemMoved"
        CollectionChange.ChannelAdded -> "channelAdded"
        CollectionChange.ChannelRemoved -> "channelRemoved"
    }

    private companion object {
        const val MAX_DEPTH = 3
        const val RATE_LIMIT_MS = 1_000L
        const val DESCENDANT_WINDOW_MS = 5_000L
        const val LIMIT = 500
    }
}
