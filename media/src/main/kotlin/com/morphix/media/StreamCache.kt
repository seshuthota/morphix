package com.morphix.media

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.OkHttpClient

/**
 * One on-disk cache for stream segments, shared by every screen and the service. A replay or a
 * seek back to a part already played is served from disk instead of asking YouTube again.
 *
 * The key is the video id and itag, not the signed URL: a new signature must still hit the same
 * cache entry. If the cache folder cannot be opened, playback falls back to the network rather
 * than failing.
 */
@UnstableApi
@Singleton
class StreamCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val links: StreamLinks,
) {
    private val database by lazy { StandaloneDatabaseProvider(context) }

    /** Whether downloads can be stored; both caches share the provider but not their folders. */
    val downloadIndex: DefaultDownloadIndex by lazy { DefaultDownloadIndex(database) }

    /** Segments replayed by streaming, capped and evicted least-recently-used. */
    val cache: SimpleCache? by lazy {
        runCatching {
            SimpleCache(File(context.cacheDir, DIRECTORY), LeastRecentlyUsedCacheEvictor(MAX_BYTES), database)
        }.getOrNull()
    }

    /**
     * Completed downloads. In the permanent (non-backed-up) files folder with no evictor: a saved
     * video must survive Android clearing the cache and must not disappear because playback filled
     * its own cache. Only explicit removal frees it.
     */
    val downloadCache: SimpleCache? by lazy {
        runCatching {
            SimpleCache(downloadDirectory(), NoOpCacheEvictor(), database)
        }.getOrNull()
    }

    /** Where a transfer writes. Playback reads the same cache through [dataSourceFactory]. */
    val downloadDataSourceFactory: CacheDataSource.Factory? by lazy {
        val cache = downloadCache ?: return@lazy null
        CacheDataSource.Factory()
            .setCache(cache)
            .setCacheKeyFactory(VideoCacheKeyFactory())
            .setUpstreamDataSourceFactory(network())
    }

    /**
     * Playback reads the download cache first (without writing to it), then the stream cache, then
     * the network. A saved video therefore plays from disk while ordinary replays still cache.
     */
    val dataSourceFactory: DataSource.Factory by lazy {
        val upstream = network()
        val playback = cache?.let { simple ->
            CacheDataSource.Factory()
                .setCache(simple)
                .setCacheKeyFactory(VideoCacheKeyFactory())
                .setUpstreamDataSourceFactory(upstream)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } ?: upstream
        val saved = downloadCache ?: return@lazy playback
        CacheDataSource.Factory()
            .setCache(saved)
            .setCacheKeyFactory(VideoCacheKeyFactory())
            .setUpstreamDataSourceFactory(playback)
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /**
     * For live streams: never a cache. A live playlist is asked for again every few seconds at the
     * same address, and a cached copy would show the player a stream that stopped moving.
     */
    val liveDataSourceFactory: DataSource.Factory by lazy { network() }

    /** Under both caches, so a replaced link keeps filling the same entry. */
    private fun network(): DataSource.Factory = RefreshingDataSource.Factory(
        OkHttpDataSource.Factory(okHttpClient)
            .setUserAgent(USER_AGENT)
            .setDefaultRequestProperties(mapOf("Accept-Language" to "en-US,en;q=0.9")),
        links,
    )

    internal companion object {
        const val DIRECTORY = "stream_cache"
        const val DOWNLOAD_DIRECTORY = "downloads"
        const val MAX_BYTES = 256L * 1024 * 1024
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"
    }

    /**
     * Earlier builds kept downloads in `cacheDir`, which Android may clear. Move that folder once
     * so an existing saved video keeps its bytes. The cache's `.uid` travels with it.
     */
    private fun downloadDirectory(): File {
        val permanent = File(context.noBackupFilesDir, DOWNLOAD_DIRECTORY)
        val legacy = File(context.cacheDir, DOWNLOAD_DIRECTORY)
        if (!permanent.exists() && legacy.exists()) {
            permanent.parentFile?.mkdirs()
            if (!legacy.renameTo(permanent)) {
                runCatching {
                    legacy.copyRecursively(permanent, overwrite = true)
                    legacy.deleteRecursively()
                }
            }
        }
        return permanent
    }
}

/**
 * A cache key that survives a refreshed stream URL. Google's signed query changes on every
 * extraction, so the id and itag are the stable part; anything else falls back to the full URL.
 */
@UnstableApi
internal class VideoCacheKeyFactory : CacheKeyFactory {
    override fun buildCacheKey(dataSpec: DataSpec): String = videoCacheKey(dataSpec.uri.toString(), dataSpec.key)
}

/** Pure part of the key, so it is testable without an Android Uri. */
internal fun videoCacheKey(url: String, explicitKey: String? = null): String {
    explicitKey?.takeIf { it.isNotBlank() }?.let { return it }
    val query = runCatching { java.net.URI(url).rawQuery }.getOrNull() ?: return url
    val params = query.split('&').mapNotNull { part ->
        val at = part.indexOf('=')
        if (at <= 0) null else part.substring(0, at) to part.substring(at + 1)
    }.toMap()
    val id = params["id"]?.takeIf { it.isNotBlank() } ?: return url
    val itag = params["itag"]?.takeIf { it.isNotBlank() } ?: "none"
    return "$id:$itag"
}
