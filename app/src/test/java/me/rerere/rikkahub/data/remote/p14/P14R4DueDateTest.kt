package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

class P14R4DueDateTest {
    private val version = "2026-12-12T04:00:00.123456Z"
    private val due = "2026-12-25T00:00:00+09:00"
    private fun entry() = P14R4Entry("due-entry", "标题", "正文", version)
    private class Disk {
        var raw: String? = null
        fun open() = P14R4EntryStore({ raw }, { raw = it })
    }

    @Test fun offlineDueEditRetriesIdenticalPayloadThenAcknowledges() = runTest {
        val disk = Disk(); val store = disk.open()
        store.ingest(entry())
        store.update("due-entry") { it.copy(dueAt = due) }
        var sent: P14R4EntryPatch? = null
        runCatching { store.flush { _, patch -> sent = patch; throw IOException("offline") } }
        assertEquals(due, disk.open().entries().single().dueAt)
        disk.open().flush { _, patch ->
            assertEquals(sent, patch)
            assertEquals(version, patch.expectedUpdatedAt)
            assertEquals(due, patch.dueAt)
            assertFalse(patch.clearDueAt)
            entry().copy(dueAt = due, updatedAt = "2026-12-12T04:01:00.123456Z")
        }
        assertFalse(disk.open().entries().single().dirty)
    }

    @Test fun explicitClearSurvivesRestartAnd409WithoutChangingCloudOrDraft() = runTest {
        val disk = Disk(); val store = disk.open()
        store.ingest(entry().copy(dueAt = due))
        store.update("due-entry") { it.copy(dueAt = null) }
        store.flush { _, patch ->
            assertNull(patch.dueAt)
            assertTrue(patch.clearDueAt)
            assertEquals(version, patch.expectedUpdatedAt)
            throw P14R4HttpFailure(409)
        }
        val row = disk.open().entries().single()
        assertNull(row.dueAt)
        assertEquals(due, row.server.dueAt)
        assertTrue(row.conflict)
        assertTrue(row.pending!!.clearDueAt)
        disk.open().flush { _, _ -> error("409 must not auto overwrite") }
    }

    @Test fun inFlightDueEditsAndTagAcknowledgementPreserveNewDraft() = runTest {
        val disk = Disk(); val store = disk.open()
        store.ingest(entry())
        store.update("due-entry") { it.copy(dueAt = due) }
        val next = "2026-12-26T00:00:00+09:00"
        store.flush { _, patch ->
            store.update("due-entry") { it.copy(dueAt = next) }
            entry().copy(dueAt = patch.dueAt, updatedAt = "2026-12-12T04:01:00.123456Z")
        }
        assertEquals(next, store.entries().single().dueAt)
        assertTrue(store.entries().single().entryDirty)
        store.update("due-entry") { it.copy(manualTags = listOf("合成")) }
        store.flushTags { _, _ ->
            store.entries().single().server.copy(tags = listOf(P14R4Tag("合成", "manual")), updatedAt = "2026-12-12T04:02:00.123456Z")
        }
        assertEquals(next, store.entries().single().dueAt)
        store.flush { _, patch ->
            assertEquals("2026-12-12T04:02:00.123456Z", patch.expectedUpdatedAt)
            entry().copy(dueAt = patch.dueAt, tags = listOf(P14R4Tag("合成", "manual")), updatedAt = "2026-12-12T04:03:00.123456Z")
        }
        assertFalse(store.entries().single().dirty)
    }

    @Test fun malformedLocalDateCannotReplaceDurableDraftAndWireClearIsExplicit() {
        val disk = Disk(); val store = disk.open()
        store.ingest(entry())
        assertTrue(runCatching { store.update("due-entry") { it.copy(dueAt = "2026-12-25") } }.isFailure)
        assertNull(store.entries().single().dueAt)
        val raw = Json.encodeToString(P14R4EntryPatch("op", version, "标题", "正文", clearDueAt = true))
        assertTrue(raw.contains("\"clear_due_at\":true"))
        assertFalse(raw.contains("\"due_at\""))
        assertTrue(runCatching { P14R4EntryPatch("op", version, "标题", "正文", dueAt = due, clearDueAt = true) }.isFailure)
    }
    @Test fun dueSetAndClearUseExistingEntryPatchWithRealVersion() = runTest {
        val payloads = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("/tenant/v1/entries/due-entry", request.url.encodedPath)
            assertEquals("PATCH", request.method)
            payloads += Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .body(Json.encodeToString(entry()).toResponseBody("application/json".toMediaType())).build()
        }.build()
        val api = P14R4EntryApi(http, "https://p14.example/tenant/v1", "synthetic")
        api.patch("due-entry", P14R4EntryPatch("set-due", version, "标题", "正文", dueAt = due))
        api.patch("due-entry", P14R4EntryPatch("clear-due", version, "标题", "正文", clearDueAt = true))
        assertTrue(payloads[0].contains("\"due_at\":\"$due\""))
        assertTrue(payloads[1].contains("\"clear_due_at\":true"))
        assertTrue(payloads.all { it.contains(version) })
    }

    @Test fun latePickerResultCannotEditAnEntryMovedToTrash() {
        val disk = Disk(); val store = disk.open()
        store.ingest(entry())
        store.update("due-entry") { it.copy(trashed = true) }
        assertTrue(runCatching { store.update("due-entry") { it.copy(dueAt = due) } }.isFailure)
        val restored = disk.open().entries().single()
        assertTrue(restored.trashed)
        assertNull(restored.dueAt)
        store.update("due-entry") { it.copy(trashed = false) }
        store.update("due-entry") { it.copy(dueAt = due) }
        assertEquals(due, disk.open().entries().single().dueAt)
    }

    @Test fun pickerReturningAfterConflictPreservesNewDraftWithoutChangingFrozenRequest() = runTest {
        val disk = Disk(); val store = disk.open()
        store.ingest(entry())
        store.editDueDate("due-entry", due)
        store.flush { _, _ -> throw P14R4HttpFailure(409) }
        val frozen = store.entries().single().pending
        val next = "2026-12-27T00:00:00+09:00"
        store.editDueDate("due-entry", next)
        val reopened = disk.open().entries().single()
        assertEquals(next, reopened.dueAt)
        assertEquals(frozen, reopened.pending)
        assertTrue(reopened.conflict)
        disk.open().flush { _, _ -> error("No forced conflict overwrite") }
    }

}
