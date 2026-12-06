package com.qingyin.a306player.storage

import android.content.ContentResolver
import android.net.Uri
import com.qingyin.core.ncm.NcmRandomAccessSource
import java.io.FileInputStream
import java.io.IOException

/**
 * Random access over a SAF/content URI when the provider exposes a seekable file descriptor.
 * Pipe-like providers are rejected instead of pretending that seek is cheap or correct.
 */
class ContentUriRandomAccessSource(
    resolver: ContentResolver,
    private val uri: Uri
) : NcmRandomAccessSource {
    private val asset = resolver.openAssetFileDescriptor(uri, "r")
        ?: throw IOException("无法打开文件：$uri")
    private val startOffset = asset.startOffset
    private val input = FileInputStream(asset.fileDescriptor)
    private val channel = input.channel

    override val length: Long = when {
        asset.length >= 0L -> asset.length
        asset.parcelFileDescriptor.statSize >= startOffset -> asset.parcelFileDescriptor.statSize - startOffset
        else -> -1L
    }.also { if (it < 0L) closeAndThrow("文件提供方未提供可 seek 的长度：$uri") }

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, byteCount: Int): Int {
        require(position >= 0L) { "position must be non-negative" }
        require(offset >= 0 && byteCount >= 0 && offset + byteCount <= buffer.size) {
            "invalid destination range"
        }
        if (byteCount == 0) return 0
        if (position >= length) return -1
        channel.position(startOffset + position)
        return input.read(buffer, offset, minOf(byteCount.toLong(), length - position).toInt())
    }

    override fun close() {
        runCatching { input.close() }
        runCatching { asset.close() }
    }

    private fun closeAndThrow(message: String): Nothing {
        close()
        throw IOException(message)
    }
}
