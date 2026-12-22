package com.morphix.runtime.engine

import com.morphix.core.api.MorphixCore
import com.morphix.core.api.UsageRecorder
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.Mode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * One live [ScreenController] per (screen id, params). The shell retains exactly the keys on its
 * back stacks; anything else is released, so popping a screen or removing it from the definition
 * cancels its scope and closes its data handles instead of keeping them for the activity's life.
 */
class ScreenStateRegistry(
    private val core: MorphixCore,
    experience: Flow<Experience?>,
    private val parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val usage: UsageRecorder = UsageRecorder.None,
    private val activeModes: (Experience) -> List<Mode> = { emptyList() },
) {
    private val experienceFlow = experience.map { it }.distinctUntilChanged()
    private val entries = LinkedHashMap<ScreenKey, Entry>()

    private data class Entry(val controller: ScreenController, val scope: CoroutineScope)

    private val _active = MutableStateFlow<Set<ScreenKey>>(emptySet())

    /** Keys currently held, for the debug panel and tests. */
    val active: StateFlow<Set<ScreenKey>> = _active.asStateFlow()

    @Synchronized
    fun acquire(screenId: String, params: Map<String, String> = emptyMap()): ScreenController {
        val key = ScreenKey(screenId, params.toMap())
        entries[key]?.let { return it.controller }
        val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
        val controller = ScreenController(core, experienceFlow, screenId, scope, key.params, usage, activeModes)
        entries[key] = Entry(controller, scope)
        _active.value = entries.keys.toSet()
        return controller
    }

    /**
     * Releases every entry that is not in [liveKeys] or whose screen the current definition no
     * longer defines.
     */
    @Synchronized
    fun retain(liveKeys: Set<ScreenKey>, experience: Experience?) {
        val existing = experience?.screens?.map { it.id }?.toSet().orEmpty()
        val stale = entries.keys.filter { key -> key !in liveKeys || (key.screenId !in existing) }
        stale.forEach { key ->
            entries.remove(key)?.scope?.cancel()
        }
        if (stale.isNotEmpty()) _active.value = entries.keys.toSet()
    }

    /**
     * The app came back to the front: every kept screen re-fetches remote lists older than
     * [staleAfterMs] in the background ("New videos" when they change).
     */
    @Synchronized
    fun resume(staleAfterMs: Long = RESUME_STALE_MS) {
        entries.values.forEach { it.controller.resume(staleAfterMs) }
    }

    companion object {
        /** Away this long, and "For you" is fetched again on return. */
        const val RESUME_STALE_MS = 3 * 60 * 1000L
    }

    /** The screen already kept for [screenId] with no params, if any; nothing is created. */
    @Synchronized
    fun find(screenId: String): ScreenController? = entries[ScreenKey(screenId, emptyMap())]?.controller

    @Synchronized
    fun releaseAll() {
        entries.values.forEach { it.scope.cancel() }
        entries.clear()
        _active.value = emptySet()
    }
}
