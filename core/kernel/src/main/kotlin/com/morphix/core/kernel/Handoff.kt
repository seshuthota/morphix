package com.morphix.core.kernel

import com.morphix.core.model.SearchFilter
import com.morphix.core.model.SearchResultItem
import com.morphix.core.model.VideoItem
import com.morphix.data.youtube.VideoSource
import javax.inject.Inject
import javax.inject.Singleton

/** What the YouTube app is playing, as its media session describes it. */
data class HandoffRequest(
    val title: String,
    /** The channel or artist the session names, when it names one. */
    val channel: String? = null,
    /** Where playback was when it was paused; the same spot is opened in Morphix. */
    val positionMs: Long = 0,
)

/**
 * Decides whether a search result is the video that was playing in YouTube. A title alone is not
 * enough: re-uploads and reaction videos share it. An exact title and the same channel means the
 * video; anything else is a question for the user.
 */
object HandoffMatcher {
    sealed interface Result {
        data class Open(val videoId: String, val startMs: Long) : Result

        /** The search results, best first, when the match is unsure. */
        data class Choose(val candidates: List<VideoItem>) : Result

        data object Nothing : Result
    }

    /**
     * Whether a media session is the video a link points at: the session's own id is best, else
     * the title YouTube puts before the link when sharing ("<title> https://youtu.be/...").
     */
    fun sameVideo(
        videoId: String,
        sharedTitle: String?,
        sessionVideoId: String?,
        sessionTitle: String?,
    ): Boolean {
        if (sessionVideoId != null && sessionVideoId == videoId) return true
        if (sharedTitle.isNullOrBlank() || sessionTitle.isNullOrBlank()) return false
        val shared = normalize(sharedTitle)
        return shared.isNotEmpty() && shared == normalize(sessionTitle)
    }

    fun match(request: HandoffRequest, results: List<VideoItem>): Result {
        val title = normalize(request.title)
        if (title.isEmpty() || results.isEmpty()) return Result.Nothing
        val channel = normalize(request.channel.orEmpty())
        val sameTitle = results.filter { normalize(it.title) == title }
        val sameChannel = sameTitle.filter { channel.isEmpty() || normalize(it.channelName.orEmpty()) == channel }
        if (sameChannel.size == 1) {
            return Result.Open(sameChannel.single().id, request.positionMs.coerceAtLeast(0))
        }
        if (sameChannel.size > 1) return Result.Choose(sameChannel.take(CHOICES))
        return Result.Choose(results.take(CHOICES))
    }

    /**
     * Case, punctuation, bracketed extras ("(Official Video)", "[4K]") and the words every upload
     * adds say nothing about which video this is.
     */
    fun normalize(text: String): String = text.lowercase()
        .replace(BRACKETS, " ")
        .replace(NON_WORD, " ")
        .split(' ')
        .filter { it.isNotEmpty() && it !in NOISE }
        .joinToString(" ")

    private val BRACKETS = Regex("\\([^)]*\\)|\\[[^]]*]")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val NOISE = setOf("official", "video", "music", "lyric", "lyrics", "audio", "hd", "4k", "8k", "mv", "full")
    private const val CHOICES = 5
}

/** Searches YouTube for what the tile read, then lets [HandoffMatcher] decide. */
@Singleton
class HandoffResolver @Inject constructor(private val videoSource: VideoSource) {

    suspend fun resolve(request: HandoffRequest): HandoffMatcher.Result {
        var firstResults = emptyList<VideoItem>()
        val queries = listOfNotNull(
            listOfNotNull(request.title, request.channel).joinToString(" ").take(MAX_QUERY),
            request.title.take(MAX_QUERY),
        ).distinct()
        for (query in queries) {
            val results = search(query)
            if (firstResults.isEmpty()) firstResults = results
            when (val result = HandoffMatcher.match(request, results)) {
                is HandoffMatcher.Result.Open -> return result
                else -> Unit
            }
        }
        if (firstResults.isEmpty()) return HandoffMatcher.Result.Nothing
        return HandoffMatcher.match(request, firstResults)
    }

    private suspend fun search(query: String): List<VideoItem> = runCatching {
        videoSource.search(query, SearchFilter.Videos).items
            .filterIsInstance<SearchResultItem.Video>()
            .map { it.item }
    }.getOrElse { emptyList() }

    private companion object {
        const val MAX_QUERY = 100
    }
}
