package com.morphix.data.youtube

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * Shares one in-flight [loader] per key. Two screens or a workflow asking for the same video while
 * the first request is still running get the same result instead of a second extraction. The load
 * lives in [scope], not in any caller, so a caller that is cancelled does not cancel the result for
 * the others; when it finishes (or fails) the key is removed and the next request loads again.
 */
internal class InFlightCoalescer<K, V>(private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
    private val inFlight = ConcurrentHashMap<K, Deferred<V>>()

    suspend fun run(key: K, loader: suspend () -> V): V {
        val deferred = inFlight.computeIfAbsent(key) { k ->
            scope.async(start = CoroutineStart.LAZY) { loader() }.also { started ->
                started.invokeOnCompletion { inFlight.remove(k, started) }
            }
        }
        deferred.start()
        return deferred.await()
    }
}
