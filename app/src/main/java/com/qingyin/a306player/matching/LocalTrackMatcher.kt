package com.qingyin.a306player.matching

import com.qingyin.a306player.data.LocalTrackEntity
import java.text.Normalizer
import kotlin.math.abs

data class CloudTrackReference(
    val musicId: Long?,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long?,
    val variantHint: String = ""
)

enum class MatchDecision {
    EXACT_MUSIC_ID,
    CONSERVATIVE_METADATA,
    MANUAL_REQUIRED,
    NO_MATCH
}

data class LocalMatchCandidate(
    val track: LocalTrackEntity,
    val score: Int,
    val decision: MatchDecision,
    val explanation: String
)

data class ManualAssociation(
    val reference: CloudTrackReference,
    val localDocumentUri: String,
    val note: String = "用户手动纠正"
)

/**
 * Matching deliberately keeps version markers such as Live, Cover, Remix and Acoustic.
 * A title-only match is never accepted automatically.
 */
object LocalTrackMatcher {
    private val versionMarkers = setOf(
        "live", "cover", "remix", "mix", "acoustic", "unplugged", "instrumental",
        "现场", "翻唱", "混音", "不插电", "伴奏", "演唱会", "remaster", "version"
    )

    fun match(reference: CloudTrackReference, tracks: List<LocalTrackEntity>): List<LocalMatchCandidate> {
        val readable = tracks.filter { it.readable }
        val byId = reference.musicId?.let { id -> readable.filter { it.musicId == id } }.orEmpty()
        if (reference.musicId != null && byId.isNotEmpty()) {
            return byId
                .map { track ->
                    val variant = variantTokens(track.title + " " + track.fileName)
                    val hint = variantTokens(reference.variantHint + " " + reference.title)
                    val variantScore = if (hint.isEmpty() || hint == variant) 40 else 0
                    LocalMatchCandidate(track, 1_000 + variantScore, MatchDecision.EXACT_MUSIC_ID, "musicId 精确命中；保留版本候选")
                }
                .sortedWith(compareByDescending<LocalMatchCandidate> { it.score }.thenBy { it.track.relativePath })
        }

        val title = canonical(reference.title)
        val artist = canonical(reference.artist)
        val album = canonical(reference.album)
        val referenceVariants = variantTokens(reference.variantHint + " " + reference.title)
        val candidates = readable.mapNotNull { track ->
            if (canonical(track.title) != title || !artistsOverlap(track.artist, artist)) return@mapNotNull null
            val trackVariants = variantTokens(track.title + " " + track.fileName)
            if (referenceVariants.isNotEmpty() && trackVariants != referenceVariants) return@mapNotNull null
            if (referenceVariants.isEmpty() && trackVariants.isNotEmpty()) return@mapNotNull null
            val albumMatches = album.isNotBlank() && canonical(track.album) == album
            val durationMatches = reference.durationMs != null && track.durationMs != null && abs(reference.durationMs - track.durationMs) <= 2_000L
            if (!albumMatches && !durationMatches) return@mapNotNull null
            val score = 700 + if (albumMatches) 150 else 0 + if (durationMatches) 100 else 0
            LocalMatchCandidate(track, score, MatchDecision.CONSERVATIVE_METADATA, "歌名+艺术家，且专辑或时长一致")
        }.sortedWith(compareByDescending<LocalMatchCandidate> { it.score }.thenBy { it.track.relativePath })

        if (candidates.isNotEmpty()) return candidates
        val titleOnly = readable.any { canonical(it.title) == title && title.isNotBlank() }
        return if (titleOnly) {
            listOf(LocalMatchCandidate(readable.first { canonical(it.title) == title }, 0, MatchDecision.MANUAL_REQUIRED, "仅歌名相同，要求人工确认版本/专辑/时长"))
        } else {
            emptyList()
        }
    }

    fun applyManualAssociation(association: ManualAssociation, tracks: List<LocalTrackEntity>): LocalMatchCandidate? =
        tracks.firstOrNull { it.documentUri == association.localDocumentUri && it.readable }?.let {
            LocalMatchCandidate(it, 2_000, MatchDecision.MANUAL_REQUIRED, association.note)
        }

    private fun artistsOverlap(local: String, reference: String): Boolean {
        val left = canonical(local)
        val right = canonical(reference)
        if (left.isBlank() || right.isBlank()) return false
        return left == right || left.split('&', ',', '/', '、', ';').any { it.trim() == right }
    }

    private fun canonical(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase()
        .replace(Regex("[\\p{Punct}\\p{Zs}_]+"), "")

    private fun variantTokens(value: String): Set<String> = canonical(value)
        .let { normalized -> versionMarkers.filter { marker -> normalized.contains(canonical(marker)) }.toSet() }
}
