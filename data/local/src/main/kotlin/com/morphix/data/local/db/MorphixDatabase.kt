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
        DefinitionVersionEntity::class,
        DefinitionHeadEntity::class,
        WorkflowRunEntity::class,
        RelatedCacheEntity::class,
        RecommendationFeedbackEntity::class,
        ImportedBatchEntity::class,
        ImportedWatchEntity::class,
        ImportedSearchEntity::class,
        WatchedSpanEntity::class,
        WatchTimeEntity::class,
        CollectionChannelEntity::class,
    ],
    version = 10,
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

    abstract fun definitionDao(): DefinitionDao

    abstract fun workflowRunDao(): WorkflowRunDao

    abstract fun relatedCacheDao(): RelatedCacheDao

    abstract fun recommendationFeedbackDao(): RecommendationFeedbackDao

    abstract fun importedHistoryDao(): ImportedHistoryDao

    companion object {
        const val NAME = "morphix.db"

        /**
         * The schema version, the same as `@Database(version)` (Room's processor needs a literal
         * there; a test checks they match). A backup from a higher version cannot be restored.
         */
        const val VERSION = 10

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

        /**
         * v4 stores Experience Definition versions and a single-row head pointer. It only creates
         * tables; no existing row is touched.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `definition_versions` (
                        `id` TEXT NOT NULL,
                        `parentId` TEXT,
                        `json` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `summary` TEXT NOT NULL,
                        `request` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_definition_versions_createdAt` ON `definition_versions` (`createdAt`)",
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_definition_versions_parentId` ON `definition_versions` (`parentId`)",
                )
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `definition_head` (
                        `slot` INTEGER NOT NULL,
                        `versionId` TEXT NOT NULL,
                        PRIMARY KEY(`slot`)
                    )
                    """.trimIndent(),
                )
            }
        }

        /**
         * v5 stores the workflow run log. It only creates a table; no existing row is touched.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `workflow_runs` (
                        `id` TEXT NOT NULL,
                        `workflowId` TEXT NOT NULL,
                        `workflowName` TEXT NOT NULL,
                        `trigger` TEXT NOT NULL,
                        `outcome` TEXT NOT NULL,
                        `detail` TEXT NOT NULL,
                        `depth` INTEGER NOT NULL,
                        `at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_workflow_runs_at` ON `workflow_runs` (`at`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_workflow_runs_workflowId` ON `workflow_runs` (`workflowId`)")
            }
        }

        /**
         * v6 adds the recommender's tables: related lists, categories and tags of watched videos,
         * and the user's "Not interested" / "Don't recommend channel" feedback. Only creates tables.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `related_cache` (
                        `videoId` TEXT NOT NULL,
                        `fetchedAt` INTEGER NOT NULL,
                        `itemsJson` TEXT NOT NULL,
                        `category` TEXT,
                        `tagsJson` TEXT NOT NULL,
                        `topic` TEXT,
                        PRIMARY KEY(`videoId`)
                    )
                    """.trimIndent(),
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_related_cache_fetchedAt` ON `related_cache` (`fetchedAt`)")
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `recommendation_feedback` (
                        `kind` TEXT NOT NULL,
                        `key` TEXT NOT NULL,
                        `channelKey` TEXT,
                        `label` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`kind`, `key`)
                    )
                    """.trimIndent(),
                )
            }
        }

        /**
         * v7 adds the Takeout import: batches, the videos of a watch history (kept out of History)
         * and its search queries. Only creates tables.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `imported_batch` (
                        `id` TEXT NOT NULL,
                        `importedAt` INTEGER NOT NULL,
                        `watches` INTEGER NOT NULL,
                        `channels` INTEGER NOT NULL,
                        `saved` INTEGER NOT NULL,
                        `searches` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `imported_watch` (
                        `batchId` TEXT NOT NULL,
                        `videoId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `channelId` TEXT,
                        `channelName` TEXT,
                        `watchedAt` INTEGER NOT NULL,
                        `watchCount` INTEGER NOT NULL,
                        `monthSpread` INTEGER NOT NULL,
                        `channelMonths` INTEGER NOT NULL,
                        `saved` INTEGER NOT NULL,
                        PRIMARY KEY(`batchId`, `videoId`)
                    )
                    """.trimIndent(),
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_imported_watch_videoId` ON `imported_watch` (`videoId`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_imported_watch_channelId` ON `imported_watch` (`channelId`)")
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `imported_search` (
                        `batchId` TEXT NOT NULL,
                        `query` TEXT NOT NULL,
                        `searchedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`batchId`, `query`)
                    )
                    """.trimIndent(),
                )
            }
        }

        /**
         * v8 gives each collection item its own id. Existing rows are whole videos, so `itemId`
         * copies `videoId`. Parts and watched stretches are new columns and a new table.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `collection_items_new` (
                        `collectionId` TEXT NOT NULL,
                        `itemId` TEXT NOT NULL,
                        `videoId` TEXT NOT NULL,
                        `position` INTEGER NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        `startMs` INTEGER,
                        `endMs` INTEGER,
                        `title` TEXT,
                        `doneAt` INTEGER,
                        `watchedMs` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`collectionId`, `itemId`)
                    )
                    """.trimIndent(),
                )
                database.execSQL(
                    """
                    INSERT INTO `collection_items_new`
                        (`collectionId`, `itemId`, `videoId`, `position`, `addedAt`, `watchedMs`)
                    SELECT `collectionId`, `videoId`, `videoId`, `position`, `addedAt`, 0
                    FROM `collection_items`
                    """.trimIndent(),
                )
                database.execSQL("DROP TABLE `collection_items`")
                database.execSQL("ALTER TABLE `collection_items_new` RENAME TO `collection_items`")
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_collection_items_videoId` ON `collection_items` (`videoId`)",
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_collection_items_collectionId_position` " +
                        "ON `collection_items` (`collectionId`, `position`)",
                )

                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `item_fields_new` (
                        `collectionId` TEXT NOT NULL,
                        `itemId` TEXT NOT NULL,
                        `videoId` TEXT NOT NULL,
                        `key` TEXT NOT NULL,
                        `value` TEXT NOT NULL,
                        PRIMARY KEY(`collectionId`, `itemId`, `key`)
                    )
                    """.trimIndent(),
                )
                database.execSQL(
                    """
                    INSERT INTO `item_fields_new` (`collectionId`, `itemId`, `videoId`, `key`, `value`)
                    SELECT `collectionId`, `videoId`, `videoId`, `key`, `value` FROM `item_fields`
                    """.trimIndent(),
                )
                database.execSQL("DROP TABLE `item_fields`")
                database.execSQL("ALTER TABLE `item_fields_new` RENAME TO `item_fields`")
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_item_fields_videoId` ON `item_fields` (`videoId`)",
                )

                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `watched_spans` (
                        `videoId` TEXT NOT NULL,
                        `startMs` INTEGER NOT NULL,
                        `endMs` INTEGER NOT NULL,
                        PRIMARY KEY(`videoId`, `startMs`, `endMs`)
                    )
                    """.trimIndent(),
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_watched_spans_videoId` ON `watched_spans` (`videoId`)",
                )
            }
        }

        /** v9 adds the time played per day and video. It starts empty: the old history has no days. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `watch_time` (
                        `day` INTEGER NOT NULL,
                        `videoId` TEXT NOT NULL,
                        `channelId` TEXT,
                        `channelName` TEXT,
                        `channelUrl` TEXT,
                        `playedMs` INTEGER NOT NULL,
                        PRIMARY KEY(`day`, `videoId`)
                    )
                    """.trimIndent(),
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_watch_time_videoId` ON `watch_time` (`videoId`)")
            }
        }

        /** v10 lets a collection hold channels. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `collection_channels` (
                        `collectionId` TEXT NOT NULL,
                        `channelId` TEXT NOT NULL,
                        `url` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `avatarUrl` TEXT,
                        `position` INTEGER NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`collectionId`, `channelId`)
                    )
                    """.trimIndent(),
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_collection_channels_channelId` ON `collection_channels` (`channelId`)",
                )
            }
        }

        val ALL_MIGRATIONS: Array<Migration> =
            arrayOf(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10,
            )
    }
}
