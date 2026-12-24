package com.morphix.core.model

/**
 * Why playback failed, in terms the UI and a workflow can reason about. [technicalMessage] is for
 * logs only; [userMessage] is what the player shows. Only the first three are worth retrying;
 * a format or decoder problem will fail the same way, so it stops instead of looping.
 */
data class PlaybackFailure(val kind: Kind, val technicalMessage: String? = null) {
    enum class Kind {
        /** The extractor could not resolve streams (network, unavailable, captcha, parsing). */
        Extraction,

        /** YouTube says the video cannot be watched; [technicalMessage] is its reason, when it gave one. */
        Unavailable,

        /** The player lost the network while buffering. */
        Network,

        /** YouTube refused a freshly signed stream (for example HTTP 403). */
        RefusedStream,

        /** The container or manifest cannot be parsed. */
        UnsupportedFormat,

        /** The device has no decoder for this format. */
        Decoder,

        /** The extractor returned no stream this device can play. */
        NoStreams,

        Unknown
    }

    val retryable: Boolean
        get() = kind == Kind.Extraction || kind == Kind.Network || kind == Kind.RefusedStream

    val userMessage: String
        get() = when (kind) {
            Kind.Extraction -> "Could not load this video."
            Kind.Unavailable -> technicalMessage ?: "This video isn't available on YouTube."
            Kind.Network -> "You're offline. Check your connection and try again."
            Kind.RefusedStream -> "YouTube refused this stream. Trying again may help."
            Kind.UnsupportedFormat -> "Unsupported stream format."
            Kind.Decoder -> "This video format can't be decoded on this device."
            Kind.NoStreams -> "No playable streams for this video."
            Kind.Unknown -> "Playback failed."
        }

    companion object {
        fun from(error: SourceError): PlaybackFailure = when (error) {
            SourceError.Network -> PlaybackFailure(Kind.Network, error.technicalMessage)
            is SourceError.ContentUnavailable -> PlaybackFailure(Kind.Unavailable, error.reason)
            SourceError.AgeRestricted -> PlaybackFailure(Kind.Extraction, "age restricted")
            SourceError.GeoBlocked -> PlaybackFailure(Kind.Extraction, "geo blocked")
            SourceError.Captcha -> PlaybackFailure(Kind.Extraction, "captcha")
            is SourceError.ParsingFailed -> PlaybackFailure(Kind.Extraction, error.technicalMessage)
            is SourceError.Unknown -> PlaybackFailure(Kind.Extraction, error.technicalMessage)
        }
    }
}
