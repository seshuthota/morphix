package com.morphix.data.local.di

import com.morphix.data.local.FeedRepository
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.SearchHistoryRepository
import com.morphix.data.local.SettingsRepository
import com.morphix.data.local.SubscriptionRepository
import com.morphix.data.local.repo.FeedRepositoryImpl
import com.morphix.data.local.repo.HistoryRepositoryImpl
import com.morphix.data.local.repo.SearchHistoryRepositoryImpl
import com.morphix.data.local.repo.SettingsRepositoryImpl
import com.morphix.data.local.repo.SubscriptionRepositoryImpl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds
    abstract fun bindSubscriptionRepository(impl: SubscriptionRepositoryImpl): SubscriptionRepository

    @Binds
    abstract fun bindFeedRepository(impl: FeedRepositoryImpl): FeedRepository

    @Binds
    abstract fun bindHistoryRepository(impl: HistoryRepositoryImpl): HistoryRepository

    @Binds
    abstract fun bindSearchHistoryRepository(impl: SearchHistoryRepositoryImpl): SearchHistoryRepository

    @Binds
    abstract fun bindSettingsRepository(impl: SettingsRepositoryImpl): SettingsRepository
}
