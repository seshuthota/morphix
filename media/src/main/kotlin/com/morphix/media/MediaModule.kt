package com.morphix.media

import androidx.media3.common.util.UnstableApi
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@UnstableApi
@Module
@InstallIn(SingletonComponent::class)
abstract class MediaModule {
    @Binds
    @Singleton
    abstract fun playbackController(impl: PlaybackControllerImpl): PlaybackController

    @Binds
    @Singleton
    abstract fun videoDownloads(impl: MediaDownloadStore): VideoDownloads

    companion object {
        @Provides
        @Singleton
        fun sleepTimer(controller: PlaybackController): SleepTimer = SleepTimer(controller)

        @Provides
        @Singleton
        fun playbackDiagnostics(): PlaybackDiagnostics = PlaybackDiagnostics()
    }
}
