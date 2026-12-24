package com.morphix.media

import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The track a video plays from must still say what is playing, for the media notification. */
@RunWith(RobolectricTestRunner::class)
class StreamMediaSourceFactoryTest {

    @Test
    fun `a track keeps the video's title, channel and artwork`() {
        val original = MediaItem.Builder()
            .setMediaId("abc123")
            .setUri("morphix://video/abc123")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Rust in 100 seconds")
                    .setArtist("Fireship")
                    .setArtworkUri("https://i.ytimg.com/vi/abc123/hq.jpg".toUri())
                    .setExtras(Bundle())
                    .build(),
            )
            .build()

        val track = StreamMediaSourceFactory.trackItem(original, "https://example.com/video.mp4", "video/mp4", "abc123:137")

        assertEquals("abc123", track.mediaId)
        assertEquals("Rust in 100 seconds", track.mediaMetadata.title.toString())
        assertEquals("Fireship", track.mediaMetadata.artist.toString())
        assertEquals("https://i.ytimg.com/vi/abc123/hq.jpg", track.mediaMetadata.artworkUri.toString())
        assertEquals("https://example.com/video.mp4", track.localConfiguration!!.uri.toString())
        assertEquals("abc123:137", track.localConfiguration!!.customCacheKey)
    }

    @Test
    fun `a live stream never reads through the cache`() {
        var cached = 0
        var live = 0
        fun counting(count: () -> Unit) = androidx.media3.datasource.DataSource.Factory {
            count()
            androidx.media3.datasource.PlaceholderDataSource.INSTANCE
        }
        val factory = StreamMediaSourceFactory(counting { cached++ }, counting { live++ })
        val item = MediaItem.Builder()
            .setMediaId("live1")
            .setMediaMetadata(
                MediaMetadata.Builder().setExtras(
                    Bundle().apply {
                        putBoolean(MediaItemFactory.KEY_LIVE, true)
                        putString(MediaItemFactory.KEY_HLS_URL, "https://example.com/live.m3u8")
                    },
                ).build(),
            )
            .build()
        val source = factory.createMediaSource(item)
        source.prepareSource(
            { _, _ -> },
            androidx.media3.exoplayer.analytics.PlayerId.UNSET,
            androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.getSingletonInstance(
                org.robolectric.RuntimeEnvironment.getApplication()
            ),
        )
        assertEquals(0, cached)
        org.junit.Assert.assertTrue(live > 0)
    }
}
