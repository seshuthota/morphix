package com.morphix.media

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.InterruptedIOException
import kotlinx.coroutines.runBlocking

/**
 * Opens a stream through its newest link, and when YouTube refuses that link, through the next one
 * from [StreamLinks]. Runs on the player's loading thread, so waiting for a new link only looks like
 * buffering, and only when nothing is buffered.
 */
@UnstableApi
internal class RefreshingDataSource(private val upstream: DataSource, private val links: StreamLinks) : DataSource by upstream {
    private var requested: Uri? = null

    override fun open(dataSpec: DataSpec): Long {
        requested = dataSpec.uri
        var url = links.current(dataSpec.uri.toString())
        while (true) {
            try {
                return upstream.open(dataSpec.withUri(url.toUri()))
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (e.responseCode != StreamLinks.HTTP_REFUSED) throw e
                upstream.close()
                val next = try {
                    runBlocking { links.replace(url) }
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException("Stopped while fetching a new link")
                }
                url = next ?: throw e
            }
        }
    }

    /** The link asked for, not the one used: the cache would store a different one as a redirect. */
    override fun getUri(): Uri? = requested?.takeIf { upstream.uri != null }

    // Not delegated: a Java default method keeps the interface's own body under `by`.
    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    class Factory(private val upstream: DataSource.Factory, private val links: StreamLinks) : DataSource.Factory {
        override fun createDataSource(): DataSource = RefreshingDataSource(upstream.createDataSource(), links)
    }
}
