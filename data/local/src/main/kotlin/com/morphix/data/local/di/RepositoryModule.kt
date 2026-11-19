package com.morphix.data.local.di

import com.morphix.data.local.CollectionRepository
import com.morphix.data.local.FeedRepository
import com.morphix.data.local.HistoryRepository
import com.morphix.data.local.ImportedHistoryRepository
import com.morphix.data.local.InterestProfileStore
import com.morphix.data.local.RecommendationFeedbackRepository
import com.morphix.data.local.RelatedCacheRepository
import com.morphix.data.local.SearchHistoryRepository
import com.morphix.data.local.SettingsRepository
import com.morphix.data.local.SubscriptionRepository
import com.morphix.data.local.VideoRepository
import com.morphix.data.local.query.LocalQueryExecutor
import com.morphix.data.local.query.RoomLocalQueryExecutor
import com.morphix.data.local.repo.CollectionRepositoryImpl
import com.morphix.data.local.repo.FeedRepositoryImpl
import com.morphix.data.local.repo.HistoryRepositoryImpl
import com.morphix.data.local.repo.ImportedHistoryRepositoryImpl
import com.morphix.data.local.repo.InterestProfileStoreImpl
import com.morphix.data.local.repo.RecommendationFeedbackRepositoryImpl
import com.morphix.data.local.repo.RelatedCacheRepositoryImpl
import com.morphix.data.local.repo.RoomDefinitionVersionStore
import com.morphix.data.local.repo.RoomWorkflowRunStore
import com.morphix.data.local.repo.SearchHistoryRepositoryImpl
import com.morphix.data.local.repo.SettingsRepositoryImpl
import com.morphix.data.local.repo.SubscriptionRepositoryImpl
import com.morphix.data.local.repo.VideoRepositoryImpl
import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.definition.WorkflowRunStore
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
    abstract fun bindVideoRepository(impl: VideoRepositoryImpl): VideoRepository

    @Binds
    abstract fun bindCollectionRepository(impl: CollectionRepositoryImpl): CollectionRepository

    @Binds
    abstract fun bindSearchHistoryRepository(impl: SearchHistoryRepositoryImpl): SearchHistoryRepository

    @Binds
    abstract fun bindRelatedCacheRepository(impl: RelatedCacheRepositoryImpl): RelatedCacheRepository

    @Binds
    abstract fun bindRecommendationFeedbackRepository(impl: RecommendationFeedbackRepositoryImpl): RecommendationFeedbackRepository

    @Binds
    abstract fun bindImportedHistoryRepository(impl: ImportedHistoryRepositoryImpl): ImportedHistoryRepository

    @Binds
    abstract fun bindInterestProfileStore(impl: InterestProfileStoreImpl): InterestProfileStore

    @Binds
    abstract fun bindSettingsRepository(impl: SettingsRepositoryImpl): SettingsRepository

    @Binds
    abstract fun bindDefinitionVersionStore(impl: RoomDefinitionVersionStore): DefinitionVersionStore

    @Binds
    abstract fun bindWorkflowRunStore(impl: RoomWorkflowRunStore): WorkflowRunStore

    @Binds
    abstract fun bindLocalQueryExecutor(impl: RoomLocalQueryExecutor): LocalQueryExecutor
}
