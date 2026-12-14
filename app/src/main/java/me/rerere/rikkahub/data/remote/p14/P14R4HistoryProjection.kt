package me.rerere.rikkahub.data.remote.p14

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.ui.UIMessagePart
import java.util.UUID
import kotlin.uuid.Uuid

private const val HISTORY_ATTACHMENTS = "p14_history_attachments"

internal data class P14HistoryAttachmentRef(val localId: String, val fileName: String)

/** Do not change either mapping: existing Room conversations already use these native IDs. */
internal fun p14HistoryNativeId(wireId: String, role: String): Uuid = when (role) {
    "assistant" -> p14ServerAssistantUuid(wireId)
    "user" -> runCatching { Uuid.parse(wireId) }.getOrElse { p14ServerAssistantUuid("user:$wireId") }
    else -> error("Unsupported P14 history role")
}

internal fun p14HistoryAttachmentKey(messageId: String, remoteId: String): String =
    "p14-history:" + UUID.nameUUIDFromBytes("${messageId.length}:$messageId$remoteId".toByteArray(Charsets.UTF_8))

internal fun p14HistoryText(row: P14R4HistoryMessage): UIMessagePart.Text {
    if (row.tombstone) return UIMessagePart.Text("消息已删除")
    val refs = row.attachments.map { attachment ->
        require(attachment.id.isNotBlank() && attachment.id != "." && attachment.id != ".." &&
            '/' !in attachment.id && attachment.byteSize >= 0L) { "Invalid historical attachment" }
        buildJsonObject {
            put("id", p14HistoryAttachmentKey(row.id, attachment.id))
            put("name", attachment.fileName.take(180).ifBlank { "附件" })
        }
    }
    require(refs.distinctBy { it["id"] }.size == refs.size) { "Duplicate historical attachment" }
    return UIMessagePart.Text(row.body, metadata = if (refs.isEmpty()) null else
        buildJsonObject { put(HISTORY_ATTACHMENTS, JsonArray(refs)) })
}

internal fun List<UIMessagePart>.p14HistoryAttachmentRefs(): List<P14HistoryAttachmentRef> =
    filterIsInstance<UIMessagePart.Text>().flatMap { part ->
        (part.metadata?.get(HISTORY_ATTACHMENTS) as? JsonArray).orEmpty().mapNotNull { raw ->
            val item = raw as? JsonObject ?: return@mapNotNull null
            val id = (item["id"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.startsWith("p14-history:") } ?: return@mapNotNull null
            val name = (item["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            P14HistoryAttachmentRef(id, name)
        }
    }.distinctBy { it.localId }
