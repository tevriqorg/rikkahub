package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

class P14R4MediaApiTest {
    @Test fun interruptedUploadResumesSameIdAndBindsWithoutConversation() = runTest {
        val file = Files.createTempFile("synthetic-voice", ".m4a").toFile()
        val bytes = ByteArray(1024 * 1024 + 37) { (it % 127).toByte() }
        file.writeBytes(bytes)
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val item = P14R4MediaItem(id = "voice-synthetic", entryId = "entry-unbound", locator = file.toURI().toString(), kind = "VOICE", mime = "audio/mp4", name = "memo.m4a", bytes = bytes.size.toLong(), sha256 = sha, durationMs = 1000)
        var received = 0
        var failed = false
        val metadata = mutableListOf<String>()
        val paths = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request(); paths += request.url.encodedPath
            val payload = Buffer().also { request.body?.writeTo(it) }.readByteArray()
            val response = when {
                request.method == "POST" && request.url.encodedPath == "/v1/attachments" -> {
                    metadata += payload.toString(Charsets.UTF_8)
                    """{"attachment_id":"voice-synthetic","received_bytes":$received}"""
                }
                request.method == "PUT" -> {
                    assertEquals(received.toString(), request.url.queryParameter("offset"))
                    assertArrayEquals(bytes.copyOfRange(received, received + payload.size), payload)
                    received += payload.size
                    if (!failed) { failed = true; throw IOException("lost response after remote commit") }
                    """{"received_bytes":$received}"""
                }
                else -> {
                    assertEquals("/v1/entries/entry-unbound/attachments/voice-synthetic", request.url.encodedPath)
                    """{"entry_id":"entry-unbound","title":"title","body_text":"body","updated_at":"server-version","conversation_id":null}"""
                }
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .body(response.toResponseBody("application/json".toMediaType())).build()
        }.build()
        try {
            val api = P14R4EntryApi(http, "https://p14.example/v1", "synthetic-device")
            assertTrue(runCatching { api.upload(item) }.isFailure)
            api.upload(item)
            assertNull(api.bind(item).conversationId)
            api.detach(item)
            assertEquals(bytes.size, received)
            assertEquals(metadata[0], metadata[1])
            val sent = Json.parseToJsonElement(metadata[0]).jsonObject
            assertEquals("VOICE", sent["kind"]!!.jsonPrimitive.content)
            assertEquals("audio/mp4", sent["mime_type"]!!.jsonPrimitive.content)
            assertEquals("memo.m4a", sent["file_name"]!!.jsonPrimitive.content)
            assertFalse(paths.any { it.contains("conversations") || it.contains("hermes") })
        } finally { file.delete() }
    }
}
