package com.morphix.data.local.util

import java.net.URI

/** URL helpers shared by the subscription import and the feed cache. */
object ChannelUrls {
    private val CHANNEL_ID = Regex("/channel/([A-Za-z0-9_-]+)")
    private val HANDLE = Regex("/@([^/]+)")
    private val NAMED_PATH = Regex("/(?:c|user)/([^/]+)")

    /**
     * Canonical form used for de-duplication: lower-case scheme/host, no query, fragment or
     * trailing slash. Returns null when [raw] is blank or cannot be parsed.
     */
    fun normalize(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val normalizedHost = when (host) {
            "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com" -> "youtube.com"
            else -> host.removePrefix("www.")
        }
        val path = uri.path.orEmpty().trimEnd('/').ifEmpty { return null }
        val incomingScheme = uri.scheme?.lowercase()
        val scheme = when {
            normalizedHost == "youtube.com" -> "https"
            incomingScheme == "http" || incomingScheme == "https" -> incomingScheme
            else -> "https"
        }
        return "$scheme://$normalizedHost$path"
    }

    /** Extracts a `UC...` channel id from a /channel/ URL, if present. */
    fun channelIdFromUrl(raw: String): String? =
        CHANNEL_ID.find(raw.trim())?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

    /** Human readable fallback name derived from a channel URL. */
    fun displayNameFromUrl(raw: String): String? {
        HANDLE.find(raw)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { return "@$it" }
        NAMED_PATH.find(raw)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { return it }
        return channelIdFromUrl(raw)
    }

    fun urlForChannelId(channelId: String): String = "https://www.youtube.com/channel/$channelId"
}
