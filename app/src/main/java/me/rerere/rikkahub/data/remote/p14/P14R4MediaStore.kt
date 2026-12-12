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
internal data class P14R4CreateEntry(val id: String, val operationId: String, val title: String, val body: String, val conflict: Boolean = false)
@Serializable
internal data class P14R4MediaItem(
    val id: String = UUID.randomUUID().toString(),
    val entryId: String? = null,
    val draftId: String? = null,
    val locator: String? = null,
    val kind: String,
    val mime: String,
    val name: String,
    val bytes: Long,
    val sha256: String? = null,
    val durationMs: Long? = null,
    val wanted: Boolean = true,
    val phase: String = "PENDING",
)
@Serializable
internal data class P14R4MediaState(
    val draftId: String = UUID.randomUUID().toString(),
    val draftText: String = "",
    val creates: List<P14R4CreateEntry> = emptyList(),
    val items: List<P14R4MediaItem> = emptyList(),
)
internal interface P14R4MediaTransport {
    suspend fun create(command: P14R4CreateEntry): P14R4Entry
    suspend fun upload(item: P14R4MediaItem)
    suspend fun bind(item: P14R4MediaItem): P14R4Entry
    suspend fun detach(item: P14R4MediaItem): P14R4Entry
}

/** Stable identities and immutable create commands are persisted before any network work. */
internal class P14R4MediaStore(private val read: () -> String?, private val write: (String) -> Unit) {
    private val json = Json { ignoreUnknownKeys = true }
    fun state(): P14R4MediaState = synchronized(diskLock) {
        read()?.let { json.decodeFromString(it) } ?: P14R4MediaState().also { write(json.encodeToString(it)) }
    }
    private fun change(block: (P14R4MediaState) -> P14R4MediaState) = synchronized(diskLock) { write(json.encodeToString(block(state()))) }
    fun text(value: String) = change { it.copy(draftText = value) }
    fun add(item: P14R4MediaItem) = change { state ->
        require(item.kind in setOf("IMAGE", "SCAN", "FILE", "VOICE"))
        require(item.locator != null && item.bytes > 0 && item.sha256 != null)
        if (item.kind == "VOICE") require(item.mime == "audio/mp4" && item.name.endsWith(".m4a") && item.durationMs != null)
        val owner = item.draftId ?: state.draftId
        val destination = item.entryId ?: if (owner != state.draftId) "entry-$owner" else null
        state.copy(items = state.items + item.copy(entryId = destination, draftId = if (destination == null) owner else null))
    }
    fun remove(id: String) = change { it.copy(items = it.items.map { row -> if (row.id == id) row.copy(wanted = false) else row }) }
    fun removeRemote(entryId: String, attachment: P14R4Attachment) = change { state ->
        if (state.items.any { it.id == attachment.id }) state.copy(items = state.items.map { if (it.id == attachment.id) it.copy(wanted = false) else it })
        else state.copy(items = state.items + P14R4MediaItem(attachment.id, entryId = entryId, kind = attachment.kind.uppercase(), mime = attachment.mimeType, name = attachment.fileName, bytes = attachment.byteSize, wanted = false, phase = "BOUND"))
    }
    fun accept(): String {
        var accepted = ""
        change { state ->
            require(state.draftText.length <= 200_000) { "记录内容不能超过 200000 字符" }
            require(state.draftText.isNotBlank() || state.items.any { it.draftId == state.draftId && it.wanted })
            val id = "entry-${state.draftId}"; accepted = id
            val command = P14R4CreateEntry(id, "capture-${state.draftId}", state.draftText.lineSequence().firstOrNull { it.isNotBlank() }?.take(240) ?: "附件记录", state.draftText)
            state.copy(draftId = UUID.randomUUID().toString(), draftText = "", creates = state.creates + command,
                items = state.items.map { if (it.draftId == state.draftId && it.wanted) it.copy(entryId = id, draftId = null) else it })
        }
        return accepted
    }
    fun pending(): Boolean = state().let { s -> s.creates.any { !it.conflict } || s.items.any { it.phase !in setOf("REMOVED", "CONFLICT") && ((it.entryId != null && it.wanted && it.phase != "BOUND") || !it.wanted) } }
    private fun phase(id: String, value: String) = change { it.copy(items = it.items.map { row -> if (row.id == id) row.copy(phase = value) else row }) }
    suspend fun flush(api: P14R4MediaTransport, accepted: (P14R4Entry) -> Unit) = networkLock.withLock {
        for (command in state().creates.filterNot { it.conflict }) {
            try {
                val entry = api.create(command)
                require(entry.id == command.id && entry.conversationId == null)
                accepted(entry)
                change { it.copy(creates = it.creates.filterNot { row -> row.id == command.id }) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: P14R4HttpFailure) {
                if (error.status != 409) throw error
                change { it.copy(creates = it.creates.map { row -> if (row.id == command.id) row.copy(conflict = true) else row }) }
            }
        }
        for (snapshot in state().items) {
            var item = state().items.first { it.id == snapshot.id }
            if (item.phase in setOf("REMOVED", "CONFLICT")) continue
            if (state().creates.any { it.id == item.entryId }) continue
            try {
                if (!item.wanted) {
                    if (item.phase == "BOUND") accepted(api.detach(item))
                    phase(item.id, "REMOVED")
                } else if (item.entryId != null && item.phase != "BOUND") {
                    api.upload(item)
                    item = state().items.first { it.id == item.id }
                    if (!item.wanted) { phase(item.id, "REMOVED"); continue }
                    accepted(api.bind(item))
                    phase(item.id, "BOUND")
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: P14R4HttpFailure) { if (error.status == 409) phase(item.id, "CONFLICT") else throw error }
        }
    }
    companion object {
        private val diskLock = Any()
        private val networkLock = Mutex()
        fun key(connection: P14RuntimeConnection) = MessageDigest.getInstance("SHA-256").digest((connection.baseUrl + "\n" + connection.providerId).toByteArray()).joinToString("") { "%02x".format(it) }
        fun open(context: Context, connection: P14RuntimeConnection): P14R4MediaStore {
            val file = AtomicFile(File(context.filesDir, "p14_r4_media_${key(connection)}.json"))
            return P14R4MediaStore(
                { if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) file.openRead().use { it.reader().readText() } else null },
                { text -> val stream = file.startWrite(); try { stream.write(text.toByteArray(Charsets.UTF_8)); file.finishWrite(stream) } catch (error: Throwable) { file.failWrite(stream); throw error } },
            )
        }
    }
}

internal fun p14MediaOperation(scope: String, id: String): String =
    "$scope-${UUID.nameUUIDFromBytes((scope + ":" + id).toByteArray(Charsets.UTF_8))}"
