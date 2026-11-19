package com.morphix.data.local.imports

import java.io.Reader
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** One video from a Takeout import, aggregated over every time it was watched. */
data class ImportedWatch(
    val videoId: String,
    /** Empty for removed videos and for videos only found in a playlist. */
    val title: String,
    val channelId: String?,
    val channelName: String?,
    val watchedAt: Long,
    val watchCount: Int,
    /** How many different months the video was watched in. */
    val monthSpread: Int,
    /** How many different months its channel was watched in; rewatch weight for affinity. */
    val channelMonths: Int,
    /** Found in a playlist: Watch later, or a named one. */
    val saved: Boolean,
)

/** One search from a Takeout import; only its words matter. */
data class ImportedSearch(val text: String, val searchedAt: Long)

/**
 * The parts of a Google Takeout YouTube export that feed the starting profile: watch history,
 * search history and playlists. Subscriptions are handled by [TakeoutCsv] and the existing
 * subscription importer.
 *
 * The watch history is 25 MB and has 60k+ rows, so [TakeoutJson] streams it and this accumulator
 * keeps one compact row per video instead of one per watch.
 */
object Takeout {
    /** What a preview found, before anything is written. */
    data class Plan(
        val rows: List<ImportedWatch> = emptyList(),
        val queries: List<ImportedSearch> = emptyList(),
        /** Watch entries in the file, music included. */
        val watches: Int = 0,
        /** Distinct channels across the non-music watches. */
        val channels: Int = 0,
        /** Videos watched more than once. */
        val rewatches: Int = 0,
        /** Distinct videos found in playlists. */
        val saved: Int = 0,
        val searches: Int = 0,
        val musicSkipped: Int = 0,
        val removedTitles: Int = 0,
        val skipped: Int = 0,
        val failures: Int = 0,
        val errors: List<String> = emptyList(),
        val fatalError: String? = null,
    )

    internal const val MUSIC_HEADER = "YouTube Music"
    const val PLAYLIST_TIME_COLUMN = "playlistvideocreationtimestamp"
    const val VIDEO_ID_COLUMN = "videoid"

    private val VIDEO_ID = Regex("""(?:[?&]v=|/shorts/|/live/|youtu\.be/)([\w-]{6,})""")
    private val CHANNEL_ID = Regex("""/channel/(UC[\w-]{22})""")
    internal val PLAYLIST_VIDEO_ID = Regex("""^[\w-]{6,}$""")

    internal fun videoIdFromUrl(url: String?): String? = url?.let { VIDEO_ID.find(it)?.groupValues?.get(1) }

    internal fun channelIdFromUrl(url: String?): String? = url?.let { CHANNEL_ID.find(it)?.groupValues?.get(1) }

    internal fun parseInstant(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        return try {
            Instant.parse(text).toEpochMilli()
        } catch (_: Exception) {
            try {
                OffsetDateTime.parse(text).toInstant().toEpochMilli()
            } catch (_: Exception) {
                null
            }
        }
    }

    /** Epoch month of an instant, in UTC: two watches a year apart are two months apart. */
    internal fun monthOf(at: Long): Int {
        val date = LocalDate.ofInstant(Instant.ofEpochMilli(at), ZoneOffset.UTC)
        return date.year * 12 + date.monthValue
    }

    /** "Watched End to End 4 Bit Training" gives "End to End 4 Bit Training". */
    internal fun watchTitle(raw: String?): String {
        val title = raw.orEmpty().trim().removePrefix("Watched ").trim()
        return if (title.startsWith("http://") || title.startsWith("https://")) "" else title
    }

    internal fun searchText(raw: String?): String =
        raw.orEmpty().trim().removePrefix("Searched for ").trim()

    /** Decides whether a picked JSON file is a watch history or a search history. */
    enum class Kind { Watches, Searches }
}

/**
 * Reads Takeout history arrays into a [Takeout.Plan]. The [kind] is fixed for a file found inside
 * the zip; for a single picked file the first element decides.
 */
internal object TakeoutHistory {
    fun readJson(source: Reader, kind: Takeout.Kind?, into: TakeoutAccumulator) {
        var decided = kind
        TakeoutJson.forEachElement(source) { element ->
            if (element == null) {
                into.recordFailure("An entry could not be read")
                return@forEachElement
            }
            if (decided == null) {
                decided = if (element.title?.startsWith("Searched for", ignoreCase = true) == true) {
                    Takeout.Kind.Searches
                } else {
                    Takeout.Kind.Watches
                }
            }
            when (decided) {
                Takeout.Kind.Searches -> into.addSearch(element)
                Takeout.Kind.Watches -> into.addWatch(element)
            }
        }
    }

    /** `playlists/<name>.csv`: `Video ID, Playlist video creation timestamp`. */
    fun readPlaylist(name: String, content: String, into: TakeoutAccumulator) {
        val rows = TakeoutCsv.parseRows(content.removePrefix("\uFEFF"))
        val headerIndex = rows.indexOfFirst { row -> row.any { it.isNotBlank() } }
        if (headerIndex < 0) {
            into.recordError("Skipped $name: the file is empty")
            return
        }
        val header = rows[headerIndex].map(::normalize)
        // `playlists/playlists.csv` is the index of playlists, not one of them.
        if ("playlistid" in header) return
        // The export adds columns now and then; take the two by name when they are there.
        val idIndex = header.indexOf(Takeout.VIDEO_ID_COLUMN)
        if (idIndex < 0) {
            into.recordError("Skipped $name: no Video ID column")
            return
        }
        val timeIndex = header.indexOf(Takeout.PLAYLIST_TIME_COLUMN)
        for (rowIndex in headerIndex + 1 until rows.size) {
            val row = rows[rowIndex]
            if (row.all { it.isBlank() }) continue
            val videoId = row.getOrNull(idIndex)?.trim().orEmpty()
            if (!Takeout.PLAYLIST_VIDEO_ID.matches(videoId)) {
                into.recordFailure("$name row ${rowIndex + 1}: no video id")
                continue
            }
            val savedAt = timeIndex.takeIf { it >= 0 }?.let { row.getOrNull(it) }?.let(Takeout::parseInstant) ?: 0L
            into.addSaved(videoId, savedAt)
        }
        if (header.none { it == Takeout.PLAYLIST_TIME_COLUMN }) {
            into.recordError("$name has no timestamps; its videos still count as saved")
        }
    }

    private fun normalize(cell: String): String =
        cell.removePrefix("\uFEFF").filter { it.isLetterOrDigit() }.lowercase()
}

/** Mutable aggregation of one Takeout import. Not thread-safe; one import fills it in order. */
internal class TakeoutAccumulator {
    private class Video(val id: String) {
        var title = ""
        var channelId: String? = null
        var channelName: String? = null
        var firstAt = 0L
        var lastAt = 0L
        var watchCount = 0
        val months = HashSet<Int>()
        var saved = false
        var hasWatch = false
    }

    private class Channel {
        var id: String? = null
        var name: String? = null
        val months = HashSet<Int>()
    }

    private val videos = LinkedHashMap<String, Video>()
    private val channels = HashMap<String, Channel>()
    private val queries = LinkedHashMap<String, ImportedSearch>()
    private val savedIds = HashSet<String>()
    private val errors = ErrorLog()

    private var watches = 0
    private var musicSkipped = 0
    private var musicSearches = 0
    private var removedTitles = 0
    private var skipped = 0
    private var failures = 0

    fun recordFailure(message: String) {
        failures++
        errors.add(message)
    }

    fun recordError(message: String) {
        errors.add(message)
    }

    fun addWatch(element: TakeoutJson.Element) {
        val titleUrl = element.titleUrl.orEmpty()
        val videoId = Takeout.videoIdFromUrl(titleUrl)
        if (videoId == null) {
            // A watch history also records community posts and games. They are engagement, but
            // they are not videos: skip them instead of reporting them as unreadable.
            if (titleUrl.isBlank() || isNotAVideo(titleUrl)) {
                skipped++
            } else {
                failures++
                errors.add("An entry has no video link")
            }
            return
        }
        if (isNotAVideo(titleUrl)) {
            skipped++
            return
        }
        val title = Takeout.watchTitle(element.title)
        if (title.startsWith("Used ")) {
            // "Used Shorts creation tools" and similar are not videos.
            skipped++
            return
        }
        val music = element.header == Takeout.MUSIC_HEADER || titleUrl.orEmpty().contains("music.youtube.com")
        if (music) {
            musicSkipped++
            return
        }
        val at = Takeout.parseInstant(element.time)
        if (at == null) {
            failures++
            errors.add("An entry has no readable time")
            return
        }
        watches++
        if (title.isEmpty()) removedTitles++

        val video = videos.getOrPut(videoId) { Video(videoId) }
        if (!video.hasWatch) {
            video.hasWatch = true
            video.firstAt = at
            video.lastAt = at
        }
        video.firstAt = minOf(video.firstAt, at)
        video.lastAt = maxOf(video.lastAt, at)
        video.watchCount++
        video.months += Takeout.monthOf(at)
        if (title.isNotEmpty() && video.title.isEmpty()) video.title = title
        val subtitle = element.subtitles?.firstOrNull()
        val channelId = Takeout.channelIdFromUrl(subtitle?.url)
        val channelName = subtitle?.name?.trim()?.takeIf { it.isNotEmpty() }
        if (video.channelId == null && video.channelName == null) {
            video.channelId = channelId
            video.channelName = channelName
        }
        val key = channelId ?: channelName?.lowercase() ?: return
        val channel = channels.getOrPut(key) { Channel() }
        channel.id = channel.id ?: channelId
        channel.name = channel.name ?: channelName
        channel.months += Takeout.monthOf(at)
    }

    fun addSearch(element: TakeoutJson.Element) {
        val text = Takeout.searchText(element.title)
        val music = element.header == Takeout.MUSIC_HEADER ||
            element.titleUrl.orEmpty().contains("music.youtube.com")
        if (music) {
            musicSearches++
            return
        }
        val at = Takeout.parseInstant(element.time)
        if (text.isEmpty() || at == null) {
            failures++
            errors.add("A search entry could not be read")
            return
        }
        val key = text.lowercase()
        val known = queries[key]
        if (known == null || known.searchedAt < at) queries[key] = ImportedSearch(text, at)
    }

    /** Playables and community posts carry no video to recommend from. */
    private fun isNotAVideo(url: String): Boolean =
        url.contains("playables", ignoreCase = true) || url.contains("/post/", ignoreCase = true)

    fun addSaved(videoId: String, savedAt: Long) {
        savedIds += videoId
        val video = videos.getOrPut(videoId) { Video(videoId) }
        video.saved = true
        if (!video.hasWatch) {
            video.firstAt = maxOf(video.firstAt, savedAt)
            video.lastAt = maxOf(video.lastAt, savedAt)
        }
    }

    fun plan(): Takeout.Plan {
        val rows = videos.values.mapNotNull { video ->
            if (!video.hasWatch && !video.saved) return@mapNotNull null
            val key = video.channelId ?: video.channelName?.lowercase()
            ImportedWatch(
                videoId = video.id,
                title = video.title,
                channelId = video.channelId,
                channelName = video.channelName,
                watchedAt = if (video.hasWatch) video.lastAt else video.firstAt,
                watchCount = video.watchCount,
                monthSpread = video.months.size,
                channelMonths = key?.let { channels[it]?.months?.size } ?: 0,
                saved = video.saved,
            )
        }
        val fatal = if (rows.isEmpty() && queries.isEmpty()) {
            errors.toList().firstOrNull() ?: when {
                musicSkipped > 0 -> "Only YouTube Music was found; playlists and history are needed"
                else -> "No watch history, search history or playlists were found"
            }
        } else {
            null
        }
        return Takeout.Plan(
            rows = rows,
            queries = queries.values.toList(),
            watches = watches,
            channels = channels.size,
            rewatches = rows.count { it.watchCount > 1 },
            saved = savedIds.size,
            searches = queries.size,
            musicSkipped = musicSkipped + musicSearches,
            removedTitles = removedTitles,
            skipped = skipped,
            failures = failures,
            errors = errors.toList(),
            fatalError = fatal,
        )
    }
}
