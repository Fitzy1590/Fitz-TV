package com.fitztv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** [runCatching] for suspend calls: a cancelled coroutine stops here instead of carrying on with a failed result. */
inline fun <T> runSuspendCatching(block: () -> T): Result<T> =
    try { Result.success(block()) } catch (e: CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }

/**
 * Small cache writes made while a game is playing: off the caller's (main) thread, one at a time and in order.
 * Not tied to a screen, so the last write still lands after the player closes.
 */
internal object DiskWrites {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    fun post(write: () -> Unit) { scope.launch { runCatching(write) } }
}
