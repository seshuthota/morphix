package com.morphix.data.youtube

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
abstract class YoutubeBindings {
    @Binds
    @Singleton
    abstract fun videoSource(impl: YoutubeVideoSource): VideoSource
}

@Module
@InstallIn(SingletonComponent::class)
object YoutubeModule {
    @Provides
    @Singleton
    fun downloader(client: OkHttpClient): NewPipeDownloader = NewPipeDownloader(client)
}
