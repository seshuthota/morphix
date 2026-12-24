package com.morphix.data.youtube

import com.morphix.core.model.SourceError
import com.morphix.core.model.SourceException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import org.schabi.newpipe.extractor.exceptions.AccountTerminatedException
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.HttpResponseException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.exceptions.UnsupportedContentInCountryException
import org.schabi.newpipe.extractor.exceptions.YoutubeMusicPremiumContentException

/** Translates extractor failures into the small, stable error surface the UI understands. */
internal fun Throwable.toSourceException(): SourceException = when (this) {
    is SourceException -> this

    is ReCaptchaException,
    is SignInConfirmNotBotException,
    -> SourceException(SourceError.Captcha, this)

    is AgeRestrictedContentException -> SourceException(SourceError.AgeRestricted, this)

    is GeographicRestrictionException,
    is UnsupportedContentInCountryException,
    -> SourceException(SourceError.GeoBlocked, this)

    is ContentNotAvailableException,
    is PrivateContentException,
    is PaidContentException,
    is AccountTerminatedException,
    is YoutubeMusicPremiumContentException,
    -> SourceException(SourceError.ContentUnavailable(unavailableReason()), this)

    is ParsingException -> SourceException(SourceError.ParsingFailed(message), this)

    is HttpResponseException -> {
        val text = message.orEmpty()
        when {
            text.contains("429") -> SourceException(SourceError.Captcha, this)

            text.contains("404") || text.contains("410") ->
                SourceException(SourceError.ContentUnavailable(), this)

            else -> SourceException(SourceError.Network, this)
        }
    }

    is UnknownHostException,
    is SocketTimeoutException,
    is SSLException,
    -> SourceException(SourceError.Network, this)

    is IOException -> SourceException(SourceError.Network, this)

    is ExtractionException -> SourceException(SourceError.ParsingFailed(message), this)

    else -> SourceException(SourceError.Unknown(message), this)
}

/**
 * Why YouTube will not play it, as a sentence for the user, or null when only the extractor's own
 * wording is known. The extractor wraps YouTube's text as `Got error UNPLAYABLE: "<text>"`.
 */
private fun Throwable.unavailableReason(): String? {
    val text = when (this) {
        is PrivateContentException -> "This video is private."
        is YoutubeMusicPremiumContentException -> "This video is only for YouTube Music Premium members."
        is PaidContentException, is AccountTerminatedException -> message
        else -> youtubeReason.find(message.orEmpty())?.groupValues?.get(1)
    }
    return text?.trim()?.takeIf { it.isNotEmpty() }?.let { if (it.last() in ".!?") it else "$it." }
}

private val youtubeReason = Regex("Got error[^\"]*\"(.+)\"", RegexOption.DOT_MATCHES_ALL)
