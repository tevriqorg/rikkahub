package me.rerere.rikkahub.data.remote.p14

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class P14R4HistoryProjectionTest {
    private val attachment = P14R4Attachment("voice-1", "VOICE", "audio/mp4", "旧录音.m4a", 12L)
    private val row = P14R4HistoryMessage("imported-user-7", "entry-chat", "user", "旧消息", false, listOf(attachment), 3)

    @Test fun currentClientUuidAndImportedIdsUseExistingNativeProjection() {
        val local = Uuid.parse("d72798ab-3a27-40d2-b2cf-a31cc44b0e23")
        assertEquals(local, p14HistoryNativeId(local.toString(), "user"))
        assertEquals(p14ServerAssistantUuid("user:imported-user-7"), p14HistoryNativeId(row.id, "user"))
        assertEquals(p14ServerAssistantUuid(row.id), p14HistoryNativeId(row.id, "assistant"))
        assertNotEquals(p14HistoryNativeId(row.id, "user"), p14HistoryNativeId(row.id, "assistant"))
    }

    @Test fun historicalMediaOnlyProjectsAnOpaqueReferenceAndTombstoneRemovesIt() {
        val text = p14HistoryText(row)
        assertEquals("旧消息", text.text)
        assertEquals(P14HistoryAttachmentRef(p14HistoryAttachmentKey(row.id, attachment.id), "旧录音.m4a"),
            listOf(text).p14HistoryAttachmentRefs().single())
        assertFalse(text.metadata.toString().contains("http"))
        assertTrue(listOf(p14HistoryText(row.copy(tombstone = true))).p14HistoryAttachmentRefs().isEmpty())
        assertNotEquals(p14HistoryAttachmentKey(row.id, attachment.id), p14HistoryAttachmentKey("elsewhere", attachment.id))
    }

    @Test fun duplicateAttachmentsAreRejectedBeforePersistingAnAdoption() {
        assertTrue(runCatching { p14HistoryText(row.copy(attachments = listOf(attachment, attachment))) }.isFailure)
    }

    @Test fun editPathPreservesOpaqueIdsAndRejectsRouteSeparators() {
        assertEquals("/conversations/entry-chat/messages/imported%3F7%23r/edit",
            p14HistoricalMessagePath("entry-chat", "imported?7#r", "edit"))
        listOf(".", "..", "part/other", "part\\other").forEach { id ->
            assertTrue(runCatching { p14HistoricalMessagePath("entry-chat", id, "edit") }.isFailure)
        }
    }
}
