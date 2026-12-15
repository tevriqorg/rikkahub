package me.rerere.ai.provider.providers.openai

import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.ui.StreamChunkHandler
import me.rerere.ai.ui.UIMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class P14SnapshotStreamTest {
    @Test
    fun snapshotRewritesSameMessageAndFinalRemainsExact() {
        val decoder = ChatCompletionsStreamDecoder(allowP14Snapshots = true)
        val handler = StreamChunkHandler()
        var messages = listOf(UIMessage.user("hello"))
        fun send(data: String) {
            decoder.accept(SseEvent(id = null, event = null, data = data)).chunks.forEach {
                messages = handler.handle(messages, it)
            }
        }
        fun snapshot(text: String) {
            send("""{"id":"live","model":"p14-hermes","choices":[{"delta":{"p14_text_snapshot":"$text"}}]}""")
        }
        snapshot("收到")
        assertEquals("收到", messages.last().toText())
        snapshot("收到，正在查")
        assertEquals("收到，正在查", messages.last().toText())
        snapshot("已经核实")
        assertEquals("已经核实", messages.last().toText())
        snapshot("")
        assertEquals("", messages.last().toText())
        send("""{"id":"live","model":"p14-hermes","choices":[{"delta":{"p14_text_snapshot":"最终答复。","p14_snapshot_final":"1"}}]}""")
        send("""{"id":"final","model":"p14-hermes","choices":[{"delta":{},"finish_reason":"stop"}]}""")
        send("[DONE]")
        assertEquals(2, messages.size)
        assertEquals("最终答复。", messages.last().toText())
        assertNotNull(messages.last().finishedAt)
    }

    @Test
    fun legacyServerStillAppendsOrdinaryContent() {
        val decoder = ChatCompletionsStreamDecoder(allowP14Snapshots = true)
        val handler = StreamChunkHandler()
        var messages = listOf(UIMessage.user("hello"))
        listOf("a", "b").forEach { text ->
            decoder.accept(SseEvent(id = null, event = null,
                data = """{"id":"legacy","choices":[{"delta":{"content":"$text"}}]}""")).chunks.forEach {
                messages = handler.handle(messages, it)
            }
        }
        assertEquals("ab", messages.last().toText())
    }
}
