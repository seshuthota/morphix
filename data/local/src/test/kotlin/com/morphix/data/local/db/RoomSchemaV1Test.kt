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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Keeps the exported schema honest and proves the v1 -> v2 migration adds the avatar column. */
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
                "search_history",
                "settings",
                "feed_meta",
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
    }

    @Test
    fun `migration one to two adds the avatar column`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(MIGRATION_DATABASE)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        v1FeedCreateStatements().forEach(db::execSQL)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val database = helper.writableDatabase
            MorphixDatabase.MIGRATION_1_2.migrate(database)
            val columns = database.query("PRAGMA table_info(feed_items)").use { cursor ->
                buildSet {
                    val nameIndex = cursor.getColumnIndexOrThrow("name")
                    while (cursor.moveToNext()) add(cursor.getString(nameIndex))
                }
            }
            assertTrue("channelAvatarUrl" in columns)
        } finally {
            helper.close()
            context.deleteDatabase(MIGRATION_DATABASE)
        }
    }

    @Test
    fun `generated database opens at the current version and serves queries`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.databaseBuilder(context, MorphixDatabase::class.java, TEST_DATABASE)
            .allowMainThreadQueries()
            .addMigrations(MorphixDatabase.MIGRATION_1_2)
            .build()
        try {
            assertEquals(CURRENT_VERSION, database.openHelper.readableDatabase.version)
            assertEquals(0, database.subscriptionDao().getAll().size)
        } finally {
            database.close()
            context.deleteDatabase(TEST_DATABASE)
        }
    }

    private fun v1FeedCreateStatements(): List<String> {
        val entities = schemaJson(1)["database"]!!.jsonObject["entities"]!!.jsonArray
        val feed = entities
            .map { it.jsonObject }
            .single { it["tableName"]!!.jsonPrimitive.content == "feed_items" }
        val create = feed["createSql"]?.jsonPrimitive?.content?.replace("${'$'}{TABLE_NAME}", "feed_items")
            ?: error("v1 schema has no createSql for feed_items")
        val indices = feed["indices"]!!.jsonArray.map { index ->
            index.jsonObject["createSql"]!!.jsonPrimitive.content
                .replace("${'$'}{TABLE_NAME}", "feed_items")
        }
        return listOf(create) + indices
    }

    private fun schemaJson(version: Int) = Json.parseToJsonElement(schemaFile(version).readText()).jsonObject

    private fun schemaFile(version: Int): File {
        val relative = "schemas/${MorphixDatabase::class.java.name}/$version.json"
        return listOf(File(relative), File("data/local/$relative"))
            .firstOrNull { it.isFile }
            ?: error("Exported schema not found at $relative; run the KSP build first")
    }

    private companion object {
        const val CURRENT_VERSION = 2
        const val TEST_DATABASE = "schema-test.db"
        const val MIGRATION_DATABASE = "migration-test.db"
    }
}
