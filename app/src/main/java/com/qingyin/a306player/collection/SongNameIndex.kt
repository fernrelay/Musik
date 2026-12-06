package com.qingyin.a306player.collection

import android.icu.text.AlphabeticIndex
import android.icu.text.Collator
import android.icu.text.Normalizer2
import android.icu.text.UnicodeSet
import java.util.Locale

internal object SongNameIndex {
    private val pinyinLocale = Locale.forLanguageTag("zh-Hans-u-co-pinyin")
    private val index = AlphabeticIndex<Unit>(pinyinLocale).addLabels(Locale.ENGLISH).buildImmutableIndex()
    private val collator = Collator.getInstance(pinyinLocale).apply {
        strength = Collator.SECONDARY
        freeze()
    }
    private val normalizer = Normalizer2.getNFKCInstance()
    private val kana = UnicodeSet("[[:Hiragana:][:Katakana:]]").freeze()
    private val hanTitle = UnicodeSet("[[:Han:][:P:][:Z:]]").freeze()
    private val sectionOrder = compareBy<String> { it == "#" }.thenBy { it }

    private fun section(name: String, song: CollectionSong, byArtist: Boolean): String {
        val first = name.firstOrNull() ?: return "#"
        if (kana.containsSome(name)) return "#"
        // Shared Han characters alone do not identify the language of a title.
        if (!byArtist && hanTitle.containsAll(name) && (kana.containsSome(song.artist) || kana.containsSome(song.album))) return "#"
        if (first in '0'..'9') return first.toString()
        val bucket = index.getBucket(index.getBucketIndex(name))?.label
        return bucket?.takeIf { it.length == 1 && it[0] in 'A'..'Z' } ?: "#"
    }

    fun sections(songs: List<CollectionSong>, byArtist: Boolean): Map<String, List<CollectionSong>> {
        val grouped = songs.groupBy { song ->
            val name = if (byArtist) song.artist else song.title
            section(normalizer.normalize(name.trim()), song, byArtist)
        }
        val order = compareBy<CollectionSong, String>(collator) { if (byArtist) it.artist else it.title }
            .thenBy(collator) { it.title }
            .thenBy { it.key }
        return grouped.toSortedMap(sectionOrder).mapValues { (_, rows) -> rows.sortedWith(order) }
    }
}
