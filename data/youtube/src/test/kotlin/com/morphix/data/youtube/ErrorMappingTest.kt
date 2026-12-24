package com.morphix.data.youtube

import com.morphix.core.model.SourceError
import com.morphix.core.model.SourceException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

class ErrorMappingTest {
    @Test
    fun `network failures become Network`() {
        assertEquals(SourceError.Network, UnknownHostException("dns").toSourceException().error)
        assertEquals(SourceError.Network, SocketTimeoutException("timeout").toSourceException().error)
        assertEquals(SourceError.Network, IOException("socket").toSourceException().error)
    }

    @Test
    fun `captcha and bot checks become Captcha`() {
        assertEquals(
            SourceError.Captcha,
            ReCaptchaException("challenge", "https://youtube.com").toSourceException().error,
        )
    }

    @Test
    fun `age and geo restrictions are distinct`() {
        assertEquals(
            SourceError.AgeRestricted,
            AgeRestrictedContentException("18+").toSourceException().error,
        )
        assertEquals(
            SourceError.GeoBlocked,
            GeographicRestrictionException("blocked").toSourceException().error,
        )
    }

    @Test
    fun `removed and private videos become ContentUnavailable`() {
        assertEquals(
            SourceError.ContentUnavailable(),
            ContentNotAvailableException("gone").toSourceException().error,
        )
    }

    @Test
    fun `YouTube's own reason is kept`() {
        fun reason(error: Throwable) = (error.toSourceException().error as SourceError.ContentUnavailable).reason
        assertEquals(
            "This live stream recording is not available.",
            reason(ContentNotAvailableException("Got error UNPLAYABLE: \"This live stream recording is not available.\"")),
        )
        assertEquals("Video unavailable.", reason(ContentNotAvailableException("Got error ERROR: \"Video unavailable\"")))
        assertEquals("This video is private.", reason(PrivateContentException("private")))
        assertEquals(null, reason(ContentNotAvailableException("gone")))
    }

    @Test
    fun `parsing failures are reported as ParsingFailed`() {
        assertEquals(
            SourceError.ParsingFailed("changed"),
            ParsingException("changed").toSourceException().error,
        )
    }

    @Test
    fun `an existing SourceException is preserved`() {
        val original = SourceException(SourceError.Captcha)
        assertSame(original, original.toSourceException())
    }
}
