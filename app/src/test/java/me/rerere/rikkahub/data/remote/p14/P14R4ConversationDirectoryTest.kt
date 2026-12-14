package me.rerere.rikkahub.data.remote.p14

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class P14R4ConversationDirectoryTest {
    private val now = "2026-12-12T05:30:00.123456Z"
    private val linked = P14R4ConversationSummary("bound-1", "entry-1", "entry", "记录", false, false, 1, now)
    private val free = P14R4ConversationSummary("free-1", null, "free", "自由", true, false, 2, now)

    @Test fun freeAndLinkedStaySeparateAndPinnedSortsFirst() = runTest {
        val requested = mutableListOf<String>()
        val api = P14R4ConversationDirectory({ folder, _ ->
            requested.add(folder)
            P14R4ConversationPage(listOf(if (folder == "entry") linked else free))
        }, { _, _ -> error("Directory must not fetch or create messages") })
        val all = api.directory("all")
        assertEquals(listOf("entry", "free"), requested)
        assertEquals(listOf(free, linked), all.conversations)
        assertNull(all.conversations.first().entryId)
        assertFalse(all.possiblyTruncated)
    }

    @Test fun serverCapIsNotReportedAsCompleteHistory() = runTest {
        val api = P14R4ConversationDirectory({ folder, _ ->
            assertEquals("free", folder)
            P14R4ConversationPage(List(P14R4ConversationDirectory.DIRECTORY_LIMIT) { free.copy(id = "free-$it") })
        }, { _, _ -> error("Unsupported") })
        assertTrue(api.directory("free").possiblyTruncated)
    }

    @Test fun rejectsWrongConversationAndMismatchedEntryBinding() = runTest {
        val api = P14R4ConversationDirectory({ _, _ -> P14R4ConversationPage(emptyList()) }, { _, offset ->
            P14R4HistoryPage(linked.id, linked.entryId, emptyList(), false, offset)
        })
        assertTrue(runCatching { api.historyPage(free, 0) }.isFailure)
        val rebound = P14R4ConversationDirectory({ _, _ -> P14R4ConversationPage(emptyList()) }, { id, offset ->
            P14R4HistoryPage(id, "not-free", emptyList(), false, offset)
        })
        assertTrue(runCatching { rebound.historyPage(free, 0) }.isFailure)
    }
    @Test fun snapshotCursorLoadsAllPagesWithoutDuplicates() = runTest {
        val requests = mutableListOf<String?>()
        val reader = P14R4ConversationDirectory({ folder, cursor ->
            assertEquals("free", folder)
            requests.add(cursor)
            val start = if (cursor == null) 0 else cursor.toInt()
            val end = minOf(start + 200, 537)
            P14R4ConversationPage((start until end).map { free.copy(id = "free-$it") },
                end < 537, if (end < 537) end.toString() else null, now)
        }, { _, _ -> error("No message mutation") })
        val result = reader.directory("free")
        assertEquals(537, result.conversations.size)
        assertEquals(537, result.conversations.map { it.id }.distinct().size)
        assertEquals(listOf(null, "200", "400"), requests)
        assertFalse(result.possiblyTruncated)
    }

    @Test fun rejectsCursorLoopsDuplicateRowsAndChangedSnapshot() = runTest {
        for (mode in listOf("loop", "duplicate", "snapshot")) {
            var calls = 0
            val reader = P14R4ConversationDirectory({ _, _ ->
                calls++
                P14R4ConversationPage(listOf(free.copy(id = if (mode == "duplicate") "same" else "id-$calls")),
                    true, if (mode == "loop") "repeat" else "next-$calls",
                    if (mode == "snapshot" && calls > 1) "changed" else now)
            }, { _, _ -> error("No history read") })
            assertTrue(mode, runCatching { reader.directory("free") }.isFailure)
            assertEquals(2, calls)
        }
    }

    @Test fun legacyShortPageRemainsCompatibleButMalformedContinuationFailsClosed() = runTest {
        val reader = P14R4ConversationDirectory({ _, _ -> P14R4ConversationPage(listOf(free)) },
            { _, _ -> error("No history") })
        assertEquals(listOf(free), reader.directory("free").conversations)
        val malformed = P14R4ConversationDirectory({ _, _ ->
            P14R4ConversationPage(emptyList(), true, "next", now)
        }, { _, _ -> error("No history") })
        assertTrue(runCatching { malformed.directory("free") }.isFailure)
    }

}
