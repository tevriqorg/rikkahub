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
import java.time.Instant
import kotlinx.serialization.json.JsonArray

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
    val manualTags: List<String> = server.manualTagNames,
    val pendingTags: P14R4TagUpdate? = null,
    val tagGuardUnavailable: Boolean = false,
    val deferredServer: P14R4Entry? = null,
    val dueAt: String? = server.dueAt,
) {
    val tagsDirty: Boolean get() = manualTags != server.manualTagNames
    val effectiveTags: List<P14R4Tag> get() =
        server.tags.filter { it.source == "ai" && it.name !in manualTags } + manualTags.map { P14R4Tag(it, "manual") }
    val dirty: Boolean get() = entryDirty || tagsDirty
    val entryDirty: Boolean get() = draftTitle != server.title || draftBody != server.body ||
        completed != server.completed || pinned != server.pinned || archived != server.archived ||
        trashed != server.trashed || subtasks != server.subtasks || dueAt != server.dueAt
}

@Serializable
private data class P14R4EntryDisk(
    val rows: List<P14R4LocalEntry> = emptyList(),
    val cursor: Long = 0,
    val directoryLoaded: Boolean = false,
)

/** One atomic file per paired endpoint/provider. No token or other credentials are stored. */
internal class P14R4EntryStore(private val read: () -> String?, private val write: (String) -> Unit) {
    private val json = Json { ignoreUnknownKeys = true }
    private fun load(): P14R4EntryDisk = read()?.let { raw ->
        // Upgrade pre-replay files without dropping offline drafts or pending operation IDs.
        if (json.parseToJsonElement(raw) is JsonArray) P14R4EntryDisk(rows = json.decodeFromString(raw))
        else json.decodeFromString(raw)
    } ?: P14R4EntryDisk()
    fun entries(): List<P14R4LocalEntry> = synchronized(diskLock) { load().rows }
    fun replayCursor(): Long = synchronized(diskLock) { load().cursor }
    fun needsDirectory(): Boolean = synchronized(diskLock) { !load().directoryLoaded }
    fun markDirectoryLoaded() = synchronized(diskLock) {
        val current = load()
        if (!current.directoryLoaded) write(json.encodeToString(current.copy(directoryLoaded = true)))
    }
    fun hasRetryableDelivery(): Boolean = entries().any {
        !it.conflict && (it.entryDirty || it.pending != null ||
            (!it.tagGuardUnavailable && (it.tagsDirty || it.pendingTags != null)))
    }
    private fun change(block: (List<P14R4LocalEntry>) -> List<P14R4LocalEntry>) = synchronized(diskLock) {
        val current = load()
        write(json.encodeToString(current.copy(rows = block(current.rows))))
    }
    private fun canReplace(current: P14R4LocalEntry): Boolean =
        !current.dirty && current.pending == null && current.pendingTags == null && !current.conflict

    private fun older(first: String, second: String): Boolean =
        runCatching { Instant.parse(first).isBefore(Instant.parse(second)) }.getOrDefault(false)

    private fun merge(rows: List<P14R4LocalEntry>, entry: P14R4Entry): List<P14R4LocalEntry> {
        val old = rows.find { it.server.id == entry.id }
        if (old != null) {
            if (older(entry.updatedAt, old.server.updatedAt)) return rows
            if (!canReplace(old)) {
                // Replay may advance while a request is awaiting its ACK. Preserve the
                // newer remote data, without rebasing or consuming the local draft version.
                val known = old.deferredServer ?: old.server
                return if (older(known.updatedAt, entry.updatedAt)) rows.map {
                    if (it.server.id == entry.id) it.copy(deferredServer = entry) else it
                } else rows
            }
        }
        return rows.filterNot { it.server.id == entry.id } + P14R4LocalEntry(entry)
    }
    fun ingest(entry: P14R4Entry) = change { rows -> merge(rows, entry) }

    /** Publish rows and cursor together; stale concurrent replay attempts must retry from disk. */
    fun applyReplay(after: Long, through: Long, updates: List<P14R4ReplayChange>): Boolean = synchronized(diskLock) {
        require(through >= after)
        val current = load()
        if (current.cursor != after) return@synchronized false
        if (after == through) return@synchronized true
        var rows = current.rows
        for (update in updates) {
            val entry = update.entry
            rows = if (entry != null) merge(rows, entry) else rows.mapNotNull { row ->
                if (row.server.id != update.id || older(update.occurredAt, (row.deferredServer ?: row.server).updatedAt)) row
                else if (canReplace(row)) null
                else row.copy(conflict = true)
            }
        }
        write(json.encodeToString(current.copy(rows = rows, cursor = through)))
        true
    }
    fun edit(id: String, title: String, body: String) = change { rows ->
        rows.map { if (it.server.id == id) it.copy(draftTitle = title, draftBody = body) else it }
    }
    fun update(id: String, transform: (P14R4LocalEntry) -> P14R4LocalEntry) = change { rows ->
        rows.map { if (it.server.id == id && !it.conflict) transform(it).also { changed ->
            require(!it.trashed || changed.dueAt == it.dueAt) { "Restore this Entry before editing its due date" }
            changed.dueAt?.let { due -> java.time.OffsetDateTime.parse(due) }
        } else it }
    }
    /** A picker may return after navigation or a network conflict; retain its local draft. */
    fun editDueDate(id: String, dueAt: String?) = change { rows ->
        dueAt?.let { java.time.OffsetDateTime.parse(it) }
        rows.map { row ->
            if (row.server.id != id) row else {
                require(!row.trashed) { "Restore this Entry before editing its due date" }
                row.copy(dueAt = dueAt)
            }
        }
    }
    /** Pending payload is written before I/O and stays immutable until acknowledged. */
    suspend fun flush(send: suspend (String, P14R4EntryPatch) -> P14R4Entry) = networkLock.withLock {
        for (id in entries().filter { !it.conflict && it.pendingTags == null && (it.entryDirty || it.pending != null) }.map { it.server.id }) {
            change { rows -> rows.map {
                if (it.server.id == id && it.pending == null && it.pendingTags == null && !it.conflict && it.entryDirty)
                    it.copy(pending = P14R4EntryPatch(
                        UUID.randomUUID().toString(), it.server.updatedAt, it.draftTitle, it.draftBody,
                        completed = it.completed.takeIf { value -> value != it.server.completed },
                        pinned = it.pinned.takeIf { value -> value != it.server.pinned },
                        archived = it.archived.takeIf { value -> value != it.server.archived },
                        trashed = it.trashed.takeIf { value -> value != it.server.trashed },
                        subtasks = it.subtasks.takeIf { value -> value != it.server.subtasks },
                        dueAt = it.dueAt.takeIf { value -> value != it.server.dueAt },
                        clearDueAt = it.dueAt == null && it.server.dueAt != null,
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
                        dueAt = acknowledge(current.dueAt, if (request.clearDueAt) null else request.dueAt ?: item.server.dueAt, response.dueAt),
                        manualTags = acknowledge(current.manualTags, item.server.manualTagNames, response.manualTagNames),
                    ).let(::settleDeferred)
                } }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: P14R4HttpFailure) {
                if (failure.status == 409) change { rows -> rows.map { if (it.server.id == id) it.copy(conflict = true) else it } }
                else throw failure
            }
        }
    }
    /** Tag commands have their own fail-closed endpoint and share the Entry write lock. */
    suspend fun flushTags(send: suspend (String, P14R4TagUpdate) -> P14R4Entry) = networkLock.withLock {
        val candidates = entries().filter {
            !it.conflict && !it.tagGuardUnavailable && it.pending == null && (it.tagsDirty || it.pendingTags != null)
        }.map { it.server.id }
        for (id in candidates) {
            update(id) { row ->
                if (row.pendingTags == null && row.pending == null && row.tagsDirty && !row.tagGuardUnavailable) {
                    row.copy(pendingTags = P14R4TagUpdate(UUID.randomUUID().toString(), row.server.updatedAt, row.manualTags))
                } else row
            }
            val item = entries().firstOrNull { it.server.id == id } ?: continue
            val request = item.pendingTags ?: continue
            try {
                val response = send(id, request)
                require(response.id == id) { "Unexpected Entry identity" }
                change { rows -> rows.map { current ->
                    if (current.server.id != id) current else current.copy(
                        server = response,
                        pendingTags = null,
                        tagGuardUnavailable = false,
                        manualTags = acknowledge(current.manualTags, request.tags, response.manualTagNames),
                        draftTitle = acknowledge(current.draftTitle, item.server.title, response.title),
                        draftBody = acknowledge(current.draftBody, item.server.body, response.body),
                        completed = acknowledge(current.completed, item.server.completed, response.completed),
                        pinned = acknowledge(current.pinned, item.server.pinned, response.pinned),
                        archived = acknowledge(current.archived, item.server.archived, response.archived),
                        trashed = acknowledge(current.trashed, item.server.trashed, response.trashed),
                        subtasks = acknowledge(current.subtasks, item.server.subtasks, response.subtasks),
                        dueAt = acknowledge(current.dueAt, item.server.dueAt, response.dueAt),
                    ).let(::settleDeferred)
                } }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: P14R4HttpFailure) {
                when (failure.status) {
                    409 -> update(id) { it.copy(conflict = true) }
                    // A failed method was not accepted; park the draft, allowing other edits to sync.
                    405, 501 -> update(id) { it.copy(pendingTags = null, tagGuardUnavailable = true) }
                    else -> throw failure
                }
            }
        }
    }

    private fun settleDeferred(row: P14R4LocalEntry): P14R4LocalEntry {
        val deferred = row.deferredServer ?: return row
        if (!older(row.server.updatedAt, deferred.updatedAt)) return row.copy(deferredServer = null)
        return if (canReplace(row)) P14R4LocalEntry(deferred) else row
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
