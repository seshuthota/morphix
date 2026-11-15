package com.morphix.core.model

/** Errors the UI can act on, independent of the extractor in use. */
sealed class SourceError(val technicalMessage: String? = null) {
    data object Network : SourceError()
    data object ContentUnavailable : SourceError()
    data object AgeRestricted : SourceError()
    data object GeoBlocked : SourceError()
    data object Captcha : SourceError()
    data class ParsingFailed(val detail: String? = null) : SourceError(detail)
    data class Unknown(val detail: String? = null) : SourceError(detail)
}

class SourceException(
    val error: SourceError,
    cause: Throwable? = null,
) : Exception(error.technicalMessage ?: error::class.simpleName, cause)
