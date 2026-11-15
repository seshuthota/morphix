package com.morphix.di

import com.morphix.core.api.MorphixCore
import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.engine.DefinitionEngine
import com.morphix.runtime.engine.ScreenStateRegistry
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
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
}
