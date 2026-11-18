package com.morphix.data.youtube

import java.security.MessageDigest

/**
 * The anonymised lookup key shared by SponsorBlock and DeArrow: the first four hex characters of
 * the video id's SHA-256. Both services accept it, and the full id (and its title) never leaves the
 * device for a lookup.
 */
internal fun videoIdHashPrefix(videoId: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray())
    return digest.take(2).joinToString("") { "%02x".format(it) }
}
