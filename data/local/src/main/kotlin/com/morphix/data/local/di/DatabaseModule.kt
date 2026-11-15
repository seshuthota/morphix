package com.morphix.data.local.di

import android.content.Context
import androidx.room.Room
import com.morphix.data.local.db.FeedDao
import com.morphix.data.local.db.HistoryDao
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.db.SearchHistoryDao
import com.morphix.data.local.db.SettingsDao
import com.morphix.data.local.db.SubscriptionDao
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
            .addMigrations(MorphixDatabase.MIGRATION_1_2)
            .build()

    @Provides
    fun provideSubscriptionDao(database: MorphixDatabase): SubscriptionDao = database.subscriptionDao()

    @Provides
    fun provideFeedDao(database: MorphixDatabase): FeedDao = database.feedDao()

    @Provides
    fun provideHistoryDao(database: MorphixDatabase): HistoryDao = database.historyDao()

    @Provides
    fun provideSearchHistoryDao(database: MorphixDatabase): SearchHistoryDao =
        database.searchHistoryDao()

    @Provides
    fun provideSettingsDao(database: MorphixDatabase): SettingsDao = database.settingsDao()
}
