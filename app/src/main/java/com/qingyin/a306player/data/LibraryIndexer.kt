package com.qingyin.a306player.data

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import com.qingyin.a306player.storage.ContentUriRandomAccessSource
import com.qingyin.core.ncm.AudioMetadata
import com.qingyin.core.ncm.AudioMetadataInspector
import com.qingyin.core.ncm.NcmHeaderParser
import com.qingyin.core.ncm.NcmPayloadFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.coroutineContext

data class ScanProgress(
    val treeName: String,
    val processed: Int,
    val discovered: Int,
    val currentName: String
)

class LibraryIndexer(
    private val resolver: ContentResolver,
    private val database: MusicLibraryDatabase
) {
    private val audioExtensions = setOf("ncm", "flac", "mp3", "wav", "ogg", "oga", "opus")

    suspend fun scanAll(onProgress: suspend (ScanProgress) -> Unit) = withContext(Dispatchers.IO) {
        // MediaStore rows are imported separately and have no DocumentsContract tree.
        val trees = database.musicTreeDao().all().filter { it.treeUri != MEDIASTORE_TREE }
        for (tree in trees) {
            coroutineContext.ensureActive()
            scanTree(tree, onProgress)
        }
    }

    private suspend fun scanTree(tree: MusicTreeEntity, onProgress: suspend (ScanProgress) -> Unit) {
        val generation = System.currentTimeMillis()
        val treeUri = Uri.parse(tree.treeUri)
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val state = ScanState(tree.displayName)
        scanDirectory(treeUri, rootId, "", generation, state, onProgress)
        coroutineContext.ensureActive()
        database.localTrackDao().deleteNotInGeneration(tree.treeUri, generation)
        database.musicTreeDao().markScanned(tree.treeUri, System.currentTimeMillis())
    }

    private suspend fun scanDirectory(
        treeUri: Uri,
        directoryId: String,
        relativeDirectory: String,
        generation: Long,
        state: ScanState,
        onProgress: suspend (ScanProgress) -> Unit
    ) {
        coroutineContext.ensureActive()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, directoryId)
        val entries = queryChildren(childrenUri)
        val lrcByBaseName = entries.asSequence()
            .filter { !it.isDirectory && it.name.extensionLower() == "lrc" }
            .associateBy { it.name.substringBeforeLast('.', it.name).lowercase(Locale.ROOT) }
        val audioEntries = entries.filter { !it.isDirectory && it.name.extensionLower() in audioExtensions }
        state.discovered += audioEntries.size
        val pending = ArrayList<LocalTrackEntity>(50)

        for (entry in audioEntries) {
            coroutineContext.ensureActive()
            val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.documentId)
            val uriString = documentUri.toString()
            val relativePath = listOf(relativeDirectory, entry.name).filter { it.isNotEmpty() }.joinToString("/")
            val lyric = lrcByBaseName[entry.name.substringBeforeLast('.', entry.name).lowercase(Locale.ROOT)]
            val existing = database.localTrackDao().find(uriString)
            val track = if (
                existing != null && existing.readable &&
                entry.sizeBytes >= 0L && entry.lastModified > 0L &&
                existing.sizeBytes == entry.sizeBytes && existing.lastModified == entry.lastModified
            ) {
                existing.copy(
                    treeUri = treeUri.toString(),
                    relativePath = relativePath,
                    lyricUri = lyric?.asUri(treeUri)?.toString(),
                    scanGeneration = generation
                )
            } else {
                inspectEntry(treeUri, entry, relativePath, lyric, generation)
            }
            pending += track
            state.processed++
            if (pending.size >= 50) {
                database.localTrackDao().upsertAll(pending.toList())
                pending.clear()
            }
            val now=android.os.SystemClock.elapsedRealtime()
            if(now-state.lastProgress>=150 || state.processed==state.discovered) {
                onProgress(ScanProgress(state.treeName, state.processed, state.discovered, entry.name))
                state.lastProgress=now
            }
        }
        if (pending.isNotEmpty()) database.localTrackDao().upsertAll(pending)

        entries.filter { it.isDirectory }.forEach { directory ->
            scanDirectory(
                treeUri,
                directory.documentId,
                listOf(relativeDirectory, directory.name).filter { it.isNotEmpty() }.joinToString("/"),
                generation,
                state,
                onProgress
            )
        }
    }

    private fun inspectEntry(
        treeUri: Uri,
        entry: DocumentEntry,
        relativePath: String,
        lyric: DocumentEntry?,
        generation: Long
    ): LocalTrackEntity {
        val uri = entry.asUri(treeUri)
        val fallbackTitle = entry.name.substringBeforeLast('.', entry.name)
        return try {
            var musicId: Long? = null
            var hint: AudioMetadata? = null
            val metadata = when (entry.name.extensionLower()) {
                "ncm" -> {
                    ContentUriRandomAccessSource(resolver, uri).use { source ->
                        val container = NcmHeaderParser.parse(source)
                        musicId = container.info.metadata.musicId
                        hint = AudioMetadata(
                            title = container.info.metadata.title,
                            artist = container.info.metadata.artist,
                            album = container.info.metadata.album,
                            format = container.info.payloadFormat
                        )
                        AudioMetadataInspector.inspect(container.payloadSource(), entry.name, hint)
                    }
                }
                else -> ContentUriRandomAccessSource(resolver, uri).use { source ->
                    AudioMetadataInspector.inspect(source, entry.name)
                }
            }
            LocalTrackEntity(
                documentUri = uri.toString(),
                treeUri = treeUri.toString(),
                documentId = entry.documentId,
                relativePath = relativePath,
                fileName = entry.name,
                extension = entry.name.extensionLower(),
                title = metadata.title?.takeIf { it.isNotBlank() } ?: fallbackTitle,
                artist = metadata.artist.orEmpty(),
                album = metadata.album.orEmpty(),
                format = metadata.format.displayName,
                sampleRate = metadata.sampleRate,
                bitDepth = metadata.bitDepth,
                channels = metadata.channels,
                bitrateKbps = metadata.bitrateKbps,
                durationMs = metadata.durationMs,
                musicId = musicId,
                lyricUri = lyric?.asUri(treeUri)?.toString(),
                sizeBytes = entry.sizeBytes,
                lastModified = entry.lastModified,
                scanGeneration = generation,
                readable = true,
                errorMessage = null
            )
        } catch (error: Throwable) {
            LocalTrackEntity(
                documentUri = uri.toString(),
                treeUri = treeUri.toString(),
                documentId = entry.documentId,
                relativePath = relativePath,
                fileName = entry.name,
                extension = entry.name.extensionLower(),
                title = fallbackTitle,
                artist = "",
                album = "",
                format = entry.name.extensionLower().uppercase(Locale.ROOT),
                sampleRate = null,
                bitDepth = null,
                channels = null,
                bitrateKbps = null,
                durationMs = null,
                musicId = null,
                lyricUri = lyric?.asUri(treeUri)?.toString(),
                sizeBytes = entry.sizeBytes,
                lastModified = entry.lastModified,
                scanGeneration = generation,
                readable = false,
                errorMessage = (error.message ?: error::class.java.simpleName).take(240)
            )
        }
    }

    private fun queryChildren(childrenUri: Uri): List<DocumentEntry> {
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val result = ArrayList<DocumentEntry>()
        resolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modifiedIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIndex) ?: continue
                result += DocumentEntry(
                    documentId = cursor.getString(idIndex),
                    name = name,
                    isDirectory = cursor.getString(mimeIndex) == DocumentsContract.Document.MIME_TYPE_DIR,
                    sizeBytes = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else -1L,
                    lastModified = if (modifiedIndex >= 0 && !cursor.isNull(modifiedIndex)) cursor.getLong(modifiedIndex) else -1L
                )
            }
        } ?: throw IllegalStateException("无法枚举目录：$childrenUri（授权失效或 SD 卡不可用）")
        return result
    }

    private data class ScanState(val treeName: String, var processed: Int = 0, var discovered: Int = 0, var lastProgress: Long = 0)

    private data class DocumentEntry(
        val documentId: String,
        val name: String,
        val isDirectory: Boolean,
        val sizeBytes: Long,
        val lastModified: Long
    ) {
        fun asUri(treeUri: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
    }

    private fun String.extensionLower(): String = substringAfterLast('.', "").lowercase(Locale.ROOT)
}
