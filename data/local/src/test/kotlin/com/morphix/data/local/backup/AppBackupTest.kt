package com.morphix.data.local.backup

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.db.SubscriptionEntity
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppBackupTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun open() = Room.databaseBuilder(context, MorphixDatabase::class.java, MorphixDatabase.NAME)
        .addMigrations(*MorphixDatabase.ALL_MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test
    fun `a saved backup brings the data back after it is cleared`() = runTest {
        var database = open()
        database.subscriptionDao().insert(SubscriptionEntity("UCa", "https://youtube.com/channel/UCa", "Alpha", null, 1))
        File(context.applicationInfo.dataDir, "shared_prefs").apply { mkdirs() }
        File(context.applicationInfo.dataDir, "shared_prefs/assistant_model.xml").writeText("<map>key</map>")
        val file = File(context.cacheDir, "copy.zip")
        val manifest = AppBackup(context, database).saveTo(Uri.fromFile(file))
        assertEquals(MorphixDatabase.VERSION, manifest.dbVersion)
        assertTrue(file.length() > 0)

        // "Clear data": the database and the model key are gone.
        database.close()
        context.deleteDatabase(MorphixDatabase.NAME)
        File(context.applicationInfo.dataDir, "shared_prefs/assistant_model.xml").delete()
        database = open()
        assertTrue(database.subscriptionDao().getAll().isEmpty())

        AppBackup(context, database).stageRestore(Uri.fromFile(file))
        database.close()
        assertTrue(AppBackup.applyPendingRestore(context))
        database = open()
        assertEquals(listOf("Alpha"), database.subscriptionDao().getAll().map { it.name })
        assertFalse(
            "the model key is never in a backup",
            File(context.applicationInfo.dataDir, "shared_prefs/assistant_model.xml").exists()
        )
        assertFalse("a restore applies once", AppBackup.applyPendingRestore(context))
        database.close()
    }
}
