package com.qingyin.a306player.data

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The normal-media half of the unified import. SAF folders are scanned by LibraryIndexer. */
object MediaStoreImporter {
    suspend fun read(context: Context, generation: Long): List<LocalTrackEntity> = withContext(Dispatchers.IO) {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_MODIFIED,
            MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.BITRATE,
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.SIZE} > 0"
        val supported = setOf("flac", "mp3", "wav", "ogg", "oga", "opus")
        val result = ArrayList<LocalTrackEntity>()
        context.contentResolver.query(collection, projection, selection, null, "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE")?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val modifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
            val pathColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.RELATIVE_PATH)
            val bitrateColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.BITRATE)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameColumn)?.takeIf { it.isNotBlank() } ?: continue
                val extension = name.substringAfterLast('.', "").lowercase()
                if (extension !in supported) continue
                val id = cursor.getLong(idColumn)
                val title = cursor.getString(titleColumn)?.takeIf { it.isNotBlank() && it != "<unknown>" }
                    ?: name.substringBeforeLast('.')
                val artist = cursor.getString(artistColumn)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "未知艺人"
                val album = cursor.getString(albumColumn)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "未知专辑"
                val format = when (extension) {
                    "oga" -> "OGG"
                    "opus" -> "OPUS"
                    else -> extension.uppercase()
                }
                result += LocalTrackEntity(
                    documentUri = ContentUris.withAppendedId(collection, id).toString(),
                    treeUri = MEDIASTORE_TREE,
                    documentId = id.toString(),
                    relativePath = cursor.getString(pathColumn).orEmpty(),
                    fileName = name,
                    extension = extension,
                    title = title,
                    artist = artist,
                    album = album,
                    format = format,
                    sampleRate = null,
                    bitDepth = null,
                    channels = null,
                    bitrateKbps = cursor.getInt(bitrateColumn).takeIf { it > 0 }?.div(1000),
                    durationMs = cursor.getLong(durationColumn).takeIf { it > 0 },
                    musicId = id,
                    lyricUri = null,
                    sizeBytes = cursor.getLong(sizeColumn),
                    lastModified = cursor.getLong(modifiedColumn),
                    scanGeneration = generation,
                    readable = true,
                    errorMessage = null,
                )
            }
        }
        result
    }
}
