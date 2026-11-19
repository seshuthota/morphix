package com.morphix.search

import com.morphix.core.api.UsageRecorder
import com.morphix.data.local.SearchHistoryRepository
import com.morphix.data.youtube.VideoSource
import com.morphix.runtime.ui.SearchAssist
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * The definition Search screen's helper: recent searches from Room, YouTube's suggestions, and a
 * submitted search saved to both recent searches and the opt-in usage log, as the native screen did.
 */
@Singleton
class AppSearchAssist @Inject constructor(
    private val videoSource: VideoSource,
    private val history: SearchHistoryRepository,
    private val usage: UsageRecorder,
) : SearchAssist {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val recent: Flow<List<String>> = history.recent

    override suspend fun suggestions(text: String): List<String> = runCatching { videoSource.suggestions(text) }.getOrDefault(emptyList())

    override fun submitted(text: String) {
        usage.searched(text)
        scope.launch { history.add(text) }
    }

    override fun removeRecent(text: String) {
        scope.launch { history.delete(text) }
    }

    override fun clearRecent() {
        scope.launch { history.clear() }
    }
}
