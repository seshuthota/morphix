package com.morphix.runtime.engine

import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.Mode
import com.morphix.runtime.definition.MomentContext
import com.morphix.runtime.definition.ThemeSpec
import com.morphix.runtime.definition.activeModes
import com.morphix.runtime.definition.autoplayIn
import com.morphix.runtime.definition.themeIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

/**
 * Says which modes hold right now. Nothing is scheduled: the answer is worked out when asked, and
 * once a minute by whoever collects [active], so a closed app never misses a start or an end.
 */
class ModeRuntime(private val experience: Flow<Experience?>, private val now: () -> MomentContext) {
    fun activeNow(experience: Experience?): List<Mode> =
        if (experience == null || experience.modes.isEmpty()) emptyList() else experience.activeModes(now())

    /** Null when no mode has a say, so the user's own setting counts. */
    fun autoplayNow(experience: Experience?): Boolean? = experience?.autoplayIn(activeNow(experience))

    /** The modes that hold, checked again at every full minute while collected. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val active: Flow<List<Mode>> = experience.transformLatest { current ->
        while (true) {
            emit(activeNow(current))
            if (current == null || current.modes.isEmpty()) break
            delay(MINUTE_MS - now().time.second * 1_000L)
        }
    }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    val theme: Flow<ThemeSpec?> = experience.transformLatest { current ->
        while (true) {
            emit(current?.themeIn(activeNow(current)))
            if (current == null || current.modes.isEmpty()) break
            delay(MINUTE_MS - now().time.second * 1_000L)
        }
    }.distinctUntilChanged()

    private companion object {
        const val MINUTE_MS = 60_000L
    }
}
