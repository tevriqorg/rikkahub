package me.rerere.rikkahub.data.remote.p14

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

@Serializable
internal data class P14R4ReplayEvent(
    @SerialName("sync_seq") val seq: Long,
    @SerialName("entity_id") val id: String,
    @SerialName("entity_type") val entityType: String,
    @SerialName("event_type") val eventType: String,
    @SerialName("occurred_at") val occurredAt: String,
    val payload: JsonObject,
)

@Serializable
internal data class P14R4ReplayPage(
    val events: List<P14R4ReplayEvent>,
    @SerialName("next_after") val next: Long,
    val watermark: Long,
    @SerialName("has_more") val hasMore: Boolean,
)

internal data class P14R4ReplayChange(val id: String, val occurredAt: String, val entry: P14R4Entry?)

/** The authenticated HTTP log is the authority, including when live push is unavailable. */
internal class P14R4EntryReplay(
    private val store: P14R4EntryStore,
    private val fetch: suspend (Long) -> P14R4ReplayPage,
    private val detail: suspend (String) -> P14R4Entry,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Limit each foreground pass while always checkpointing completed pages. */
    suspend fun catchUp(maxPages: Int = 4) {
        repeat(maxPages) {
            val after = store.replayCursor()
            val page = fetch(after)
            require(page.events.zipWithNext().all { (first, second) -> first.seq < second.seq })
            require(page.events.all { it.seq > after && it.seq <= page.watermark })
            require(page.next == (page.events.lastOrNull()?.seq ?: after))
            require(page.watermark >= page.next && page.hasMore == (page.next < page.watermark))
            require(!page.hasMore || page.next > after)

            // A sequence may have server-side gaps. Trust the ordered HTTP page, not a WS frame
            // or a guessed cursor. Coalesce repeated changes to the same row in this page.
            val changes = page.events.filter { it.entityType == "entry" }
                .associateBy { it.id }.values.map { event ->
                    val entry = if (event.eventType == "entry.deleted") null else {
                        val obj = event.payload["entry"] as? JsonObject
                        val typed = obj?.takeIf {
                            listOf("entry_id", "title", "body_text", "updated_at", "completed", "pinned",
                                "archived", "trashed", "tags", "subtasks", "attachments").all { key -> key in it }
                        }?.let { json.decodeFromJsonElement<P14R4Entry>(it) }

                        typed ?: try {
                            detail(event.id)
                        } catch (failure: P14R4HttpFailure) {
                            if (failure.status == 404) null else throw failure
                        }
                    }
                    require(entry == null || entry.id == event.id)
                    P14R4ReplayChange(event.id, event.occurredAt, entry)
                }
            if (store.applyReplay(after, page.next, changes) && !page.hasMore) return
        }
    }
}
