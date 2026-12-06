package com.qingyin.a306player.matching

import com.qingyin.a306player.data.LocalAssociationEntity
import com.qingyin.a306player.data.LocalTrackEntity
import com.qingyin.a306player.data.MusicLibraryDatabase

class LocalAssociationRepository(private val database: MusicLibraryDatabase) {
    suspend fun saveManual(reference: CloudTrackReference, track: LocalTrackEntity) {
        database.localAssociationDao().upsert(
            LocalAssociationEntity(
                referenceKey = referenceKey(reference),
                musicId = reference.musicId,
                selectedDocumentUri = track.documentUri,
                title = reference.title,
                artist = reference.artist,
                album = reference.album,
                durationMs = reference.durationMs,
                variantHint = reference.variantHint,
                correctedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun resolve(reference: CloudTrackReference, tracks: List<LocalTrackEntity>): LocalMatchCandidate? {
        val saved = database.localAssociationDao().find(referenceKey(reference)) ?: return null
        return LocalTrackMatcher.applyManualAssociation(
            ManualAssociation(reference, saved.selectedDocumentUri, "已使用本地手动关联"),
            tracks
        )
    }

    suspend fun remove(reference: CloudTrackReference) = database.localAssociationDao().delete(referenceKey(reference))

    private fun referenceKey(reference: CloudTrackReference): String = buildString {
        append(reference.musicId ?: "no-id")
        append('|').append(reference.title.trim().lowercase())
        append('|').append(reference.artist.trim().lowercase())
        append('|').append(reference.album.trim().lowercase())
        append('|').append(reference.variantHint.trim().lowercase())
    }
}
