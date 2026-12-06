package com.qingyin.core.ncm

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

data class LyricCue(val timestampMs: Long, val offset: Int)

data class LrcLine(val timestampMs: Long, val text: String, val sourceOrder: Int, val cues: List<LyricCue> = emptyList()) {
    fun sungFraction(position: Long, end: Long): Float {
        if (text.isEmpty() || position < timestampMs) return 0f
        val next = cues.binarySearchBy(position) { it.timestampMs }.let { if (it < 0) -it - 1 else it + 1 }
        val from = cues.getOrNull(next - 1)
        val to = cues.getOrNull(next)
        val startTime = from?.timestampMs ?: timestampMs
        val duration = ((to?.timestampMs ?: end) - startTime).coerceAtLeast(1L)
        val portion = ((position - startTime).toFloat() / duration).coerceIn(0f, 1f)
        val startOffset = from?.offset ?: 0
        return (startOffset + ((to?.offset ?: text.length) - startOffset) * portion) / text.length
    }
}

data class LrcDocument(
    val lines: List<LrcLine>,
    val metadata: Map<String, String>,
    val offsetMs: Long
) {
    fun lineIndexAt(positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var low = 0
        var high = lines.lastIndex
        var answer = -1
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (lines[middle].timestampMs <= positionMs) {
                answer = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return answer
    }
}

object LrcParser {
    private val timeTag = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]")
    private val wordTag = Regex("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>")

    private fun millis(tag: MatchResult): Long {
        val fraction = tag.groupValues[3].padEnd(3, '0')
        return tag.groupValues[1].toLong() * 60_000L + tag.groupValues[2].toLong() * 1000L + fraction.toLong()
    }

    private val metadataTag = Regex("^\\[([^:\\]]+):([^\\]]*)\\]")

    fun parse(bytes: ByteArray): LrcDocument = parse(decode(bytes))

    fun parse(text: String): LrcDocument {
        val metadata = linkedMapOf<String, String>()
        var offsetMs = 0L
        val parsed = mutableListOf<LrcLine>()
        var order = 0
        text.removePrefix("\uFEFF").lineSequence().forEach { line ->
            val metadataMatch = metadataTag.find(line)
            if (metadataMatch != null && !line.contains(Regex("\\[\\d{1,3}:"))) {
                val key = metadataMatch.groupValues[1].trim().lowercase()
                val value = metadataMatch.groupValues[2]
                metadata[key] = value
                if (key == "offset") offsetMs = value.toLongOrNull() ?: 0L
            }
            val matches = timeTag.findAll(line).toList()
            if (matches.isEmpty()) return@forEach
            val raw = line.substring(matches.last().range.last + 1)
            val cues = mutableListOf<LyricCue>()
            val lyricText = if ('<' in raw) buildString {
                var cursor = 0
                for (cue in wordTag.findAll(raw)) {
                    append(raw, cursor, cue.range.first)
                    cues += LyricCue(millis(cue) + offsetMs, length)
                    cursor = cue.range.last + 1
                }
                append(raw, cursor, raw.length)
            } else raw
            val base = millis(matches.first()) + offsetMs
            val ordered = cues.zipWithNext().all { (a, b) -> a.timestampMs < b.timestampMs }
            for (match in matches) {
                val start = millis(match) + offsetMs
                val timed = if (!ordered) emptyList() else if (start == base) cues else
                    cues.map { it.copy(timestampMs = it.timestampMs + start - base) }
                parsed += LrcLine(start, lyricText, order++, timed)
            }
        }
        return LrcDocument(parsed.sortedWith(compareBy<LrcLine> { it.timestampMs }.thenBy { it.sourceOrder }), metadata, offsetMs)
    }

    private fun decode(bytes: ByteArray): String {
        val withoutBom = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            bytes.copyOfRange(3, bytes.size)
        } else bytes
        return decodeStrict(withoutBom, StandardCharsets.UTF_8)
            ?: decodeStrict(withoutBom, Charset.forName("GB18030"))
            ?: String(withoutBom, StandardCharsets.UTF_8)
    }

    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? = try {
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }
}
