package com.morphix.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SubscriptionEntity::class,
        FeedItemEntity::class,
        WatchHistoryEntity::class,
        SearchHistoryEntity::class,
        SettingsEntity::class,
        FeedMetaEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class MorphixDatabase : RoomDatabase() {
    abstract fun subscriptionDao(): SubscriptionDao

    abstract fun feedDao(): FeedDao

    abstract fun historyDao(): HistoryDao

    abstract fun searchHistoryDao(): SearchHistoryDao

    abstract fun settingsDao(): SettingsDao

    companion object {
        const val NAME = "morphix.db"

        /** v2 denormalizes the channel avatar into the feed cache. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE feed_items ADD COLUMN channelAvatarUrl TEXT")
            }
        }
    }
}
