package me.rerere.rikkahub.data.remote.p14

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.File
import java.io.RandomAccessFile

/** Shared by the existing durable encrypted uploader and native resumable Entry media. */
internal class P14R4FileSliceRequestBody(private val file: File, private val offset: Long, private val length: Long) : RequestBody() {
    override fun contentType() = "application/octet-stream".toMediaType()
    override fun contentLength() = length
    override fun writeTo(sink: BufferedSink) {
        RandomAccessFile(file, "r").use { input ->
            input.seek(offset)
            var remaining = length
            val buffer = ByteArray(1024 * 1024)
            while (remaining > 0) {
                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                check(count > 0) { "Attachment ended during upload" }
                sink.write(buffer, 0, count)
                remaining -= count
            }
        }
    }
}
