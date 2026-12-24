package com.morphix.di

import android.content.Context
import android.os.PowerManager
import com.morphix.agent.ChatModel
import com.morphix.assistant.CapabilityProber
import com.morphix.assistant.ConfiguredChatModel
import com.morphix.assistant.ModelInterestLabeler
import com.morphix.assistant.ModelProfileStore
import com.morphix.assistant.NetworkCapabilityProber
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.UsageRecorder
import com.morphix.core.api.UsageStore
import com.morphix.core.kernel.InterestLabeler
import com.morphix.data.local.SettingsRepository
import com.morphix.media.QueueStore
import com.morphix.playback.PrefsQueueStore
import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.definition.MomentContext
import com.morphix.runtime.definition.NetworkKind
import com.morphix.runtime.definition.ScreenPower
import com.morphix.runtime.definition.WorkflowRunStore
import com.morphix.runtime.definition.WorkflowSettingsKeys
import com.morphix.runtime.engine.DefinitionEngine
import com.morphix.runtime.engine.ModeRuntime
import com.morphix.runtime.engine.ScreenStateRegistry
import com.morphix.runtime.engine.WorkflowRuntime
import com.morphix.runtime.engine.WorkflowSettings
import com.morphix.usage.FileUsageStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.time.LocalDateTime
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** The app is the only module that wires runtime to storage (plan §2). */
@Module
@InstallIn(SingletonComponent::class)
object RuntimeModule {
    @Provides
    @Singleton
    fun provideDefinitionEngine(store: DefinitionVersionStore): DefinitionEngine = DefinitionEngine(store)

    @Provides
    @Singleton
    fun provideScreenStateRegistry(
        core: MorphixCore,
        engine: DefinitionEngine,
        usage: UsageStore,
        modes: ModeRuntime
    ): ScreenStateRegistry = ScreenStateRegistry(core, engine.state.map { it.shown }, usage = usage, activeModes = modes::activeNow)

    @Provides
    @Singleton
    fun provideModeRuntime(
        @ApplicationContext context: Context,
        engine: DefinitionEngine,
        network: com.morphix.media.NetworkMonitor
    ): ModeRuntime = ModeRuntime(engine.state.map { it.shown }.distinctUntilChanged()) {
        MomentContext(
            time = LocalDateTime.now(),
            network = if (network.isUnmetered()) NetworkKind.Wifi else NetworkKind.Mobile,
            screen = if (context.getSystemService(PowerManager::class.java).isInteractive) ScreenPower.On else ScreenPower.Off
        )
    }

    /** The opt-in, on-device usage log behind layout suggestions (P7). Records nothing while off. */
    @Provides
    @Singleton
    fun provideUsageStore(@ApplicationContext context: Context, settingsRepository: SettingsRepository): UsageStore =
        FileUsageStore(
            File(context.filesDir, FileUsageStore.FILE_NAME),
            settingsRepository.settings.map { it.usageSuggestions },
            CoroutineScope(SupervisorJob() + Dispatchers.IO)
        )

    @Provides
    fun provideUsageRecorder(store: UsageStore): UsageRecorder = store

    @Provides
    @Singleton
    fun provideWorkflowRuntime(
        core: MorphixCore,
        engine: DefinitionEngine,
        runs: WorkflowRunStore,
        settingsRepository: SettingsRepository,
        modes: ModeRuntime
    ): WorkflowRuntime = WorkflowRuntime(
        core = core,
        currentExperience = { engine.current },
        runs = runs,
        settings = WorkflowSettings { key ->
            val settings = settingsRepository.settings.first()
            when (key) {
                WorkflowSettingsKeys.BACKGROUND_PLAYBACK -> settings.backgroundPlayback
                WorkflowSettingsKeys.AUTOPLAY_NEXT -> modes.autoplayNow(engine.current) ?: settings.autoplayNext
                WorkflowSettingsKeys.CAPTIONS_ENABLED -> settings.captionsEnabled
                else -> false
            }
        },
        now = modes.now,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    )

    @Provides
    @Singleton
    fun provideModelProfileStore(@ApplicationContext context: Context): ModelProfileStore = ModelProfileStore(context)

    /** The playback queue survives process death in prefs; the queue logic stays in `media`. */
    @Provides
    @Singleton
    fun provideQueueStore(store: PrefsQueueStore): QueueStore = store

    /** Probes a new profile's tool calling, JSON reliability and context size. */
    @Provides
    @Singleton
    fun provideCapabilityProber(): CapabilityProber = NetworkCapabilityProber()

    /** The Assistant's saved conversation and pending changes (P7: resumable tasks). */
    @Provides
    @Singleton
    fun provideAssistantSessionStore(@ApplicationContext context: Context): com.morphix.assistant.AssistantSessionStore =
        com.morphix.assistant.FileAssistantSessionStore(context)

    /** Layouts the user saved by name; part of the backup like every small file of the app. */
    @Provides
    @Singleton
    fun provideSavedLayoutStore(@ApplicationContext context: Context): com.morphix.layouts.SavedLayoutStore =
        com.morphix.layouts.SavedLayoutStore(File(context.filesDir, com.morphix.layouts.SavedLayoutStore.FILE_NAME))

    /** The Assistant's user-visible, deletable memory notes (P7). */
    @Provides
    @Singleton
    fun provideMemoryNoteStore(@ApplicationContext context: Context): com.morphix.assistant.MemoryNoteStore =
        com.morphix.assistant.FileMemoryNoteStore(context)

    /**
     * The model behind the assistant: the endpoint the user configured, or the scripted stand-in
     * when none is set.
     */
    @Provides
    @Singleton
    fun provideChatModel(store: ModelProfileStore): ChatModel = ConfiguredChatModel(store)

    /** What the Assistant may read of a video: its captions, when the user asks about it. */
    @Provides
    @Singleton
    fun provideVideoReader(reader: com.morphix.assistant.CaptionVideoReader): com.morphix.agent.VideoReader = reader

    /** Names "For you" interests with the same model; does nothing until one is configured. */
    @Provides
    @Singleton
    fun provideInterestLabeler(store: ModelProfileStore): InterestLabeler = ModelInterestLabeler(store)

    /** Phone notifications for the `notify` action. */
    @Provides
    @Singleton
    fun provideUserNotifier(notifier: com.morphix.notify.PhoneNotifier): com.morphix.core.kernel.UserNotifier = notifier
}
