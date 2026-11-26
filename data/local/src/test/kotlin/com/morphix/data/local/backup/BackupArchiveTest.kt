package com.morphix.data.local.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupArchiveTest {
    private val root: File = Files.createTempDirectory("backup").toFile()
    private val sqlite = "SQLite format 3\u0000".toByteArray() + ByteArray(84) { 1 }

    private fun dir(name: String) = File(root, name).apply { mkdirs() }

    private fun backup(manifest: BackupManifest = BackupManifest(1, 7, 1234, "gen-a")): ByteArray {
        val db = File(dir("src"), "snap.db").apply { writeBytes(sqlite) }
        val prefs = dir("src/prefs").apply {
            File(this, "queue.xml").writeText("<map>queue</map>")
            File(this, "assistant_model.xml").writeText("<map>secret key</map>")
        }
        val files = dir("src/files").apply {
            File(this, "usage.json").writeText("{}")
            File(this, "big.bin").writeBytes(ByteArray((BackupArchive.MAX_FILE_BYTES + 1).toInt()))
            File(this, "segment-model").mkdirs()
        }
        return ByteArrayOutputStream().also {
            BackupArchive.write(it, manifest, db, prefs, files, excludedPrefs = setOf("assistant_model.xml"))
        }.toByteArray()
    }

    @Test
    fun `a backup round-trips the data and never carries the model key`() {
        val bytes = backup()
        assertEquals(BackupManifest(1, 7, 1234, "gen-a"), BackupArchive.readManifest(ByteArrayInputStream(bytes)))

        val staging = dir("staging")
        BackupArchive.stage(ByteArrayInputStream(bytes), staging, maxDbVersion = 7)
        assertTrue(BackupArchive.hasStaged(staging))

        // The phone after "Clear data", with a model key set up again since.
        val database = File(dir("app/databases"), "morphix.db").apply { writeText("empty") }
        File(database.path + "-wal").writeText("stale wal")
        val prefs = dir("app/shared_prefs").apply {
            File(this, "assistant_model.xml").writeText("<map>new key</map>")
            File(this, "other.xml").writeText("<map>fresh</map>")
        }
        val files = dir("app/files")

        assertTrue(BackupArchive.applyStaged(staging, database, prefs, files, keptPrefs = setOf("assistant_model.xml")))
        assertTrue(database.readBytes().contentEquals(sqlite))
        assertFalse("the old write-ahead log must go", File(database.path + "-wal").exists())
        assertEquals("<map>queue</map>", File(prefs, "queue.xml").readText())
        assertEquals("the model key on this phone is kept", "<map>new key</map>", File(prefs, "assistant_model.xml").readText())
        assertFalse(File(prefs, "other.xml").exists())
        assertEquals("{}", File(files, "usage.json").readText())
        assertFalse("large files are not user data", File(files, "big.bin").exists())
        assertFalse("applied once", BackupArchive.hasStaged(staging))
        assertFalse(BackupArchive.applyStaged(staging, database, prefs, files, emptySet()))
    }

    @Test
    fun `a backup from a newer app is refused`() {
        val staging = dir("staging")
        try {
            BackupArchive.stage(ByteArrayInputStream(backup(BackupManifest(1, 8, 1, null))), staging, maxDbVersion = 7)
            fail("expected a refusal")
        } catch (e: BackupException) {
            assertEquals("This backup was made by a newer version of Morphix.", e.message)
        }
        assertFalse(BackupArchive.hasStaged(staging))
    }

    @Test
    fun `a zip that is not a Morphix backup is refused and paths cannot leave the folder`() {
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("files/../../evil.txt"))
                zip.write("x".toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        assertNull(BackupArchive.readManifest(ByteArrayInputStream(bytes)))
        try {
            BackupArchive.stage(ByteArrayInputStream(bytes), dir("staging"), maxDbVersion = 7)
            fail("expected a refusal")
        } catch (e: BackupException) {
            assertEquals("This is not a Morphix backup.", e.message)
        }
        assertFalse(File(root, "evil.txt").exists())
    }
}
