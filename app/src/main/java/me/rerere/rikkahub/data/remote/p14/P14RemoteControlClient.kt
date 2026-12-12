package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.provider.ProviderSetting
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.uuid.Uuid

internal class P14RemoteControlClient(
    http: OkHttpClient,
) {
    private val client = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val json = Json { ignoreUnknownKeys = true }

    data class SessionBinding(
        val entryId: String,
        val conversationId: String,
    )

    data class MessageState(
        val revision: Int,
        val bodyText: String,
        val deleted: Boolean,
    )

    data class QuickActionReceipt(
        val actionId: String,
        val actionType: String,
        val syncSeq: Long,
        val deduplicated: Boolean,
    )

    data class ActivityProjection(
        val activityId: String,
        val state: String,
        val phase: String?,
        val progressPercent: Int?,
        val revision: Int,
    )

    data class ConversationState(
        val pinned: Boolean,
        val archived: Boolean,
        val revision: Int,
    )

    suspend fun resolveSession(
        provider: ProviderSetting.OpenAI,
        externalSessionId: String,
    ): SessionBinding = withContext(Dispatchers.IO) {
        val body = request(
            provider = provider,
            method = "GET",
            path = "/remote-runtime/session",
            sessionId = externalSessionId,
        )
        SessionBinding(
            entryId = body.requireString("entry_id"),
            conversationId = body.requireString("conversation_id"),
        )
    }

    suspend fun getConversationState(
        provider: ProviderSetting.OpenAI,
        conversationId: String,
    ): ConversationState = withContext(Dispatchers.IO) {
        val body = request(
            provider = provider,
            method = "GET",
            path = "/conversations/$conversationId/state",
        )
        parseConversationState(body)
    }

    suspend fun setConversationState(
        provider: ProviderSetting.OpenAI,
        conversationId: String,
        baseRevision: Int,
        pinned: Boolean? = null,
        archived: Boolean? = null,
        clientOperationId: Uuid = Uuid.random(),
    ): ConversationState = withContext(Dispatchers.IO) {
        val body = request(
            provider = provider,
            method = "POST",
            path = "/conversations/$conversationId/state",
            body = buildJsonObject {
                put("client_operation_id", clientOperationId.toString())
                put("base_revision", baseRevision)
                pinned?.let { put("pinned", it) }
                archived?.let { put("archived", it) }
            },
        )
        parseConversationState(body)
    }

    suspend fun getMessageState(
        provider: ProviderSetting.OpenAI,
        conversationId: String,
        messageId: Uuid,
    ): MessageState = getMessageState(provider, conversationId, messageId.toString())

    suspend fun getMessageState(
        provider: ProviderSetting.OpenAI,
        conversationId: String,
        messageId: String,
    ): MessageState = withContext(Dispatchers.IO) {
        val body = request(
            provider = provider,
            method = "GET",
            path = p14HistoricalMessagePath(conversationId, messageId),
        )
        MessageState(
            revision = body["revision"]?.jsonPrimitive?.intOrNull
                ?: error("P14 message state omitted revision"),
            bodyText = body["body_text"]?.jsonPrimitive?.contentOrNull ?: error("P14 message state omitted body_text"),
            deleted = body["deleted"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
                ?: error("P14 message state omitted deleted"),
        )
    }

    suspend fun editMessage(
        provider: ProviderSetting.OpenAI,
        conversationId: String,
        messageId: Uuid,
        baseRevision: Int,
        text: String,
    ): Int = editMessage(provider, conversationId, messageId.toString(), baseRevision, text)

    suspend fun editMessage(
        provider: ProviderSetting.OpenAI,
        conversationId: String,
        messageId: String,
        baseRevision: Int,
        text: String,
    ): Int = withContext(Dispatchers.IO) {
        val body = request(
            provider = provider,
            method = "POST",
            path = p14HistoricalMessagePath(conversationId, messageId, "edit"),
            body = buildJsonObject {
                put("client_operation_id", Uuid.random().toString())
                put("base_revision", baseRevision)
                put("text", text)
            },
        )
        body["revision"]?.jsonPrimitive?.intOrNull
            ?: error("P14 edit response omitted revision")
    }

    suspend fun deleteMessage(
        provider: ProviderSetting.OpenAI,
        conversationId: String,
        messageId: Uuid,
        baseRevision: Int,
    ): Int = deleteMessage(provider, conversationId, messageId.toString(), baseRevision)

    suspend fun deleteMessage(
        provider: ProviderSetting.OpenAI,
        conversationId: String,
        messageId: String,
        baseRevision: Int,
    ): Int = withContext(Dispatchers.IO) {
        val body = request(
            provider = provider,
            method = "POST",
            path = p14HistoricalMessagePath(conversationId, messageId, "delete"),
            body = buildJsonObject {
                put("client_operation_id", Uuid.random().toString())
                put("base_revision", baseRevision)
            },
        )
        body["revision"]?.jsonPrimitive?.intOrNull
            ?: error("P14 delete response omitted revision")
    }

    suspend fun createQuickAction(
        provider: ProviderSetting.OpenAI,
        conversationId: String,
        actionType: String,
        targetMessageId: Uuid? = null,
        payload: JsonObject = buildJsonObject {},
        clientOperationId: Uuid = Uuid.random(),
        actionId: Uuid = Uuid.random(),
    ): QuickActionReceipt = withContext(Dispatchers.IO) {
        val body = request(
            provider = provider,
            method = "POST",
            path = "/conversations/$conversationId/quick-actions",
            body = buildJsonObject {
                put("client_operation_id", clientOperationId.toString())
                put("action_id", actionId.toString())
                put("action_type", actionType)
                targetMessageId?.let { put("target_message_id", it.toString()) }
                put("payload", payload)
            },
        )
        QuickActionReceipt(
            actionId = body.requireString("action_id"),
            actionType = body.requireString("action_type"),
            syncSeq = body["sync_seq"]?.jsonPrimitive?.longOrNull
                ?: error("P14 quick action response omitted sync_seq"),
            deduplicated = body["deduplicated"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
                ?: false,
        )
    }

    suspend fun listActivities(
        provider: ProviderSetting.OpenAI,
        conversationId: String,
    ): List<ActivityProjection> = withContext(Dispatchers.IO) {
        requestArray(
            provider = provider,
            method = "GET",
            path = "/conversations/$conversationId/activities",
        ).map { element ->
            val body = element.jsonObject
            ActivityProjection(
                activityId = body.requireString("activity_id"),
                state = body.requireString("state"),
                phase = body["phase"]?.jsonPrimitive?.contentOrNull,
                progressPercent = body["progress_percent"]?.jsonPrimitive?.intOrNull,
                revision = body["revision"]?.jsonPrimitive?.intOrNull
                    ?: error("P14 activity omitted revision"),
            )
        }
    }

    private fun parseConversationState(body: JsonObject): ConversationState = ConversationState(
        pinned = body["pinned"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
            ?: error("P14 conversation state omitted pinned"),
        archived = body["archived"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
            ?: error("P14 conversation state omitted archived"),
        revision = body["revision"]?.jsonPrimitive?.intOrNull
            ?: error("P14 conversation state omitted revision"),
    )

    private fun request(
        provider: ProviderSetting.OpenAI,
        method: String,
        path: String,
        sessionId: String? = null,
        body: JsonObject? = null,
    ): JsonObject = requestElement(provider, method, path, sessionId, body).jsonObject

    private fun requestArray(
        provider: ProviderSetting.OpenAI,
        method: String,
        path: String,
        sessionId: String? = null,
        body: JsonObject? = null,
    ): JsonArray = requestElement(provider, method, path, sessionId, body) as? JsonArray
        ?: error("P14 response is not a JSON array")

    private fun requestElement(
        provider: ProviderSetting.OpenAI,
        method: String,
        path: String,
        sessionId: String?,
        body: JsonObject?,
    ): JsonElement {
        val builder = Request.Builder()
            .url(provider.baseUrl.trimEnd('/') + path)
            .header("Authorization", "Bearer ${provider.apiKey}")
            .header("Accept", "application/json")
        sessionId?.let { builder.header("X-Session-ID", it) }
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post(
                (body ?: buildJsonObject {}).toString()
                    .toRequestBody("application/json".toMediaType())
            )
            else -> error("Unsupported P14 control method: $method")
        }
        return client.newCall(builder.build()).execute().use { response ->
            val text = response.body.string()
            check(response.isSuccessful) {
                "P14 control request failed: HTTP ${response.code} $text"
            }
            json.parseToJsonElement(text)
        }
    }

    private fun kotlinx.serialization.json.JsonObject.requireString(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            ?: error("P14 response omitted $key")
}

/** Remote IDs are opaque path segments, never URL text, query strings, or route delimiters. */
internal fun p14HistoricalMessagePath(conversationId: String, messageId: String, operation: String? = null): String {
    require(listOf(conversationId, messageId).all {
        it.isNotBlank() && it != "." && it != ".." && '/' !in it && '\\' !in it &&
            it.none(Char::isISOControl)
    }) { "Invalid P14 message path identity" }
    require(operation == null || operation in setOf("edit", "delete"))
    return HttpUrl.Builder().scheme("https").host("p14.invalid")
        .addPathSegment("conversations").addPathSegment(conversationId)
        .addPathSegment("messages").addPathSegment(messageId)
        .apply { operation?.let { addPathSegment(it) } }.build().encodedPath
}
