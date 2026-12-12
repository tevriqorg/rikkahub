package me.rerere.rikkahub.data.remote.p14

/** Local batch intent; no bulk network endpoint or physical deletion is implied. */
internal enum class P14R4BatchAction { COMPLETE, ARCHIVE, TRASH }

internal fun p14R4BatchEntry(row: P14R4LocalEntry, action: P14R4BatchAction): P14R4LocalEntry {
    check(!row.conflict && !row.trashed) { "Only editable entries may be organized" }
    return when (action) {
        P14R4BatchAction.COMPLETE -> row.copy(completed = true)
        P14R4BatchAction.ARCHIVE -> row.copy(archived = true)
        P14R4BatchAction.TRASH -> row.copy(trashed = true, pinned = false)
    }
}
