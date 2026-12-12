package me.rerere.rikkahub.data.remote.p14

import org.junit.Assert.*
import org.junit.Test

class P14R4OutboxSummaryTest {
    private val entry = P14R4Entry("summary-synthetic", "标题", "正文", "2026-12-12T04:00:00Z")
    private fun media(id: String, phase: String, wanted: Boolean = true, draft: Boolean = false) = P14R4MediaItem(
        id = id, entryId = if (draft) null else entry.id, draftId = if (draft) "draft-summary" else null,
        kind = "FILE", mime = "text/plain", name = "synthetic.txt", bytes = 1, phase = phase, wanted = wanted,
    )

    @Test fun snapshotSeparatesAcknowledgedPendingConflictingAndUnsubmittedWork() {
        val rows = listOf(
            P14R4LocalEntry(entry),
            P14R4LocalEntry(entry.copy(id = "edit")).copy(draftBody = "离线草稿"),
            P14R4LocalEntry(entry.copy(id = "conflict")).copy(draftBody = "保留草稿", conflict = true),
            P14R4LocalEntry(entry.copy(id = "blocked-tags")).copy(manualTags = listOf("手动"), tagGuardUnavailable = true),
        )
        val state = P14R4MediaState(draftId = "draft-summary", items = listOf(
            media("bound", "BOUND"), media("upload", "PENDING"), media("remove", "BOUND", wanted = false),
            media("conflict", "CONFLICT"), media("removed", "REMOVED"), media("draft", "PENDING", draft = true),
        ), creates = listOf(P14R4CreateEntry("create", "op-create", "合成", "草稿"), P14R4CreateEntry("rejected", "op-conflict", "合成", "保留", conflict = true)))
        val summary = p14R4OutboxSummary(rows, state)
        assertEquals(1, summary.entries)
        assertEquals(1, summary.creates)
        assertEquals(2, summary.attachments)
        assertEquals(3, summary.conflicts)
        assertEquals(1, summary.guardedTagsUnavailable)
        assertTrue(summary.quickAddDraft)
        assertEquals("保留草稿", rows[2].draftBody)
    }

    @Test fun cleanSnapshotDoesNotInventPendingNetworkWork() {
        val summary = p14R4OutboxSummary(listOf(P14R4LocalEntry(entry)), P14R4MediaState(draftId = "draft-summary"))
        assertEquals(P14R4OutboxSummary(0, 0, 0, 0, 0, false), summary)
    }
}
