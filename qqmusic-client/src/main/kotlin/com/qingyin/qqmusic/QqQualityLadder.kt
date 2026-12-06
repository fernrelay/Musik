package com.qingyin.qqmusic

/** Ordered fallback for an online request. Only lower tiers are ever tried. */
object QqQualityLadder {
    fun forRequest(requested: QqFileType, losslessOnly: Boolean = false): List<QqFileType> {
        if (losslessOnly) return if (requested == QqFileType.FLAC) listOf(QqFileType.FLAC) else listOf(requested)
        return QqFileType.entries.filter { it.ordinal >= requested.ordinal }
    }
}
