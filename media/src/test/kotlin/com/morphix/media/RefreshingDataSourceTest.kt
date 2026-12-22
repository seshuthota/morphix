package com.morphix.media

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import com.morphix.core.model.Delivery
import com.morphix.core.model.StreamDetails
import com.morphix.core.model.VideoItem
import com.morphix.core.model.VideoStreamOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RefreshingDataSourceTest {
    private val opened = mutableListOf<DataSpec>()

    private inner class Upstream(private val code: (String) -> Int) : DataSource {
        private var at: Uri? = null

        override fun open(dataSpec: DataSpec): Long {
            opened += dataSpec
            val code = code(dataSpec.uri.toString())
            if (code != 206) {
                throw HttpDataSource.InvalidResponseCodeException(code, null, null, emptyMap(), dataSpec, ByteArray(0))
            }
            at = dataSpec.uri
            return 10
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int) = -1
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun getUri(): Uri? = at
        override fun close() {
            at = null
        }
    }

    private fun link(n: Int) = "https://x.googlevideo.com/videoplayback?s=$n&itag=137&clen=1000"

    private fun details(n: Int) = StreamDetails(
        video = VideoItem("v", "https://youtube.com/watch?v=v", "A video"),
        videoOnlyStreams = listOf(VideoStreamOption("v137", link(n), Delivery.Progressive, "video/mp4", itag = 137))
    )

    private fun source(code: (String) -> Int): RefreshingDataSource {
        var n = 0
        val links = StreamLinks({ details(++n) }, { false }, { 0L }).apply { remember(details(0)) }
        return RefreshingDataSource(Upstream(code), links)
    }

    private fun spec() = DataSpec.Builder().setUri(link(0)).setPosition(700).setKey("v:137").build()

    @Test
    fun `goes on from the same byte through the next working link`() {
        val source = source { if (it == link(2)) 206 else 403 }
        assertEquals(10L, source.open(spec()))
        assertEquals(listOf(link(0), link(1), link(2)), opened.map { it.uri.toString() })
        assertEquals(listOf(700L, 700L, 700L), opened.map { it.position })
        assertEquals("the cache must not see a redirect", link(0), source.uri.toString())
    }

    @Test
    fun `other errors are not a reason for a new link`() {
        val source = source { 404 }
        assertThrows(HttpDataSource.InvalidResponseCodeException::class.java) { source.open(spec()) }
        assertEquals(1, opened.size)
    }

    @Test
    fun `gives up with the refusal when every link is refused`() {
        val source = source { 403 }
        val error = assertThrows(HttpDataSource.InvalidResponseCodeException::class.java) { source.open(spec()) }
        assertEquals(403, error.responseCode)
        assertEquals(StreamLinks.MAX_REFRESHES + 1, opened.size)
    }
}
