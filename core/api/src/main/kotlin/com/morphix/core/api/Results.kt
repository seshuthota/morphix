package com.morphix.core.api

import com.morphix.core.model.SourceError
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The observable state of a query. Local sources stay live inside [Data]. */
@Serializable
@kotlinx.serialization.json.JsonClassDiscriminator("type")
sealed interface QueryState {
    @Serializable
    @SerialName("loading")
    data object Loading : QueryState

    @Serializable
    @SerialName("data")
    data class Data(
        val rows: List<Row>,
        /** Opaque cursor for [MorphixCore.loadMore], null when there is no next page. */
        val cursor: String? = null,
        /**
         * A newer result that arrived in the background, not because the user asked: a screen
         * already showing rows offers it ("New videos") instead of swapping the list under them.
         */
        val held: Boolean = false,
        /**
         * The list kept on the device from last time, shown only to fill an empty screen while a
         * new one is built. A screen already showing rows keeps them.
         */
        val saved: Boolean = false,
        /** What each rule of the query did to this list. */
        val rules: List<RuleReport> = emptyList(),
    ) : QueryState

    @Serializable
    @SerialName("failed")
    data class Failed(val error: SourceError) : QueryState
}

/**
 * The outcome of [MorphixCore.loadMore]. Failures are values: expected conditions never throw
 * across the contract.
 *
 * [Page] is only produced for remote sources. Local sources are live and always return cursorless
 * [QueryState.Data]; asking a local source to load a cursor is [Failed] with [PageFailureCodes.INVALID_QUERY].
 */
@Serializable
@kotlinx.serialization.json.JsonClassDiscriminator("type")
sealed interface PageResult {
    @Serializable
    @SerialName("page")
    data class Page(
        val rows: List<Row>,
        val cursor: String? = null,
    ) : PageResult

    @Serializable
    @SerialName("failed")
    data class Failed(
        val code: String,
        val message: String,
    ) : PageResult
}

/** Stable [PageResult.Failed] codes. */
object PageFailureCodes {
    /** The cursor was evicted from the LRU or belongs to another query. */
    const val EXPIRED = "expired"

    /** The query is invalid, or a local source was asked for a cursor. */
    const val INVALID_QUERY = "invalid_query"
}

/** The outcome of an action. Rejections are values, never exceptions crossing the contract. */
@Serializable
@kotlinx.serialization.json.JsonClassDiscriminator("type")
sealed interface ActionResult {
    /**
     * The action ran. [createdId] is set when the action created an addressable value (currently
     * only `collection.create`, whether the caller supplied the id or the kernel generated it).
     */
    @Serializable
    @SerialName("ok")
    data class Ok(val createdId: String? = null) : ActionResult

    @Serializable
    @SerialName("rejected")
    data class Rejected(
        val code: String,
        val message: String,
    ) : ActionResult
}

/** Rejection codes used by the kernel. Kept here so callers and later agent prompts agree. */
object RejectCodes {
    const val NOT_FOUND = "not_found"

    /** Nothing to do: the video is already in the collection, or already out of it. A workflow goes on. */
    const val ALREADY_DONE = "already_done"
    const val INVALID_ARGUMENT = "invalid_argument"
    const val NOT_FOREGROUND = "not_foreground"

    /** A "play next" action had nothing to play: the end of a collection, or no related video. */
    const val NO_NEXT = "no_next"
    const val FAILED = "failed"
}
