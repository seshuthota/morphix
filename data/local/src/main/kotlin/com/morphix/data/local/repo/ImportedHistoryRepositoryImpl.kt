package com.morphix.data.local.repo

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.morphix.data.local.ForgottenImport
import com.morphix.data.local.ImportedBatch
import com.morphix.data.local.ImportedHistory
import com.morphix.data.local.ImportedHistoryRepository
import com.morphix.data.local.ImportedSearchRow
import com.morphix.data.local.ImportedWatchRow
import com.morphix.data.local.TakeoutPreview
import com.morphix.data.local.TakeoutSummary
import com.morphix.data.local.db.ImportedBatchEntity
import com.morphix.data.local.db.ImportedHistoryDao
import com.morphix.data.local.db.ImportedSearchEntity
import com.morphix.data.local.db.ImportedWatchEntity
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.imports.ImportedSearch
import com.morphix.data.local.imports.ImportedWatch
import com.morphix.data.local.imports.Takeout
import com.morphix.data.local.imports.TakeoutAccumulator
import com.morphix.data.local.imports.TakeoutHistory
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Reads a Google Takeout export (the whole zip, or the files inside it) into `imported_watch`.
 * Nothing leaves the device, and nothing is written until the preview is applied.
 */
@Singleton
class ImportedHistoryRepositoryImpl @Inject constructor(
    private val database: MorphixDatabase,
    private val dao: ImportedHistoryDao,
    @ApplicationContext private val context: Context,
) : ImportedHistoryRepository {

    private val lock = Any()
    private var pending: Pair<String, Takeout.Plan>? = null

    override val batches: Flow<List<ImportedBatch>> =
        dao.observeBatches().map { rows -> rows.map { it.toModel() } }

    override suspend fun history(): ImportedHistory? = withContext(Dispatchers.IO) {
        val batches = dao.batches()
        if (batches.isEmpty()) return@withContext null
        ImportedHistory(
            batches = batches.map { it.toModel() },
            watches = merge(dao.watches()),
            searches = dao.searches().map { ImportedSearch(it.query, it.searchedAt) },
        )
    }

    override suspend fun preview(uris: List<Uri>): TakeoutPreview = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext TakeoutPreview(error = "No file was chosen")
        val accumulator = TakeoutAccumulator()
        uris.forEach { uri ->
            try {
                read(uri, accumulator)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                accumulator.recordError(
                    "${displayName(uri) ?: "The file"} could not be read: ${error.message ?: "unknown error"}",
                )
            }
        }
        val plan = accumulator.plan()
        plan.fatalError?.let { return@withContext TakeoutPreview(error = it) }
        val id = UUID.randomUUID().toString()
        synchronized(lock) { pending = id to plan }
        TakeoutPreview(
            summary = TakeoutSummary(
                id = id,
                watches = plan.watches,
                videos = plan.rows.size,
                channels = plan.channels,
                rewatches = plan.rewatches,
                saved = plan.saved,
                searches = plan.searches,
                musicSkipped = plan.musicSkipped,
                removedTitles = plan.removedTitles,
                failures = plan.failures,
                errors = plan.errors,
            ),
        )
    }

    override suspend fun apply(id: String): ImportedBatch? = withContext(Dispatchers.IO) {
        val plan = synchronized(lock) { pending?.takeIf { it.first == id }?.second }
            ?: return@withContext null
        val now = System.currentTimeMillis()
        val batch = ImportedBatchEntity(
            id = id,
            importedAt = now,
            watches = plan.watches,
            channels = plan.channels,
            saved = plan.saved,
            searches = plan.searches,
        )
        database.withTransaction {
            dao.insertBatch(batch)
            val watches = plan.rows.map { row ->
                ImportedWatchEntity(
                    batchId = id,
                    videoId = row.videoId,
                    title = row.title,
                    channelId = row.channelId,
                    channelName = row.channelName,
                    watchedAt = row.watchedAt,
                    watchCount = row.watchCount,
                    monthSpread = row.monthSpread,
                    channelMonths = row.channelMonths,
                    saved = row.saved,
                )
            }
            watches.chunked(INSERT_CHUNK).forEach { dao.insertWatches(it) }
            val searches = plan.queries.map { ImportedSearchEntity(id, it.text, it.searchedAt) }
            searches.chunked(INSERT_CHUNK).forEach { dao.insertSearches(it) }
        }
        synchronized(lock) { pending = null }
        batch.toModel()
    }

    override fun discard(id: String) {
        synchronized(lock) { if (pending?.first == id) pending = null }
    }

    override suspend fun forget(batchId: String?): ForgottenImport? = withContext(Dispatchers.IO) {
        val removed = dao.batches().filter { batchId == null || it.id == batchId }
        if (removed.isEmpty()) return@withContext null
        val watches = removed.flatMap { dao.watchesOf(it.id) }
        val searches = removed.flatMap { dao.searchesOf(it.id) }
        database.withTransaction {
            removed.forEach {
                dao.deleteWatches(it.id)
                dao.deleteSearches(it.id)
                dao.deleteBatch(it.id)
            }
        }
        ForgottenImport(
            batches = removed.map { it.toModel() },
            watches = watches.map { ImportedWatchRow(it.batchId, it.toModel()) },
            searches = searches.map { ImportedSearchRow(it.batchId, ImportedSearch(it.query, it.searchedAt)) },
        )
    }

    override suspend fun restore(forgotten: ForgottenImport) = withContext(Dispatchers.IO) {
        database.withTransaction {
            forgotten.batches.forEach { dao.insertBatch(it.toEntity()) }
            val watches = forgotten.watches.map { it.watch.toEntity(it.batchId) }
            watches.chunked(INSERT_CHUNK).forEach { dao.insertWatches(it) }
            val searches = forgotten.searches.map {
                ImportedSearchEntity(it.batchId, it.search.text, it.search.searchedAt)
            }
            searches.chunked(INSERT_CHUNK).forEach { dao.insertSearches(it) }
        }
    }

    /**
     * One video per id across every import: a newer export replaces an older one instead of
     * counting the same watch twice.
     */
    private fun merge(rows: List<ImportedWatchEntity>): List<ImportedWatch> =
        rows.groupBy { it.videoId }.map { (videoId, group) ->
            val newest = group.maxByOrNull { it.watchedAt }!!
            ImportedWatch(
                videoId = videoId,
                title = group.firstOrNull { it.title.isNotBlank() }?.title.orEmpty(),
                channelId = group.firstNotNullOfOrNull { it.channelId },
                channelName = group.firstNotNullOfOrNull { it.channelName },
                watchedAt = newest.watchedAt,
                watchCount = group.maxOf { it.watchCount },
                monthSpread = group.maxOf { it.monthSpread },
                channelMonths = group.maxOf { it.channelMonths },
                saved = group.any { it.saved },
            )
        }

    private fun read(uri: Uri, accumulator: TakeoutAccumulator) {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open the selected document")
        BufferedInputStream(stream).use { input ->
            if (isZip(input)) {
                ZipInputStream(input).use { zip -> readZip(zip, accumulator) }
            } else {
                readFile(input, displayName(uri), accumulator)
            }
        }
    }

    private fun isZip(input: BufferedInputStream): Boolean {
        input.mark(ZIP_MAGIC_BYTES)
        val magic = ByteArray(ZIP_MAGIC_BYTES)
        val read = input.read(magic)
        input.reset()
        return read == ZIP_MAGIC_BYTES && magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte()
    }

    private fun readZip(zip: ZipInputStream, accumulator: TakeoutAccumulator) {
        var entry = zip.nextEntry
        while (entry != null) {
            if (!entry.isDirectory) {
                val name = entry.name
                val reader = BufferedReader(InputStreamReader(zip, Charsets.UTF_8))
                when (documentKind(name)) {
                    Document.Watches -> TakeoutHistory.readJson(reader, Takeout.Kind.Watches, accumulator)

                    Document.Searches -> TakeoutHistory.readJson(reader, Takeout.Kind.Searches, accumulator)

                    Document.Playlist -> TakeoutHistory.readPlaylist(
                        name.substringAfterLast('/'),
                        readCapped(reader, accumulator, name),
                        accumulator,
                    )

                    null -> Unit
                }
            }
            entry = zip.nextEntry
        }
    }

    private fun readFile(stream: InputStream, name: String?, accumulator: TakeoutAccumulator) {
        val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))
        val head = peek(reader)
        val text = head.removePrefix("\uFEFF").trimStart()
        val header = head.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        when {
            text.startsWith("[") || text.startsWith("{") -> {
                val kind = when {
                    name.orEmpty().contains("watch", ignoreCase = true) -> Takeout.Kind.Watches
                    name.orEmpty().contains("search", ignoreCase = true) -> Takeout.Kind.Searches
                    else -> null
                }
                TakeoutHistory.readJson(reader, kind, accumulator)
            }

            header.contains("Channel Id", ignoreCase = true) -> accumulator.recordError(
                "$name is a subscriptions file; use Import subscriptions instead",
            )

            header.contains(Takeout.VIDEO_ID_COLUMN, ignoreCase = true) ->
                TakeoutHistory.readPlaylist(name ?: "the playlist", readCapped(reader, accumulator, name), accumulator)

            else -> accumulator.recordError(
                "${name ?: "The file"} is not a watch history, a search history or a playlist",
            )
        }
    }

    /** Reads a CSV up to a sane size; playlists are small, and a stray huge file is not loaded. */
    private fun readCapped(reader: BufferedReader, accumulator: TakeoutAccumulator, name: String?): String {
        val builder = StringBuilder()
        val buffer = CharArray(16 * 1024)
        while (builder.length < MAX_CSV_CHARS) {
            val read = reader.read(buffer)
            if (read < 0) break
            builder.append(buffer, 0, read)
        }
        if (builder.length >= MAX_CSV_CHARS) {
            accumulator.recordError("${name ?: "The playlist"} is too large and was cut at ${MAX_CSV_CHARS / 1024} KB")
        }
        return builder.toString()
    }

    private fun peek(reader: BufferedReader): String {
        reader.mark(SNIFF_CHARS + 1)
        val buffer = CharArray(SNIFF_CHARS)
        var length = 0
        while (length < buffer.size) {
            val read = reader.read(buffer, length, buffer.size - length)
            if (read < 0) break
            length += read
        }
        reader.reset()
        return String(buffer, 0, length)
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment

    /** What a Takeout file is, from its place in the export rather than its contents. */
    private enum class Document { Watches, Searches, Playlist }

    private fun documentKind(name: String): Document? = when {
        name.endsWith("history/watch-history.json", ignoreCase = true) -> Document.Watches

        name.endsWith("history/search-history.json", ignoreCase = true) -> Document.Searches

        name.substringBeforeLast('/').substringAfterLast('/').equals("playlists", ignoreCase = true) &&
            name.endsWith(".csv", ignoreCase = true) -> Document.Playlist

        else -> null
    }

    private fun ImportedBatchEntity.toModel() = ImportedBatch(
        id = id,
        importedAt = importedAt,
        watches = watches,
        channels = channels,
        saved = saved,
        searches = searches,
    )

    private fun ImportedBatch.toEntity() = ImportedBatchEntity(
        id = id,
        importedAt = importedAt,
        watches = watches,
        channels = channels,
        saved = saved,
        searches = searches,
    )

    private fun ImportedWatchEntity.toModel() = ImportedWatch(
        videoId = videoId,
        title = title,
        channelId = channelId,
        channelName = channelName,
        watchedAt = watchedAt,
        watchCount = watchCount,
        monthSpread = monthSpread,
        channelMonths = channelMonths,
        saved = saved,
    )

    private fun ImportedWatch.toEntity(batchId: String) = ImportedWatchEntity(
        batchId = batchId,
        videoId = videoId,
        title = title,
        channelId = channelId,
        channelName = channelName,
        watchedAt = watchedAt,
        watchCount = watchCount,
        monthSpread = monthSpread,
        channelMonths = channelMonths,
        saved = saved,
    )

    private companion object {
        const val INSERT_CHUNK = 500
        const val ZIP_MAGIC_BYTES = 2
        const val SNIFF_CHARS = 64 * 1024
        const val MAX_CSV_CHARS = 4 * 1024 * 1024
    }
}
