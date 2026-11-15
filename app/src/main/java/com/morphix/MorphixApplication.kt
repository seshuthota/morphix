package com.morphix

import android.app.Application
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.morphix.core.kernel.MorphixKernel
import com.morphix.data.youtube.NewPipeInitializer
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class MorphixApplication : Application() {
    @Inject
    lateinit var newPipeInitializer: NewPipeInitializer

    @Inject
    lateinit var imageLoader: ImageLoader

    @Inject
    lateinit var kernel: MorphixKernel

    override fun onCreate() {
        super.onCreate()
        // NewPipe's extractor configuration is process global; initialize once, offline-safe.
        newPipeInitializer.initializeNow()
        SingletonImageLoader.setSafe { imageLoader }
        // History recording, progress events and autoplay are application-scoped from P2 on.
        kernel.start()
    }
}
