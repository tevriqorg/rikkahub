package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val P14_RESUME_HEADER = "X-P14-Conversation-ID"

/** Explicit acknowledgement is mandatory: old servers silently ignore unknown headers. */
internal class P14NativeResumeApi(http: OkHttpClient, private val connection: P14RuntimeConnection) {
    private val client = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private fun baseUrl() = connection.baseUrl.trimEnd('/').toHttpUrl().also { base ->
        require(base.isHttps || base.host in setOf("localhost", "127.0.0.1", "::1"))
        require(base.username.isEmpty() && base.password.isEmpty() && base.query == null && base.fragment == null)
    }

    /** Resumed outbox writes use the same explicit conversation as generation. No legacy fallback. */
    suspend fun sendMessage(id: String, payload: String): Unit = withContext(Dispatchers.IO) {
        require(id.isNotBlank() && id != "." && id != "..")
        val url = baseUrl().newBuilder().addPathSegment("conversations").addPathSegment(id)
            .addPathSegment("messages").build()
        client.newCall(Request.Builder().url(url).header("Authorization", "Bearer ${connection.bearerToken}")
            .header(P14_RESUME_HEADER, id)
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType())).build()).execute().use { response ->
            if (!response.isSuccessful) throw P14RemoteHttpException(response.code, response.body?.string().orEmpty().take(800))
            check(response.header("X-P14-Conversation-Resume") == "1") {
                "This endpoint has not confirmed native conversation delivery"
            }
        }
    }

    suspend fun verify(id: String): String? = withContext(Dispatchers.IO) {
        require(id.isNotBlank())
        val url = baseUrl().newBuilder().addPathSegments("remote-runtime/session").build()
        client.newCall(Request.Builder().url(url).header("Authorization", "Bearer ${connection.bearerToken}")
            .header(P14_RESUME_HEADER, id).build()).execute().use { response ->
            check(response.isSuccessful && response.header("X-P14-Conversation-Resume") == "1") {
                "This endpoint has not confirmed native conversation continuation"
            }
            val body = Json.parseToJsonElement(response.body.string()).jsonObject
            check(body["conversation_id"]?.jsonPrimitive?.content == id) { "Conversation identity mismatch" }
            body["entry_id"]?.jsonPrimitive?.contentOrNull
        }
    }
}
