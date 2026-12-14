package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** FIFO IO owned by the process, so leaving/disposal never cancels a queued durable write. */
internal class P14R4EditWriter(scope: CoroutineScope = processScope) {
    private data class Write(val block: suspend () -> Unit, val completion: CompletableDeferred<Unit>)
    private val queue = Channel<Write>(Channel.UNLIMITED)
    private var tail: Deferred<Unit>? = null
    init {
        scope.launch {
            for (work in queue) {
                try { work.block(); work.completion.complete(Unit) }
                catch (error: Exception) { work.completion.completeExceptionally(error) }
            }
        }
    }
    fun submit(block: suspend () -> Unit): Deferred<Unit> = CompletableDeferred<Unit>().also {
        check(queue.trySend(Write(block, it)).isSuccess)
        tail = it
    }
    suspend fun awaitPersisted() { tail?.await() }
    companion object {
        private val writers = mutableMapOf<String, P14R4EditWriter>()
        fun forConnection(connection: P14RuntimeConnection): P14R4EditWriter = synchronized(writers) {
            writers.getOrPut(connection.baseUrl + "\n" + connection.providerId) { P14R4EditWriter() }
        }
        private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
