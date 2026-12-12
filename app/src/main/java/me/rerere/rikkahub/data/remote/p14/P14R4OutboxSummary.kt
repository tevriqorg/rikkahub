package me.rerere.rikkahub.data.remote.p14

/** Counts locally persisted R4 work only; excludes legacy Room/message outboxes. */
internal data class P14R4OutboxSummary(
    val entries: Int, val creates: Int, val attachments: Int,
    val conflicts: Int, val guardedTagsUnavailable: Int, val quickAddDraft: Boolean,
)

internal fun p14R4OutboxSummary(rows: List<P14R4LocalEntry>, media: P14R4MediaState): P14R4OutboxSummary {
    val conflicts = rows.count { it.conflict } + media.creates.count { it.conflict } + media.items.count { it.phase == "CONFLICT" }
    return P14R4OutboxSummary(
        entries = rows.count { !it.conflict && (it.entryDirty || it.pending != null || it.pendingTags != null || (it.tagsDirty && !it.tagGuardUnavailable)) },
        creates = media.creates.count { !it.conflict },
        attachments = media.items.count { it.phase !in setOf("REMOVED", "CONFLICT") && it.entryId != null && ((!it.wanted) || it.phase != "BOUND") },
        conflicts = conflicts,
        guardedTagsUnavailable = rows.count { !it.conflict && it.tagGuardUnavailable && it.tagsDirty },
        quickAddDraft = media.draftText.isNotBlank() || media.items.any { it.draftId == media.draftId && it.wanted && it.phase != "REMOVED" },
    )
}
