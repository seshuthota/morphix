package com.morphix.usage

import com.morphix.core.api.UsageLog
import com.morphix.core.api.UsageStore
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/**
 * The on-device usage log (plan P7, D9), kept in one private JSON file. It records only while
 * [enabled] says so, and turning that off deletes the file: there is no hidden copy. Entries older
 * than [KEEP_DAYS] are dropped, and each list is capped, so the file stays a few kilobytes.
 */
@OptIn(FlowPreview::class)
class FileUsageStore(
    private val file: File,
    enabled: Flow<Boolean>,
    scope: CoroutineScope,
    private val clock: () -> Long = { LocalDate.now().toEpochDay() },
) : UsageStore {
    private val state = MutableStateFlow(UsageLog())
    override val log: StateFlow<UsageLog> = state.asStateFlow()

    @Volatile
    private var recording = false

    init {
        scope.launch {
            enabled.distinctUntilChanged().collect { on ->
                recording = on
                if (on) {
                    state.value = prune(load())
                } else {
                    state.value = UsageLog()
                    runCatching { file.delete() }
                }
            }
        }
        scope.launch {
            // The first value is what was loaded; write only what changed after it.
            state.drop(1).debounce(WRITE_DELAY_MS).collect { if (recording) save(it) }
        }
    }

    override fun today(): Long = clock()

    override fun sectionsShown(nodeIds: Collection<String>) = record { log ->
        val day = today()
        val shown = log.shownDays.toMutableMap()
        nodeIds.forEach { id ->
            val days = shown[id].orEmpty()
            if (days.lastOrNull() != day) shown[id] = (days + day).takeLast(MAX_ENTRIES)
        }
        log.copy(shownDays = shown)
    }

    override fun itemClicked(nodeId: String) = record { log ->
        log.copy(clickDays = log.clickDays.append(nodeId, today()))
    }

    override fun searched(query: String) = record { log ->
        val key = query.trim().lowercase().take(MAX_QUERY)
        if (key.isEmpty()) log else log.copy(searches = log.searches.append(key, today()))
    }

    override fun dismiss(suggestionId: String) = record { log ->
        log.copy(dismissed = log.dismissed + (suggestionId to today()))
    }

    private fun record(change: (UsageLog) -> UsageLog) {
        if (!recording) return
        state.update(change)
    }

    private fun Map<String, List<Long>>.append(key: String, day: Long): Map<String, List<Long>> =
        this + (key to (this[key].orEmpty() + day).takeLast(MAX_ENTRIES))

    private fun prune(log: UsageLog): UsageLog {
        val since = today() - KEEP_DAYS
        fun Map<String, List<Long>>.recent() = mapValues { (_, days) -> days.filter { it > since } }.filterValues { it.isNotEmpty() }
        return log.copy(
            shownDays = log.shownDays.recent(),
            clickDays = log.clickDays.recent(),
            // At most a page of distinct searches: the most recently used ones.
            searches = log.searches.recent().entries.sortedByDescending { it.value.max() }.take(MAX_SEARCHES).associate { it.toPair() },
            dismissed = log.dismissed.filterValues { it > today() - KEEP_DISMISSED_DAYS },
        )
    }

    private fun load(): UsageLog = runCatching {
        if (file.exists()) json.decodeFromString(UsageLog.serializer(), file.readText()) else UsageLog()
    }.getOrDefault(UsageLog())

    @Synchronized
    private fun save(log: UsageLog) {
        runCatching {
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(json.encodeToString(UsageLog.serializer(), log))
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        }
    }

    companion object {
        const val FILE_NAME = "usage_log.json"
        const val KEEP_DAYS = 28
        const val KEEP_DISMISSED_DAYS = 60
        const val MAX_ENTRIES = 200
        const val MAX_SEARCHES = 50
        const val MAX_QUERY = 100
        private const val WRITE_DELAY_MS = 2_000L
        private val json = Json { ignoreUnknownKeys = true }
    }
}
