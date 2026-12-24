package com.morphix.data.local.query

import android.database.Cursor
import androidx.room.RoomDatabase
import androidx.sqlite.db.SimpleSQLiteQuery
import com.morphix.core.api.Part
import com.morphix.core.api.Query
import com.morphix.core.api.QueryError
import com.morphix.core.api.QueryState
import com.morphix.core.api.QueryValidator
import com.morphix.core.api.Row
import com.morphix.core.api.SortSpec
import com.morphix.core.api.SourceKind
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.core.api.WatchPeriod
import com.morphix.core.api.WatchState
import com.morphix.core.model.SourceError
import com.morphix.core.model.TitleWords
import com.morphix.core.model.WatchDay
import com.morphix.data.local.db.CollectionDao
import com.morphix.data.local.db.MorphixDatabase
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** How often an open list with a period looks whether the day is over. */
private const val DAY_CHECK_MS = 60_000L

/** Local half of Contract 1: SQL execution for the Room-backed sources (plan §3.2). */
interface LocalQueryExecutor {
    /**
     * Live rows for this query. Local sources are live across the whole requested window; asking
     * for more means re-observing with a larger [Query.limit], never loading a cursor.
     *
     * [keep] drops video rows SQL cannot judge (a live channel set); the limit counts what is kept.
     */
    fun observe(query: Query, keep: ((Row.Video) -> Boolean)? = null): Flow<QueryState>
}

/**
 * Builds every local query with `?` placeholders and keeps the live part inside Room's
 * [androidx.room.InvalidationTracker], so a feed refresh or a history write updates an open screen
 * without polling.
 */
@Singleton
class RoomLocalQueryExecutor @Inject constructor(private val database: MorphixDatabase, private val collectionDao: CollectionDao) :
    LocalQueryExecutor {

    /** Replaced by tests. */
    internal var today: () -> Long = { WatchDay.of(System.currentTimeMillis()) }

    override fun observe(query: Query, keep: ((Row.Video) -> Boolean)?): Flow<QueryState> {
        val problem = validate(query)
        if (problem != null) {
            return flow { emit(QueryState.Failed(SourceError.Unknown(problem))) }
        }
        val tables = tablesFor(query)
        return flow {
            emit(QueryState.Loading)
            val changes = database.invalidationTracker.createFlow(*tables)
            // A period moves with the day, also on a screen that stays open.
            val due = if (query.period() == null) changes else combine(changes, days()) { _, _ -> }
            emitAll(due.map { execute(query, keep) })
        }
            .flowOn(Dispatchers.IO)
            .distinctUntilChanged()
    }

    private fun days(): Flow<Long> = flow {
        while (true) {
            emit(today())
            delay(DAY_CHECK_MS)
        }
    }.distinctUntilChanged()

    private fun Query.period(): WatchPeriod? = WatchPeriod.of(params[WatchPeriod.PARAM])
        ?: WatchPeriod.Default.takeIf { source == Sources.WATCH_DAYS || source == Sources.WATCHED_CHANNELS }

    private fun validate(query: Query): String? {
        val source = com.morphix.core.api.CapabilityCatalog.Default.source(query.source)
            ?: return "Unknown source '${query.source}'"
        if (source.kind != SourceKind.Local) return "Source '${query.source}' is not local"
        val errors: List<QueryError> =
            QueryValidator.validate(query, com.morphix.core.api.CapabilityCatalog.Default)
        return errors.firstOrNull()?.let { "${it.code}: ${it.message}" }
    }

    private fun tablesFor(query: Query): Array<String> = when (query.source) {
        Sources.FEED -> arrayOf("feed_items", "videos", "watch_history", "collection_items")

        Sources.HISTORY -> arrayOf("watch_history", "videos", "feed_items", "collection_items") +
            // Written while a video plays, so a list without a period does not follow it.
            if (query.period() != null) arrayOf("watch_time") else emptyArray()

        Sources.WATCHED_CHANNELS, Sources.WATCH_DAYS ->
            arrayOf("watch_time", "watch_history", "videos", "feed_items", "collection_items", "subscriptions")

        Sources.COLLECTION -> arrayOf(
            "collection_items",
            "collections",
            "videos",
            "feed_items",
            "watch_history",
            "item_fields"
        )

        Sources.COLLECTIONS -> arrayOf("collections", "collection_items", "collection_channels", "watch_history")

        Sources.COLLECTION_CHANNELS -> arrayOf("collection_channels", "subscriptions")

        Sources.SUBSCRIPTIONS -> arrayOf("subscriptions")

        Sources.HIDDEN_VIDEOS -> arrayOf("recommendation_feedback", "videos", "feed_items")

        Sources.HIDDEN_CHANNELS -> arrayOf("recommendation_feedback")

        else -> arrayOf("settings")
    }

    private suspend fun execute(query: Query, accepts: ((Row.Video) -> Boolean)?): QueryState {
        // SQL cannot tell a word from the middle of one, so words to leave out are looked for here.
        val without = query.filters.titleContainsNone
        val keep: ((Row.Video) -> Boolean)? = if (without.isEmpty()) {
            accepts
        } else {
            { row -> !TitleWords.mentionsAny(row.title, without) && accepts?.invoke(row) != false }
        }
        val limit = if (keep == null) query.limit else Int.MAX_VALUE
        val sql = when (query.source) {
            Sources.FEED -> feedSql(query, limit)
            Sources.HISTORY -> historySql(query, limit)
            Sources.COLLECTION -> collectionSql(query, limit)
            Sources.COLLECTIONS -> collectionsSql(query, limit)
            Sources.SUBSCRIPTIONS -> subscriptionsSql(query, limit)
            Sources.COLLECTION_CHANNELS -> collectionChannelsSql(query, limit)
            Sources.HIDDEN_VIDEOS -> hiddenVideosSql(limit)
            Sources.HIDDEN_CHANNELS -> hiddenChannelsSql(limit)
            Sources.WATCHED_CHANNELS, Sources.WATCH_DAYS -> watchTimeSql(query)
            else -> return QueryState.Failed(SourceError.Unknown("Unknown local source"))
        }
        return try {
            if (query.source == Sources.WATCHED_CHANNELS || query.source == Sources.WATCH_DAYS) {
                return QueryState.Data(watchTimeRows(query, sql, keep), cursor = null)
            }
            val rows = database.query(SimpleSQLiteQuery(sql.text, sql.args.toTypedArray())).use { cursor ->
                cursor.readRows(query.source, query.limit, keep)
            }
            QueryState.Data(withFields(query, rows), cursor = null)
        } catch (error: Exception) {
            QueryState.Failed(SourceError.Unknown(error.message ?: "Local query failed"))
        }
    }

    private fun watchTimeRows(query: Query, sql: Sql, keep: ((Row.Video) -> Boolean)?): List<Row> {
        val entries = database.query(SimpleSQLiteQuery(sql.text, sql.args.toTypedArray())).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val video = cursor.readVideo()
                    if (keep == null || keep(video)) add(WatchedOnDay(cursor.long("day"), video.playedMs ?: 0L, video))
                }
            }
        }
        return if (query.source == Sources.WATCHED_CHANNELS) {
            WatchTimeRows.channels(entries, query.limit)
        } else {
            WatchTimeRows.days(entries, query.period() ?: WatchPeriod.Default, today())
        }
    }

    private suspend fun withFields(query: Query, rows: List<Row>): List<Row> {
        if (query.source != Sources.COLLECTION) return rows
        val collectionId = query.params["collectionId"].orEmpty()
        val ids = rows.mapNotNull { (it as? Row.Video)?.itemIdentity }
        if (ids.isEmpty()) return rows
        val fields = collectionDao.fieldsFor(collectionId, ids)
            .groupBy({ it.itemId }, { it.key to it.value })
            .mapValues { (_, pairs) -> pairs.toMap() }
        return rows.map { row ->
            if (row is Row.Video) row.copy(fields = fields[row.itemIdentity].orEmpty()) else row
        }
    }

    /** Stops at [limit], so a query without one in SQL does not read a whole table to show its first rows. */
    private fun Cursor.readRows(source: String, limit: Int, keep: ((Row.Video) -> Boolean)?): List<Row> {
        val rows = mutableListOf<Row>()
        while (rows.size < limit && moveToNext()) {
            val row = when (source) {
                Sources.SUBSCRIPTIONS, Sources.COLLECTION_CHANNELS -> Row.Channel(
                    id = string("id"),
                    url = string("url"),
                    name = string("name"),
                    avatarUrl = stringOrNull("avatarUrl"),
                    subscriberCount = longOrNull("subscriberCount"),
                    description = null,
                    subscribedAt = longOrNull("subscribedAt")
                )

                Sources.HIDDEN_CHANNELS -> Row.Channel(
                    id = string("id"),
                    url = string("url"),
                    name = string("name"),
                    avatarUrl = null,
                    subscriberCount = null,
                    description = null,
                    subscribedAt = null
                )

                Sources.COLLECTIONS -> Row.Collection(
                    id = string("id"),
                    name = string("name"),
                    type = stringOrNull("collectionType"),
                    parentId = stringOrNull("parentId"),
                    position = int("position"),
                    itemCount = int("itemCount"),
                    completedCount = int("completedCount"),
                    createdAt = long("createdAt"),
                    finishableCount = int("finishableCount"),
                    channelCount = int("channelCount")
                )

                else -> readVideo()
            }
            if (row !is Row.Video || keep == null || keep(row)) rows += row
        }
        return rows
    }

    private fun Cursor.readVideo(): Row.Video {
        val id = string("id")
        val startMs = longIfPresent("startMs")
        val part = startMs?.let {
            Part(
                startMs = it,
                endMs = longIfPresent("endMs"),
                videoTitle = stringIfPresent("videoTitle") ?: string("title"),
            )
        }
        return Row.Video(
            id = id,
            url = string("url"),
            title = string("title"),
            channelId = stringOrNull("channelId"),
            channelName = stringOrNull("channelName"),
            channelUrl = stringOrNull("channelUrl"),
            channelAvatarUrl = stringOrNull("channelAvatarUrl"),
            thumbnailUrl = stringOrNull("thumbnailUrl"),
            durationSec = longOrNull("durationSec"),
            uploadedAt = longOrNull("uploadedAt"),
            viewCount = longOrNull("viewCount"),
            isShort = intOrNull("isShort") == 1,
            isLive = intOrNull("isLive") == 1,
            watchState = watchState(
                completedAt = longOrNull("completedAt"),
                positionMs = longOrNull("positionMs"),
                isShort = intOrNull("isShort") == 1,
            ),
            positionMs = longOrNull("positionMs") ?: 0L,
            watchedAt = longIfPresent("watchedAt"),
            playedMs = longIfPresent("playedMs"),
            itemId = stringIfPresent("itemId").orEmpty(),
            part = part,
        )
    }

    private fun feedSql(query: Query, limit: Int): Sql {
        val where = mutableListOf<String>()
        val args = mutableListOf<Any?>()
        val columns = VideoColumns(
            duration = "COALESCE(v.durationSec, f.durationSec)",
            title = "COALESCE(f.title, v.title)",
            channelId = "COALESCE(f.channelId, v.channelId)",
            isShort = "COALESCE(f.isShort, v.isShort)",
            isLive = "COALESCE(f.isLive, v.isLive)",
            uploadedAt = "COALESCE(f.uploadedAt, v.uploadedAt)",
            videoId = "f.videoId",
            positionMs = "h.positionMs",
            durationMs = "h.durationMs",
            completedAt = "h.completedAt"
        )
        appendVideoFilters(where, args, query.filters, columns)
        val sort = sortClause(
            query.sort,
            defaultClause = "COALESCE(f.uploadedAt, v.uploadedAt) DESC, f.fetchedAt DESC",
            ascending = mapOf("uploadedAt" to "COALESCE(f.uploadedAt, v.uploadedAt)"),
            descending = mapOf("fetchedAt" to "f.fetchedAt"),
            defaultDescending = mapOf("uploadedAt" to true, "fetchedAt" to true)
        )
        val sql = buildString {
            append(
                """
                SELECT f.videoId AS id,
                       COALESCE(f.url, v.url) AS url,
                       COALESCE(f.title, v.title) AS title,
                       COALESCE(f.channelId, v.channelId) AS channelId,
                       COALESCE(f.channelName, v.channelName) AS channelName,
                       COALESCE(f.channelUrl, v.channelUrl) AS channelUrl,
                       COALESCE(f.channelAvatarUrl, v.channelAvatarUrl) AS channelAvatarUrl,
                       COALESCE(f.thumbnailUrl, v.thumbnailUrl) AS thumbnailUrl,
                       COALESCE(v.durationSec, f.durationSec) AS durationSec,
                       COALESCE(f.uploadedAt, v.uploadedAt) AS uploadedAt,
                       COALESCE(f.viewCount, v.viewCount) AS viewCount,
                       COALESCE(f.isShort, v.isShort) AS isShort,
                       COALESCE(f.isLive, v.isLive) AS isLive,
                       h.positionMs AS positionMs,
                       h.durationMs AS durationMs,
                       h.completedAt AS completedAt
                FROM feed_items f
                LEFT JOIN videos v ON v.id = f.videoId
                LEFT JOIN watch_history h ON h.videoId = f.videoId
                """.trimIndent()
            )
            if (where.isNotEmpty()) append("\nWHERE ").append(where.joinToString(" AND "))
            append("\nORDER BY ").append(sort)
            append("\nLIMIT ?")
        }
        args += limit
        return Sql(sql, args)
    }

    private fun historySql(query: Query, limit: Int): Sql {
        val where = mutableListOf<String>()
        val args = mutableListOf<Any?>()
        val columns = VideoColumns(
            duration = "CASE WHEN h.durationMs > 0 THEN h.durationMs / 1000 " +
                "ELSE COALESCE(v.durationSec, f.durationSec) END",
            title = "COALESCE(v.title, f.title, h.title)",
            channelId = "COALESCE(v.channelId, f.channelId)",
            isShort = "COALESCE(v.isShort, f.isShort)",
            isLive = "COALESCE(v.isLive, f.isLive)",
            uploadedAt = "COALESCE(v.uploadedAt, f.uploadedAt)",
            videoId = "h.videoId",
            positionMs = "h.positionMs",
            durationMs = "h.durationMs",
            completedAt = "h.completedAt"
        )
        // Before every other argument: the join is written before WHERE.
        val watched = query.period()?.let { period ->
            args += today() - period.days + 1
            "JOIN (SELECT videoId, SUM(playedMs) AS playedMs FROM watch_time WHERE day >= ? GROUP BY videoId) w " +
                "ON w.videoId = h.videoId"
        }
        val q = query.params["q"]?.trim().orEmpty()
        if (q.isNotEmpty()) {
            where += "(LOWER(COALESCE(v.title, f.title, h.title)) LIKE ? ESCAPE '\\' OR " +
                "LOWER(COALESCE(v.channelName, f.channelName, h.channelName)) LIKE ? ESCAPE '\\')"
            args += likePattern(q)
            args += likePattern(q)
        }
        appendVideoFilters(where, args, query.filters, columns)
        val sort = sortClause(
            query.sort,
            defaultClause = "h.lastWatchedAt DESC",
            ascending = mapOf("lastWatchedAt" to "h.lastWatchedAt", "playedMs" to "w.playedMs"),
            descending = emptyMap(),
            defaultDescending = mapOf("lastWatchedAt" to true, "playedMs" to true)
        )
        val sql = buildString {
            append(
                """
                SELECT h.videoId AS id,
                       COALESCE(v.url, f.url, 'https://www.youtube.com/watch?v=' || h.videoId) AS url,
                       COALESCE(v.title, f.title, h.title) AS title,
                       COALESCE(v.channelId, f.channelId) AS channelId,
                       COALESCE(v.channelName, f.channelName, h.channelName) AS channelName,
                       COALESCE(v.channelUrl, f.channelUrl, h.channelUrl) AS channelUrl,
                       COALESCE(v.channelAvatarUrl, f.channelAvatarUrl) AS channelAvatarUrl,
                       COALESCE(v.thumbnailUrl, f.thumbnailUrl, h.thumbnailUrl) AS thumbnailUrl,
                       CASE WHEN h.durationMs > 0 THEN h.durationMs / 1000
                            ELSE COALESCE(v.durationSec, f.durationSec) END AS durationSec,
                       COALESCE(v.uploadedAt, f.uploadedAt) AS uploadedAt,
                       COALESCE(v.viewCount, f.viewCount) AS viewCount,
                       COALESCE(v.isShort, f.isShort) AS isShort,
                       COALESCE(v.isLive, f.isLive) AS isLive,
                       h.positionMs AS positionMs,
                       h.durationMs AS durationMs,
                       h.completedAt AS completedAt,
                       h.lastWatchedAt AS watchedAt,
                       ${if (watched == null) "NULL" else "w.playedMs"} AS playedMs
                FROM watch_history h
                LEFT JOIN videos v ON v.id = h.videoId
                LEFT JOIN feed_items f ON f.videoId = h.videoId
                """.trimIndent()
            )
            if (watched != null) append("\n").append(watched)
            if (where.isNotEmpty()) append("\nWHERE ").append(where.joinToString(" AND "))
            append("\nORDER BY ").append(sort)
            append("\nLIMIT ?")
        }
        args += limit
        return Sql(sql, args)
    }

    /**
     * Every day and video that count for a watch time source. Channels only need their period; days
     * need all of it, because a streak can be longer than the period.
     */
    private fun watchTimeSql(query: Query): Sql {
        val where = mutableListOf<String>()
        val args = mutableListOf<Any?>()
        if (query.source == Sources.WATCHED_CHANNELS) {
            where += "w.day >= ?"
            args += today() - (query.period() ?: WatchPeriod.Default).days + 1
        }
        val columns = VideoColumns(
            duration = "COALESCE(v.durationSec, f.durationSec, h.durationMs / 1000)",
            title = "COALESCE(v.title, f.title, h.title)",
            channelId = "COALESCE(v.channelId, f.channelId, w.channelId)",
            isShort = "COALESCE(v.isShort, f.isShort)",
            isLive = "COALESCE(v.isLive, f.isLive)",
            uploadedAt = "COALESCE(v.uploadedAt, f.uploadedAt)",
            videoId = "w.videoId",
            positionMs = "h.positionMs",
            durationMs = "h.durationMs",
            completedAt = "h.completedAt",
        )
        appendVideoFilters(where, args, query.filters, columns)
        val sql = buildString {
            append(
                """
                SELECT w.day AS day,
                       w.playedMs AS playedMs,
                       w.videoId AS id,
                       'https://www.youtube.com/watch?v=' || w.videoId AS url,
                       COALESCE(v.title, f.title, h.title, w.videoId) AS title,
                       ${columns.channelId} AS channelId,
                       COALESCE(v.channelName, f.channelName, w.channelName, h.channelName) AS channelName,
                       COALESCE(v.channelUrl, f.channelUrl, w.channelUrl, h.channelUrl) AS channelUrl,
                       COALESCE(v.channelAvatarUrl, f.channelAvatarUrl, s.avatarUrl) AS channelAvatarUrl,
                       COALESCE(v.thumbnailUrl, f.thumbnailUrl, h.thumbnailUrl) AS thumbnailUrl,
                       ${columns.duration} AS durationSec,
                       ${columns.uploadedAt} AS uploadedAt,
                       COALESCE(v.viewCount, f.viewCount) AS viewCount,
                       ${columns.isShort} AS isShort,
                       ${columns.isLive} AS isLive,
                       h.positionMs AS positionMs,
                       h.completedAt AS completedAt
                FROM watch_time w
                LEFT JOIN videos v ON v.id = w.videoId
                LEFT JOIN feed_items f ON f.videoId = w.videoId
                LEFT JOIN watch_history h ON h.videoId = w.videoId
                LEFT JOIN subscriptions s ON s.channelId = ${columns.channelId}
                """.trimIndent()
            )
            if (where.isNotEmpty()) append("\nWHERE ").append(where.joinToString(" AND "))
            append("\nORDER BY w.day DESC, w.playedMs DESC")
        }
        return Sql(sql, args)
    }

    private fun collectionSql(query: Query, limit: Int): Sql {
        val collectionId = query.params["collectionId"].orEmpty()
        val where = mutableListOf("ci.collectionId = ?")
        val args = mutableListOf<Any?>(collectionId)
        val columns = VideoColumns(
            duration = "CASE WHEN ci.startMs IS NULL THEN COALESCE(v.durationSec, f.durationSec) " +
                "WHEN ci.endMs IS NOT NULL THEN (ci.endMs - ci.startMs) / 1000 ELSE NULL END",
            title = "CASE WHEN ci.startMs IS NOT NULL " +
                "THEN COALESCE(ci.title, v.title, f.title, ci.videoId) ELSE COALESCE(v.title, f.title) END",
            channelId = "COALESCE(v.channelId, f.channelId)",
            isShort = "COALESCE(v.isShort, f.isShort)",
            isLive = "COALESCE(v.isLive, f.isLive)",
            uploadedAt = "COALESCE(v.uploadedAt, f.uploadedAt)",
            videoId = "ci.videoId",
            positionMs = "CASE WHEN ci.startMs IS NOT NULL THEN ci.watchedMs ELSE h.positionMs END",
            durationMs = "CASE WHEN ci.startMs IS NOT NULL THEN NULL ELSE h.durationMs END",
            completedAt = "CASE WHEN ci.startMs IS NOT NULL THEN ci.doneAt ELSE h.completedAt END",
            collectionId = "ci.collectionId",
            itemId = "ci.itemId",
        )
        appendVideoFilters(where, args, query.filters, columns)
        val sort = collectionSort(query.sort, args)

        val sql = buildString {
            append(
                """
                SELECT ci.videoId AS id,
                       ci.itemId AS itemId,
                       COALESCE(v.url, f.url, 'https://www.youtube.com/watch?v=' || ci.videoId) AS url,
                       CASE WHEN ci.startMs IS NOT NULL
                            THEN COALESCE(ci.title, v.title, f.title, ci.videoId)
                            ELSE COALESCE(v.title, f.title, ci.videoId) END AS title,
                       COALESCE(v.title, f.title, ci.videoId) AS videoTitle,
                       COALESCE(v.channelId, f.channelId) AS channelId,
                       COALESCE(v.channelName, f.channelName) AS channelName,
                       COALESCE(v.channelUrl, f.channelUrl) AS channelUrl,
                       COALESCE(v.channelAvatarUrl, f.channelAvatarUrl) AS channelAvatarUrl,
                       COALESCE(v.thumbnailUrl, f.thumbnailUrl) AS thumbnailUrl,
                       CASE WHEN ci.startMs IS NULL THEN COALESCE(v.durationSec, f.durationSec)
                            WHEN ci.endMs IS NOT NULL THEN (ci.endMs - ci.startMs) / 1000
                            ELSE NULL END AS durationSec,
                       COALESCE(v.uploadedAt, f.uploadedAt) AS uploadedAt,
                       COALESCE(v.viewCount, f.viewCount) AS viewCount,
                       COALESCE(v.isShort, f.isShort) AS isShort,
                       COALESCE(v.isLive, f.isLive) AS isLive,
                       ci.position AS position,
                       ci.addedAt AS addedAt,
                       ci.startMs AS startMs,
                       ci.endMs AS endMs,
                       CASE WHEN ci.startMs IS NOT NULL THEN ci.watchedMs ELSE h.positionMs END AS positionMs,
                       CASE WHEN ci.startMs IS NOT NULL THEN NULL ELSE h.durationMs END AS durationMs,
                       CASE WHEN ci.startMs IS NOT NULL THEN ci.doneAt ELSE h.completedAt END AS completedAt
                FROM collection_items ci
                LEFT JOIN collections c ON c.id = ci.collectionId
                LEFT JOIN videos v ON v.id = ci.videoId
                LEFT JOIN feed_items f ON f.videoId = ci.videoId
                LEFT JOIN watch_history h ON h.videoId = ci.videoId
                """.trimIndent()
            )
            if (where.isNotEmpty()) append("\nWHERE ").append(where.joinToString(" AND "))
            append("\nORDER BY ").append(sort)
            append("\nLIMIT ?")
        }
        args += limit
        return Sql(sql, args)
    }

    private fun collectionSort(sort: SortSpec?, args: MutableList<Any?>): String {
        if (sort == null) return "ci.position ASC"
        val descending = sort.descending ?: (sort.field == "addedAt")
        val direction = if (descending) "DESC" else "ASC"
        return when (sort.field) {
            "position" -> "ci.position $direction"

            "addedAt" -> "ci.addedAt $direction"

            else -> {
                // A declared item field. Values are stored as text; typed sorting is the definition
                // runtime's job in P3.
                args += sort.field
                "(SELECT value FROM item_fields fsort " +
                    "WHERE fsort.collectionId = ci.collectionId " +
                    "AND fsort.itemId = ci.itemId AND fsort.key = ?) $direction"
            }
        }
    }

    private fun collectionsSql(query: Query, limit: Int): Sql {
        val where = mutableListOf<String>()
        val args = mutableListOf<Any?>()
        query.params["type"]?.takeIf { it.isNotBlank() }?.let {
            where += "c.type = ?"
            args += it
        }
        query.params["parentId"]?.takeIf { it.isNotBlank() }?.let {
            where += "c.parentId = ?"
            args += it
        }
        val sort = when (query.sort?.field) {
            null -> "c.position ASC, c.createdAt ASC"
            "position" -> "c.position ${direction(query.sort)}"
            "name" -> "c.name COLLATE NOCASE ${direction(query.sort)}"
            "progress" -> progressExpression() + " " + direction(query.sort, defaultDescending = true)
            else -> "c.position ASC"
        }
        val sql = buildString {
            append(
                """
                SELECT c.id AS id,
                       c.name AS name,
                       c.type AS collectionType,
                       c.parentId AS parentId,
                       c.position AS position,
                       c.createdAt AS createdAt,
                       (SELECT COUNT(*) FROM collection_items ci WHERE ci.collectionId = c.id) AS itemCount,
                       (SELECT COUNT(*) FROM collection_channels cc WHERE cc.collectionId = c.id) AS channelCount,
                       (SELECT COUNT(*) FROM collection_items ci
                         WHERE ci.collectionId = c.id
                           AND (ci.startMs IS NULL OR ci.endMs IS NOT NULL)) AS finishableCount,
                       (SELECT COUNT(*) FROM collection_items ci
                         LEFT JOIN watch_history h ON h.videoId = ci.videoId AND ci.startMs IS NULL
                         WHERE ci.collectionId = c.id
                           AND (ci.startMs IS NULL OR ci.endMs IS NOT NULL)
                           AND ((ci.startMs IS NULL AND h.completedAt IS NOT NULL)
                             OR (ci.endMs IS NOT NULL AND ci.doneAt IS NOT NULL))) AS completedCount
                FROM collections c
                """.trimIndent()
            )
            if (where.isNotEmpty()) append("\nWHERE ").append(where.joinToString(" AND "))
            append("\nORDER BY ").append(sort)
            append("\nLIMIT ?")
        }
        args += limit
        return Sql(sql, args)
    }

    /**
     * The saved "Not interested" videos. Metadata comes from the video or feed row while it lasts;
     * after that the saved title keeps the row useful, and the id alone still allows undo.
     */
    private fun hiddenVideosSql(limit: Int): Sql {
        val sql =
            """
            SELECT r.`key` AS id,
                   COALESCE(v.url, f.url, 'https://www.youtube.com/watch?v=' || r.`key`) AS url,
                   COALESCE(v.title, f.title, r.label, r.`key`) AS title,
                   COALESCE(v.channelId, f.channelId, r.channelKey) AS channelId,
                   COALESCE(v.channelName, f.channelName) AS channelName,
                   COALESCE(v.channelUrl, f.channelUrl) AS channelUrl,
                   COALESCE(v.channelAvatarUrl, f.channelAvatarUrl) AS channelAvatarUrl,
                   COALESCE(v.thumbnailUrl, f.thumbnailUrl) AS thumbnailUrl,
                   COALESCE(v.durationSec, f.durationSec) AS durationSec,
                   COALESCE(v.uploadedAt, f.uploadedAt) AS uploadedAt,
                   COALESCE(v.viewCount, f.viewCount) AS viewCount,
                   COALESCE(v.isShort, f.isShort) AS isShort,
                   COALESCE(v.isLive, f.isLive) AS isLive,
                   NULL AS positionMs,
                   NULL AS durationMs,
                   NULL AS completedAt
            FROM recommendation_feedback r
            LEFT JOIN videos v ON v.id = r.`key`
            LEFT JOIN feed_items f ON f.videoId = r.`key`
            WHERE r.kind = 'video'
            ORDER BY r.createdAt DESC
            LIMIT ?
            """.trimIndent()
        return Sql(sql, listOf(limit))
    }

    private fun hiddenChannelsSql(limit: Int): Sql {
        val sql =
            """
            SELECT r.`key` AS id,
                   'https://www.youtube.com/channel/' || r.`key` AS url,
                   COALESCE(r.label, r.`key`) AS name
            FROM recommendation_feedback r
            WHERE r.kind = 'channel'
            ORDER BY r.createdAt DESC
            LIMIT ?
            """.trimIndent()
        return Sql(sql, listOf(limit))
    }

    private fun subscriptionsSql(query: Query, limit: Int): Sql {
        val sort = when (query.sort?.field) {
            null -> "name COLLATE NOCASE ASC, subscribedAt ASC"
            "name" -> "name COLLATE NOCASE ${direction(query.sort)}"
            "subscribedAt" -> "subscribedAt ${direction(query.sort, defaultDescending = true)}"
            else -> "name COLLATE NOCASE ASC"
        }
        val sql = buildString {
            append(
                """
                SELECT channelId AS id, url, name, avatarUrl, subscribedAt,
                       NULL AS subscriberCount
                FROM subscriptions
                """.trimIndent()
            )
            append("\nORDER BY ").append(sort)
            append("\nLIMIT ?")
        }
        return Sql(sql, listOf(limit))
    }

    private fun collectionChannelsSql(query: Query, limit: Int) = Sql(
        """
        SELECT cc.channelId AS id, cc.url AS url, cc.name AS name,
               COALESCE(s.avatarUrl, cc.avatarUrl) AS avatarUrl,
               s.subscribedAt AS subscribedAt, NULL AS subscriberCount
        FROM collection_channels cc
        LEFT JOIN subscriptions s ON s.channelId = cc.channelId
        WHERE cc.collectionId = ?
        ORDER BY cc.position ASC
        LIMIT ?
        """.trimIndent(),
        listOf(query.params["collectionId"].orEmpty(), limit),
    )

    /**
     * Done items over items that can be done. A whole video is done from watch history. A part is
     * done from its own doneAt. A moment has no end, so it is in neither count.
     */
    private fun progressExpression(): String = "(CAST((SELECT COUNT(*) FROM collection_items ci " +
        "LEFT JOIN watch_history h ON h.videoId = ci.videoId AND ci.startMs IS NULL " +
        "WHERE ci.collectionId = c.id AND (ci.startMs IS NULL OR ci.endMs IS NOT NULL) AND " +
        "((ci.startMs IS NULL AND h.completedAt IS NOT NULL) OR (ci.endMs IS NOT NULL AND ci.doneAt IS NOT NULL))" +
        ") AS REAL) / NULLIF((SELECT COUNT(*) FROM collection_items ci WHERE ci.collectionId = c.id " +
        "AND (ci.startMs IS NULL OR ci.endMs IS NOT NULL)), 0))"

    private fun direction(sort: SortSpec?, defaultDescending: Boolean = false): String =
        if (sort?.descending ?: defaultDescending) "DESC" else "ASC"

    private fun appendVideoFilters(where: MutableList<String>, args: MutableList<Any?>, filters: VideoFilters, columns: VideoColumns) {
        filters.durationMinSec?.let {
            where += "${columns.duration} >= ?"
            args += it
        }
        filters.durationMaxSec?.let {
            where += "${columns.duration} <= ?"
            args += it
        }
        filters.isShort?.let {
            where += "${columns.isShort} = ?"
            args += if (it) 1 else 0
        }
        filters.isLive?.let {
            where += "${columns.isLive} = ?"
            args += if (it) 1 else 0
        }
        if (filters.titleContainsAny.isNotEmpty()) {
            where += "(" + filters.titleContainsAny.joinToString(" OR ") {
                "LOWER(${columns.title}) LIKE ? ESCAPE '\\'"
            } + ")"
            filters.titleContainsAny.forEach { args += likePattern(it) }
        }
        if (filters.channelIn.isNotEmpty()) {
            where += "${columns.channelId} IN (${placeholders(filters.channelIn.size)})"
            args.addAll(filters.channelIn)
        }
        if (filters.channelNotIn.isNotEmpty()) {
            // An unknown channel is not a blocked one.
            where += "(${columns.channelId} IS NULL OR " +
                "${columns.channelId} NOT IN (${placeholders(filters.channelNotIn.size)}))"
            args.addAll(filters.channelNotIn)
        }
        filters.uploadedWithinDays?.let { days ->
            where += "${columns.uploadedAt} >= ?"
            args += System.currentTimeMillis() - days.toLong() * 24 * 60 * 60 * 1000
        }
        filters.watchState?.let { state ->
            when (state) {
                WatchState.Completed -> where += "${columns.completedAt} IS NOT NULL"

                // A Short that was swiped past is not one to continue.
                WatchState.InProgress ->
                    where += "COALESCE(${columns.isShort}, 0) = 0 AND ${columns.completedAt} IS NULL AND " +
                        "${columns.positionMs} IS NOT NULL AND ${columns.positionMs} > 5000"

                WatchState.Unwatched ->
                    where += "${columns.completedAt} IS NULL AND " +
                        "(${columns.positionMs} IS NULL OR ${columns.positionMs} <= 5000 OR ${columns.isShort} = 1)"
            }
        }
        filters.completed?.let { where += "${columns.completedAt} IS ${if (it) "NOT NULL" else "NULL"}" }
        filters.inCollection?.let { collectionId ->
            where += "EXISTS (SELECT 1 FROM collection_items cic " +
                "WHERE cic.videoId = ${columns.videoId} AND cic.itemId = cic.videoId AND cic.collectionId = ?)"
            args += collectionId
        }
        filters.fieldEquals.forEach { (key, value) ->
            val collectionId = columns.collectionId
            if (collectionId != null) {
                val item = columns.itemId ?: columns.videoId
                where += "EXISTS (SELECT 1 FROM item_fields fif " +
                    "WHERE fif.collectionId = $collectionId " +
                    "AND fif.itemId = $item AND fif.key = ? AND fif.value = ?)"
                args += key
                args += value
            }
        }
    }

    private fun sortClause(
        sort: SortSpec?,
        defaultClause: String,
        ascending: Map<String, String>,
        descending: Map<String, String>,
        defaultDescending: Map<String, Boolean>
    ): String {
        if (sort == null) return defaultClause
        val expression = ascending[sort.field] ?: descending[sort.field] ?: return defaultClause
        val isDescending = sort.descending ?: defaultDescending[sort.field] ?: false
        val direction = if (isDescending) "DESC" else "ASC"
        return if (sort.field == "uploadedAt" && defaultClause.contains("fetchedAt")) {
            "$expression $direction, f.fetchedAt DESC"
        } else {
            "$expression $direction"
        }
    }

    private fun placeholders(count: Int): String = List(count) { "?" }.joinToString(", ")

    private fun likePattern(term: String): String = "%" +
        term.lowercase()
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_") +
        "%"

    private fun watchState(completedAt: Long?, positionMs: Long?, isShort: Boolean): WatchState = when {
        completedAt != null -> WatchState.Completed
        !isShort && positionMs != null && positionMs > 5_000 -> WatchState.InProgress
        else -> WatchState.Unwatched
    }

    private fun Cursor.string(column: String): String = getString(getColumnIndexOrThrow(column))

    private fun Cursor.stringOrNull(column: String): String? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getString(index)
    }

    private fun Cursor.long(column: String): Long = getLong(getColumnIndexOrThrow(column))

    /** For a column only some sources select (a collection row's `itemId`). */
    private fun Cursor.stringIfPresent(column: String): String? {
        val index = getColumnIndex(column)
        return if (index < 0 || isNull(index)) null else getString(index)
    }

    /** For a column only some sources select (history's `watchedAt`, a part's start). */
    private fun Cursor.longIfPresent(column: String): Long? {
        val index = getColumnIndex(column)
        return if (index < 0 || isNull(index)) null else getLong(index)
    }

    private fun Cursor.longOrNull(column: String): Long? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getLong(index)
    }

    private fun Cursor.int(column: String): Int = getInt(getColumnIndexOrThrow(column))

    private fun Cursor.intOrNull(column: String): Int? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getInt(index)
    }

    private data class Sql(val text: String, val args: List<Any?>)

    private data class VideoColumns(
        val duration: String,
        val title: String,
        val channelId: String,
        val isShort: String,
        val isLive: String,
        val uploadedAt: String,
        val videoId: String,
        val positionMs: String,
        val durationMs: String,
        val completedAt: String,
        val collectionId: String? = null,
        /** Set on collection rows, so a field filter matches that item and not every part of the video. */
        val itemId: String? = null,
    )
}
