package com.qingyin.a306player.ai

import android.content.*
import android.os.Bundle
import android.view.*
import android.widget.*
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.R
import com.qingyin.a306player.data.*
import com.qingyin.a306player.ui.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class AiDeviceTest {
    private val i get()=InstrumentationRegistry.getInstrumentation()
    private fun walk(v:View):List<View> = listOf(v)+if(v is ViewGroup) (0 until v.childCount).flatMap { walk(v.getChildAt(it)) } else emptyList()
    private fun capture(name:String) {
        if(InstrumentationRegistry.getArguments().getString("captureUi")!="true") return
        val image=i.uiAutomation.takeScreenshot(); assertNotNull(image)
        val dir=File(i.targetContext.cacheDir,"ui-evidence").apply { mkdirs() }
        File(dir,name).outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }; image.recycle()
    }
    @Test fun homeChatKeepsHistoryAndDraftAcrossDismissal() {
        val ui = com.qingyin.a306player.ScreenControls
        val c = i.targetContext
        val a = i.startActivitySync(Intent(c, com.qingyin.a306player.PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            i.runOnMainSync {
                AiChatMemory.exchanges += AiExchange("先来一首钢琴曲", LocalMusicCatalog(c)).apply {
                    answer = com.musik.deepseek.AiAnswer("可以接着选一首弦乐。", emptyList(), 0)
                }
            }
            ui.click("AI 小助手"); ui.waitFor("可以接着选一首弦乐。")
            assertNull(ui.named("试试："))
            ui.type("再来一首"); ui.click("关闭"); ui.click("AI 小助手")
            ui.waitFor("先来一首钢琴曲"); ui.waitFor("再来一首")
            capture("ai-chat-dark.png")
        } finally { i.runOnMainSync { AiChatMemory.clear(); a.finish() } }
    }

    @Test fun legacyChatEntryOpensHomeSheetInDayTheme() {
        val c=i.targetContext; val previous=UiAppearance.prefs(c).getInt("theme",2)
        var a:android.app.Activity?=null
        try {
            i.runOnMainSync { UiAppearance.setTheme(c,1) }
            a=i.startActivitySync(Intent(c,AiChatActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val ui = com.qingyin.a306player.ScreenControls
            ui.waitFor("AI 聊天输入")
            capture("ai-chat-light.png")
            ui.click("关闭"); ui.waitFor("切换到主页")
        } finally { i.runOnMainSync { a?.finish(); UiAppearance.setTheme(c,previous) } }
    }
    @Test fun apiSettingsNeverPrepopulateOrSaveThePasswordInViewState() {
        val a=i.startActivitySync(Intent(i.targetContext,AiSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            i.waitForIdleSync()
            i.runOnMainSync {
                val key=walk(a.findViewById(android.R.id.content)).filterIsInstance<EditText>().single()
                assertEquals("",key.text.toString()); assertFalse(key.isSaveEnabled)
                assertTrue(a.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0)
                assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS,key.importantForAutofill)
            }
        } finally { i.runOnMainSync { a.finish() } }
    }
    @Test fun keyVaultUsesRandomizedEncryptionAndIsIsolatedFromProviderPrefs() {
        val c=i.targetContext; val directory=File(c.cacheDir,"ai-vault-test-${UUID.randomUUID()}").apply { mkdirs() }
        val prefsName="ai-test-${UUID.randomUUID()}"
        val isolated=object:ContextWrapper(c) {
            override fun getNoBackupFilesDir()=directory
            override fun getSharedPreferences(name:String,mode:Int)=super.getSharedPreferences(prefsName,mode)
        }
        val vault=AiPreferences(isolated); val testValue="only-test-data-not-a-real-key-123456789"
        try {
            vault.saveKey(testValue)
            val first=File(directory,"deepseek-key.bin").readBytes()
            assertFalse(String(first,Charsets.ISO_8859_1).contains(testValue))
            assertEquals(testValue,AiPreferences(isolated).loadKey())
            vault.saveKey(testValue); val second=File(directory,"deepseek-key.bin").readBytes()
            assertFalse(first.contentEquals(second)); vault.consent=true
            vault.clear(); assertFalse(vault.configured); assertFalse(vault.consent); assertNull(vault.loadKey())
        } finally { vault.clear(); directory.delete(); c.deleteSharedPreferences(prefsName) }
    }
    @Test fun realRoomQueryPaginatesAndOpaqueIdsCannotResolveUnseenPaths()=runBlocking {
        val context=i.targetContext
        val db=Room.inMemoryDatabaseBuilder(context,MusicLibraryDatabase::class.java).build()
        val fixture=File(context.cacheDir,"ai-metadata-test-${UUID.randomUUID()}.bin").apply { writeBytes(byteArrayOf(0)) }
        fun track(n:Int,readable:Boolean=true)=LocalTrackEntity(
            "${android.net.Uri.fromFile(fixture)}#$n","tree-test","$n","private/test/$n","$n.flac","flac",
            "${n.toString().padStart(3,'0')} 歌曲 (Live)",if(n%2==0) "日本語アーティスト" else "한국어 가수","测试专辑", "flac",44100,24,2,null,240000,null,null,1,1,1,readable,null)
        try {
            db.localTrackDao().upsertAll((0..94).map { track(it) }+track(95,false))
            val catalog=LocalMusicCatalog(context,db.localTrackDao())
            assertEquals(95,catalog.overview().count)
            val pages=listOf(0,40,80).map { catalog.search("",it) }
            assertEquals(listOf(40,40,15),pages.map { it.songs.size })
            assertEquals(95,pages.flatMap { it.songs }.map { it.id }.distinct().size)
            assertTrue(pages.all { it.songs.all { s -> !s.id.contains("file:") && !s.id.contains("private") && s.title.contains("Live") } })
            assertEquals(48,catalog.search("日本語",0).total)
            assertEquals(0,catalog.search("%",0).total)
            assertTrue(catalog.resolve(listOf("file:///etc/passwd","content://unseen")).isEmpty())
            val id=pages[0].songs.first().id
            assertEquals(1,catalog.resolve(listOf(id)).size)
            db.localTrackDao().upsertAll(listOf(track(0,false)))
            assertTrue(catalog.resolve(listOf(id)).isEmpty())
        } finally { db.close(); fixture.delete() }
    }
    @Test fun existingLibraryStatisticsAreReadOnlyEvidence()=runBlocking {
        val db=MusicLibraryDatabase.get(i.targetContext)
        val before=db.localTrackDao().count()
        val catalog=LocalMusicCatalog(i.targetContext)
        val summary=catalog.overview(); val first=catalog.search("",0)
        assertEquals(before,db.localTrackDao().count()); assertEquals(summary.count,first.total)
        assertTrue(first.songs.size<=40)
        i.sendStatus(0,Bundle().apply { putString("stream","\nLOCAL_LIBRARY indexed=$before readable=${summary.count} firstPage=${first.songs.size}\n") })
    }
}
