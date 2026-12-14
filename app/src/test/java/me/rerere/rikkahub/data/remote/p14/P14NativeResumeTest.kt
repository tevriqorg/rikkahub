package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class P14NativeResumeTest {
    private fun api(marker: String?, body: String, code: Int = 200, inspect: (Request) -> Unit = {}): P14NativeResumeApi {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            inspect(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                .apply { marker?.let { header("X-P14-Conversation-Resume", it) } }
                .body(body.toResponseBody()).build()
        }.build()
        return P14NativeResumeApi(http, P14RuntimeConnection("https://p14.example/v1", "synthetic", "p"))
    }
    @Test fun `entry continuation verifies exact identity without a write`() = runBlocking {
        val api = api("1", """{"conversation_id":"shared","entry_id":"entry"}""") {
            assertEquals("GET", it.method)
            assertEquals("/v1/remote-runtime/session", it.url.encodedPath)
            assertEquals("shared", it.header(P14_RESUME_HEADER))
            assertEquals("Bearer synthetic", it.header("Authorization"))
        }
        assertEquals("entry", api.verify("shared"))
    }
    @Test fun `free conversation keeps absent Entry`() = runBlocking {
        assertNull(api("1", """{"conversation_id":"free","entry_id":null}""").verify("free"))
    }
    @Test fun `old server ignored header is not support even matching identity`() = runBlocking {
        assertTrue(runCatching { api(null, """{"conversation_id":"shared","entry_id":"entry"}""").verify("shared") }.isFailure)
    }
    @Test fun `wrong identity revoked and unavailable fail closed`() = runBlocking {
        assertTrue(runCatching { api("1", """{"conversation_id":"wrong","entry_id":null}""").verify("shared") }.isFailure)
        for (code in listOf(401, 403, 404, 409, 500)) {
            assertTrue(runCatching { api("1", "{}", code).verify("shared") }.isFailure)
        }
    }
    @Test fun `resumed outbox sends explicit conversation and requires acknowledgement`() = runBlocking {
        val payload = """{"client_operation_id":"same-op","message_id":"same-message","text":"synthetic"}"""
        api("1", "{}") {
            assertEquals("POST", it.method)
            assertEquals("/v1/conversations/shared/messages", it.url.encodedPath)
            assertEquals("shared", it.header(P14_RESUME_HEADER))
            assertEquals("Bearer synthetic", it.header("Authorization"))
            val buffer = okio.Buffer()
            it.body!!.writeTo(buffer)
            assertEquals(payload, buffer.readUtf8())
        }.sendMessage("shared", payload)
        assertTrue(runCatching { api(null, "{}").sendMessage("shared", payload) }.isFailure)
        assertTrue(runCatching { api("1", "{}", 409).sendMessage("shared", payload) }.exceptionOrNull() is P14RemoteHttpException)
    }
}
