package me.rerere.rikkahub.data.remote.p14

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
internal data class P14R4ConversationSummary(
    @SerialName("conversation_id") val id: String,
    @SerialName("entry_id") val entryId: String? = null,
    val folder: String,
    val title: String,
    val pinned: Boolean,
    val archived: Boolean,
    @SerialName("message_count") val messageCount: Int,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
internal data class P14R4ConversationPage(
    val items: List<P14R4ConversationSummary>,
    @SerialName("has_more") val hasMore: Boolean? = null,
    @SerialName("next_cursor") val nextCursor: String? = null,
    @SerialName("snapshot_at") val snapshotAt: String? = null,
)

@Serializable
internal data class P14R4HistoryMessage(
    @SerialName("message_id") val id: String,
    @SerialName("conversation_id") val conversationId: String,
    val role: String,
    @SerialName("body_text") val body: String,
    val tombstone: Boolean,
    val attachments: List<P14R4Attachment> = emptyList(),
    val revision: Int? = null,
)

@Serializable
internal data class P14R4HistoryPage(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("entry_id") val entryId: String? = null,
    val items: List<P14R4HistoryMessage>,
    @SerialName("has_more") val hasMore: Boolean,
    @SerialName("next_offset") val nextOffset: Int,
)

internal data class P14R4DrawerDirectory(
    val conversations: List<P14R4ConversationSummary>,
    val possiblyTruncated: Boolean,
)

internal class P14R4ConversationDirectory(
    private val list: suspend (String, String?) -> P14R4ConversationPage,
    private val history: suspend (String, Int) -> P14R4HistoryPage,
) {
    suspend fun directory(scope: String): P14R4DrawerDirectory {
        require(scope in setOf("all", "entry", "free"))
        val folders = if (scope == "all") listOf("entry", "free") else listOf(scope)
        var capped = false
        val seen = mutableSetOf<String>()
        val rows = folders.flatMap { folder ->
            val collected = mutableListOf<P14R4ConversationSummary>()
            val cursors = mutableSetOf<String>()
            var cursor: String? = null
            var snapshot: String? = null
            do {
                val page = list(folder, cursor)
                require(page.items.size <= DIRECTORY_LIMIT)
                require(page.items.all {
                    it.id.isNotBlank() && it.folder == folder && !it.archived &&
                        seen.add(it.id) && (if (folder == "free") it.entryId == null else !it.entryId.isNullOrBlank())
                })
                collected.addAll(page.items)
                if (page.hasMore == null) {
                    // Original M1 ignores the opt-in query. Never call its first page repeatedly.
                    require(cursor == null && page.nextCursor == null)
                    capped = capped || page.items.size == DIRECTORY_LIMIT
                    break
                }
                require(!page.snapshotAt.isNullOrBlank())
                if (snapshot == null) snapshot = page.snapshotAt else require(snapshot == page.snapshotAt)
                if (page.hasMore) {
                    require(page.items.isNotEmpty() && !page.nextCursor.isNullOrBlank())
                    require(cursors.add(page.nextCursor)) { "Repeated directory cursor" }
                    cursor = page.nextCursor
                } else {
                    require(page.nextCursor == null)
                    cursor = null
                }
            } while (cursor != null)
            collected
        }
        return P14R4DrawerDirectory(rows.sortedWith(
            compareByDescending<P14R4ConversationSummary> { it.pinned }
                .thenByDescending { Instant.parse(it.updatedAt) }
                .thenByDescending { it.id },
        ), capped)
    }

    suspend fun historyPage(conversation: P14R4ConversationSummary, offset: Int): P14R4HistoryPage {
        require(offset >= 0)
        return history(conversation.id, offset).also { page ->
            require(page.conversationId == conversation.id && page.entryId == conversation.entryId)
            require(page.nextOffset == offset + page.items.size && (!page.hasMore || page.items.isNotEmpty()))
            require(page.items.all { it.conversationId == conversation.id && it.id.isNotBlank() })
            require(page.items.map { it.id }.distinct().size == page.items.size)
        }
    }

    companion object { const val DIRECTORY_LIMIT = 200 }
}
