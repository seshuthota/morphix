package com.morphix.media

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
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
class StreamCache @Inject constructor(@ApplicationContext private val context: Context, private val okHttpClient: OkHttpClient) {
    private val cache: SimpleCache? by lazy {
        runCatching {
            SimpleCache(
                File(context.cacheDir, DIRECTORY),
                LeastRecentlyUsedCacheEvictor(MAX_BYTES),
                StandaloneDatabaseProvider(context)
            )
        }.getOrNull()
    }

    val dataSourceFactory: DataSource.Factory by lazy {
        val upstream: DataSource.Factory = OkHttpDataSource.Factory(okHttpClient)
            .setUserAgent(USER_AGENT)
            .setDefaultRequestProperties(mapOf("Accept-Language" to "en-US,en;q=0.9"))
        val simple = cache ?: return@lazy upstream
        CacheDataSource.Factory()
            .setCache(simple)
            .setCacheKeyFactory(VideoCacheKeyFactory())
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    private companion object {
        const val DIRECTORY = "stream_cache"
        const val MAX_BYTES = 256L * 1024 * 1024
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"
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
