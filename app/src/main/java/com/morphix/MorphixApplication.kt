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
import com.morphix.runtime.definition.PlayerSpec
import com.morphix.runtime.definition.VideoScreenSpec
import com.morphix.runtime.definition.defaultExperience
import com.morphix.runtime.definition.stockTheme
import com.morphix.runtime.engine.DefinitionEngine
import com.morphix.runtime.engine.WorkflowRuntime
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

    @Inject
    lateinit var workflowRuntime: WorkflowRuntime

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        // NewPipe's extractor configuration is process global; initialize once, offline-safe.
        newPipeInitializer.initializeNow()
        SingletonImageLoader.setSafe { imageLoader }
        // History recording, progress events and workflows are application-scoped.
        kernel.start()
        workflowRuntime.start()
        // Load (or seed) the Experience Definition. The seed copies the user's theme settings once
        // (review R3); afterwards the definition is the only source of theme.
        appScope.launch {
            val settings = settingsRepository.settings.first()
            // A first run gets the stock look; only the light/dark choice is carried over.
            val theme = stockTheme().copy(
                mode = when (settings.themeMode) {
                    ModelThemeMode.System -> ThemeMode.System
                    ModelThemeMode.Light -> ThemeMode.Light
                    ModelThemeMode.Dark -> ThemeMode.Dark
                },
            )
            val report = definitionEngine.start(
                upgrade = { experience, from ->
                    // Schema 1 had no video screen; copy the user's speed once.
                    if (from < 2) {
                        experience.copy(
                            videoScreen = experience.videoScreen.copy(
                                player = experience.videoScreen.player.copy(defaultSpeed = settings.defaultSpeed),
                            ),
                        )
                    } else {
                        experience
                    }
                },
            ) {
                defaultExperience(
                    theme = theme,
                    videoScreen = VideoScreenSpec(player = PlayerSpec(defaultSpeed = settings.defaultSpeed)),
                )
            }
            Log.i("Morphix", "Experience definition loaded: $report")
        }
    }
}
