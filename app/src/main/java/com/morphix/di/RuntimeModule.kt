package com.morphix.di

import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.engine.DefinitionEngine
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** The app is the only module that wires runtime to storage (plan §2). */
@Module
@InstallIn(SingletonComponent::class)
object RuntimeModule {
    @Provides
    @Singleton
    fun provideDefinitionEngine(store: DefinitionVersionStore): DefinitionEngine = DefinitionEngine(store)
}
