package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class P14R4EntryStoreTest {
    private val version = "2026-12-12T04:00:00.123456Z"
    private fun entry() = P14R4Entry("synthetic-entry", "标题", "正文", version)
    private class Disk {
        var text: String? = null
        fun open() = P14R4EntryStore({ text }, { text = it })
    }
    @Test fun restartRetriesExactlyThePersistedRequestAndKeepsUnboundEntry() = runTest {
        val disk = Disk()
        val first = disk.open()
        first.ingest(entry())
        first.edit(entry().id, "修改", "离线内容")
        var sent: P14R4EntryPatch? = null
        try { first.flush { _, request -> sent = request; throw IOException("offline") } } catch (_: IOException) { }
        val restored = disk.open()
        assertTrue(restored.hasRetryableDelivery())
        assertNull(restored.entries().single().server.conversationId)
        assertEquals("离线内容", restored.entries().single().draftBody)
        restored.flush { _, request ->
            assertEquals(sent, request)
            assertEquals(version, request.expectedUpdatedAt)
            entry().copy(title = request.title, body = request.body, updatedAt = "2026-12-12T05:00:00.123457Z")
        }
        assertFalse(disk.open().entries().single().dirty)
        assertNull(disk.open().entries().single().pending)
        assertFalse(disk.open().hasRetryableDelivery())
    }
    @Test fun conflictAndRefreshNeverOverwriteLocalOrResendAutomatically() = runTest {
        val disk = Disk()
        val store = disk.open()
        store.ingest(entry()); store.edit(entry().id, "本机", "保留")
        store.flush { _, _ -> throw P14R4HttpFailure(409) }
        val restored = disk.open()
        restored.ingest(entry().copy(title = "云端", body = "其他设备", updatedAt = "new-version"))
        restored.flush { _, _ -> fail("Conflict must not be retried without explicit resolution"); entry() }
        val row = restored.entries().single()
        assertTrue(row.conflict)
        assertFalse(restored.hasRetryableDelivery())
        assertEquals("保留", row.draftBody)
        assertEquals(version, row.pending!!.expectedUpdatedAt)
    }
    @Test fun editDuringRequestRemainsDirtyAndUsesAcknowledgedVersionNextTime() = runTest {
        val disk = Disk(); val store = disk.open()
        store.ingest(entry()); store.edit(entry().id, "first", "one")
        store.flush { _, request ->
            disk.open().edit(entry().id, "second", "two")
            entry().copy(title = request.title, body = request.body, updatedAt = "next-server-version")
        }
        assertEquals("two", store.entries().single().draftBody)
        assertTrue(store.entries().single().dirty)
        store.flush { _, request ->
            assertEquals("next-server-version", request.expectedUpdatedAt)
            assertEquals("two", request.body)
            entry().copy(title = request.title, body = request.body, updatedAt = "third-server-version")
        }
        assertFalse(store.entries().single().dirty)
    }
    @Test fun archivedStateAndSubtasksSurviveOfflineRestartAndConflict() = runTest {
        val disk = Disk()
        val first = disk.open()
        val fixture = entry()
        val child = P14R4Subtask("synthetic-subtask", "复查", done = true)
        first.ingest(fixture)
        first.update(fixture.id) { it.copy(completed = true, archived = true, subtasks = listOf(child)) }

        var saved: P14R4EntryPatch? = null
        try {
            first.flush { _, request -> saved = request; throw IOException("offline") }
        } catch (_: IOException) { }
        val resumed = disk.open()
        resumed.flush { _, request ->
            assertEquals(saved, request)
            assertEquals(version, request.expectedUpdatedAt)
            assertEquals(true, request.completed)
            assertEquals(true, request.archived)
            assertEquals(listOf(child), request.subtasks)
            assertNull(request.trashed)
            throw P14R4HttpFailure(409)
        }
        val draft = disk.open().entries().single()
        assertTrue(draft.conflict)
        assertTrue(draft.archived)
        assertEquals(listOf(child), draft.subtasks)
        assertFalse(draft.server.archived)
    }
    @Test fun explicitFalseAndEmptySubtasksAreNotTreatedAsNoChange() = runTest {
        val store = Disk().open()
        val fixture = entry().copy(trashed = true, subtasks = listOf(P14R4Subtask("sub", "复查")))
        store.ingest(fixture)
        store.update(fixture.id) { it.copy(trashed = false, subtasks = emptyList()) }
        store.flush { _, request ->
            assertEquals(false, request.trashed)
            assertEquals(emptyList<P14R4Subtask>(), request.subtasks)
            fixture.copy(trashed = false, subtasks = emptyList(), updatedAt = "new-version")
        }
        assertFalse(store.entries().single().dirty)
    }
    @Test fun tagsKeepOriginalIdAndVersionDuringOfflineRetryAndConflict() = runTest {
        val disk = Disk()
        val base = entry().copy(tags = listOf(P14R4Tag("AI", "ai"), P14R4Tag("旧", "manual")))
        val store = disk.open()
        store.ingest(base)
        store.update(base.id) { it.copy(manualTags = listOf("本机")) }
        var requested: P14R4TagUpdate? = null
        try {
            store.flushTags { _, change -> requested = change; throw IOException("offline") }
        } catch (_: IOException) { }
        val restarted = disk.open()
        restarted.ingest(base.copy(updatedAt = "2026-12-12T04:00:01.123456Z"))
        restarted.flushTags { _, retry ->
            assertEquals(requested, retry)
            assertEquals(version, retry.expectedUpdatedAt)
            throw P14R4HttpFailure(409)
        }
        val result = disk.open().entries().single()
        assertTrue(result.conflict)
        assertEquals(listOf("本机"), result.manualTags)
        assertEquals(listOf(P14R4Tag("AI", "ai"), P14R4Tag("本机", "manual")), result.effectiveTags)
        assertFalse(disk.open().hasRetryableDelivery())
    }

    @Test fun olderEndpointRetainsTagDraftButDoesNotPreventBodyEdits() = runTest {
        val disk = Disk()
        val row = entry()
        val store = disk.open()
        store.ingest(row)
        store.update(row.id) { it.copy(manualTags = listOf("手动")) }
        store.flushTags { _, _ -> throw P14R4HttpFailure(405) }
        assertTrue(store.entries().single().tagGuardUnavailable)
        assertFalse(store.hasRetryableDelivery())
        store.edit(row.id, row.title, "编辑正文")
        store.flush { _, patch ->
            row.copy(body = patch.body, updatedAt = "2026-12-12T04:00:01.123456Z")
        }
        val result = disk.open().entries().single()
        assertFalse(result.entryDirty)
        assertTrue(result.tagsDirty)
        assertEquals(listOf("手动"), result.manualTags)
        assertNull(result.pendingTags)
    }

    @Test fun replayDoesNotLoseNewerServerDataWhenAnOldTagOperationIsAcknowledged() = runTest {
        val disk = Disk()
        val base = entry()
        val store = disk.open()
        store.ingest(base)
        store.update(base.id) { it.copy(manualTags = listOf("本次标签")) }
        var requestBeforeRestart: P14R4TagUpdate? = null
        try {
            store.flushTags { _, request -> requestBeforeRestart = request; throw IOException("ack lost") }
        } catch (_: IOException) { }
        val ack = base.copy(updatedAt = "2026-12-12T04:00:01.123456Z", tags = listOf(P14R4Tag("本次标签", "manual")))
        val newer = ack.copy(updatedAt = "2026-12-12T04:00:02.123456Z", body = "另一设备新版本")
        assertTrue(store.applyReplay(0, 4, listOf(P14R4ReplayChange(newer.id, newer.updatedAt, newer))))
        val resumed = disk.open()
        assertEquals(version, resumed.entries().single().server.updatedAt)
        resumed.flushTags { _, retry ->
            assertEquals(requestBeforeRestart, retry)
            ack // Cached server acknowledgment predates the replayed update.
        }
        val settled = disk.open()
        assertEquals(4L, settled.replayCursor())
        assertEquals(newer, settled.entries().single().server)
        assertEquals("另一设备新版本", settled.entries().single().draftBody)
        assertNull(settled.entries().single().deferredServer)
    }

    @Test fun normalizationSupportsHashPrefixInternalSpaceAndUnicodeCodePoints() {
        assertEquals(listOf("a B", "旧"), p14R4ManualTags("## 旧\n# a B\n 旧 "))
        assertEquals(1, p14R4ManualTags("😃".repeat(64)).size)
        assertTrue(runCatching { p14R4ManualTags("😃".repeat(65)) }.isFailure)
    }
    @Test fun diskFailureNeverPretendsToAcceptAnEdit() {
        val store = P14R4EntryStore({ null }, { throw IOException("disk full") })
        assertTrue(runCatching { store.ingest(entry()) }.exceptionOrNull() is IOException)
    }
}
