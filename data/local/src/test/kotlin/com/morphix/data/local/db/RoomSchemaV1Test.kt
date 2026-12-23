package com.morphix.data.local.db

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Keeps the exported schemas honest and proves every migration on a real SQLite file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomSchemaV1Test {
    @Test
    fun `current schema export contains every entity`() {
        val database = schemaJson(CURRENT_VERSION)["database"]!!.jsonObject

        assertEquals(CURRENT_VERSION, database["version"]!!.jsonPrimitive.int)
        assertTrue(database["identityHash"]!!.jsonPrimitive.content.isNotBlank())

        val tables = database["entities"]!!.jsonArray
            .map { it.jsonObject["tableName"]!!.jsonPrimitive.content }
            .toSet()
        assertEquals(
            setOf(
                "subscriptions",
                "feed_items",
                "watch_history",
                "videos",
                "collections",
                "collection_items",
                "item_fields",
                "search_history",
                "settings",
                "feed_meta",
                "definition_versions",
                "definition_head",
                "workflow_runs",
                "related_cache",
                "recommendation_feedback",
                "imported_batch",
                "imported_watch",
                "imported_search",
                "watched_spans",
                "watch_time",
                "collection_channels",
            ),
            tables,
        )
    }

    @Test
    fun `feed items declare the channel and upload indices and avatar column`() {
        val entities = schemaJson(CURRENT_VERSION)["database"]!!.jsonObject["entities"]!!.jsonArray
        val feed = entities
            .map { it.jsonObject }
            .single { it["tableName"]!!.jsonPrimitive.content == "feed_items" }
        val indexedColumns = feed["indices"]!!.jsonArray
            .flatMap { index ->
                index.jsonObject["columnNames"]!!.jsonArray.map { it.jsonPrimitive.content }
            }
            .toSet()
        val columns = feed["fields"]!!.jsonArray
            .map { it.jsonObject["columnName"]!!.jsonPrimitive.content }
            .toSet()

        assertTrue("channelId" in indexedColumns)
        assertTrue("uploadedAt" in indexedColumns)
        assertTrue("channelAvatarUrl" in columns)
        assertTrue("isLive" in columns)
    }

    @Test
    fun `migration one to two adds the avatar column`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = openHelper(context, MIGRATION_DATABASE, 1, "feed_items")
        try {
            val database = helper.writableDatabase
            MorphixDatabase.MIGRATION_1_2.migrate(database)
            assertTrue("channelAvatarUrl" in columns(database, "feed_items"))
        } finally {
            helper.close()
            context.deleteDatabase(MIGRATION_DATABASE)
        }
    }

    @Test
    fun `migration two to three keeps history and backfills videos`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = openHelper(
            context,
            MIGRATION_DATABASE,
            2,
            "subscriptions",
            "feed_items",
            "watch_history",
            "search_history",
            "settings",
            "feed_meta",
        )
        try {
            val database = helper.writableDatabase
            database.execSQL(
                "INSERT INTO watch_history (videoId, title, channelName, channelUrl, " +
                    "thumbnailUrl, durationMs, positionMs, lastWatchedAt) " +
                    "VALUES ('hist1', 'Historic video', 'Old channel', NULL, 'thumb', 600000, 120000, 5000)",
            )
            database.execSQL(
                "INSERT INTO feed_items (videoId, channelId, channelName, channelUrl, " +
                    "channelAvatarUrl, title, url, thumbnailUrl, durationSec, uploadedAt, " +
                    "viewCount, isShort, fetchedAt) " +
                    "VALUES ('feed1', 'UC1', 'Channel', 'https://youtube.com/@c', 'avatar', " +
                    "'Fresh video', 'https://youtube.com/watch?v=feed1', NULL, 300, 9000, 10, 0, 9500)",
            )

            MorphixDatabase.MIGRATION_2_3.migrate(database)

            assertTrue("completedAt" in columns(database, "watch_history"))
            assertTrue("isLive" in columns(database, "feed_items"))
            assertTrue(tableExists(database, "videos"))
            assertTrue(tableExists(database, "collections"))
            assertTrue(tableExists(database, "collection_items"))
            assertTrue(tableExists(database, "item_fields"))

            database.query("SELECT COUNT(*) FROM watch_history").use { cursor ->
                cursor.moveToFirst()
                assertEquals(1, cursor.getInt(0))
            }
            database.query("SELECT COUNT(*) FROM videos").use { cursor ->
                cursor.moveToFirst()
                assertEquals(2, cursor.getInt(0))
            }
            database.query(
                "SELECT title, channelId, durationSec, updatedAt FROM videos WHERE id = 'feed1'",
            ).use { cursor ->
                cursor.moveToFirst()
                assertEquals("Fresh video", cursor.getString(0))
                assertEquals("UC1", cursor.getString(1))
                assertEquals(300L, cursor.getLong(2))
                assertEquals(9500L, cursor.getLong(3))
            }
            database.query(
                "SELECT title, channelName, positionMs, completedAt, durationMs FROM watch_history " +
                    "WHERE videoId = 'hist1'",
            ).use { cursor ->
                cursor.moveToFirst()
                assertEquals("Historic video", cursor.getString(0))
                assertEquals("Old channel", cursor.getString(1))
                assertEquals(120000L, cursor.getLong(2))
                assertTrue(cursor.isNull(3))
                assertEquals(600000L, cursor.getLong(4))
            }
        } finally {
            helper.close()
            context.deleteDatabase(MIGRATION_DATABASE)
        }
    }

    @Test
    fun `migration three to four adds definition tables and keeps user data`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = openHelper(
            context,
            MIGRATION_DATABASE,
            3,
            "subscriptions",
            "feed_items",
            "watch_history",
            "videos",
            "collections",
            "collection_items",
            "item_fields",
            "search_history",
            "settings",
            "feed_meta",
        )
        try {
            val database = helper.writableDatabase
            database.execSQL(
                "INSERT INTO subscriptions (channelId, url, name, avatarUrl, subscribedAt) " +
                    "VALUES ('UC1', 'https://youtube.com/channel/UC1', 'Channel', NULL, 1)",
            )
            database.execSQL(
                "INSERT INTO watch_history (videoId, title, channelName, channelUrl, thumbnailUrl, " +
                    "durationMs, positionMs, lastWatchedAt, completedAt) " +
                    "VALUES ('v1', 'Watched', 'Channel', NULL, NULL, 600000, 300000, 10, NULL)",
            )
            database.execSQL(
                "INSERT INTO collections (id, name, type, parentId, position, createdAt) " +
                    "VALUES ('track', 'Kotlin track', 'track', NULL, 0, 5)",
            )
            database.execSQL(
                "INSERT INTO collection_items (collectionId, videoId, position, addedAt) VALUES ('track', 'v1', 0, 6)",
            )
            database.execSQL(
                "INSERT INTO item_fields (collectionId, videoId, `key`, value) VALUES ('track', 'v1', 'note', 'chapter 2')",
            )
            database.execSQL(
                "INSERT INTO settings (`key`, value) VALUES ('app_settings', '{\"themeMode\":\"Dark\"}')",
            )

            MorphixDatabase.MIGRATION_3_4.migrate(database)

            assertTrue(tableExists(database, "definition_versions"))
            assertTrue(tableExists(database, "definition_head"))
            assertEquals(
                setOf("id", "parentId", "json", "source", "summary", "request", "createdAt"),
                columns(database, "definition_versions"),
            )
            assertEquals(setOf("slot", "versionId"), columns(database, "definition_head"))
            mapOf(
                "subscriptions" to 1,
                "watch_history" to 1,
                "collections" to 1,
                "collection_items" to 1,
                "item_fields" to 1,
                "settings" to 1,
                "definition_versions" to 0,
                "definition_head" to 0,
            ).forEach { (table, expected) ->
                database.query("SELECT COUNT(*) FROM $table").use { cursor ->
                    cursor.moveToFirst()
                    assertEquals(table, expected, cursor.getInt(0))
                }
            }
            database.query("SELECT value FROM item_fields WHERE `key` = 'note'").use { cursor ->
                cursor.moveToFirst()
                assertEquals("chapter 2", cursor.getString(0))
            }
        } finally {
            helper.close()
            context.deleteDatabase(MIGRATION_DATABASE)
        }
    }

    @Test
    fun `migration four to five adds the workflow run log and keeps user data`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = openHelper(
            context,
            MIGRATION_DATABASE,
            4,
            "subscriptions",
            "feed_items",
            "watch_history",
            "videos",
            "collections",
            "collection_items",
            "item_fields",
            "search_history",
            "settings",
            "feed_meta",
            "definition_versions",
            "definition_head",
        )
        try {
            val database = helper.writableDatabase
            database.execSQL(
                "INSERT INTO collections (id, name, type, parentId, position, createdAt) " +
                    "VALUES ('track', 'Kotlin track', 'track', NULL, 0, 5)",
            )
            database.execSQL(
                "INSERT INTO definition_versions (id, parentId, json, source, summary, request, createdAt) " +
                    "VALUES ('v1', NULL, '{}', 'default', 'Default experience', NULL, 1)",
            )

            MorphixDatabase.MIGRATION_4_5.migrate(database)

            assertTrue(tableExists(database, "workflow_runs"))
            assertEquals(
                setOf("id", "workflowId", "workflowName", "trigger", "outcome", "detail", "depth", "at"),
                columns(database, "workflow_runs"),
            )
            mapOf(
                "collections" to 1,
                "definition_versions" to 1,
                "workflow_runs" to 0,
            ).forEach { (table, expected) ->
                database.query("SELECT COUNT(*) FROM $table").use { cursor ->
                    cursor.moveToFirst()
                    assertEquals(table, expected, cursor.getInt(0))
                }
            }
        } finally {
            helper.close()
            context.deleteDatabase(MIGRATION_DATABASE)
        }
    }

    @Test
    fun `migration five to six adds the related cache and keeps user data`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = openHelper(
            context,
            MIGRATION_DATABASE,
            5,
            "subscriptions",
            "feed_items",
            "watch_history",
            "videos",
            "collections",
            "collection_items",
            "item_fields",
            "search_history",
            "settings",
            "feed_meta",
            "definition_versions",
            "definition_head",
            "workflow_runs",
        )
        try {
            val database = helper.writableDatabase
            database.execSQL(
                "INSERT INTO collections (id, name, type, parentId, position, createdAt) " +
                    "VALUES ('track', 'Kotlin track', 'track', NULL, 0, 5)",
            )

            MorphixDatabase.MIGRATION_5_6.migrate(database)

            assertEquals(setOf("videoId", "fetchedAt", "itemsJson", "category", "tagsJson", "topic"), columns(database, "related_cache"))
            assertEquals(setOf("kind", "key", "channelKey", "label", "createdAt"), columns(database, "recommendation_feedback"))
            database.query("SELECT COUNT(*) FROM collections").use { cursor ->
                cursor.moveToFirst()
                assertEquals(1, cursor.getInt(0))
            }
        } finally {
            helper.close()
            context.deleteDatabase(MIGRATION_DATABASE)
        }
    }

    @Test
    fun `migration six to seven adds the takeout import and keeps user data`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = openHelper(
            context,
            MIGRATION_DATABASE,
            6,
            "subscriptions",
            "feed_items",
            "watch_history",
            "videos",
            "collections",
            "collection_items",
            "item_fields",
            "search_history",
            "settings",
            "feed_meta",
            "definition_versions",
            "definition_head",
            "workflow_runs",
            "related_cache",
            "recommendation_feedback",
        )
        try {
            val database = helper.writableDatabase
            database.execSQL(
                "INSERT INTO watch_history (videoId, title, channelName, channelUrl, thumbnailUrl, " +
                    "durationMs, positionMs, lastWatchedAt, completedAt) " +
                    "VALUES ('v1', 'Watched', 'Channel', NULL, NULL, 600000, 300000, 10, NULL)",
            )

            MorphixDatabase.MIGRATION_6_7.migrate(database)

            assertEquals(
                setOf("id", "importedAt", "watches", "channels", "saved", "searches"),
                columns(database, "imported_batch"),
            )
            assertEquals(
                setOf(
                    "batchId",
                    "videoId",
                    "title",
                    "channelId",
                    "channelName",
                    "watchedAt",
                    "watchCount",
                    "monthSpread",
                    "channelMonths",
                    "saved",
                ),
                columns(database, "imported_watch"),
            )
            assertEquals(setOf("batchId", "query", "searchedAt"), columns(database, "imported_search"))
            database.query("SELECT COUNT(*) FROM watch_history").use { cursor ->
                cursor.moveToFirst()
                assertEquals(1, cursor.getInt(0))
            }
        } finally {
            helper.close()
            context.deleteDatabase(MIGRATION_DATABASE)
        }
    }

    @Test
    fun `migration seven to eight keeps collections order and fields and adds item ids`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = openHelper(
            context,
            MIGRATION_DATABASE,
            7,
            "collections",
            "collection_items",
            "item_fields",
        )
        try {
            val database = helper.writableDatabase
            database.execSQL(
                "INSERT INTO collections (id, name, type, parentId, position, createdAt) " +
                    "VALUES ('track', 'Kotlin track', 'track', NULL, 0, 5)",
            )
            database.execSQL(
                "INSERT INTO collections (id, name, type, parentId, position, createdAt) " +
                    "VALUES ('later', 'Later', NULL, 'track', 1, 8)",
            )
            database.execSQL(
                "INSERT INTO collection_items (collectionId, videoId, position, addedAt) " +
                    "VALUES ('track', 'v1', 0, 6)",
            )
            database.execSQL(
                "INSERT INTO collection_items (collectionId, videoId, position, addedAt) " +
                    "VALUES ('track', 'v2', 1, 7)",
            )
            database.execSQL(
                "INSERT INTO item_fields (collectionId, videoId, `key`, value) " +
                    "VALUES ('track', 'v1', 'note', 'chapter 2')",
            )

            MorphixDatabase.MIGRATION_7_8.migrate(database)

            assertTrue(tableExists(database, "watched_spans"))
            assertEquals(
                setOf(
                    "collectionId",
                    "itemId",
                    "videoId",
                    "position",
                    "addedAt",
                    "startMs",
                    "endMs",
                    "title",
                    "doneAt",
                    "watchedMs",
                ),
                columns(database, "collection_items"),
            )
            assertEquals(
                setOf("collectionId", "itemId", "videoId", "key", "value"),
                columns(database, "item_fields"),
            )
            database.query(
                "SELECT itemId, videoId, position, addedAt, startMs, endMs, title, doneAt, watchedMs " +
                    "FROM collection_items WHERE collectionId = 'track' ORDER BY position",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("v1", cursor.getString(0))
                assertEquals("v1", cursor.getString(1))
                assertEquals(0, cursor.getInt(2))
                assertEquals(6L, cursor.getLong(3))
                assertTrue(cursor.isNull(4))
                assertTrue(cursor.isNull(5))
                assertTrue(cursor.isNull(6))
                assertTrue(cursor.isNull(7))
                assertEquals(0L, cursor.getLong(8))
                assertTrue(cursor.moveToNext())
                assertEquals("v2", cursor.getString(0))
                assertEquals(1, cursor.getInt(2))
                assertEquals(7L, cursor.getLong(3))
                assertFalse(cursor.moveToNext())
            }
            database.query("SELECT itemId, videoId, value FROM item_fields WHERE `key` = 'note'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("v1", cursor.getString(0))
                assertEquals("v1", cursor.getString(1))
                assertEquals("chapter 2", cursor.getString(2))
            }
            database.query("SELECT id, position FROM collections ORDER BY position").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("track", cursor.getString(0))
                assertEquals(0, cursor.getInt(1))
                assertTrue(cursor.moveToNext())
                assertEquals("later", cursor.getString(0))
                assertEquals(1, cursor.getInt(1))
            }
            database.query("SELECT COUNT(*) FROM watched_spans").use { cursor ->
                cursor.moveToFirst()
                assertEquals(0, cursor.getInt(0))
            }
        } finally {
            helper.close()
            context.deleteDatabase(MIGRATION_DATABASE)
        }
    }

    @Test
    fun `room opens a database migrated from version seven`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "room-from-seven.db"
        context.deleteDatabase(name)
        val tables = schemaJson(7)["database"]!!.jsonObject["entities"]!!.jsonArray
            .map { it.jsonObject["tableName"]!!.jsonPrimitive.content }
        val helper = openHelper(context, name, 7, *tables.toTypedArray())
        helper.writableDatabase.execSQL(
            "INSERT INTO collection_items (collectionId, videoId, position, addedAt) VALUES ('track', 'v1', 0, 6)",
        )
        helper.close()

        val database = Room.databaseBuilder(context, MorphixDatabase::class.java, name)
            .allowMainThreadQueries()
            .addMigrations(*MorphixDatabase.ALL_MIGRATIONS)
            .build()
        try {
            assertEquals(CURRENT_VERSION, database.openHelper.readableDatabase.version)
            val item = database.collectionDao().items("track").single()
            assertEquals("v1", item.itemId)
            assertEquals("v1", item.videoId)
            assertEquals(0, item.position)
            assertEquals(6L, item.addedAt)
            assertEquals(null, item.startMs)
            assertEquals(0L, item.watchedMs)
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun `room opens a database migrated from version eight with no watch time`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "room-from-eight.db"
        context.deleteDatabase(name)
        val tables = schemaJson(8)["database"]!!.jsonObject["entities"]!!.jsonArray
            .map { it.jsonObject["tableName"]!!.jsonPrimitive.content }
        val helper = openHelper(context, name, 8, *tables.toTypedArray())
        helper.writableDatabase.execSQL(
            "INSERT INTO watch_history (videoId, title, durationMs, positionMs, lastWatchedAt) VALUES ('v1', 'One', 10, 5, 6)",
        )
        helper.close()

        val database = Room.databaseBuilder(context, MorphixDatabase::class.java, name)
            .allowMainThreadQueries()
            .addMigrations(*MorphixDatabase.ALL_MIGRATIONS)
            .build()
        try {
            assertEquals(CURRENT_VERSION, database.openHelper.readableDatabase.version)
            assertEquals("One", database.historyDao().find("v1")?.title)
            assertEquals(null, database.historyDao().watchTime(1, "v1"))
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun `generated database opens at the current version and serves queries`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.databaseBuilder(context, MorphixDatabase::class.java, TEST_DATABASE)
            .allowMainThreadQueries()
            .addMigrations(*MorphixDatabase.ALL_MIGRATIONS)
            .build()
        try {
            assertEquals(CURRENT_VERSION, database.openHelper.readableDatabase.version)
            assertEquals(0, database.subscriptionDao().getAll().size)
        } finally {
            database.close()
            context.deleteDatabase(TEST_DATABASE)
        }
    }

    private fun openHelper(
        context: Context,
        name: String,
        version: Int,
        vararg tables: String,
    ): SupportSQLiteOpenHelper = FrameworkSQLiteOpenHelperFactory().create(
        SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    createStatements(version, tables.toSet()).forEach(db::execSQL)
                }

                override fun onUpgrade(
                    db: SupportSQLiteDatabase,
                    oldVersion: Int,
                    newVersion: Int,
                ) = Unit
            })
            .build(),
    )

    private fun columns(database: SupportSQLiteDatabase, table: String): Set<String> =
        database.query("PRAGMA table_info($table)").use { cursor ->
            buildSet {
                val nameIndex = cursor.getColumnIndexOrThrow("name")
                while (cursor.moveToNext()) add(cursor.getString(nameIndex))
            }
        }

    private fun tableExists(database: SupportSQLiteDatabase, table: String): Boolean =
        database.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?",
            arrayOf(table),
        ).use { it.moveToFirst() }

    private fun createStatements(version: Int, tables: Set<String>): List<String> {
        val entities = schemaJson(version)["database"]!!.jsonObject["entities"]!!.jsonArray
        return entities
            .map { it.jsonObject }
            .filter { it["tableName"]!!.jsonPrimitive.content in tables }
            .flatMap { entity ->
                val table = entity["tableName"]!!.jsonPrimitive.content
                val create = entity["createSql"]!!.jsonPrimitive.content
                    .replace("${'$'}{TABLE_NAME}", table)
                listOf(create) + entity["indices"]?.jsonArray.orEmpty().map { index ->
                    index.jsonObject["createSql"]!!.jsonPrimitive.content
                        .replace("${'$'}{TABLE_NAME}", table)
                }
            }
    }

    private fun schemaJson(version: Int) =
        Json.parseToJsonElement(schemaFile(version).readText()).jsonObject

    private fun schemaFile(version: Int): File {
        val relative = "schemas/${MorphixDatabase::class.java.name}/$version.json"
        return listOf(File(relative), File("data/local/$relative"))
            .firstOrNull { it.isFile }
            ?: error("Exported schema not found at $relative; run the KSP build first")
    }

    private companion object {
        const val CURRENT_VERSION = 10
        const val TEST_DATABASE = "schema-test.db"
        const val MIGRATION_DATABASE = "migration-test.db"
    }
}
