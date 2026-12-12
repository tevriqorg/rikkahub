package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class P14R4MediaStoreTest {
    private class Disk {
        var raw: String? = null
        fun open() = P14R4MediaStore({ raw }, { raw = it })
    }
    private fun item(kind: String = "FILE", entry: String? = null) = P14R4MediaItem(entryId = entry, locator = "file:/synthetic", kind = kind,
        mime = if (kind == "VOICE") "audio/mp4" else if (kind in setOf("IMAGE", "SCAN")) "image/jpeg" else "text/plain",
        name = if (kind == "VOICE") "memo.m4a" else "synthetic", bytes = 4, sha256 = "a".repeat(64), durationMs = if (kind == "VOICE") 1000 else null)
    private class Transport : P14R4MediaTransport {
        val created = linkedMapOf<String, P14R4Entry>()
        val uploads = linkedSetOf<String>()
        val bindings = linkedMapOf<String, String>()
        var offline = false
        var loseBindResponse = false
        override suspend fun create(command: P14R4CreateEntry): P14R4Entry {
            if (offline) throw IOException("offline")
            return created.getOrPut(command.id) { P14R4Entry(command.id, command.title, command.body, "2026-12-12T04:00:00.123456Z") }
        }
        override suspend fun upload(item: P14R4MediaItem) { if (offline) throw IOException("offline"); uploads += item.id }
        override suspend fun bind(item: P14R4MediaItem): P14R4Entry {
            bindings[item.id] = requireNotNull(item.entryId)
            if (loseBindResponse) { loseBindResponse = false; throw IOException("response lost") }
            return P14R4Entry(item.entryId, "entry", "body", "server-time")
        }
        override suspend fun detach(item: P14R4MediaItem): P14R4Entry { bindings.remove(item.id); return P14R4Entry(requireNotNull(item.entryId), "entry", "body", "server-time-2") }
    }
    @Test fun offlineQuickAddPreservesTextAndFourKindsAcrossRestart() = runTest {
        val disk = Disk(); val store = disk.open()
        store.text("合成离线记录")
        listOf("IMAGE", "SCAN", "FILE", "VOICE").forEach { store.add(item(it)) }
        val id = store.accept()
        val transport = Transport().apply { offline = true }
        assertTrue(runCatching { store.flush(transport) {} }.exceptionOrNull() is IOException)
        val reopened = disk.open()
        assertEquals("合成离线记录", reopened.state().creates.single().body)
        assertEquals(setOf(id), reopened.state().items.map { it.entryId }.toSet())
        assertEquals(setOf("IMAGE", "SCAN", "FILE", "VOICE"), reopened.state().items.map { it.kind }.toSet())
        assertTrue(reopened.pending())
        transport.offline = false
        reopened.flush(transport) { assertNull(it.conversationId) }
        assertEquals(1, transport.created.size)
        assertEquals(4, transport.uploads.size)
        assertEquals(setOf(id), transport.bindings.values.toSet())
        assertFalse(reopened.pending())
    }
    @Test fun lostBindResponseRetriesSameAttachmentWithoutDuplicateUploadIdentity() = runTest {
        val disk = Disk(); val store = disk.open(); val source = item(entry = "entry-unbound")
        store.add(source)
        val transport = Transport().apply { loseBindResponse = true }
        assertTrue(runCatching { store.flush(transport) {} }.isFailure)
        disk.open().flush(transport) { assertNull(it.conversationId) }
        assertEquals(setOf(source.id), transport.uploads)
        assertEquals(mapOf(source.id to "entry-unbound"), transport.bindings)
        assertTrue(transport.created.isEmpty())
        val reopened = disk.open(); reopened.remove(source.id); reopened.flush(transport) {}
        assertTrue(transport.bindings.isEmpty())
        assertEquals("REMOVED", reopened.state().items.single().phase)
    }
    @Test fun latePickerResultKeepsOriginalDraftDestinationAfterAccept() {
        val store = Disk().open(); store.text("record")
        val original = store.state().draftId
        val entry = store.accept()
        store.add(item().copy(draftId = original))
        assertEquals(entry, store.state().items.single().entryId)
        assertNull(store.state().items.single().draftId)
    }
    @Test fun voiceRequiresRealM4aMetadataAndDoesNotUseFileKind() {
        val store = Disk().open()
        assertTrue(runCatching { store.add(item("VOICE").copy(mime = "audio/mpeg")) }.isFailure)
        store.add(item("VOICE"))
        val voice = store.state().items.single()
        assertEquals("VOICE", voice.kind); assertEquals("audio/mp4", voice.mime); assertTrue(voice.name.endsWith(".m4a"))
    }
    @Test fun fullLengthAttachmentIdentityStillUsesValidStableOperationIds() {
        val id = "a".repeat(64)
        assertTrue(p14MediaOperation("detach", id).length <= 64)
        assertEquals(p14MediaOperation("bind", id), p14MediaOperation("bind", id))
        assertNotEquals(p14MediaOperation("bind", id), p14MediaOperation("detach", id))
    }
    @Test fun removalBeforeUploadDoesNotCreateAttachmentOrConversation() = runTest {
        val store = Disk().open(); val source = item(entry = "unbound")
        store.add(source); store.remove(source.id)
        val transport = Transport(); store.flush(transport) {}
        assertTrue(transport.uploads.isEmpty()); assertTrue(transport.bindings.isEmpty()); assertTrue(transport.created.isEmpty())
    }
}
