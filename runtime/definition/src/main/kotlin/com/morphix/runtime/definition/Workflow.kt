package com.morphix.runtime.definition

import com.morphix.core.api.CollectionChange
import com.morphix.core.api.RuleMatch
import com.morphix.core.api.WatchState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Declarative behaviour (plan §4.3). A workflow is one event trigger, fixed predicates over the
 * user's data, and an ordered list of core actions. It can never run arbitrary code.
 */
@Serializable
data class Workflow(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val trigger: WorkflowTrigger,
    val conditions: List<WorkflowCondition> = emptyList(),
    val actions: List<ActionSpec> = emptyList(),
)

@Serializable
data class WorkflowTrigger(
    /** An event name from [com.morphix.core.api.CapabilityCatalog.events]. */
    val event: String,
)

/** Fixed predicates a workflow may check. There is no expression language. */
@Serializable
@JsonClassDiscriminator("condition")
sealed interface WorkflowCondition {
    @Serializable
    @SerialName("inCollectionOfType")
    data class InCollectionOfType(val type: String) : WorkflowCondition

    @Serializable
    @SerialName("inCollection")
    data class InCollection(val collectionId: String) : WorkflowCondition

    /** Only for `collection.changed`: what happened to the collection. */
    @Serializable
    @SerialName("changeIs")
    data class ChangeIs(val change: CollectionChange) : WorkflowCondition

    @Serializable
    @SerialName("fieldEquals")
    data class FieldEquals(val key: String, val value: String) : WorkflowCondition

    @Serializable
    @SerialName("watchStateIs")
    data class WatchStateIs(val state: WatchState) : WorkflowCondition

    @Serializable
    @SerialName("settingEnabled")
    data class SettingEnabled(val key: String) : WorkflowCondition

    /** True when the event's video is in none of the user's collections. */
    @Serializable
    @SerialName("notInAnyCollection")
    data object NotInAnyCollection : WorkflowCondition

    /** Only for events with a count, such as `video.skipped`: it happened at least [count] times. */
    @Serializable
    @SerialName("countAtLeast")
    data class CountAtLeast(val count: Int) : WorkflowCondition

    /** True while [moment] holds: hours, days, network, screen. */
    @Serializable
    @SerialName("moment")
    data class During(@SerialName("when") val moment: Moment) : WorkflowCondition

    /** True when the event's video fits [match], read as in a feed rule. */
    @Serializable
    @SerialName("videoMatches")
    data class VideoMatches(val match: RuleMatch) : WorkflowCondition
}

/**
 * Known actions and the events that follow from them. Used for the self-trigger rule, the cycle
 * warning and the runtime's chain tracking. The play actions lead to `playback.started` only: the
 * `playback.completed` that follows minutes later is the user's watching, not the workflow's doing.
 */
object WorkflowActionEvents {
    const val COLLECTION_CHANGED = "collection.changed"

    val byAction: Map<String, Set<String>> = mapOf(
        "play" to setOf("playback.started"),
        "playNextInCollection" to setOf("playback.started"),
        "playRelated" to setOf("playback.started"),
        "collection.shuffle" to setOf("playback.started"),
        "subscribe" to setOf("subscription.changed"),
        "unsubscribe" to setOf("subscription.changed"),
        "collection.create" to setOf(COLLECTION_CHANGED),
        "collection.rename" to setOf(COLLECTION_CHANGED),
        "collection.delete" to setOf(COLLECTION_CHANGED),
        "collection.addItem" to setOf(COLLECTION_CHANGED),
        "collection.addPart" to setOf(COLLECTION_CHANGED),
        "collection.addParts" to setOf(COLLECTION_CHANGED),
        "collection.addChannel" to setOf(COLLECTION_CHANGED),
        "collection.addChannels" to setOf(COLLECTION_CHANGED),
        "collection.removeChannel" to setOf(COLLECTION_CHANGED),
        "collection.removeItem" to setOf(COLLECTION_CHANGED),
        "collection.moveItem" to setOf(COLLECTION_CHANGED),
        "collection.arrange" to setOf(COLLECTION_CHANGED),
        "video.like" to setOf("video.liked", "video.unliked", COLLECTION_CHANGED),
        "item.setField" to setOf("item.fieldChanged"),
        "feed.refresh" to setOf("feed.refreshed"),
    )
}

/** App preferences a workflow may test with `settingEnabled`. Not definition props. */
object WorkflowSettingsKeys {
    const val BACKGROUND_PLAYBACK = "backgroundPlayback"
    const val AUTOPLAY_NEXT = "autoplayNext"
    const val CAPTIONS_ENABLED = "captionsEnabled"

    val all: Set<String> = setOf(BACKGROUND_PLAYBACK, AUTOPLAY_NEXT, CAPTIONS_ENABLED)
}

/**
 * Default workflow: after a video that is in no collection ends, play the first related video when
 * the setting is on. Together with [defaultAutoplayWorkflow] this is the app's "autoplay next".
 */
fun defaultRelatedAutoplayWorkflow(): Workflow = Workflow(
    id = DefaultIds.WORKFLOW_AUTOPLAY_RELATED,
    name = "Autoplay a related video",
    trigger = WorkflowTrigger("playback.completed"),
    conditions = listOf(
        WorkflowCondition.SettingEnabled(WorkflowSettingsKeys.AUTOPLAY_NEXT),
        WorkflowCondition.NotInAnyCollection,
    ),
    actions = listOf(
        ActionSpec(
            action = "playRelated",
            args = buildJsonObject {
                put("videoId", buildJsonObject { put("ref", "event.videoId") })
            },
        ),
    ),
)

/** Default workflow: continue a collection after a video ends, when the setting is on. */
fun defaultAutoplayWorkflow(): Workflow = Workflow(
    id = DefaultIds.WORKFLOW_AUTOPLAY,
    name = "Autoplay next in a collection",
    trigger = WorkflowTrigger("playback.completed"),
    conditions = listOf(WorkflowCondition.SettingEnabled(WorkflowSettingsKeys.AUTOPLAY_NEXT)),
    actions = listOf(
        ActionSpec(
            action = "history.markCompleted",
            args = buildJsonObject {
                put("videoId", buildJsonObject { put("ref", "event.videoId") })
            },
        ),
        ActionSpec(
            action = "playNextInCollection",
            args = buildJsonObject {
                put("collectionId", buildJsonObject { put("ref", "event.collectionId") })
            },
        ),
    ),
)
