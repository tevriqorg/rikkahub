package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import me.rerere.rikkahub.data.remote.p14.P14R4ConversationDirectory
import me.rerere.rikkahub.data.remote.p14.P14R4ConversationSummary
import me.rerere.rikkahub.data.remote.p14.P14R4HistoryMessage

/** History is read-only until the existing native provider is bound to this exact server ID. */
@Composable
internal fun P14R4SyncedHistoryDialog(
    summary: P14R4ConversationSummary,
    reader: P14R4ConversationDirectory,
    onClose: () -> Unit,
) {
    var rows by remember(summary, reader) { mutableStateOf(emptyList<P14R4HistoryMessage>()) }
    var offset by remember(summary, reader) { mutableStateOf(0) }
    var hasMore by remember(summary, reader) { mutableStateOf(false) }
    var error by remember(summary, reader) { mutableStateOf(false) }
    var loading by remember(summary, reader) { mutableStateOf(true) }
    var request by remember(summary, reader) { mutableStateOf(0) }
    LaunchedEffect(summary, reader, request) {
        try {
            val page = reader.historyPage(summary, offset)
            rows = (rows + page.items).distinctBy { it.id }
            offset = page.nextOffset
            hasMore = page.hasMore
            error = false
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = true }
        finally { loading = false }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(summary.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (summary.entryId == null) "自由对话 · 同步历史" else "关联记录 · 同步历史")
                LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(rows, key = { it.id }) { message ->
                        val author = when (message.role) { "user" -> "你"; "assistant" -> "AI"; else -> "记录" }
                        Column {
                            Text(author, style = MaterialTheme.typography.labelLarge)
                            Text(if (message.tombstone) "消息已删除" else message.body)
                            if (!message.tombstone && message.attachments.isNotEmpty()) {
                                Text(message.attachments.joinToString("、") { it.fileName }, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                if (!loading && !error && rows.isEmpty()) Text("这段对话还没有消息")
                if (loading) Text("正在读取历史…")
                if (error || hasMore) TextButton(enabled = !loading, onClick = { loading = true; request++ }) {
                    Text(if (error) "重试" else "加载更早消息")
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } },
    )
}
