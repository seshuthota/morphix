package com.morphix.agent

/** The definition's own names as a person would say them, for the change card. */
internal object PlainWords {

    /** "When ...": what starts an automation. */
    val EVENTS: Map<String, String> = mapOf(
        "playback.started" to "a video starts",
        "playback.paused" to "you pause a video",
        "playback.progress" to "you get further into a video",
        "playback.completed" to "a video plays to its end",
        "video.finished" to "you finish a video",
        "part.finished" to "you finish a part of a video",
        "video.liked" to "you like a video",
        "video.unliked" to "you take a like back",
        "video.skipped" to "you leave a video early",
        "collection.changed" to "a collection changes",
        "item.fieldChanged" to "a detail of a saved video changes",
        "subscription.changed" to "you follow or unfollow a channel",
        "channel.uploaded" to "a channel you follow uploads a video",
        "feed.refreshed" to "the subscription feed was refreshed",
        "device.screenOff" to "the phone's screen goes off during a video",
        "device.screenOn" to "the phone's screen comes on during a video",
        "screen.opened" to "you open a screen",
    )

    /** What an automation does. Its literal arguments are put behind it. */
    val ACTIONS: Map<String, String> = mapOf(
        "navigate" to "open a screen",
        "openVideo" to "open the video",
        "openChannel" to "open the channel",
        "openPlaylist" to "open the playlist",
        "back" to "go back",
        "play" to "play the video",
        "player.sleep" to "start a sleep timer",
        "player.sleepEndOfItem" to "stop after this video",
        "player.cancelSleep" to "cancel the sleep timer",
        "player.audioOnly" to "switch between audio only and video",
        "player.speed" to "set the speed of this video",
        "player.skipSegments" to "skip a kind of segment",
        "collection.shuffle" to "play a collection in random order",
        "download.save" to "download the video",
        "download.remove" to "delete the download",
        "settings.set" to "switch a setting",
        "playNextInCollection" to "play the next video in the collection",
        "part.markDone" to "tick a part done or not done",
        "playRelated" to "play a related video",
        "queue.playNext" to "play it next",
        "queue.add" to "add it to the queue",
        "queue.remove" to "take it out of the queue",
        "queue.move" to "move it in the queue",
        "queue.clear" to "empty the queue",
        "queue.skip" to "play the next video in the queue",
        "subscribe" to "follow the channel",
        "unsubscribe" to "unfollow the channel",
        "collection.create" to "create a collection",
        "collection.rename" to "rename a collection",
        "collection.delete" to "delete a collection",
        "collection.addItem" to "add it to a collection",
        "collection.addPart" to "save this part to a collection",
        "collection.addParts" to "save parts to a collection",
        "collection.removeItem" to "remove it from a collection",
        "collection.addChannel" to "put the channel into a collection",
        "collection.addChannels" to "put channels into a collection",
        "collection.removeChannel" to "take the channel out of a collection",
        "collection.moveItem" to "move it in a collection",
        "collection.arrange" to "put a collection in order",
        "video.like" to "like the video",
        "item.setField" to "set a detail of the saved video",
        "history.markCompleted" to "mark it completed",
        "history.remove" to "remove it from history",
        "recommendations.notInterested" to "keep it out of For you",
        "recommendations.undoNotInterested" to "let it back into For you",
        "recommendations.showChannel" to "let the channel back into For you",
        "recommendations.hideChannel" to "keep the channel out of For you",
        "notify" to "send a notification",
        "feed.refresh" to "refresh the subscription feed",
        "showMessage" to "show the message",
    )

    /** "maxItems" is "max items"; a name of several words is easier to read apart. */
    fun apart(name: String): String =
        name.replace(Regex("([a-z0-9])([A-Z])")) { "${it.groupValues[1]} ${it.groupValues[2].lowercase()}" }
            .replace(Regex("[_-]+"), " ").replaceFirstChar { it.lowercase() }.trim()
}
