package com.morphix.data.local.util

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Runs [block] for every element with at most [limit] calls in flight, preserving input order. */
suspend fun <T, R> List<T>.mapBounded(limit: Int, block: suspend (T) -> R): List<R> {
    require(limit > 0) { "limit must be positive" }
    if (isEmpty()) return emptyList()
    return coroutineScope {
        val permits = Semaphore(limit)
        map { item -> async { permits.withPermit { block(item) } } }.awaitAll()
    }
}
