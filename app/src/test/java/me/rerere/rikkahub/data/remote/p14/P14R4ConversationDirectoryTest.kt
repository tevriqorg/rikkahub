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
        val api = P14R4ConversationDirectory({ folder ->
            requested.add(folder)
            listOf(if (folder == "entry") linked else free)
        }, { _, _ -> error("Directory must not fetch or create messages") })
        val all = api.directory("all")
        assertEquals(listOf("entry", "free"), requested)
        assertEquals(listOf(free, linked), all.conversations)
        assertNull(all.conversations.first().entryId)
        assertFalse(all.possiblyTruncated)
    }

    @Test fun serverCapIsNotReportedAsCompleteHistory() = runTest {
        val api = P14R4ConversationDirectory({ folder ->
            assertEquals("free", folder)
            List(P14R4ConversationDirectory.DIRECTORY_LIMIT) { free.copy(id = "free-$it") }
        }, { _, _ -> error("Unsupported") })
        assertTrue(api.directory("free").possiblyTruncated)
    }

    @Test fun rejectsWrongConversationAndMismatchedEntryBinding() = runTest {
        val api = P14R4ConversationDirectory({ emptyList() }, { _, offset ->
            P14R4HistoryPage(linked.id, linked.entryId, emptyList(), false, offset)
        })
        assertTrue(runCatching { api.historyPage(free, 0) }.isFailure)
        val rebound = P14R4ConversationDirectory({ emptyList() }, { id, offset ->
            P14R4HistoryPage(id, "not-free", emptyList(), false, offset)
        })
        assertTrue(runCatching { rebound.historyPage(free, 0) }.isFailure)
    }
}
