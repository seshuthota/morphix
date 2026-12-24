package com.morphix.core.model

import kotlinx.serialization.Serializable

/** A video as it appears in a list, feed or related shelf. */
data class VideoItem(
    val id: String,
    val url: String,
    val title: String,
    val channelId: String? = null,
    val channelName: String? = null,
    val channelUrl: String? = null,
    val channelAvatarUrl: String? = null,
    val thumbnailUrl: String? = null,
    val durationSec: Long? = null,
    /** Epoch millis, when the source provides it. */
    val uploadedAt: Long? = null,
    /** Human readable upload date ("2 days ago") when no absolute date is available. */
    val uploadDateText: String? = null,
    val viewCount: Long? = null,
    val shortDescription: String? = null,
    val isShort: Boolean = false,
    val isLive: Boolean = false,
)

/** A channel, either from search or from a channel page. */
data class ChannelSummary(
    val id: String,
    val url: String,
    val name: String,
    val avatarUrl: String? = null,
    val bannerUrl: String? = null,
    val subscriberCount: Long? = null,
    val description: String? = null,
    val isVerified: Boolean = false,
)

/** Where a list item came from, so a list can mix videos, channels and playlists. */
sealed interface SearchResultItem {
    data class Video(val item: VideoItem) : SearchResultItem
    data class Channel(val item: ChannelSummary) : SearchResultItem
    data class Playlist(val item: PlaylistSummary) : SearchResultItem
}

enum class SearchFilter { All, Videos, Channels, Playlists }

/**
 * What YouTube itself can narrow a video search by. It answers "newest first" with the usual order
 * (checked 2026-12), so there is no such [Order]; [Uploaded] is the way to recent videos.
 */
data class VideoSearchOptions(
    val uploaded: Uploaded = Uploaded.Any,
    val length: Length = Length.Any,
    val order: Order = Order.Relevance,
) {
    val isDefault: Boolean get() = this == VideoSearchOptions()

    enum class Uploaded(val id: String) { Any("any"), Today("today"), Week("week"), Month("month"), Year("year") }

    /** Under 4 minutes, 4 to 20, over 20. */
    enum class Length(val id: String) { Any("any"), Short("short"), Medium("medium"), Long("long") }

    enum class Order(val id: String) { Relevance("relevance"), Views("views") }

    companion object {
        const val UPLOADED = "uploaded"
        const val LENGTH = "length"
        const val ORDER = "order"

        /** Each param and the values it takes, its default first. */
        val params: Map<String, List<String>> = mapOf(
            UPLOADED to Uploaded.entries.map { it.id },
            LENGTH to Length.entries.map { it.id },
            ORDER to Order.entries.map { it.id },
        )

        fun of(params: Map<String, String>) = VideoSearchOptions(
            uploaded = Uploaded.entries.firstOrNull { it.id == params[UPLOADED] } ?: Uploaded.Any,
            length = Length.entries.firstOrNull { it.id == params[LENGTH] } ?: Length.Any,
            order = Order.entries.firstOrNull { it.id == params[ORDER] } ?: Order.Relevance,
        )
    }
}

/** How a stream must be delivered to ExoPlayer. */
enum class Delivery { Progressive, Dash, Hls }

enum class StreamKind { Video, Live, PostLive, AudioLive }

/**
 * A playable video track.
 *
 * [manifestXml] is present when the extractor URL is a YouTube "progressive" or OTF stream that
 * must be wrapped in a generated DASH manifest before ExoPlayer can seek in it reliably. The
 * generation happens in data/youtube so no extractor type escapes that module.
 */
data class VideoStreamOption(
    val id: String,
    val url: String,
    val delivery: Delivery,
    val mimeType: String,
    val codec: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int? = null,
    val bitrate: Int? = null,
    val isVideoOnly: Boolean = false,
    val manifestXml: String? = null,
    val itag: Int = -1,
) {
    /** A label for the quality picker. */
    val qualityLabel: String
        get() = when {
            height > 0 -> "${height}p"
            else -> id
        }
}

data class AudioStreamOption(
    val id: String,
    val url: String,
    val delivery: Delivery,
    val mimeType: String,
    val codec: String? = null,
    val averageBitrate: Int? = null,
    val channelCount: Int = 2,
    val sampleRate: Int = 0,
    val languageCode: String? = null,
    val audioTrackId: String? = null,
    /** YouTube's name for the track, e.g. "English (United States) original". */
    val audioTrackName: String? = null,
    val audioTrackKind: AudioTrackKind? = null,
    val isDrc: Boolean = false,
    val manifestXml: String? = null,
    val itag: Int = -1,
)

/** Original, dubbed (often by AI) or an audio-description track. */
enum class AudioTrackKind { Original, Dubbed, Descriptive, Secondary }

/** One audio track a video offers, for the player's Audio track menu. */
data class AudioTrack(val id: String, val label: String, val languageCode: String?, val kind: AudioTrackKind?)

data class CaptionTrack(
    val url: String,
    val languageCode: String,
    val label: String,
    val mimeType: String,
    val isAutoGenerated: Boolean,
)

/** A stretch of a video that starts at [startMs]. The title is the chapter name, not the video's. */
@Serializable
data class Chapter(
    val title: String,
    val startMs: Long,
)

/** Full details needed to play a video and to render its info sections. */
data class StreamDetails(
    val video: VideoItem,
    val description: String = "",
    val likeCount: Long? = null,
    val subscriberCount: Long? = null,
    val uploaderAvatarUrl: String? = null,
    val streamKind: StreamKind = StreamKind.Video,
    val hlsUrl: String? = null,
    val dashMpdUrl: String? = null,
    val videoStreams: List<VideoStreamOption> = emptyList(),
    val videoOnlyStreams: List<VideoStreamOption> = emptyList(),
    val audioStreams: List<AudioStreamOption> = emptyList(),
    val captions: List<CaptionTrack> = emptyList(),
    val related: List<VideoItem> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
    val startPositionMs: Long = 0,
    /** YouTube's category ("Howto & Style", "Science & Technology"), when known. */
    val category: String? = null,
    /** The uploader's tags (keywords), trimmed and de-duplicated. */
    val tags: List<String> = emptyList(),
    /** Pictures for the seek bar; null when YouTube has none (live streams, some new videos). */
    val previews: SeekPreviews? = null,
)

/** The kinds of uploads a channel page lists apart. */
enum class ChannelTab(val id: String) {
    Videos("videos"),
    Shorts("shorts"),
    Live("live"),

    /** Its rows are playlists, not videos. */
    Playlists("playlists");

    companion object {
        /** The tab called [id]; Videos when it is blank, null when there is no such tab. */
        fun of(id: String?): ChannelTab? = if (id.isNullOrBlank()) Videos else entries.firstOrNull { it.id == id }
    }
}

/** An item from the RSS based subscription feed. */
data class FeedEntry(
    val video: VideoItem,
    val channelId: String,
    val channelName: String,
    val fetchedAt: Long,
)

enum class CommentAuthorType { Regular, Owner, Moderator }

data class CommentItem(
    val id: String,
    val author: String,
    val authorUrl: String? = null,
    val avatarUrl: String? = null,
    val text: String,
    val likeCount: Int? = null,
    val publishedText: String? = null,
    val replyCount: Int = 0,
    val isHearted: Boolean = false,
    val isPinned: Boolean = false,
    val authorType: CommentAuthorType = CommentAuthorType.Regular,
    val timestampSeconds: Int? = null,
)

/** A link extracted from an incoming intent. */
sealed interface ParsedLink {
    data class Video(val videoId: String, val startMs: Long = 0, val isShort: Boolean = false) :
        ParsedLink

    data class Channel(val url: String) : ParsedLink

    data class Playlist(val id: String) : ParsedLink
}

/** A playlist, either from search, a channel page or its own page. */
data class PlaylistSummary(
    val id: String,
    val url: String,
    val title: String,
    val thumbnailUrl: String? = null,
    val channelName: String? = null,
    val channelUrl: String? = null,
    val videoCount: Long? = null,
    val description: String? = null,
)

/** One playlist: its header and its videos, in the playlist's order. */
class PlaylistContents(val info: PlaylistSummary, val videos: PagedResult<VideoItem>)
