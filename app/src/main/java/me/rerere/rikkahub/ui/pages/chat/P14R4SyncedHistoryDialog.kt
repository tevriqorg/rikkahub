package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.remote.p14.P14R4ConversationDirectory
import me.rerere.rikkahub.data.remote.p14.P14R4ConversationSummary
import me.rerere.rikkahub.data.remote.p14.P14R4HistoryMessage

/** Preview remains available when exact-ID continuation has not been confirmed by this endpoint. */
@Composable
internal fun P14R4SyncedHistoryDialog(
    summary: P14R4ConversationSummary,
    reader: P14R4ConversationDirectory,
    onContinue: suspend () -> Unit,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    var openError by remember { mutableStateOf(false) }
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
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = true
        } finally {
            loading = false
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(summary.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (summary.entryId == null) "自由对话 · 同步历史" else "关联记录 · 同步历史",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (openError) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "暂时无法安全续聊，请检查连接和 P14 助手后重试",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(rows, key = { it.id }) { message ->
                        val isUser = message.role == "user"
                        val author = when (message.role) {
                            "user" -> "你"
                            "assistant" -> "AI"
                            else -> "记录"
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isUser) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = author,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = if (message.tombstone) "消息已删除" else message.body,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (!message.tombstone && message.attachments.isNotEmpty()) {
                                    Text(
                                        text = message.attachments.joinToString("、") { it.fileName },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                if (!loading && !error && rows.isEmpty()) {
                    Text(
                        text = "这段对话还没有消息",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (loading) {
                    Text(
                        text = "正在读取历史…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (error || hasMore) {
                    TextButton(enabled = !loading, onClick = { loading = true; request++ }) {
                        Text(if (error) "重试" else "加载更早消息")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !opening,
                onClick = {
                    opening = true
                    scope.launch {
                        try {
                            onContinue()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            openError = true
                        } finally {
                            opening = false
                        }
                    }
                },
            ) {
                Text(if (opening) "正在打开…" else "继续和 AI 聊")
            }
        },
        dismissButton = {
            TextButton(onClick = onClose) { Text("关闭") }
        },
    )
}
