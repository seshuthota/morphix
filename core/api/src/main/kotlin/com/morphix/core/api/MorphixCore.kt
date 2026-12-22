package com.morphix.core.api

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Contract 1 (plan §3): everything the rest of the app can do, expressed as data.
 *
 * Later phases — the definition runtime, renderer, workflows and agent — depend on this interface
 * only. They never see repositories, `VideoSource`, Room entities or Media3 types.
 */
interface MorphixCore {
    /** Machine-readable sources, filters, actions and events. */
    val catalog: CapabilityCatalog

    /** Live for local sources; one shot for remote sources. */
    fun observe(query: Query): Flow<QueryState>

    /**
     * Fetches the next page behind an opaque cursor from [QueryState.Data]. Remote sources only;
     * local sources are live and return [PageResult.Failed] with
     * [PageFailureCodes.INVALID_QUERY].
     */
    suspend fun loadMore(query: Query, cursor: String): PageResult

    /** Runs a data or navigation action. Rejections are returned, not thrown. */
    suspend fun perform(action: Action): ActionResult

    /**
     * Whether what is known about the video fits [match], read the same way as in a feed rule. False
     * for a video nothing is known about.
     */
    suspend fun videoMatches(videoId: String, match: RuleMatch): Boolean = false

    /** Facts emitted at application scope, including during background playback. */
    val events: SharedFlow<AppEvent>
}

/**
 * The foreground-only half of [MorphixCore]. The shell subscribes while the activity is resumed;
 * navigation actions are rejected when nobody is listening.
 */
interface UiCommandBus {
    val commands: SharedFlow<UiCommand>
}
