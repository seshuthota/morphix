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
    -> SourceException(SourceError.ContentUnavailable, this)

    is ParsingException -> SourceException(SourceError.ParsingFailed(message), this)

    is HttpResponseException -> {
        val text = message.orEmpty()
        when {
            text.contains("429") -> SourceException(SourceError.Captcha, this)
            text.contains("404") || text.contains("410") ->
                SourceException(SourceError.ContentUnavailable, this)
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
