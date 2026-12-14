package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

@Serializable
internal data class P14R4Tag(val name: String, val source: String)
@Serializable
internal data class P14R4Subtask(
    @SerialName("subtask_id") val id: String,
    val text: String,
    val done: Boolean = false,
    val order: Int = 0,
)

@Serializable
internal data class P14R4Entry(
    @SerialName("entry_id") val id: String,
    val title: String,
    @SerialName("body_text") val body: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("conversation_id") val conversationId: String? = null,
    val tags: List<P14R4Tag> = emptyList(),
    val attachments: List<P14R4Attachment> = emptyList(),
    val completed: Boolean = false,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val trashed: Boolean = false,
    val subtasks: List<P14R4Subtask> = emptyList(),
    @SerialName("due_at") val dueAt: String? = null,
)
@Serializable
internal data class P14R4Attachment(
    @SerialName("attachment_id") val id: String,
    val kind: String,
    @SerialName("mime_type") val mimeType: String,
    @SerialName("file_name") val fileName: String,
    @SerialName("byte_size") val byteSize: Long,
    @SerialName("duration_ms") val durationMs: Long? = null,
)
@Serializable
internal data class P14R4EntryPage(val items: List<P14R4Entry>, @SerialName("has_more") val hasMore: Boolean)
@Serializable
internal data class P14R4EntryPatch(
    @SerialName("client_operation_id") val operationId: String,
    @SerialName("expected_updated_at") val expectedUpdatedAt: String,
    val title: String,
    @SerialName("body_text") val body: String,
    val completed: Boolean? = null,
    val pinned: Boolean? = null,
    val archived: Boolean? = null,
    val trashed: Boolean? = null,
    val subtasks: List<P14R4Subtask>? = null,
    @SerialName("due_at") val dueAt: String? = null,
    @SerialName("clear_due_at") val clearDueAt: Boolean = false,
) {
    init {
        require(operationId.isNotBlank() && expectedUpdatedAt.isNotBlank())
        require(!clearDueAt || dueAt == null)
        dueAt?.let { java.time.OffsetDateTime.parse(it) }
    }
}
@Serializable
internal data class P14R4TagUpdate(
    @SerialName("client_operation_id") val operationId: String,
    @SerialName("expected_updated_at") val expectedUpdatedAt: String,
    val tags: List<String>,
)

internal fun p14R4ManualTags(input: String): List<String> = input.lineSequence()
    .map { it.trim().trimStart('#').trim() }
    .filter { it.isNotBlank() }
    .distinct()
    .toList().also { tags ->
        require(tags.size <= 32 && tags.all { it.codePointCount(0, it.length) <= 64 })
    }.sorted()

internal val P14R4Entry.manualTagNames: List<String>
    get() = tags.filter { it.source == "manual" }.map { it.name }.distinct().sorted()

internal class P14R4HttpFailure(val status: Int) : IOException("P14 request failed: HTTP $status")

/** Device-only transport; timestamps stay opaque, with their original precision. */
internal class P14R4EntryApi(http: OkHttpClient, baseUrl: String, private val deviceToken: String) : P14R4MediaTransport {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val root = baseUrl.trimEnd('/').toHttpUrl().also {
        require(it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null)
        require(it.isHttps || it.host in setOf("localhost", "127.0.0.1", "::1"))
    }
    private fun route(id: String? = null) = root.newBuilder().apply {
        if (root.pathSegments.lastOrNull() != "v1") addPathSegment("v1")
        addPathSegment("entries")
        id?.let { require(it.isNotBlank() && it != "." && it != ".."); addPathSegment(it) }
    }
    @Serializable
    private data class ConversationRequest(@SerialName("client_operation_id") val operationId: String, @SerialName("entry_id") val entryId: String)
    @Serializable
    private data class ConversationResponse(@SerialName("conversation_id") val id: String)
    suspend fun bindConversation(entryId: String, operationId: String): String {
        val url = root.newBuilder().apply {
            if (root.pathSegments.lastOrNull() != "v1") addPathSegment("v1")
            addPathSegment("conversations")
        }.build()
        return json.decodeFromString<ConversationResponse>(call(url.toString(), json.encodeToString(ConversationRequest(operationId, entryId)), "POST")).id
    }
    /** Authenticated R4-only directory shape, not an arbitrary successful HTTP response. */
    suspend fun probe() {
        val raw = call(route().addQueryParameter("offset", "0").addQueryParameter("limit", "1").build().toString())
        val page = json.parseToJsonElement(raw).jsonObject
        require(page["total"]?.jsonPrimitive?.intOrNull != null)
        require(page["offset"]?.jsonPrimitive?.intOrNull == 0)
        require(page["limit"]?.jsonPrimitive?.intOrNull == 1)
        require(page["has_more"]?.jsonPrimitive?.booleanOrNull != null)
        val items = page["items"] as? JsonArray ?: throw IllegalArgumentException("Missing R4 directory")
        items.forEach { rawEntry ->
            val entry = rawEntry.jsonObject
            require(listOf("entry_id", "title", "body_text", "updated_at", "completed", "pinned", "archived", "trashed", "tags", "subtasks", "attachments").all { it in entry })
            json.decodeFromJsonElement<P14R4Entry>(rawEntry)
        }
    }
    suspend fun listEntries(offset: Int = 0, allStates: Boolean = false): P14R4EntryPage = json.decodeFromString(call(
        route().addQueryParameter("offset", offset.toString()).addQueryParameter("limit", "100")
            .apply { if (allStates) addQueryParameter("scope", "all") }.build().toString()))
    suspend fun replay(after: Long): P14R4ReplayPage = json.decodeFromString(call(
        mediaRoute("sync", "events").addQueryParameter("after", after.toString())
            .addQueryParameter("limit", "100").build().toString(),
    ))
    /** Live frames wake the authenticated HTTP replay; they never write a cursor. */
    fun liveWakeups(after: Long) = callbackFlow {
        val url = mediaRoute("sync", "ws").addQueryParameter("after", after.toString()).build()
        val socket = client.newWebSocket(
            Request.Builder().url(url).header("Authorization", "Bearer $deviceToken").build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val type = runCatching { json.parseToJsonElement(text).jsonObject["type"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                    if (type == "events" || type == "replay" || type == "ready") trySend(Unit)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    close()
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { close() }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { close(t) }
            },
        )
        awaitClose { socket.cancel() }
    }
    suspend fun conversationDirectory(folder: String, cursor: String? = null): P14R4ConversationPage {
        require(folder == "entry" || folder == "free")
        return json.decodeFromString<P14R4ConversationPage>(call(
            mediaRoute("conversations").addQueryParameter("folder", folder)
                .addQueryParameter("pagination", "cursor")
                .apply { cursor?.let { addQueryParameter("cursor", it) } }
                .addQueryParameter("limit", P14R4ConversationDirectory.DIRECTORY_LIMIT.toString()).build().toString(),
        ))
    }

    suspend fun conversationHistory(id: String, offset: Int): P14R4HistoryPage = json.decodeFromString(call(
        mediaRoute("conversations", id, "messages").addQueryParameter("offset", offset.toString())
            .addQueryParameter("limit", "50").addQueryParameter("order", "desc").build().toString(),
    ))

    suspend fun entry(id: String): P14R4Entry = json.decodeFromString(call(route(id).build().toString()))
    suspend fun patch(id: String, patch: P14R4EntryPatch): P14R4Entry = json.decodeFromString(
        call(route(id).build().toString(), json.encodeToString(patch)))
    // This method is intentionally not retried with PUT. Older servers may ignore the guard there.
    suspend fun patchTags(id: String, update: P14R4TagUpdate): P14R4Entry = json.decodeFromString(
        call(route(id).addPathSegment("tags").build().toString(), json.encodeToString(update), "PATCH"),
    )
    private fun mediaRoute(vararg segments: String) = root.newBuilder().apply {
        if (root.pathSegments.lastOrNull() != "v1") addPathSegment("v1")
        segments.forEach { require(it.isNotBlank() && it != "." && it != ".."); addPathSegment(it) }
    }
    override suspend fun create(command: P14R4CreateEntry): P14R4Entry = json.decodeFromString(call(
        mediaRoute("corpus", "entries").build().toString(), buildJsonObject {
            put("client_operation_id", command.operationId); put("entry_id", command.id)
            put("title", command.title); put("body_text", command.body); put("auto_tag", true)
        }.toString(), "POST"))
    override suspend fun bind(item: P14R4MediaItem): P14R4Entry = json.decodeFromString(call(
        mediaRoute("entries", requireNotNull(item.entryId), "attachments", item.id).build().toString(),
        buildJsonObject { put("client_operation_id", p14MediaOperation("bind", item.id)) }.toString(), "POST"))
    override suspend fun detach(item: P14R4MediaItem): P14R4Entry = json.decodeFromString(rawCall(
        mediaRoute("entries", requireNotNull(item.entryId), "attachments", item.id).addQueryParameter("client_operation_id", p14MediaOperation("detach", item.id)).build().toString(), "DELETE", null))
    override suspend fun upload(item: P14R4MediaItem) = withContext(Dispatchers.IO) {
        val file = java.io.File(java.net.URI(requireNotNull(item.locator)))
        require(file.isFile && file.length() == item.bytes)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val buffer = ByteArray(1024 * 1024); while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) } }
        require(digest.digest().joinToString("") { "%02x".format(it) } == item.sha256) { "Local attachment changed" }
        val metadata = json.parseToJsonElement(call(mediaRoute("attachments").build().toString(), buildJsonObject {
            put("attachment_id", item.id); put("kind", item.kind); put("mime_type", item.mime)
            put("file_name", item.name); put("byte_size", item.bytes); put("sha256", item.sha256)
            item.durationMs?.let { put("duration_ms", it) }
        }.toString(), "POST")).jsonObject
        require(metadata["attachment_id"]?.jsonPrimitive?.content == item.id)
        var offset = metadata["received_bytes"]!!.jsonPrimitive.long
        require(offset in 0..item.bytes)
        while (offset < item.bytes) {
            val old = offset
            val response = try {
                rawCall(mediaRoute("attachments", item.id, "content").addQueryParameter("offset", offset.toString()).build().toString(), "PUT",
                    P14R4FileSliceRequestBody(file, offset, minOf(1024 * 1024L, item.bytes - offset)))
            } catch (failure: P14R4HttpFailure) {
                if (failure.status != 409) throw failure
                rawCall(mediaRoute("attachments", item.id).build().toString(), "GET", null)
            }
            offset = json.parseToJsonElement(response).jsonObject["received_bytes"]!!.jsonPrimitive.long
            require(offset > old && offset <= item.bytes) { "Upload did not advance" }
        }
    }
    suspend fun download(id: String, destination: java.io.File): java.io.File = withContext(Dispatchers.IO) {
        val temporary = java.io.File(destination.path + ".part")
        val request = Request.Builder().url(mediaRoute("attachments", id, "content").build()).header("Authorization", "Bearer $deviceToken").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw P14R4HttpFailure(response.code)
            temporary.outputStream().use { output -> response.body.byteStream().use { it.copyTo(output) } }
        }
        check(temporary.renameTo(destination))
        destination
    }
    private suspend fun call(url: String, payload: String? = null, method: String = "PATCH"): String =
        rawCall(url, if (payload == null) "GET" else method, payload?.toRequestBody("application/json".toMediaType()))
    private suspend fun rawCall(url: String, method: String, body: okhttp3.RequestBody?): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $deviceToken")
            .header("Accept", "application/json").method(method, body).build()
        client.newCall(request).execute().use {
            if (!it.isSuccessful) throw P14R4HttpFailure(it.code)
            it.body.string()
        }
    }
}
