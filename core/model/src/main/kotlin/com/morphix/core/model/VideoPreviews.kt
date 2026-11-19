package com.morphix.core.model

/**
 * What the app last showed about a video on a card: title, channel and thumbnail. The video page
 * draws these at once while the full details load, instead of a blank screen.
 */
object VideoPreviews {
    data class Preview(
        val id: String,
        val title: String,
        val channelName: String?,
        val channelAvatarUrl: String?,
        val thumbnailUrl: String?
    )

    private const val CAPACITY = 400
    private val previews = object : LinkedHashMap<String, Preview>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Preview>?) = size > CAPACITY
    }

    fun remember(items: List<Preview>) = synchronized(previews) { items.forEach { previews[it.id] = it } }

    fun rememberVideos(videos: List<VideoItem>) = remember(
        videos.map { Preview(it.id, it.title, it.channelName, it.channelAvatarUrl, it.thumbnailUrl) }
    )

    /** The card's preview, or at least YouTube's standard thumbnail for [videoId]. */
    fun get(videoId: String): Preview = synchronized(previews) { previews[videoId] }
        ?: Preview(videoId, "", null, null, "https://i.ytimg.com/vi/$videoId/hqdefault.jpg")
}
