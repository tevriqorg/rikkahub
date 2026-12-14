package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.test.runTest
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class P14R4EntryApiTest {
    @Test fun realTimestampAndOpaqueIdentityReachEntryPatchWithoutMessageEdit() = runTest {
        var captured: Request? = null
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            captured = chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .body("""{"entry_id":"e/1","title":"标题","body_text":"正文","updated_at":"2026-12-12T04:00:00.123456Z","conversation_id":null,"future":true}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val api = P14R4EntryApi(http, "https://p14.example/tenant/v1/", "synthetic-token")
        val entry = api.patch("e/1", P14R4EntryPatch("operation", "2026-12-12T04:00:00.123456Z", "标题", "正文"))
        assertEquals("/tenant/v1/entries/e%2F1", captured!!.url.encodedPath)
        assertEquals("PATCH", captured!!.method)
        assertEquals("Bearer synthetic-token", captured!!.header("Authorization"))
        assertTrue(Buffer().also { captured!!.body!!.writeTo(it) }.readUtf8().contains("2026-12-12T04:00:00.123456Z"))
        assertNull(entry.conversationId)
    }
    @Test fun guardedTagsUsePatchOnlyAndNeverFallBackToLegacyPut() = runTest {
        val calls = mutableListOf<Request>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            calls.add(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(405).message("synthetic")
                .body("{}".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val timestamp = "2026-12-12T04:00:00.123456Z"
        val api = P14R4EntryApi(http, "https://p14.example/tenant/v1/", "synthetic")
        val thrown = runCatching { api.patchTags("e/1", P14R4TagUpdate("tag-op", timestamp, emptyList())) }.exceptionOrNull()
        assertEquals(405, (thrown as P14R4HttpFailure).status)
        val request = calls.single()
        assertEquals("PATCH", request.method)
        assertEquals("/tenant/v1/entries/e%2F1/tags", request.url.encodedPath)
        val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        assertTrue(body.contains(timestamp))
        assertTrue(body.contains("tag-op"))
        assertTrue(body.contains("\"tags\":[]"))
    }
    @Test fun bearerRequiresTlsOutsideLoopback() {
        assertTrue(runCatching { P14R4EntryApi(OkHttpClient(), "http://p14.example/v1", "synthetic") }.exceptionOrNull() is IllegalArgumentException)
    }
    @Test fun incompleteLegacyDirectoryIsNotR4Evidence() = runTest {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .body("""{"items":[],"has_more":false}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        assertTrue(runCatching { P14R4EntryApi(http, "https://p14.example/v1", "synthetic").probe() }.isFailure)
    }
    @Test fun authenticatedCompleteDirectoryProvidesPositiveEvidence() = runTest {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("Bearer synthetic", chain.request().header("Authorization"))
            assertEquals("1", chain.request().url.queryParameter("limit"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .body("""{"items":[],"has_more":false,"total":0,"offset":0,"limit":1}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        P14R4EntryApi(http, "https://p14.example/v1", "synthetic").probe()
    }

    @Test fun directoryCursorIsOptInAndOpaqueWithoutChangingCredentialRoute() = runTest {
        val requests = mutableListOf<Request>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            requests.add(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .body("""{"items":[],"has_more":false,"next_cursor":null,"snapshot_at":"2026-12-12T00:00:00Z"}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val api = P14R4EntryApi(http, "https://p14.example/tenant/v1", "synthetic")
        assertFalse(api.conversationDirectory("free").hasMore!!)
        api.conversationDirectory("entry", "opaque+/= token")
        assertEquals("/tenant/v1/conversations", requests[0].url.encodedPath)
        assertEquals("cursor", requests[0].url.queryParameter("pagination"))
        assertNull(requests[0].url.queryParameter("cursor"))
        assertEquals("opaque+/= token", requests[1].url.queryParameter("cursor"))
        assertEquals("entry", requests[1].url.queryParameter("folder"))
        assertTrue(requests.all { it.header("Authorization") == "Bearer synthetic" && it.method == "GET" })
    }

}
