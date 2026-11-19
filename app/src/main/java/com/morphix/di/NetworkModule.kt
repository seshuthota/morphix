package com.morphix.di

import android.content.Context
import coil3.ImageLoader
import coil3.disk.directory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.morphix.data.youtube.NewPipeDownloader
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton
import okhttp3.Cache
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    private const val HTTP_CACHE_BYTES = 32L * 1024 * 1024
    private const val IMAGE_CACHE_BYTES = 128L * 1024 * 1024

    /** One client for extraction, images and playback, as required by the architecture rules. */
    @Provides
    @Singleton
    fun okHttpClient(@ApplicationContext context: Context): OkHttpClient =
        NewPipeDownloader.client(OkHttpClient.Builder())
            .newBuilder()
            .cache(Cache(File(context.cacheDir, "http"), HTTP_CACHE_BYTES))
            .build()

    @Provides
    @Singleton
    fun imageLoader(
        @ApplicationContext context: Context,
        client: OkHttpClient,
    ): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(com.morphix.core.designsystem.image.ThumbnailInterceptor())
            add(OkHttpNetworkFetcherFactory(callFactory = { client }))
        }
        .memoryCache {
            coil3.memory.MemoryCache.Builder()
                .maxSizeBytes(IMAGE_CACHE_BYTES)
                .build()
        }
        .diskCache {
            coil3.disk.DiskCache.Builder()
                .directory(File(context.cacheDir, "image_cache"))
                .maxSizeBytes(IMAGE_CACHE_BYTES)
                .build()
        }
        .crossfade(180)
        .build()
}
