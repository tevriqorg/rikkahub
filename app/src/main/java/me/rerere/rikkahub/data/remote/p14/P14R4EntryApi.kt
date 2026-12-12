package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

@Serializable
internal data class P14R4Tag(val name: String, val source: String)
@Serializable
internal data class P14R4Entry(
    @SerialName("entry_id") val id: String,
    val title: String,
    @SerialName("body_text") val body: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("conversation_id") val conversationId: String? = null,
    val tags: List<P14R4Tag> = emptyList(),
)
@Serializable
internal data class P14R4EntryPage(val items: List<P14R4Entry>, @SerialName("has_more") val hasMore: Boolean)
@Serializable
internal data class P14R4EntryPatch(
    @SerialName("client_operation_id") val operationId: String,
    @SerialName("expected_updated_at") val expectedUpdatedAt: String,
    val title: String,
    @SerialName("body_text") val body: String,
) {
    init { require(operationId.isNotBlank() && expectedUpdatedAt.isNotBlank()) }
}
internal class P14R4HttpFailure(val status: Int) : IOException("P14 request failed: HTTP $status")

/** Device-only transport; timestamps stay opaque, with their original precision. */
internal class P14R4EntryApi(http: OkHttpClient, baseUrl: String, private val deviceToken: String) {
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
    suspend fun listEntries(offset: Int = 0): P14R4EntryPage = json.decodeFromString(call(
        route().addQueryParameter("offset", offset.toString()).addQueryParameter("limit", "100").build().toString()))
    suspend fun entry(id: String): P14R4Entry = json.decodeFromString(call(route(id).build().toString()))
    suspend fun patch(id: String, patch: P14R4EntryPatch): P14R4Entry = json.decodeFromString(
        call(route(id).build().toString(), json.encodeToString(patch)))
    private suspend fun call(url: String, payload: String? = null, method: String = "PATCH"): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $deviceToken")
            .header("Accept", "application/json").apply {
                if (payload != null) method(method, payload.toRequestBody("application/json".toMediaType()))
            }.build()
        client.newCall(request).execute().use {
            if (!it.isSuccessful) throw P14R4HttpFailure(it.code)
            it.body.string()
        }
    }
}
