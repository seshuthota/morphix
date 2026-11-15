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
    ) : QueryState

    @Serializable
    @SerialName("failed")
    data class Failed(val error: SourceError) : QueryState
}

/** One page returned by [MorphixCore.loadMore]. */
@Serializable
data class Page(
    val rows: List<Row>,
    val cursor: String? = null,
)

/** The outcome of an action. Rejections are values, never exceptions crossing the contract. */
@Serializable
@kotlinx.serialization.json.JsonClassDiscriminator("type")
sealed interface ActionResult {
    @Serializable
    @SerialName("ok")
    data object Ok : ActionResult

    @Serializable
    @SerialName("rejected")
    data class Rejected(
        val code: String,
        val message: String,
    ) : ActionResult
}

/**
 * Thrown by [MorphixCore.loadMore] when an opaque cursor has expired or was produced for another
 * query. The plan asks for `Failed(Expired)`; [Page] has no failure variant, so the exception is the
 * smallest faithful representation. `observe` never needs it.
 */
class CursorExpiredException(message: String = "This cursor has expired") : Exception(message)

/** Rejection codes used by the kernel. Kept here so callers and later agent prompts agree. */
object RejectCodes {
    const val NOT_FOUND = "not_found"
    const val INVALID_ARGUMENT = "invalid_argument"
    const val NOT_FOREGROUND = "not_foreground"
    const val FAILED = "failed"
    const val EXPIRED = "expired"
}
