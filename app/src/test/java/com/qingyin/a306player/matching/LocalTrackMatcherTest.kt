package com.qingyin.a306player.matching

import com.qingyin.a306player.data.LocalTrackEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalTrackMatcherTest {
    @Test
    fun exactMusicIdReturnsAllReadableVersions() {
        val tracks = listOf(
            track("live", 42L, "Song (Live)", "Album"),
            track("studio", 42L, "Song", "Album"),
            track("other", 43L, "Song", "Album")
        )
        val matches = LocalTrackMatcher.match(CloudTrackReference(42L, "Song", "Artist", "Album", 100_000), tracks)
        assertEquals(2, matches.size)
        assertTrue(matches.all { it.decision == MatchDecision.EXACT_MUSIC_ID })
    }

    @Test
    fun titleOnlyDoesNotCollapseLiveAndCover() {
        val tracks = listOf(
            track("live", null, "Song Live", "Album"),
            track("cover", null, "Song Cover", "Album")
        )
        val matches = LocalTrackMatcher.match(CloudTrackReference(null, "Song", "Artist", "", null), tracks)
        assertEquals(MatchDecision.NO_MATCH, matches.firstOrNull()?.decision ?: MatchDecision.NO_MATCH)
    }

    @Test
    fun conservativeMatchRequiresArtistAndAlbumOrDuration() {
        val candidate = track("studio", null, "Song", "Album")
        val reference = CloudTrackReference(null, "Song", "Artist", "Album", 100_000)
        val matches = LocalTrackMatcher.match(reference, listOf(candidate))
        assertEquals(MatchDecision.CONSERVATIVE_METADATA, matches.single().decision)
        assertEquals(
            MatchDecision.MANUAL_REQUIRED,
            LocalTrackMatcher.match(reference.copy(artist = ""), listOf(candidate)).single().decision
        )
        assertEquals(
            MatchDecision.MANUAL_REQUIRED,
            LocalTrackMatcher.match(reference.copy(album = "Other", durationMs = null), listOf(candidate)).single().decision
        )
    }

    @Test
    fun manualAssociationCanSelectAnExplicitCandidate() {
        val candidate = track("c", 7L, "Song Cover", "Album")
        val result = LocalTrackMatcher.applyManualAssociation(
            ManualAssociation(CloudTrackReference(7L, "Song", "Artist", "Album", null, "Cover"), candidate.documentUri),
            listOf(candidate)
        )
        assertEquals(MatchDecision.MANUAL_REQUIRED, result?.decision)
        assertEquals(candidate.documentUri, result?.track?.documentUri)
    }

    private fun track(id: String, musicId: Long?, title: String, album: String) = LocalTrackEntity(
        documentUri = "content://track/$id",
        treeUri = "content://tree",
        documentId = id,
        relativePath = "$id.flac",
        fileName = "$id.flac",
        extension = "flac",
        title = title,
        artist = "Artist",
        album = album,
        format = "FLAC",
        sampleRate = 192_000,
        bitDepth = 24,
        channels = 2,
        bitrateKbps = null,
        durationMs = 100_000,
        musicId = musicId,
        lyricUri = null,
        sizeBytes = 1,
        lastModified = 1,
        scanGeneration = 1,
        readable = true,
        errorMessage = null
    )
}
