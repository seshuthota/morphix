package com.morphix

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.morphix.core.kernel.MorphixKernel
import com.morphix.core.model.ThemeMode as ModelThemeMode
import com.morphix.data.local.FeedRepository
import com.morphix.data.local.SettingsRepository
import com.morphix.data.youtube.NewPipeInitializer
import com.morphix.media.PlaybackController
import com.morphix.notify.UploadCheckJob
import com.morphix.runtime.definition.PlayerSpec
import com.morphix.runtime.definition.ThemeMode
import com.morphix.runtime.definition.ThemeSpec
import com.morphix.runtime.definition.VideoScreenSpec
import com.morphix.runtime.definition.defaultExperience
import com.morphix.runtime.definition.stockTheme
import com.morphix.runtime.engine.DefinitionEngine
import com.morphix.runtime.engine.WorkflowRuntime
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.isActive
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

    @Inject
    lateinit var playback: PlaybackController

    @Inject
    lateinit var feedRepository: FeedRepository

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        // A restore picked in the app is swapped in here, before Hilt builds anything that opens
        // the database.
        com.morphix.data.local.backup.AppBackup.applyPendingRestore(this)
        super.onCreate()
        // NewPipe's extractor configuration is process global; initialize once, offline-safe.
        newPipeInitializer.initializeNow()
        SingletonImageLoader.setSafe { imageLoader }
        // History recording, progress events and workflows are application-scoped.
        kernel.start()
        workflowRuntime.start()
        reportScreenPower()
        // The usual speed is part of the definition, and videos also start while no screen is open.
        appScope.launch {
            definitionEngine.state
                .mapNotNull { it.experience?.videoScreen?.player?.defaultSpeed }
                .distinctUntilChanged()
                .collect { playback.setDefaultSpeed(it) }
        }
        // Keep the subscriptions feed warm while the process lives. The repository's global and
        // per-channel TTLs decide what actually gets fetched; an explicit pull-to-refresh forces
        // everything. The first pass waits for one interval, so opening the app does not start a
        // network refresh behind the user's back (Subscriptions already refreshes when opened).
        appScope.launch {
            while (isActive) {
                delay(FEED_REFRESH_INTERVAL_MS)
                runCatching { feedRepository.refresh(force = false) }
            }
        }
        // While the app is closed, UploadCheckJob does this, only for a layout that acts on uploads.
        appScope.launch {
            definitionEngine.state
                .mapNotNull { it.experience }
                .map(UploadCheckJob::isWanted)
                .distinctUntilChanged()
                .collect { UploadCheckJob.update(this@MorphixApplication, wanted = it) }
        }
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
                }
            )
            val report = definitionEngine.start(
                upgrade = { experience, from ->
                    // Schema 1 had no video screen; copy the user's speed once.
                    if (from < 2) {
                        experience.copy(
                            videoScreen = experience.videoScreen.copy(
                                player = experience.videoScreen.player.copy(defaultSpeed = settings.defaultSpeed)
                            )
                        )
                    } else {
                        experience
                    }
                }
            ) {
                defaultExperience(
                    theme = theme,
                    videoScreen = VideoScreenSpec(player = PlayerSpec(defaultSpeed = settings.defaultSpeed))
                )
            }
            Log.i("Morphix", "Experience definition loaded: $report")
        }
    }

    /** Screen on and off reach only receivers registered while the process lives, as during playback. */
    private fun reportScreenPower() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = kernel.onScreenPower(on = intent.action == Intent.ACTION_SCREEN_ON)
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private companion object {
        const val FEED_REFRESH_INTERVAL_MS = 30 * 60 * 1000L
    }
}
