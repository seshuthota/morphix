package com.morphix.data.youtube

import com.morphix.core.model.ParsedLink

/** URL handling for intents, short links and canonical YouTube URLs. */
object YoutubeUrls {
    private const val VIDEO_ID = "[A-Za-z0-9_-]{11}"
    private val videoIdPattern = Regex("^$VIDEO_ID$")
    private val playlistIdPattern = Regex("^[A-Za-z0-9_-]{2,}$")
    private val hostPattern = Regex(
        "^(www\\.|m\\.|music\\.)?(youtube\\.com|youtube-nocookie\\.com)$",
        RegexOption.IGNORE_CASE,
    )
    private val shortHostPattern = Regex("^(www\\.)?youtu\\.be$", RegexOption.IGNORE_CASE)

    fun watchUrl(videoId: String): String = "https://www.youtube.com/watch?v=$videoId"

    fun playlistUrl(playlistId: String): String = "https://www.youtube.com/playlist?list=$playlistId"

    fun videoId(url: String): String? = parseVideo(url)?.videoId

    fun isVideoId(value: String): Boolean = videoIdPattern.matches(value)

    fun channelUrl(channelId: String): String =
        if (channelId.startsWith("http")) {
            channelId
        } else {
            "https://www.youtube.com/channel/$channelId"
        }

    /** Channel id from a canonical /channel/ URL, else null (handles are resolved by the source). */
    fun channelIdFromUrl(url: String): String? {
        val parsed = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        val segments = parsed.path.orEmpty().split('/').filter { it.isNotBlank() }
        return when {
            segments.size >= 2 && segments[0] == "channel" -> segments[1]
            segments.size >= 2 && segments[0] == "user" -> "user/${segments[1]}"
            segments.isNotEmpty() && segments[0].startsWith("@") -> segments[0]
            segments.size >= 2 && segments[0] == "c" -> segments[1]
            else -> null
        }
    }

    fun parse(url: String): ParsedLink? {
        parseVideo(url)?.let { return it }
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        if (!hostPattern.matches(host) && !shortHostPattern.matches(host)) return null
        val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return null
        return when {
            segments[0] in setOf("channel", "c", "user") -> ParsedLink.Channel(normalizedChannel(url))

            segments[0].startsWith("@") -> ParsedLink.Channel(normalizedChannel(url))

            // `watch?list=` without a video opens the list too.
            segments[0] in setOf("playlist", "watch") ->
                queryParam(uri.rawQuery, "list")?.takeIf { playlistIdPattern.matches(it) }?.let { ParsedLink.Playlist(it) }

            else -> null
        }
    }

    private fun parseVideo(url: String): ParsedLink.Video? {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }

        if (shortHostPattern.matches(host)) {
            val id = segments.firstOrNull() ?: return null
            if (!videoIdPattern.matches(id)) return null
            return ParsedLink.Video(id, startSeconds(uri.rawQuery))
        }
        if (!hostPattern.matches(host)) return null

        return when {
            segments.firstOrNull() == "watch" -> {
                val id = queryParam(uri.rawQuery, "v") ?: return null
                if (!videoIdPattern.matches(id)) return null
                ParsedLink.Video(id, startSeconds(uri.rawQuery))
            }

            segments.firstOrNull() in setOf("shorts", "embed", "live", "v") -> {
                val id = segments.getOrNull(1) ?: return null
                if (!videoIdPattern.matches(id)) return null
                ParsedLink.Video(
                    id,
                    startSeconds(uri.rawQuery),
                    isShort = segments[0] == "shorts",
                )
            }

            else -> null
        }
    }

    private fun normalizedChannel(url: String): String {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return url
        val path = uri.path.orEmpty().trimEnd('/')
        return "https://www.youtube.com$path"
    }

    private fun startSeconds(rawQuery: String?): Long {
        val start = queryParam(rawQuery, "start")?.toLongOrNull()
        if (start != null && start >= 0) return start * 1000
        val t = queryParam(rawQuery, "t") ?: return 0
        if (t.all { it.isDigit() }) return t.toLongOrNull()?.times(1000) ?: 0
        var total = 0L
        var number = 0L
        var matched = false
        for (char in t) {
            when (char) {
                in '0'..'9' -> number = number * 10 + (char - '0')

                'h' -> {
                    total += number * 3600
                    number = 0
                    matched = true
                }

                'm' -> {
                    total += number * 60
                    number = 0
                    matched = true
                }

                's' -> {
                    total += number
                    number = 0
                    matched = true
                }
            }
        }
        return if (matched) total * 1000 else 0
    }

    private fun queryParam(rawQuery: String?, name: String): String? =
        rawQuery.orEmpty()
            .split('&')
            .firstOrNull { it.substringBefore('=') == name }
            ?.substringAfter('=', "")
            ?.takeIf { it.isNotEmpty() }
}
