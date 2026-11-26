package com.morphix.data.local.backup

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.db.SettingsEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A backup the app wrote itself to Downloads/Morphix, found again after "Clear data". */
data class FoundBackup(val uri: Uri, val savedAt: Long)

/**
 * Backs up everything Morphix keeps on the phone (history, subscriptions, collections, settings,
 * layout versions, For you feedback) except the assistant's model key, so "Clear data" or a new
 * phone is not the end of it.
 *
 * The automatic copy lives in Downloads/Morphix, outside the app's own storage, so clearing the
 * app's data leaves it. Each set of data carries a generation id; the automatic copy is only ever
 * overwritten by the same generation, so a fresh start cannot replace a good backup with an empty
 * one before the user has had the chance to restore it.
 */
@Singleton
class AppBackup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: MorphixDatabase,
) {
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var lastAutoAt = 0L

    /** Writes a full backup to [uri] (a file the user picked). */
    suspend fun saveTo(uri: Uri): BackupManifest = withContext(Dispatchers.IO) {
        mutex.withLock {
            val temp = writeTemp()
            try {
                context.contentResolver.openOutputStream(uri, "wt")!!.use { out -> temp.inputStream().use { it.copyTo(out) } }
                readManifest(temp)
            } finally {
                temp.delete()
            }
        }
    }

    /** Writes the automatic copy now. Makes this data the backed-up generation. */
    suspend fun backUpNow(): FoundBackup? = withContext(Dispatchers.IO) {
        mutex.withLock { writeAuto(adopt = true) }
    }

    /**
     * Writes the automatic copy when the last one is older than [AUTO_INTERVAL_MS] and belongs to
     * this data. Runs in the background; failures are only logged.
     */
    fun autoBackupSoon() {
        if (System.currentTimeMillis() - lastAutoAt < AUTO_INTERVAL_MS) return
        scope.launch {
            mutex.withLock {
                runCatching {
                    val found = findAuto()
                    if (found != null && System.currentTimeMillis() - found.savedAt < AUTO_INTERVAL_MS) {
                        lastAutoAt = found.savedAt
                        return@runCatching
                    }
                    writeAuto(adopt = false)
                }.onFailure { Log.w(TAG, "Automatic backup failed: ${it.message}") }
            }
        }
    }

    /** The automatic copy, when this app wrote one and can still read it. */
    suspend fun latestAutoBackup(): FoundBackup? = withContext(Dispatchers.IO) { runCatching { findAuto() }.getOrNull() }

    /** True when the automatic copy is from other data, e.g. before "Clear data": worth offering. */
    suspend fun offerRestore(found: FoundBackup): BackupManifest? = withContext(Dispatchers.IO) {
        val manifest = runCatching { inspect(found.uri) }.getOrNull() ?: return@withContext null
        manifest.takeIf { it.generation != null && it.generation != generation(create = false) }
    }

    suspend fun inspect(uri: Uri): BackupManifest? = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { BackupArchive.readManifest(it) }
    }

    /**
     * Checks and unpacks the backup at [uri]; it replaces the current data when the app next
     * starts, so the caller restarts the app right after. Throws [BackupException] with a message
     * for the user when the file cannot be used.
     */
    suspend fun stageRestore(uri: Uri): BackupManifest = withContext(Dispatchers.IO) {
        mutex.withLock {
            val input = context.contentResolver.openInputStream(uri) ?: throw BackupException("That file could not be opened.")
            input.use { BackupArchive.stage(it, stagingDir(context), MorphixDatabase.VERSION) }
        }
    }

    private suspend fun writeAuto(adopt: Boolean): FoundBackup? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val found = findAuto()
        val ours = generation(create = false)
        if (found != null && !adopt) {
            // A copy of other data (from before "Clear data", or a fresh start that has not
            // restored yet) is kept until the user restores it or chooses Back up now.
            val theirs = runCatching { inspect(found.uri)?.generation }.getOrNull()
            if (theirs != null && theirs != ours) {
                Log.i(TAG, "Automatic backup skipped: the saved copy is from other data")
                return null
            }
        }
        if (ours == null) generation(create = true)
        val temp = writeTemp()
        try {
            val resolver = context.contentResolver
            val uri = found?.uri ?: resolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, AUTO_NAME)
                    put(MediaStore.MediaColumns.MIME_TYPE, MIME)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, AUTO_DIR)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                },
            ) ?: return null
            resolver.openOutputStream(uri, "wt")!!.use { out -> temp.inputStream().use { it.copyTo(out) } }
            if (found == null) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            }
            lastAutoAt = System.currentTimeMillis()
            Log.i(TAG, "Backed up ${temp.length() / 1024} KB to $AUTO_DIR$AUTO_NAME")
            return FoundBackup(uri, lastAutoAt)
        } finally {
            temp.delete()
        }
    }

    private fun findAuto(): FoundBackup? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_MODIFIED)
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            arrayOf(AUTO_NAME, AUTO_DIR),
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            val id = cursor.getLong(0)
            return FoundBackup(
                Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id.toString()),
                cursor.getLong(1) * 1000,
            )
        }
        return null
    }

    /** A zip of a consistent database snapshot plus prefs and files, in the cache folder. */
    private suspend fun writeTemp(): File {
        val snapshot = File(context.cacheDir, "backup-snapshot.db")
        val zip = File(context.cacheDir, "backup-${System.currentTimeMillis()}.zip")
        try {
            snapshot.delete()
            val db = database.openHelper.writableDatabase
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // One consistent copy while the app keeps running (SQLite 3.27+).
                db.execSQL("VACUUM INTO '${snapshot.path.replace("'", "''")}'")
            } else {
                db.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
                context.getDatabasePath(MorphixDatabase.NAME).copyTo(snapshot, overwrite = true)
            }
            val manifest = BackupManifest(
                format = BackupArchive.FORMAT,
                dbVersion = MorphixDatabase.VERSION,
                createdAt = System.currentTimeMillis(),
                generation = generation(create = false),
            )
            zip.outputStream().use { out ->
                BackupArchive.write(out, manifest, snapshot, prefsDir(context), context.filesDir, EXCLUDED_PREFS)
            }
            return zip
        } catch (t: Throwable) {
            zip.delete()
            throw t
        } finally {
            snapshot.delete()
        }
    }

    private fun readManifest(file: File): BackupManifest = file.inputStream().use { BackupArchive.readManifest(it)!! }

    /**
     * This data's generation id, made the first time its automatic copy is written. It lives in
     * the database, so a restore brings back the id that matches the saved copy.
     */
    private suspend fun generation(create: Boolean): String? {
        val dao = database.settingsDao()
        dao.get(GENERATION_KEY)?.let { return it }
        if (!create) return null
        return UUID.randomUUID().toString().also { dao.put(SettingsEntity(GENERATION_KEY, it)) }
    }

    companion object {
        private const val TAG = "MorphixBackup"
        const val AUTO_NAME = "morphix-backup.zip"
        const val AUTO_DIR = "Download/Morphix/"
        const val MIME = "application/zip"
        const val AUTO_INTERVAL_MS = 6 * 60 * 60 * 1000L
        const val GENERATION_KEY = "backup.generation"

        /** The assistant's endpoint and encrypted key never leave the phone. */
        const val MODEL_PREFS = "assistant_model.xml"
        val EXCLUDED_PREFS = setOf(MODEL_PREFS)

        private fun stagingDir(context: Context) = File(context.noBackupFilesDir, "restore")

        private fun prefsDir(context: Context) = File(context.applicationInfo.dataDir, "shared_prefs")

        /** True for one launch after [applyPendingRestore] swapped data in, so the app can say so. */
        @Volatile var restoredThisLaunch = false
            private set

        /**
         * Starts Morphix again from its launcher activity and ends this process, so a staged restore
         * is applied before anything reopens the database.
         */
        fun restart(context: Context) {
            val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
                ?: return
            context.startActivity(intent)
            Runtime.getRuntime().exit(0)
        }

        /**
         * Swaps in a staged restore. Call first thing in Application.onCreate, before anything
         * opens the database. Returns true when data was restored.
         */
        fun applyPendingRestore(context: Context): Boolean = runCatching {
            BackupArchive.applyStaged(
                stagingDir(context),
                context.getDatabasePath(MorphixDatabase.NAME),
                prefsDir(context),
                context.filesDir,
                keptPrefs = EXCLUDED_PREFS,
            )
        }.onFailure { Log.e(TAG, "Restore failed: ${it.message}") }.getOrDefault(false).also { restoredThisLaunch = it }
    }
}
