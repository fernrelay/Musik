package com.qingyin.a306player.storage

import android.content.ContentResolver
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.qingyin.core.ncm.NcmHeaderParser
import com.qingyin.core.ncm.NcmRandomAccessReader
import java.io.IOException

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class NcmDataSource(
    private val sourceFactory: (Uri) -> ContentUriRandomAccessSource
) : BaseDataSource(false) {
    private var source: ContentUriRandomAccessSource? = null
    private var reader: NcmRandomAccessReader? = null
    private var uri: Uri? = null
    private var logicalPosition = 0L
    private var bytesRemaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        close()
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        val contentSource = sourceFactory(dataSpec.uri)
        try {
            val container = NcmHeaderParser.parse(contentSource)
            val position = dataSpec.position
            if (position < 0L || position > container.payloadLength) {
                container.close()
                throw IOException("NCM seek 超出音频逻辑范围：$position / ${container.payloadLength}")
            }
            source = contentSource
            reader = container.openReader()
            logicalPosition = position
            val requested = dataSpec.length
            bytesRemaining = if (requested == C.LENGTH_UNSET.toLong()) {
                container.payloadLength - position
            } else {
                minOf(requested.coerceAtLeast(0L), container.payloadLength - position)
            }
            transferStarted(dataSpec)
            opened = true
            return bytesRemaining
        } catch (error: Throwable) {
            runCatching { contentSource.close() }
            throw error
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        require(offset >= 0 && length >= 0 && offset + length <= buffer.size) {
            "invalid destination range"
        }
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val count = minOf(length.toLong(), bytesRemaining).toInt()
        val n = reader?.readAt(logicalPosition, buffer, offset, count)
            ?: throw IOException("NCM DataSource 尚未 open")
        if (n <= 0) throw IOException("NCM 音频载荷提前结束：$logicalPosition")
        logicalPosition += n
        bytesRemaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (opened) {
            transferEnded()
            opened = false
        }
        reader?.close()
        reader = null
        source?.close()
        source = null
        uri = null
        logicalPosition = 0L
        bytesRemaining = 0L
    }

    class Factory(private val resolver: ContentResolver) : DataSource.Factory {
        override fun createDataSource(): DataSource = NcmDataSource { uri ->
            ContentUriRandomAccessSource(resolver, uri)
        }
    }
}
