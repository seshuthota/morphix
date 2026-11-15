package com.morphix

import android.app.Application
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.morphix.core.kernel.MorphixKernel
import com.morphix.data.youtube.NewPipeInitializer
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import android.util.Log
import com.morphix.core.model.ThemeMode as ModelThemeMode
import com.morphix.data.local.SettingsRepository
import com.morphix.runtime.definition.ThemeMode
import com.morphix.runtime.definition.ThemeSpec
import com.morphix.runtime.definition.defaultExperience
import com.morphix.runtime.engine.DefinitionEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@HiltAndroidApp
class MorphixApplication : Application() {
    @Inject
    lateinit var newPipeInitializer: NewPipeInitializer

    @Inject
    lateinit var imageLoader: ImageLoader

    @Inject
    lateinit var kernel: MorphixKernel

    @Inject
    lateinit var definitionEngine: DefinitionEngine

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        // NewPipe's extractor configuration is process global; initialize once, offline-safe.
        newPipeInitializer.initializeNow()
        SingletonImageLoader.setSafe { imageLoader }
        // History recording, progress events and autoplay are application-scoped from P2 on.
        kernel.start()
        // Load (or seed) the Experience Definition. The seed copies the user's theme settings once
        // (review R3); afterwards the definition is the only source of theme.
        appScope.launch {
            val report = definitionEngine.start {
                val settings = settingsRepository.settings.first()
                defaultExperience(
                    ThemeSpec(
                        mode = when (settings.themeMode) {
                            ModelThemeMode.System -> ThemeMode.System
                            ModelThemeMode.Light -> ThemeMode.Light
                            ModelThemeMode.Dark -> ThemeMode.Dark
                        },
                        dynamicColor = settings.dynamicColor,
                    ),
                )
            }
            Log.i("Morphix", "Experience definition loaded: $report")
        }
    }
}
