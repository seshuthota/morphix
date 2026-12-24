package com.morphix.core.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

/** One channel of `collection.addChannels`. */
@Serializable
data class ChannelSpec(val id: String, val url: String? = null, val name: String? = null, val avatarUrl: String? = null)

/**
 * One stretch to save. [startMs] of zero is the first moment. No [endMs] is a moment.
 * The item id is `<videoId>@<startMs>`.
 */
@Serializable
data class PartSpec(
    val videoId: String,
    val startMs: Long,
    val endMs: Long? = null,
    val title: String? = null,
)

/**
 * Every side effect the runtime may request. The catalog in [CapabilityCatalog] is the authority on
 * their names and parameters; this hierarchy is their typed form.
 *
 * Navigation actions are delivered to the app shell through a foreground-only command bus. Data
 * actions run in the kernel even while the app is in the background.
 */
@Serializable
@JsonClassDiscriminator("type")
sealed interface Action {
    @Serializable
    @SerialName("navigate")
    data class Navigate(val screen: String, val params: Map<String, String> = emptyMap()) : Action

    /** [shorts] is set for a Short opened from a list: the Shorts of that list, to swipe through. */
    @Serializable
    @SerialName("openVideo")
    data class OpenVideo(
        val videoId: String,
        val startMs: Long? = null,
        val endMs: Long? = null,
        val shorts: List<String> = emptyList(),
    ) : Action

    @Serializable
    @SerialName("openChannel")
    data class OpenChannel(val url: String) : Action

    /** [playlist] is a link or an id. */
    @Serializable
    @SerialName("openPlaylist")
    data class OpenPlaylist(val playlist: String) : Action

    @Serializable
    @SerialName("back")
    data object Back : Action

    @Serializable
    @SerialName("play")
    data class Play(val videoId: String) : Action

    /**
     * Starts a sleep countdown. [mode] `pause` pauses at zero; `closeApp` stops playback and asks
     * the app to finish, like Flow's close-app timer.
     */
    @Serializable
    @SerialName("player.sleep")
    data class PlayerSleep(val minutes: Int, val mode: String = "pause") : Action

    @Serializable
    @SerialName("player.sleepEndOfItem")
    data object PlayerSleepEndOfItem : Action

    @Serializable
    @SerialName("player.cancelSleep")
    data object PlayerCancelSleep : Action

    @Serializable
    @SerialName("player.audioOnly")
    data class PlayerAudioOnly(
        val enabled: Boolean,
        /** `video`: the next video shows its picture again. Without it, audio only stays on. */
        val scope: String? = null,
    ) : Action

    /** The speed of the video playing now; the next one starts at the usual speed. */
    @Serializable
    @SerialName("player.speed")
    data class PlayerSpeed(val speed: Float) : Action

    /** Skips one kind of marked segment in the video playing now. */
    @Serializable
    @SerialName("player.skipSegments")
    data class PlayerSkipSegments(val category: String) : Action

    /** Plays a collection in random order; what the user queued by hand still comes first. */
    @Serializable
    @SerialName("collection.shuffle")
    data class CollectionShuffle(val collectionId: String) : Action

    /** Saves a video for offline playback; null means the video playing now. */
    @Serializable
    @SerialName("download.save")
    data class DownloadSave(val videoId: String? = null) : Action

    @Serializable
    @SerialName("download.remove")
    data class DownloadRemove(val videoId: String) : Action

    /** Changes one allowlisted player setting; the catalog lists the keys. */
    @Serializable
    @SerialName("settings.set")
    data class SettingsSet(val key: String, val enabled: Boolean) : Action

    @Serializable
    @SerialName("playNextInCollection")
    data class PlayNextInCollection(
        val collectionId: String,
        /** The item to play after. Absent keeps the whole-video next. */
        val afterItemId: String? = null,
    ) : Action

    /** Ticks a part done or not. The item id is the one the collection stores. */
    @Serializable
    @SerialName("part.markDone")
    data class PartMarkDone(val collectionId: String, val itemId: String, val done: Boolean) : Action

    @Serializable
    @SerialName("playRelated")
    data class PlayRelated(val videoId: String) : Action

    /** Puts a video at the front of the playback queue; plays it now when nothing is loaded. */
    @Serializable
    @SerialName("queue.playNext")
    data class QueuePlayNext(val videoId: String) : Action

    /** Puts a video at the end of the playback queue; plays it now when nothing is loaded. */
    @Serializable
    @SerialName("queue.add")
    data class QueueAdd(val videoId: String) : Action

    @Serializable
    @SerialName("queue.remove")
    data class QueueRemove(val videoId: String) : Action

    /** Moves a queued video to [index] (0 plays next); clamped to the queue's length. */
    @Serializable
    @SerialName("queue.move")
    data class QueueMove(val videoId: String, val index: Int) : Action

    @Serializable
    @SerialName("queue.clear")
    data object QueueClear : Action

    /** Plays the first queued video now. */
    @Serializable
    @SerialName("queue.skip")
    data object QueueSkip : Action

    @Serializable
    @SerialName("subscribe")
    data class Subscribe(
        val channelId: String,
        val url: String,
        val name: String,
        val avatarUrl: String? = null,
        val subscriberCount: Long? = null,
    ) : Action

    @Serializable
    @SerialName("unsubscribe")
    data class Unsubscribe(val channelId: String) : Action

    @Serializable
    @SerialName("collection.create")
    data class CollectionCreate(
        /** Optional caller-chosen id; the kernel generates one when absent. */
        val id: String? = null,
        val name: String,
        /** Collection type id. Serialized as `collectionType` to leave `type` to the discriminator. */
        @SerialName("collectionType")
        val type: String? = null,
        val parentId: String? = null,
        val position: Int? = null,
    ) : Action

    @Serializable
    @SerialName("collection.rename")
    data class CollectionRename(val collectionId: String, val name: String) : Action

    @Serializable
    @SerialName("collection.delete")
    data class CollectionDelete(val collectionId: String) : Action

    @Serializable
    @SerialName("collection.addItem")
    data class CollectionAddItem(
        val collectionId: String,
        val videoId: String,
        /** Append when null. */
        val position: Int? = null,
        /** Item fields set together with it, such as the topic of a lesson. */
        val fields: Map<String, String> = emptyMap(),
    ) : Action

    @Serializable
    @SerialName("collection.removeItem")
    data class CollectionRemoveItem(
        val collectionId: String,
        val videoId: String,
        /** The collection item. Absent means the whole video, whose item id is [videoId]. */
        val itemId: String? = null,
    ) : Action

    /**
     * Puts a channel into a collection, which makes the collection a folder of channels. [url] and
     * [name] may be left out for a followed channel.
     */
    @Serializable
    @SerialName("collection.addChannel")
    data class CollectionAddChannel(
        val collectionId: String,
        val channelId: String,
        val url: String? = null,
        val name: String? = null,
        val avatarUrl: String? = null,
    ) : Action

    /** Puts many channels into a collection in one step, so a sorted subscription list fits in one proposal. */
    @Serializable
    @SerialName("collection.addChannels")
    data class CollectionAddChannels(val collectionId: String, val channels: List<ChannelSpec>) : Action

    @Serializable
    @SerialName("collection.removeChannel")
    data class CollectionRemoveChannel(val collectionId: String, val channelId: String) : Action

    /** Shows a phone notification. Tapping it opens [videoId], or the app when there is none. */
    @Serializable
    @SerialName("notify")
    data class Notify(val title: String, val text: String? = null, val videoId: String? = null) : Action

    /** Likes a video, or takes the like back. It stays on the phone, in the built-in Liked collection. */
    @Serializable
    @SerialName("video.like")
    data class VideoLike(val videoId: String, val liked: Boolean = true) : Action

    @Serializable
    @SerialName("collection.moveItem")
    data class CollectionMoveItem(
        val collectionId: String,
        val videoId: String,
        val position: Int,
        /** The collection item. Absent means the whole video, whose item id is [videoId]. */
        val itemId: String? = null,
    ) : Action

    /**
     * Puts videos of a collection in this order, first ones first, and sets their fields, in one step.
     * What is not named keeps its order after them; nothing is added or removed.
     */
    @Serializable
    @SerialName("collection.arrange")
    data class CollectionArrange(val collectionId: String, val items: List<ArrangedItem>) : Action

    @Serializable
    @SerialName("item.setField")
    data class ItemSetField(
        val collectionId: String,
        val videoId: String,
        val key: String,
        val value: String,
        /** The collection item. Absent means the whole video, whose item id is [videoId]. */
        val itemId: String? = null,
    ) : Action

    /**
     * Saves one stretch of a video. The code builds the item id `<videoId>@<startMs>`. The same
     * start twice in one collection is the same item. No [endMs] is a moment.
     */
    @Serializable
    @SerialName("collection.addPart")
    data class CollectionAddPart(
        /** Absent means the built-in Moments collection. */
        val collectionId: String? = null,
        /** Absent means the video playing now. */
        val videoId: String? = null,
        /** Absent means the position playing now. Zero is the first moment, not "missing". */
        val startMs: Long? = null,
        val endMs: Long? = null,
        val title: String? = null,
    ) : Action

    /** Saves many parts in one step, so a long chapter list still fits in one proposal. */
    @Serializable
    @SerialName("collection.addParts")
    data class CollectionAddParts(val collectionId: String, val parts: List<PartSpec>) : Action

    @Serializable
    @SerialName("history.markCompleted")
    data class HistoryMarkCompleted(val videoId: String) : Action

    @Serializable
    @SerialName("history.remove")
    data class HistoryRemove(val videoId: String) : Action

    /** Drops one video from "For you" for good; its channel ranks a little lower. */
    @Serializable
    @SerialName("recommendations.notInterested")
    data class RecommendationsNotInterested(val videoId: String, val channelId: String? = null, val title: String? = null) : Action

    /** Undoes [RecommendationsNotInterested]. */
    @Serializable
    @SerialName("recommendations.undoNotInterested")
    data class RecommendationsUndoNotInterested(val videoId: String) : Action

    /** Undoes [RecommendationsHideChannel]. */
    @Serializable
    @SerialName("recommendations.showChannel")
    data class RecommendationsShowChannel(val channelId: String) : Action

    /** Keeps a channel out of "For you". Search, subscriptions and channel pages are unaffected. */
    @Serializable
    @SerialName("recommendations.hideChannel")
    data class RecommendationsHideChannel(val channelId: String, val channelName: String? = null) : Action

    @Serializable
    @SerialName("feed.refresh")
    data object FeedRefresh : Action

    @Serializable
    @SerialName("showMessage")
    data class ShowMessage(val text: String) : Action
}

/** A navigation-ish command for the shell. Only these are dropped when the app is backgrounded. */
@Serializable
@JsonClassDiscriminator("type")
sealed interface UiCommand {
    @Serializable
    @SerialName("navigate")
    data class Navigate(val screen: String, val params: Map<String, String> = emptyMap()) : UiCommand

    @Serializable
    @SerialName("openVideo")
    data class OpenVideo(
        val videoId: String,
        val startMs: Long? = null,
        val endMs: Long? = null,
        val shorts: List<String> = emptyList(),
    ) : UiCommand

    @Serializable
    @SerialName("openChannel")
    data class OpenChannel(val url: String) : UiCommand

    @Serializable
    @SerialName("openPlaylist")
    data class OpenPlaylist(val id: String) : UiCommand

    @Serializable
    @SerialName("back")
    data object Back : UiCommand

    /** A short message; with [action], the snackbar offers [actionLabel] (e.g. Undo) to run it. */
    @Serializable
    @SerialName("showMessage")
    data class ShowMessage(val text: String, val actionLabel: String? = null, val action: Action? = null) : UiCommand
}

/** One video of a [Action.CollectionArrange]. An empty value clears a field's text. */
@Serializable
data class ArrangedItem(val videoId: String, val fields: Map<String, String> = emptyMap())
