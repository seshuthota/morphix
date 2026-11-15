package com.morphix.data.local.repo

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.morphix.core.model.ChannelSummary
import com.morphix.core.model.ImportResult
import com.morphix.core.model.Subscription
import com.morphix.data.local.SubscriptionRepository
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.db.SubscriptionDao
import com.morphix.data.local.db.SubscriptionEntity
import com.morphix.data.local.db.toModel
import com.morphix.data.local.imports.ChannelResolver
import com.morphix.data.local.imports.ImportDetection
import com.morphix.data.local.imports.ImportFormat
import com.morphix.data.local.imports.ImportPlanner
import com.morphix.data.local.imports.NewPipeJson
import com.morphix.data.local.imports.TakeoutCsv
import com.morphix.data.local.util.ChannelUrls
import com.morphix.data.youtube.VideoSource
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Singleton
class SubscriptionRepositoryImpl @Inject constructor(
    private val database: MorphixDatabase,
    private val dao: SubscriptionDao,
    private val videoSource: VideoSource,
    @ApplicationContext private val context: Context,
) : SubscriptionRepository {

    private val resolver = ChannelResolver { url -> resolveChannel(url) }

    override val subscriptions: Flow<List<Subscription>> =
        dao.observeAll().map { rows -> rows.map { it.toModel() } }

    override fun isSubscribed(channelId: String): Flow<Boolean> =
        dao.observeIsSubscribed(channelId)

    override suspend fun subscribe(channel: ChannelSummary) = withContext(Dispatchers.IO) {
        val url = channel.url.ifBlank { ChannelUrls.urlForChannelId(channel.id) }
        database.withTransaction {
            val updated = dao.updateDetails(channel.id, url, channel.name, channel.avatarUrl)
            if (updated == 0) {
                dao.insert(
                    SubscriptionEntity(
                        channelId = channel.id,
                        url = url,
                        name = channel.name,
                        avatarUrl = channel.avatarUrl,
                        subscribedAt = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    override suspend fun unsubscribe(channelId: String) = withContext(Dispatchers.IO) {
        dao.delete(channelId)
        Unit
    }

    override suspend fun importFrom(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val content = try {
            readDocument(uri)
        } catch (io: IOException) {
            return@withContext ImportResult(0, 0, 1, listOf(io.message ?: "Could not read the file"))
        }

        val format = ImportDetection.detect(content)
            ?: return@withContext ImportResult(
                imported = 0,
                skipped = 0,
                failed = 1,
                errors = listOf("Unrecognized subscription file: expected NewPipe JSON or Takeout CSV"),
            )
        val parsed = when (format) {
            ImportFormat.NewPipeJson -> NewPipeJson.parse(content)
            ImportFormat.TakeoutCsv -> TakeoutCsv.parse(content)
        }
        parsed.fatalError?.let { message ->
            return@withContext ImportResult(0, 0, 1, listOf(message))
        }

        val existing = dao.getAll()
        val plan = ImportPlanner.plan(
            candidates = parsed.channels,
            existingChannelIds = existing.map { it.channelId }.toHashSet(),
            existingUrls = existing.mapNotNull { ChannelUrls.normalize(it.url) }.toHashSet(),
            resolve = resolver,
        )
        val now = System.currentTimeMillis()
        val rows = plan.subscriptions.map { planned ->
            SubscriptionEntity(
                channelId = planned.channelId,
                url = planned.url,
                name = planned.name,
                avatarUrl = planned.avatarUrl,
                subscribedAt = now,
            )
        }
        val inserted = if (rows.isEmpty()) {
            emptyList()
        } else {
            database.withTransaction { dao.insertAll(rows) }
        }
        val conflicts = inserted.count { it == -1L }
        ImportResult(
            imported = inserted.count { it != -1L },
            skipped = parsed.skipped + plan.skipped + conflicts,
            failed = parsed.failed + plan.failed,
            errors = parsed.errors + plan.errors,
        )
    }

    override suspend fun exportTo(uri: Uri): Int = withContext(Dispatchers.IO) {
        val rows = dao.getAll()
        val json = NewPipeJson.export(rows.map { it.toModel() })
        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("Could not open the destination document")
        stream.bufferedWriter(Charsets.UTF_8).use { it.write(json) }
        rows.size
    }

    override suspend fun exportJson(): String = withContext(Dispatchers.IO) {
        NewPipeJson.export(dao.getAll().map { it.toModel() })
    }

    private fun readDocument(uri: Uri): String {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open the selected document")
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private suspend fun resolveChannel(url: String): ChannelSummary? = try {
        withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { videoSource.channel(url) }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val RESOLVE_TIMEOUT_MS = 15_000L
    }
}
