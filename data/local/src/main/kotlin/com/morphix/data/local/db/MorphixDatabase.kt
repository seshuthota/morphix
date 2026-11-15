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
        VideoEntity::class,
        CollectionEntity::class,
        CollectionItemEntity::class,
        ItemFieldEntity::class,
        SearchHistoryEntity::class,
        SettingsEntity::class,
        FeedMetaEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class MorphixDatabase : RoomDatabase() {
    abstract fun subscriptionDao(): SubscriptionDao

    abstract fun feedDao(): FeedDao

    abstract fun historyDao(): HistoryDao

    abstract fun videoDao(): VideoDao

    abstract fun collectionDao(): CollectionDao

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

        /**
         * v3 is Contract 1's storage: one `videos` metadata row, collections and item fields, and
         * completion on history. Existing history and feed rows are never deleted.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE watch_history ADD COLUMN completedAt INTEGER")
                database.execSQL(
                    "ALTER TABLE feed_items ADD COLUMN isLive INTEGER NOT NULL DEFAULT 0",
                )

                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `videos` (
                        `id` TEXT NOT NULL,
                        `url` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `channelId` TEXT,
                        `channelName` TEXT,
                        `channelUrl` TEXT,
                        `channelAvatarUrl` TEXT,
                        `thumbnailUrl` TEXT,
                        `durationSec` INTEGER,
                        `uploadedAt` INTEGER,
                        `viewCount` INTEGER,
                        `isShort` INTEGER NOT NULL,
                        `isLive` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_videos_channelId` ON `videos` (`channelId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_videos_updatedAt` ON `videos` (`updatedAt`)")

                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `collections` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `type` TEXT,
                        `parentId` TEXT,
                        `position` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_collections_parentId` ON `collections` (`parentId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_collections_type` ON `collections` (`type`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_collections_position` ON `collections` (`position`)")

                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `collection_items` (
                        `collectionId` TEXT NOT NULL,
                        `videoId` TEXT NOT NULL,
                        `position` INTEGER NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`collectionId`, `videoId`)
                    )
                    """.trimIndent(),
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_collection_items_videoId` ON `collection_items` (`videoId`)")
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_collection_items_collectionId_position` " +
                        "ON `collection_items` (`collectionId`, `position`)",
                )

                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `item_fields` (
                        `collectionId` TEXT NOT NULL,
                        `videoId` TEXT NOT NULL,
                        `key` TEXT NOT NULL,
                        `value` TEXT NOT NULL,
                        PRIMARY KEY(`collectionId`, `videoId`, `key`)
                    )
                    """.trimIndent(),
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_item_fields_videoId` ON `item_fields` (`videoId`)")

                // Backfill one metadata row per video already referenced by history or the feed.
                // Feed rows write second so their richer metadata wins on a conflict.
                database.execSQL(
                    """
                    INSERT OR REPLACE INTO `videos`
                        (`id`, `url`, `title`, `channelId`, `channelName`, `channelUrl`,
                         `channelAvatarUrl`, `thumbnailUrl`, `durationSec`, `uploadedAt`,
                         `viewCount`, `isShort`, `isLive`, `updatedAt`)
                    SELECT `videoId`,
                           'https://www.youtube.com/watch?v=' || `videoId`,
                           `title`,
                           NULL,
                           `channelName`,
                           `channelUrl`,
                           NULL,
                           `thumbnailUrl`,
                           CASE WHEN `durationMs` > 0 THEN `durationMs` / 1000 ELSE NULL END,
                           NULL,
                           NULL,
                           0,
                           0,
                           `lastWatchedAt`
                    FROM `watch_history`
                    """.trimIndent(),
                )
                database.execSQL(
                    """
                    INSERT OR REPLACE INTO `videos`
                        (`id`, `url`, `title`, `channelId`, `channelName`, `channelUrl`,
                         `channelAvatarUrl`, `thumbnailUrl`, `durationSec`, `uploadedAt`,
                         `viewCount`, `isShort`, `isLive`, `updatedAt`)
                    SELECT `videoId`, `url`, `title`, `channelId`, `channelName`, `channelUrl`,
                           `channelAvatarUrl`, `thumbnailUrl`, `durationSec`, `uploadedAt`,
                           `viewCount`, `isShort`, `isLive`, `fetchedAt`
                    FROM `feed_items`
                    """.trimIndent(),
                )
            }
        }
    }
}
