package com.morphix.di

import com.morphix.agent.ChatModel
import com.morphix.agent.ScriptedChatModel
import com.morphix.core.api.MorphixCore
import com.morphix.data.local.SettingsRepository
import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.definition.WorkflowRunStore
import com.morphix.runtime.definition.WorkflowSettingsKeys
import com.morphix.runtime.engine.DefinitionEngine
import com.morphix.runtime.engine.ScreenStateRegistry
import com.morphix.runtime.engine.WorkflowRuntime
import com.morphix.runtime.engine.WorkflowSettings
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
    fun provideScreenStateRegistry(core: MorphixCore, engine: DefinitionEngine): ScreenStateRegistry =
        ScreenStateRegistry(core, engine.state.map { it.experience })

    @Provides
    @Singleton
    fun provideWorkflowRuntime(
        core: MorphixCore,
        engine: DefinitionEngine,
        runs: WorkflowRunStore,
        settingsRepository: SettingsRepository,
    ): WorkflowRuntime = WorkflowRuntime(
        core = core,
        currentExperience = { engine.current },
        runs = runs,
        settings = WorkflowSettings { key ->
            val settings = settingsRepository.settings.first()
            when (key) {
                WorkflowSettingsKeys.BACKGROUND_PLAYBACK -> settings.backgroundPlayback
                WorkflowSettingsKeys.AUTOPLAY_NEXT -> settings.autoplayNext
                WorkflowSettingsKeys.CAPTIONS_ENABLED -> settings.captionsEnabled
                else -> false
            }
        },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    /**
     * The model behind the assistant. Today it is the scripted stand-in; a provider-backed
     * OpenAI-compatible client replaces this one binding and nothing else changes.
     */
    @Provides
    @Singleton
    fun provideChatModel(): ChatModel = ScriptedChatModel()
}
