package com.morphix.core.kernel

import com.morphix.core.api.MorphixCore
import com.morphix.core.api.UiCommandBus
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class KernelModule {
    @Binds
    @Singleton
    abstract fun bindMorphixCore(impl: MorphixKernel): MorphixCore

    @Binds
    @Singleton
    abstract fun bindUiCommandBus(impl: MorphixKernel): UiCommandBus
}
