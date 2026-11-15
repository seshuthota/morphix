package com.morphix.core.model

/**
 * A lazily paginated result. [nextPage] is only called when [hasMore] is true.
 *
 * Implementations are stateful and live in the data layer. Screens keep the current page in their
 * ViewModel, never in UI props.
 */
interface PagedResult<out T> {
    val items: List<T>
    val hasMore: Boolean

    suspend fun nextPage(): PagedResult<T>
}

/** In-memory implementation used by tests and by sources that return one page. */
class SimplePagedResult<T>(
    override val items: List<T>,
    private val next: (suspend () -> PagedResult<T>)? = null,
) : PagedResult<T> {
    override val hasMore: Boolean get() = next != null

    override suspend fun nextPage(): PagedResult<T> =
        next?.invoke() ?: throw NoSuchElementException("No more pages")
}

fun <T> List<T>.asSinglePage(): PagedResult<T> = SimplePagedResult(this)

fun <T> emptyPage(): PagedResult<T> = SimplePagedResult(emptyList())
