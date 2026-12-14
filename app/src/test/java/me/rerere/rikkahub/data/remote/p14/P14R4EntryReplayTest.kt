package me.rerere.rikkahub.data.remote.p14

import java.io.IOException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class P14R4EntryReplayTest {
    private val old = "2026-12-12T04:00:00.123456Z"
    private val newer = "2026-12-12T04:00:00.123457Z"
    private val row = P14R4Entry("synthetic", "原始标题", "正文", old)
    private class Disk {
        var text: String? = null
        var fail = false
        fun open() = P14R4EntryStore({ text }, { if (fail) throw IOException("disk full"); text = it })
    }

    @Test fun interruptedPageRestartsAtLastDurableCursorAndRetainsDraft() = runTest {
        val disk = Disk()
        val store = disk.open()
        val event = P14R4ReplayEvent(3, row.id, "entry", "entry.updated", newer, JsonObject(emptyMap()))
        store.ingest(row)
        store.edit(row.id, row.title, "本机草稿")
        var passes = 0
        val first = P14R4EntryReplay(store, { after ->
            if (passes++ == 0) {
                assertEquals(0L, after)
                P14R4ReplayPage(listOf(event), 3, 7, true)
            } else throw IOException("disconnected")
        }, { row.copy(title = "其他设备", updatedAt = newer) })
        try { first.catchUp() } catch (_: IOException) { }
        val restarted = disk.open()
        assertEquals(3L, restarted.replayCursor())
        assertEquals("本机草稿", restarted.entries().single().draftBody)

        val last = event.copy(seq = 7, eventType = "entry.deleted")
        P14R4EntryReplay(restarted, { after ->
            assertEquals(3L, after)
            P14R4ReplayPage(listOf(last), 7, 7, false)
        }, { error("Delete does not fetch detail") }).catchUp()
        assertEquals(7L, disk.open().replayCursor())
        assertTrue(disk.open().entries().single().conflict)
        assertEquals("本机草稿", disk.open().entries().single().draftBody)
    }

    @Test fun atomicReplayRejectsStaleWriterAndNeverAdvancesAfterWriteFailure() {
        val disk = Disk()
        val store = disk.open()
        store.ingest(row.copy(updatedAt = newer))
        disk.fail = true
        val update = P14R4ReplayChange(row.id, old, row)
        assertTrue(runCatching { store.applyReplay(0, 3, listOf(update)) }.exceptionOrNull() is IOException)
        assertEquals(0L, disk.open().replayCursor())
        disk.fail = false
        assertTrue(store.applyReplay(0, 3, listOf(update)))
        assertFalse(store.applyReplay(0, 7, listOf(update)))
        assertEquals(3L, disk.open().replayCursor())
        assertEquals(newer, disk.open().entries().single().server.updatedAt)
    }

    @Test fun upgradesLegacyLocalJsonWithoutLosingDraft() {
        val disk = Disk()
        disk.text = """[{"server":{"entry_id":"synthetic","title":"旧","body_text":"云","updated_at":"$old"},"draftBody":"本机"}]"""
        assertEquals(0L, disk.open().replayCursor())
        assertEquals("本机", disk.open().entries().single().draftBody)
        disk.open().markDirectoryLoaded()
        assertFalse(disk.open().needsDirectory())
        assertEquals("本机", disk.open().entries().single().draftBody)
    }
}
