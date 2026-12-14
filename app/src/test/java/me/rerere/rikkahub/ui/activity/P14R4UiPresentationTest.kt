package me.rerere.rikkahub.ui.activity

import me.rerere.rikkahub.data.remote.p14.P14R4Attachment
import me.rerere.rikkahub.data.remote.p14.P14R4Entry
import me.rerere.rikkahub.data.remote.p14.P14R4LocalEntry
import me.rerere.rikkahub.data.remote.p14.P14R4MediaItem
import me.rerere.rikkahub.data.remote.p14.P14R4MediaState
import me.rerere.rikkahub.data.remote.p14.P14R4Tag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class P14R4UiPresentationTest {
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 14)

    private fun entry(
        id: String,
        title: String,
        body: String = "",
        updatedAt: String = "2026-12-14T08:00:00Z",
        pinned: Boolean = false,
        completed: Boolean = false,
        archived: Boolean = false,
        trashed: Boolean = false,
        dueAt: String? = null,
        tags: List<P14R4Tag> = emptyList(),
        attachments: List<P14R4Attachment> = emptyList(),
    ) = P14R4LocalEntry(
        server = P14R4Entry(
            id = id,
            title = title,
            body = body,
            updatedAt = updatedAt,
            tags = tags,
            attachments = attachments,
            completed = completed,
            pinned = pinned,
            archived = archived,
            trashed = trashed,
            dueAt = dueAt,
        ),
    )

    @Test
    fun dueBadgeClassifiesOverdueTodayTomorrowWeekdayAndLater() {
        assertNull(p14R4DueBadge(null, today, zone))
        assertNull(p14R4DueBadge("not-a-date", today, zone))

        val overdue = p14R4DueBadge("2026-12-12T00:00:00Z", today, zone)!!
        assertEquals(P14R4DueKind.OVERDUE, overdue.kind)
        assertEquals("12月12日", overdue.label)

        val yesterday = p14R4DueBadge("2026-12-13T00:00:00Z", today, zone)!!
        assertEquals(P14R4DueKind.OVERDUE, yesterday.kind)
        assertEquals("昨天", yesterday.label)

        val dueToday = p14R4DueBadge("2026-12-14T15:00:00Z", today, zone)!!
        assertEquals(P14R4DueKind.TODAY, dueToday.kind)
        assertEquals("今天", dueToday.label)

        val tomorrow = p14R4DueBadge("2026-12-15T00:00:00Z", today, zone)!!
        assertEquals(P14R4DueKind.SOON, tomorrow.kind)
        assertEquals("明天", tomorrow.label)

        val saturday = p14R4DueBadge("2026-12-19T00:00:00Z", today, zone)!!
        assertEquals(P14R4DueKind.SOON, saturday.kind)
        assertEquals("周六", saturday.label)

        val nextYear = p14R4DueBadge("2027-01-05T00:00:00Z", today, zone)!!
        assertEquals(P14R4DueKind.LATER, nextYear.kind)
        assertEquals("2027/1/5", nextYear.label)
    }

    @Test
    fun groupEntriesSplitsPinnedTodayInboxAndCompletedInTickTickOrder() {
        val rows = listOf(
            entry("e-done", "Done item", completed = true, pinned = true),
            entry("e-later", "No due date"),
            entry("e-today", "Today item", dueAt = "2026-12-14T12:00:00Z"),
            entry("e-overdue", "Overdue item", dueAt = "2026-12-10T00:00:00Z"),
            entry("e-pin", "Pinned item", pinned = true, dueAt = "2026-12-14T09:00:00Z"),
        )
        val sections = p14R4GroupEntries(rows, today, zone)
        assertEquals(listOf("pinned", "today", "later", "completed"), sections.map { it.key })
        assertEquals(listOf("e-pin"), sections[0].entries.map { it.server.id })
        assertTrue(sections[0].isPinned)
        assertEquals(listOf("e-today", "e-overdue"), sections[1].entries.map { it.server.id })
        assertEquals(listOf("e-later"), sections[2].entries.map { it.server.id })
        assertEquals(listOf("e-done"), sections[3].entries.map { it.server.id })
    }

    @Test
    fun filterAndSortRespectsBucketTagSearchAndSortModes() {
        val rows = listOf(
            entry("1", "Beta note", body = "Check Tokyo cafe", updatedAt = "2026-12-14T09:00:00Z", dueAt = "2026-12-20T00:00:00Z", tags = listOf(P14R4Tag("研究", "ai"))),
            entry("2", "Alpha task", body = "Buy battery", updatedAt = "2026-12-14T07:00:00Z", dueAt = "2026-12-15T00:00:00Z", tags = listOf(P14R4Tag("待办", "manual"))),
            entry("3", "Pinned top", updatedAt = "2026-12-13T07:00:00Z", pinned = true),
            entry("4", "Archived item", archived = true),
            entry("5", "Trashed item", trashed = true),
        )

        val inboxUpdated = p14R4FilterAndSortEntries(rows, "inbox", null, "", P14R4SortMode.UPDATED_DESC, zone)
        assertEquals(listOf("3", "1", "2"), inboxUpdated.map { it.server.id })

        val inboxDue = p14R4FilterAndSortEntries(rows, "inbox", null, "", P14R4SortMode.DUE_ASC, zone)
        assertEquals(listOf("3", "2", "1"), inboxDue.map { it.server.id })

        val inboxTitle = p14R4FilterAndSortEntries(rows, "inbox", null, "", P14R4SortMode.TITLE_ASC, zone)
        assertEquals(listOf("3", "2", "1"), inboxTitle.map { it.server.id })

        val byTag = p14R4FilterAndSortEntries(rows, "inbox", "研究", "", P14R4SortMode.UPDATED_DESC, zone)
        assertEquals(listOf("1"), byTag.map { it.server.id })

        val byHashQuery = p14R4FilterAndSortEntries(rows, "inbox", null, "#待办", P14R4SortMode.UPDATED_DESC, zone)
        assertEquals(listOf("2"), byHashQuery.map { it.server.id })

        val byBodyQuery = p14R4FilterAndSortEntries(rows, "inbox", null, "tokyo", P14R4SortMode.UPDATED_DESC, zone)
        assertEquals(listOf("1"), byBodyQuery.map { it.server.id })

        assertEquals(listOf("4"), p14R4FilterAndSortEntries(rows, "archive", null, "", P14R4SortMode.UPDATED_DESC, zone).map { it.server.id })
        assertEquals(listOf("5"), p14R4FilterAndSortEntries(rows, "trash", null, "", P14R4SortMode.UPDATED_DESC, zone).map { it.server.id })
    }

    @Test
    fun formattersAndMediaCollectionMergeLocalAndRemoteWithoutDuplicates() {
        assertEquals("512 B", p14R4FormatBytes(512))
        assertEquals("42 KB", p14R4FormatBytes(42 * 1024))
        assertEquals("1.5 MB", p14R4FormatBytes(1_572_864))
        assertEquals("0:18", p14R4FormatDuration(18_400))
        assertEquals("2:05", p14R4FormatDuration(125_000))
        assertEquals("line one line two", p14R4BodyPreviewLine("  line one \n\n line two "))

        val state = P14R4MediaState(
            draftId = "d1",
            items = listOf(
                P14R4MediaItem(id = "a1", entryId = "e1", locator = "file:///tmp/1.jpg", kind = "SCAN", mime = "image/jpeg", name = "scan.jpg", bytes = 2048, sha256 = "abc", phase = "PENDING"),
                P14R4MediaItem(id = "a2", entryId = "e1", locator = "file:///tmp/2.m4a", kind = "VOICE", mime = "audio/mp4", name = "voice.m4a", bytes = 4096, sha256 = "def", durationMs = 15_000, phase = "BOUND"),
                P14R4MediaItem(id = "a3", entryId = "e1", locator = null, kind = "FILE", mime = "application/pdf", name = "removed.pdf", bytes = 100, wanted = false, phase = "REMOVED"),
            ),
        )
        val remote = listOf(
            P14R4Attachment(id = "a2", kind = "VOICE", mimeType = "audio/mp4", fileName = "voice.m4a", byteSize = 4096, durationMs = 15_000),
            P14R4Attachment(id = "a4", kind = "FILE", mimeType = "application/pdf", fileName = "spec.pdf", byteSize = 10_240),
        )

        val collected = p14R4CollectMedia("e1", state, remote)
        assertEquals(listOf("a1", "a2", "a4"), collected.map { it.id })
        assertTrue(collected[0].isImage && collected[0].isScan)
        assertEquals("待同步", collected[0].statusNote)
        assertTrue(collected[1].isVoice)
        assertNull(collected[1].statusNote)
        assertFalse(collected[2].isImage || collected[2].isVoice)

        val row = entry("e1", "With media", attachments = remote)
        assertTrue(p14R4HasVoiceAttachment(row, state.items))
        assertTrue(p14R4HasNonVoiceAttachment(row, state.items))
    }
}
