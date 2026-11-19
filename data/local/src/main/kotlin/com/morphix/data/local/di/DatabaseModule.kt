package com.morphix.data.local.di

import android.content.Context
import androidx.room.Room
import com.morphix.data.local.db.CollectionDao
import com.morphix.data.local.db.DefinitionDao
import com.morphix.data.local.db.FeedDao
import com.morphix.data.local.db.HistoryDao
import com.morphix.data.local.db.ImportedHistoryDao
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.db.RecommendationFeedbackDao
import com.morphix.data.local.db.RelatedCacheDao
import com.morphix.data.local.db.SearchHistoryDao
import com.morphix.data.local.db.SettingsDao
import com.morphix.data.local.db.SubscriptionDao
import com.morphix.data.local.db.VideoDao
import com.morphix.data.local.db.WorkflowRunDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): MorphixDatabase =
        Room.databaseBuilder(context, MorphixDatabase::class.java, MorphixDatabase.NAME)
            .addMigrations(*MorphixDatabase.ALL_MIGRATIONS)
            .build()

    @Provides
    fun provideSubscriptionDao(database: MorphixDatabase): SubscriptionDao = database.subscriptionDao()

    @Provides
    fun provideFeedDao(database: MorphixDatabase): FeedDao = database.feedDao()

    @Provides
    fun provideHistoryDao(database: MorphixDatabase): HistoryDao = database.historyDao()

    @Provides
    fun provideVideoDao(database: MorphixDatabase): VideoDao = database.videoDao()

    @Provides
    fun provideCollectionDao(database: MorphixDatabase): CollectionDao = database.collectionDao()

    @Provides
    fun provideSearchHistoryDao(database: MorphixDatabase): SearchHistoryDao =
        database.searchHistoryDao()

    @Provides
    fun provideDefinitionDao(database: MorphixDatabase): DefinitionDao = database.definitionDao()

    @Provides
    fun provideWorkflowRunDao(database: MorphixDatabase): WorkflowRunDao = database.workflowRunDao()

    @Provides
    fun provideRelatedCacheDao(database: MorphixDatabase): RelatedCacheDao = database.relatedCacheDao()

    @Provides
    fun provideRecommendationFeedbackDao(database: MorphixDatabase): RecommendationFeedbackDao =
        database.recommendationFeedbackDao()

    @Provides
    fun provideSettingsDao(database: MorphixDatabase): SettingsDao = database.settingsDao()

    @Provides
    fun provideImportedHistoryDao(database: MorphixDatabase): ImportedHistoryDao =
        database.importedHistoryDao()
}
