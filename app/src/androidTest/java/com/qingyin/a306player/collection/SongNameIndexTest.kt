package com.qingyin.a306player.collection

import org.junit.Assert.assertEquals
import org.junit.Test

class SongNameIndexTest {
    private fun song(title: String, artist: String = "", album: String = "") =
        CollectionSong(title, title, artist, album)

    @Test fun titleSectionsUsePinyinAndPutMixedScriptJapaneseLast() {
        val titles = listOf("千の風になって", "一次就好", "匆匆那年", "三生三世", "假如爱有天意",
            "千亿个夜晚", "可惜没如果", "カワキヲアメク", "Zebra", "從前", "apple", "暗香", "ｶﾅ")
        val sections = SongNameIndex.sections(titles.map { song(it) }, byArtist = false)
        assertEquals(listOf("A", "C", "J", "K", "Q", "S", "Y", "Z", "#"), sections.keys.toList())
        assertEquals(setOf("apple", "暗香"), sections.getValue("A").map { it.title }.toSet())
        assertEquals(listOf("匆匆那年", "從前"), sections.getValue("C").map { it.title })
        assertEquals(listOf("千亿个夜晚"), sections.getValue("Q").map { it.title })
        assertEquals(setOf("千の風になって", "カワキヲアメク", "ｶﾅ"), sections.getValue("#").map { it.title }.toSet())
    }

    @Test fun hanTitleUsesAvailableKanaHintsAndKeepsExistingNumberGroups() {
        val songs = listOf(song("紅蓮華", "LiSA", "ベスト"), song("雪", "あいみょん"), song("雪花"),
            song("３０００"), song("ありがとう"), song("🌙"), song(" Écho "))
        val sections = SongNameIndex.sections(songs, byArtist = false)
        assertEquals(listOf("3", "E", "X", "#"), sections.keys.toList())
        assertEquals(setOf("紅蓮華", "雪", "ありがとう", "🌙"), sections.getValue("#").map { it.title }.toSet())
    }

    @Test fun artistSortIndexesArtistInsteadOfTitle() {
        val songs = listOf(song("ありがとう", "张杰"), song("一次就好", "张杰"), song("Yesterday", "ひかる"))
        val sections = SongNameIndex.sections(songs, byArtist = true)
        assertEquals(listOf("Z", "#"), sections.keys.toList())
        assertEquals(2, sections.getValue("Z").size)
        assertEquals("Yesterday", sections.getValue("#").single().title)
    }
}
