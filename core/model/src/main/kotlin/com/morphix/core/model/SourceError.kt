package com.morphix.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Errors the UI can act on, independent of the extractor in use.
 *
 * Serial names are part of the `core/api` wire contract: a `QueryState.Failed` is JSON-safe, and
 * the names never change without a conscious contract bump.
 */
@Serializable
sealed class SourceError(val technicalMessage: String? = null) {
    @Serializable
    @SerialName("network")
    data object Network : SourceError()

    @Serializable
    @SerialName("content_unavailable")
    data class ContentUnavailable(
        /** YouTube's own words, such as "This live stream recording is not available."; null when it gave none. */
        val reason: String? = null
    ) : SourceError(reason)

    @Serializable
    @SerialName("age_restricted")
    data object AgeRestricted : SourceError()

    @Serializable
    @SerialName("geo_blocked")
    data object GeoBlocked : SourceError()

    @Serializable
    @SerialName("captcha")
    data object Captcha : SourceError()

    @Serializable
    @SerialName("parsing_failed")
    data class ParsingFailed(val detail: String? = null) : SourceError(detail)

    @Serializable
    @SerialName("unknown")
    data class Unknown(val detail: String? = null) : SourceError(detail)
}

class SourceException(
    val error: SourceError,
    cause: Throwable? = null,
) : Exception(error.technicalMessage ?: error::class.simpleName, cause)
