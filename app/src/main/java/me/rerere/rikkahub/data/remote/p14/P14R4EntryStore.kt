package me.rerere.rikkahub.data.remote.p14

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@Serializable
internal data class P14R4LocalEntry(
    val server: P14R4Entry,
    val draftTitle: String = server.title,
    val draftBody: String = server.body,
    val pending: P14R4EntryPatch? = null,
    val conflict: Boolean = false,
    val completed: Boolean = server.completed,
    val pinned: Boolean = server.pinned,
    val archived: Boolean = server.archived,
    val trashed: Boolean = server.trashed,
    val subtasks: List<P14R4Subtask> = server.subtasks,
) {
    val dirty: Boolean get() = draftTitle != server.title || draftBody != server.body ||
        completed != server.completed || pinned != server.pinned || archived != server.archived ||
        trashed != server.trashed || subtasks != server.subtasks
}

/** One atomic file per paired endpoint/provider. No token or other credentials are stored. */
internal class P14R4EntryStore(private val read: () -> String?, private val write: (String) -> Unit) {
    private val json = Json { ignoreUnknownKeys = true }
    private fun load(): List<P14R4LocalEntry> = read()?.let { json.decodeFromString(it) } ?: emptyList()
    fun entries(): List<P14R4LocalEntry> = synchronized(diskLock) { load() }
    fun hasRetryableDelivery(): Boolean = entries().any { !it.conflict && (it.dirty || it.pending != null) }
    private fun change(block: (List<P14R4LocalEntry>) -> List<P14R4LocalEntry>) = synchronized(diskLock) {
        write(json.encodeToString(block(load())))
    }
    fun ingest(entry: P14R4Entry) = change { rows ->
        val old = rows.find { it.server.id == entry.id }
        val next = if (old == null || (!old.dirty && old.pending == null && !old.conflict)) P14R4LocalEntry(entry)
            else old // A refresh must never consume the edit's original optimistic-lock timestamp.
        rows.filterNot { it.server.id == entry.id } + next
    }
    fun edit(id: String, title: String, body: String) = change { rows ->
        rows.map { if (it.server.id == id) it.copy(draftTitle = title, draftBody = body) else it }
    }
    fun update(id: String, transform: (P14R4LocalEntry) -> P14R4LocalEntry) = change { rows ->
        rows.map { if (it.server.id == id && !it.conflict) transform(it) else it }
    }
    /** Pending payload is written before I/O and stays immutable until acknowledged. */
    suspend fun flush(send: suspend (String, P14R4EntryPatch) -> P14R4Entry) = networkLock.withLock {
        for (id in entries().filter { !it.conflict && (it.dirty || it.pending != null) }.map { it.server.id }) {
            change { rows -> rows.map {
                if (it.server.id == id && it.pending == null && !it.conflict && it.dirty)
                    it.copy(pending = P14R4EntryPatch(
                        UUID.randomUUID().toString(), it.server.updatedAt, it.draftTitle, it.draftBody,
                        completed = it.completed.takeIf { value -> value != it.server.completed },
                        pinned = it.pinned.takeIf { value -> value != it.server.pinned },
                        archived = it.archived.takeIf { value -> value != it.server.archived },
                        trashed = it.trashed.takeIf { value -> value != it.server.trashed },
                        subtasks = it.subtasks.takeIf { value -> value != it.server.subtasks },
                    ))
                else it
            } }
            val item = entries().first { it.server.id == id }
            val request = item.pending ?: continue
            try {
                val response = send(id, request)
                require(response.id == id) { "Unexpected Entry identity" }
                change { rows -> rows.map { current ->
                    if (current.server.id != id) current else current.copy(
                        server = response, pending = null,
                        draftTitle = if (current.draftTitle == request.title) response.title else current.draftTitle,
                        draftBody = if (current.draftBody == request.body) response.body else current.draftBody,
                        completed = acknowledge(current.completed, request.completed ?: item.server.completed, response.completed),
                        pinned = acknowledge(current.pinned, request.pinned ?: item.server.pinned, response.pinned),
                        archived = acknowledge(current.archived, request.archived ?: item.server.archived, response.archived),
                        trashed = acknowledge(current.trashed, request.trashed ?: item.server.trashed, response.trashed),
                        subtasks = acknowledge(current.subtasks, request.subtasks ?: item.server.subtasks, response.subtasks),
                    )
                } }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: P14R4HttpFailure) {
                if (failure.status == 409) change { rows -> rows.map { if (it.server.id == id) it.copy(conflict = true) else it } }
                else throw failure
            }
        }
    }
    private fun <T> acknowledge(current: T, sent: T, response: T): T = if (current == sent) response else current

    companion object {
        private val diskLock = Any()
        private val networkLock = Mutex()
        fun open(context: Context, connection: P14RuntimeConnection): P14R4EntryStore {
            val key = MessageDigest.getInstance("SHA-256").digest(
                (connection.baseUrl + "\n" + connection.providerId).toByteArray()).joinToString("") { "%02x".format(it) }
            val file = AtomicFile(File(context.filesDir, "p14_r4_entries_$key.json"))
            return P14R4EntryStore(
                read = { if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) file.openRead().use { it.reader().readText() } else null },
                write = { text ->
                    val stream = file.startWrite()
                    try { stream.write(text.toByteArray(Charsets.UTF_8)); file.finishWrite(stream) }
                    catch (error: Throwable) { file.failWrite(stream); throw error }
                },
            )
        }
    }
}
