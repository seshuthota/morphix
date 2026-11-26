package com.morphix.data.local.backup

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What a backup says about itself. [generation] names the data it was taken from (see [AppBackup]). */
@Serializable
data class BackupManifest(
    val format: Int,
    val dbVersion: Int,
    val createdAt: Long,
    val generation: String? = null,
)

class BackupException(message: String) : Exception(message)

/**
 * The backup file: a zip with a manifest, a snapshot of the database, the app's preference files
 * and its small top-level files. Plain files only, so it can be tested off the device. Restoring is
 * two steps: [stage] checks and unpacks a backup while the app runs, and [applyStaged] swaps it in at
 * the next start, before the database is opened.
 */
object BackupArchive {
    const val FORMAT = 1
    private const val MANIFEST = "manifest.json"
    private const val DATABASE = "morphix.db"
    private const val PREFS = "prefs/"
    private const val FILES = "files/"
    private const val READY = "ready"

    /** A file larger than this is a cache or a model, not user data. */
    const val MAX_FILE_BYTES = 2L * 1024 * 1024

    private val json = Json { ignoreUnknownKeys = true }

    fun write(
        out: OutputStream,
        manifest: BackupManifest,
        database: File,
        prefsDir: File,
        filesDir: File,
        excludedPrefs: Set<String>,
    ) {
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(json.encodeToString(BackupManifest.serializer(), manifest).toByteArray())
            zip.closeEntry()
            zip.putFile(DATABASE, database)
            prefsDir.listFiles().orEmpty()
                .filter { it.isFile && it.name.endsWith(".xml") && it.name !in excludedPrefs }
                .sortedBy { it.name }
                .forEach { zip.putFile(PREFS + it.name, it) }
            filesDir.listFiles().orEmpty()
                .filter { it.isFile && it.length() <= MAX_FILE_BYTES }
                .sortedBy { it.name }
                .forEach { zip.putFile(FILES + it.name, it) }
        }
    }

    /** The manifest alone, or null when this is not a Morphix backup. */
    fun readManifest(input: InputStream): BackupManifest? = ZipInputStream(input).use { zip ->
        generateSequence { zip.nextEntry }.firstOrNull { it.name == MANIFEST }?.let {
            runCatching { json.decodeFromString(BackupManifest.serializer(), zip.readBytes().decodeToString()) }.getOrNull()
        }
    }

    /**
     * Unpacks [input] into [stagingDir] and marks it ready for [applyStaged]. Rejects a file that is
     * not a Morphix backup, has no database, or was written by a newer app ([maxDbVersion]).
     */
    fun stage(input: InputStream, stagingDir: File, maxDbVersion: Int): BackupManifest {
        stagingDir.deleteRecursively()
        stagingDir.mkdirs()
        var manifest: BackupManifest? = null
        ZipInputStream(input).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entry ->
                val name = entry.name
                when {
                    entry.isDirectory -> Unit

                    name == MANIFEST -> manifest = runCatching {
                        json.decodeFromString(BackupManifest.serializer(), zip.readBytes().decodeToString())
                    }.getOrNull()

                    name == DATABASE || isPlain(name, PREFS) || isPlain(name, FILES) -> {
                        val target = File(stagingDir, name)
                        target.parentFile?.mkdirs()
                        target.outputStream().use { zip.copyTo(it) }
                    }
                    // Anything else (and any path that tries to leave the folder) is ignored.
                }
            }
        }
        val found = manifest
        val database = File(stagingDir, DATABASE)
        val problem = when {
            found == null -> "This is not a Morphix backup."
            found.format > FORMAT || found.dbVersion > maxDbVersion -> "This backup was made by a newer version of Morphix."
            !database.isFile || !isSqlite(database) -> "This backup has no readable data."
            else -> null
        }
        if (problem != null) {
            stagingDir.deleteRecursively()
            throw BackupException(problem)
        }
        File(stagingDir, READY).writeText(found!!.createdAt.toString())
        return found
    }

    fun hasStaged(stagingDir: File): Boolean = File(stagingDir, READY).isFile

    /**
     * Replaces the database, preference files and top-level files with the staged backup. Call only
     * while the database is closed (at process start). Returns false when nothing was staged.
     */
    fun applyStaged(stagingDir: File, database: File, prefsDir: File, filesDir: File, keptPrefs: Set<String>): Boolean {
        if (!hasStaged(stagingDir)) return false
        listOf("", "-wal", "-shm", "-journal").forEach { File(database.path + it).delete() }
        database.parentFile?.mkdirs()
        File(stagingDir, DATABASE).copyTo(database, overwrite = true)

        prefsDir.listFiles().orEmpty().filter { it.isFile && it.name !in keptPrefs }.forEach { it.delete() }
        File(stagingDir, PREFS).listFiles().orEmpty().filter { it.name !in keptPrefs }.forEach {
            prefsDir.mkdirs()
            it.copyTo(File(prefsDir, it.name), overwrite = true)
        }
        File(stagingDir, FILES).listFiles().orEmpty().forEach {
            filesDir.mkdirs()
            it.copyTo(File(filesDir, it.name), overwrite = true)
        }
        stagingDir.deleteRecursively()
        return true
    }

    /** One file directly under [prefix], no deeper path and no "..". */
    private fun isPlain(name: String, prefix: String): Boolean {
        if (!name.startsWith(prefix)) return false
        val rest = name.removePrefix(prefix)
        return rest.isNotEmpty() && '/' !in rest && '\\' !in rest && rest != "." && rest != ".."
    }

    private fun isSqlite(file: File): Boolean = file.inputStream().use { input ->
        val header = ByteArray(16)
        input.read(header) == 16 && header.decodeToString(0, 15) == "SQLite format 3"
    }

    private fun ZipOutputStream.putFile(name: String, file: File) {
        putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(this) }
        closeEntry()
    }
}
