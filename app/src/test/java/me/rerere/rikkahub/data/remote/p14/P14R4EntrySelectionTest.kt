package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class P14R4EntrySelectionTest {
    private val entry = P14R4Entry("batch-synthetic", "标题", "原文", "2026-12-12T04:00:00.123456Z", pinned = true)

    @Test fun offlineBatchTrashSurvivesRestartAnd409PreservesContentAndIdentity() = runTest {
        var disk: String? = null
        fun open() = P14R4EntryStore({ disk }, { disk = it })
        val store = open()
        store.ingest(entry)
        store.update(entry.id) { p14R4BatchEntry(it, P14R4BatchAction.TRASH) }
        var request: P14R4EntryPatch? = null
        try { store.flush { _, patch -> request = patch; throw IOException("offline") } } catch (_: IOException) { }
        val restored = open()
        val local = restored.entries().single()
        assertTrue(local.trashed)
        assertFalse(local.pinned)
        assertEquals(entry.body, local.draftBody)
        restored.flush { id, patch ->
            assertEquals(entry.id, id)
            assertEquals(request, patch)
            assertEquals(entry.updatedAt, patch.expectedUpdatedAt)
            throw P14R4HttpFailure(409)
        }
        assertTrue(open().entries().single().conflict)
        assertEquals(entry.body, open().entries().single().draftBody)
    }

    @Test fun completionAndArchiveDoNotAlterSourceTagsOrConversation() {
        val row = P14R4LocalEntry(entry)
        val complete = p14R4BatchEntry(row, P14R4BatchAction.COMPLETE)
        val archived = p14R4BatchEntry(complete, P14R4BatchAction.ARCHIVE)
        assertTrue(archived.completed)
        assertTrue(archived.archived)
        assertFalse(archived.trashed)
        assertEquals(entry.body, archived.draftBody)
        assertEquals(entry.tags, archived.effectiveTags)
        assertNull(archived.server.conversationId)
    }

    @Test fun conflictAndTrashCannotBeBatchEdited() {
        for (row in listOf(P14R4LocalEntry(entry).copy(conflict = true), P14R4LocalEntry(entry).copy(trashed = true))) {
            for (action in P14R4BatchAction.entries) assertTrue(runCatching { p14R4BatchEntry(row, action) }.isFailure)
        }
    }
}
