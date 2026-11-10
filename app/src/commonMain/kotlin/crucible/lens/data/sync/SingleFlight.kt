package crucible.lens.data.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class SingleFlight<K, V> {
    private val mutex = Mutex()
    private val requests = mutableMapOf<K, CompletableDeferred<V>>()

    suspend fun run(key: K, block: suspend () -> V): V {
        while (true) {
            var leader = false
            val request = mutex.withLock {
                requests[key] ?: CompletableDeferred<V>().also {
                    requests[key] = it
                    leader = true
                }
            }
            if (!leader) {
                try {
                    return request.await()
                } catch (_: LeaderCancelledException) {
                    continue
                }
            }

            try {
                val result = block()
                removeRequest(key, request)
                request.complete(result)
                return result
            } catch (error: CancellationException) {
                removeRequest(key, request)
                request.completeExceptionally(LeaderCancelledException())
                throw error
            } catch (error: Throwable) {
                removeRequest(key, request)
                request.completeExceptionally(error)
                throw error
            }
        }
    }

    private suspend fun removeRequest(key: K, request: CompletableDeferred<V>) {
        withContext(NonCancellable) {
            mutex.withLock {
                if (requests[key] === request) requests.remove(key)
            }
        }
    }
}

private class LeaderCancelledException : Exception()
