package com.qingyin.a306player.ui.glass.liquid

import com.musik.deepseek.LyricCandidate
import com.musik.deepseek.LyricChoices
import com.musik.deepseek.WebSource
import com.qingyin.a306player.ai.lyricChoicesView
import android.content.Intent
import com.qingyin.a306player.collection.*
import com.qingyin.a306player.data.MusicLibraryDatabase
import com.qingyin.a306player.data.LocalTrackEntity
import com.qingyin.a306player.NowPlayingActivity
import com.qingyin.a306player.R
import com.qingyin.a306player.playback.PlaybackService
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.runBlocking
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.PodHomeActivity
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Real application data and controls; screenshots are not synthetic UI fixtures. */
class FrostedPagesDeviceTest {
    private val i get()=InstrumentationRegistry.getInstrumentation()
    private fun settle(ms:Long=800) {i.waitForIdleSync();SystemClock.sleep(ms)}
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null) emptyList() else
        listOf(n)+(0 until n.childCount).flatMap {nodes(n.getChild(it))}
    private fun find(description:String):AccessibilityNodeInfo {
        val end=SystemClock.uptimeMillis()+6000
        do {
            if(android.os.Build.VERSION.SDK_INT>=34) i.uiAutomation.clearCache()
            val n=nodes(i.uiAutomation.rootInActiveWindow).firstOrNull {it.isVisibleToUser && !rect(it).isEmpty && (it.contentDescription?.toString()==description || it.text?.toString()==description)}
            if(n!=null) return n
            SystemClock.sleep(100)
        } while(SystemClock.uptimeMillis()<end)
        error("Missing control: $description")
    }
    private fun control(description:String):AccessibilityNodeInfo {
        var n=find(description)
        repeat(5) {if(n.isClickable || n.isSelected) return n;n=n.parent?:error(description)}
        error("Not actionable: $description")
    }
    private fun rect(n:AccessibilityNodeInfo)=Rect().also {n.getBoundsInScreen(it)}
    private fun headingRect(title:String):Rect {
        val deadline=SystemClock.uptimeMillis()+6000
        do {
            if(android.os.Build.VERSION.SDK_INT>=34) i.uiAutomation.clearCache()
            // The same text also labels the dock. Wait for the real heading,
            // including Compose's asynchronous accessibility tree publication.
            val top=nodes(i.uiAutomation.rootInActiveWindow)
                .filter {it.text?.toString()==title}
                .map {rect(it)}.filter {it.top < i.targetContext.resources.displayMetrics.heightPixels/2}
                .minByOrNull {it.top}
            if(top!=null) return top
            SystemClock.sleep(100)
        } while(SystemClock.uptimeMillis()<deadline)
        error("Missing top heading: $title")
    }
    private fun click(description:String) {
        val target=rect(control(description))
        val down=SystemClock.uptimeMillis()
        pointer(MotionEvent.ACTION_DOWN,target.exactCenterX(),target.exactCenterY(),down)
        pointer(MotionEvent.ACTION_UP,target.exactCenterX(),target.exactCenterY(),down)
        settle()
    }
    private fun capture(name:String) {
        val bitmap=requireNotNull(i.uiAutomation.takeScreenshot())
        val suffix=InstrumentationRegistry.getArguments().getString("captureSuffix", "")
        val dir=File(i.targetContext.cacheDir,"liquid-reference").apply {mkdirs()}
        File(dir,"frosted-$name$suffix.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        bitmap.recycle()
    }
    private fun pointer(action:Int,x:Float,y:Float,down:Long) {
        val e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0)
        i.sendPointerSync(e);e.recycle()
    }
    @Test fun playlistLongPressMovesAndDeletesOnlySelectedList() {
        val c=i.targetContext
        val repo=MusicCollection(c)
        val suffix=java.util.UUID.randomUUID().toString().take(6)
        val a="拖动 A $suffix"
        val b="拖动 B $suffix"
        val ids=runBlocking { listOf(repo.createPlaylist(a),repo.createPlaylist(b)) }
        val prefs=c.getSharedPreferences("playlist-display",0)
        val originalOrder=prefs.getString("order",null)
        val home=i.startActivitySync(Intent(c,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun hold(from:String,to:String) {
            val start=rect(find(from))
            val end=rect(find(to))
            val down=SystemClock.uptimeMillis()
            val x=start.exactCenterX()
            val y=start.exactCenterY()
            pointer(MotionEvent.ACTION_DOWN,x,y,down)
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout()+200L)
            repeat(8) { index ->
                pointer(MotionEvent.ACTION_MOVE,x,y+(end.exactCenterY()-y)*(index+1)/8f,down)
                SystemClock.sleep(20)
            }
            pointer(MotionEvent.ACTION_UP,x,end.exactCenterY(),down)
            settle()
        }
        try {
            click("切换到资料库");click("播放列表")
            assertTrue(rect(find(b)).top < rect(find(a)).top)
            hold(b,a)
            assertTrue("Reordered by touch",rect(find(a)).top < rect(find(b)).top)
            click("返回上一级");click("播放列表")
            assertTrue("Persisted playlist order",rect(find(a)).top < rect(find(b)).top)
            hold(a,a)
            find("删除播放列表");capture("v13-playlist-menu")
            click("删除播放列表");click("取消")
            find(a)
            click("管理$a");click("删除播放列表");click("确认")
            find(b)
            runBlocking {
                assertTrue(repo.playlists().none {it.id==ids.first()})
                assertTrue(repo.playlists().any {it.id==ids.last()})
            }
        } finally {
            i.runOnMainSync {home.finish()}
            runBlocking {ids.forEach {repo.dao.deletePlaylist(it)}}
            prefs.edit().putString("order",originalOrder).commit()
        }
    }

    @Test fun playerOffersOnlineLyricsAndSourcedNotes() {
        val c=i.targetContext
        org.junit.Assume.assumeFalse(com.qingyin.a306player.ai.AiPreferences(c).configured)
        val folder=File(c.cacheDir,"notes-"+java.util.UUID.randomUUID()).apply {mkdirs()}
        val song=fixture(folder,"无封面测试曲",null)
        val connection=MediaController.Builder(c,SessionToken(c,android.content.ComponentName(c,PlaybackService::class.java)))
            .setApplicationLooper(android.os.Looper.getMainLooper()).buildAsync()
        val controller=connection.get(12,java.util.concurrent.TimeUnit.SECONDS)
        var player:NowPlayingActivity?=null
        try {
            assumeUnusedQueue(controller)
            i.runOnMainSync {controller.setMediaItem(song.mediaItem(c))}
            player=i.startActivitySync(Intent(c,NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as NowPlayingActivity
            find(song.title)
            val star=player.findViewById<android.view.View>(R.id.pinSong)
            val notes=player.findViewById<android.view.View>(R.id.researchSong)
            val more=player.findViewById<android.view.View>(R.id.songMore)
            i.runOnMainSync {
                assertTrue(notes.right<=star.left && star.right<=more.left)
                for (control in listOf(notes,more)) {
                    assertEquals(star.width,control.width)
                    assertEquals(star.height,control.height)
                    assertEquals(star.tag,control.tag)
                }
            }
            capture("v14-player-buttons")
            click("AI 音乐手记")
            find("请在「设置 → AI 小助手」配置 API Key 并允许分享歌曲元数据")
            click("关闭")
            click("显示歌词")
            val missing="暂无歌词 · 联网查找并翻译"
            // Touch inside the visible clipped lyric viewport, not the center of the full-size empty view.
            val box=rect(find(missing))
            val down=SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN,box.exactCenterX(),box.top+60f,down)
            pointer(MotionEvent.ACTION_UP,box.exactCenterX(),box.top+60f,down)
            settle()
            find("请在「设置 → AI 小助手」配置 API Key 并允许分享歌曲元数据 · 重试")
        } finally {
            i.runOnMainSync {
                if(controller.currentMediaItem?.mediaId==song.key) controller.clearMediaItems()
                MediaController.releaseFuture(connection)
                player?.finish()
            }
            folder.listFiles()?.forEach {it.delete()};folder.delete()
        }
    }

    @Test fun listenerSelectsSpecificLyricVersion() {
        val c=i.targetContext
        val home=i.startActivitySync(Intent(c,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val studio=LyricCandidate("录音室版","原唱","首张专辑",190,WebSource("唱片资料","https://example.org/studio",""))
        val live=LyricCandidate("现场录音","演出者","巡演录音",240,WebSource("演出资料","https://example.org/live",""),comparison="较录音室版多一段尾声")
        val picked=java.util.concurrent.atomic.AtomicReference<LyricCandidate>()
        try {
            i.runOnMainSync {
                home.addContentView(lyricChoicesView(home,LyricChoices(listOf(studio,live)),studio.source.url,{},picked::set),
                    android.view.ViewGroup.LayoutParams(-1,-2))
            }
            find("✓  录音室版")
            find("较录音室版多一段尾声")
            click("现场录音")
            assertEquals(live,picked.get())
        } finally { i.runOnMainSync {home.finish()} }
    }

    private fun assumeUnusedQueue(controller: MediaController) {
        var empty=false
        i.runOnMainSync { empty=controller.mediaItemCount==0 }
        org.junit.Assume.assumeTrue("Requires an unused test queue",empty)
    }

    @Test fun cachedBilingualLyricsDisplayOfflineOnReopen() {
        val c=i.targetContext
        val folder=File(c.cacheDir,"bilingual-"+java.util.UUID.randomUUID()).apply {mkdirs()}
        val song=fixture(folder,"Bilingual fixture",android.graphics.Color.BLUE)
        val item=song.mediaItem(c)
        val id=listOf(item.mediaId,item.mediaMetadata.title,item.mediaMetadata.artist,item.mediaMetadata.albumTitle).joinToString("\u0000")
        val hash=java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") {"%02x".format(it)}
        val cache=File(File(c.cacheDir,"matched-lyrics").apply {mkdirs()},hash)
        val connection=MediaController.Builder(c,SessionToken(c,android.content.ComponentName(c,PlaybackService::class.java)))
            .setApplicationLooper(android.os.Looper.getMainLooper()).buildAsync()
        val controller=connection.get(12,java.util.concurrent.TimeUnit.SECONDS)
        var player:NowPlayingActivity?=null
        try {
            assumeUnusedQueue(controller)
            cache.writeText(org.json.JSONObject().put("synced","[00:00.00]One\n[00:01.00]Two")
                .put("plain","One\nTwo").put("instrumental",false)
                .put("translation",org.json.JSONObject().put("One","一").put("Two","二")).toString())
            i.runOnMainSync {controller.setMediaItem(item)}
            repeat(2) {
                player=i.startActivitySync(Intent(c,NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as NowPlayingActivity
                find(song.title)
                click("显示歌词")
                find("LRCLIB · AI 中文翻译 · 更换版本")
                find("One\n一");find("Two\n二")
                val closed = requireNotNull(player)
                i.runOnMainSync {closed.finish()}
                val deadline = SystemClock.uptimeMillis() + 6000
                while (!closed.isDestroyed && SystemClock.uptimeMillis() < deadline) settle(100)
                assertTrue("Player finished its lyric and cover transitions",closed.isDestroyed)
            }
        } finally {
            i.runOnMainSync {
                if(controller.currentMediaItem?.mediaId==song.key) controller.clearMediaItems()
                MediaController.releaseFuture(connection)
                player?.let { if(!it.isDestroyed) it.finish() }
            }
            cache.delete()
            folder.listFiles()?.forEach {it.delete()};folder.delete()
        }
    }

    @Test fun coverDragCancelsAndFinishesOntoHome() {
        val home=i.startActivitySync(Intent(i.targetContext,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val player=i.startActivitySync(Intent(i.targetContext,com.qingyin.a306player.NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(750)
            val shell=player.window.decorView.findViewWithTag<android.view.View>("pod-shell")
            val art=player.findViewById<android.view.View>(com.qingyin.a306player.R.id.albumArt)
            val point=IntArray(2)
            i.runOnMainSync {art.getLocationOnScreen(point)}
            val x=point[0]+art.width*.5f
            val y=point[1]+art.height*.42f
            fun drag(fraction:Float,end:Int) {
                val down=SystemClock.uptimeMillis()
                pointer(MotionEvent.ACTION_DOWN,x,y,down)
                repeat(9) {n->pointer(MotionEvent.ACTION_MOVE,x,y+shell.height*fraction*(n+1)/9f,down);SystemClock.sleep(20)}
                i.runOnMainSync {assertTrue("Cover slides the whole player",shell.translationY>0)}
                pointer(end,x,y+shell.height*fraction,down)
                settle(500)
            }
            drag(.09f,MotionEvent.ACTION_CANCEL)
            i.runOnMainSync {assertEquals(0f,shell.translationY,.5f);assertFalse(player.isFinishing)}
            drag(.30f,MotionEvent.ACTION_UP)
            i.runOnMainSync {assertTrue(player.isFinishing || player.isDestroyed);assertFalse(home.isFinishing)}
        } finally {i.runOnMainSync {if(!player.isDestroyed) player.finish();home.finish()}}
    }

    @Test fun artistSortingPreservesCaseVariantsAndBackRestoresLocalCategory() {
        val context = i.targetContext
        val dao = MusicLibraryDatabase.get(context).localTrackDao()
        val id = java.util.UUID.randomUUID().toString().take(6)
        val upper = "00 Audit $id"
        val lower = upper.lowercase()
        val songs = listOf(upper, lower, lower).mapIndexed { index, artist ->
            val key = "audit-$id-$index"
            LocalTrackEntity("content://fixture/$key", "test", key, key, key, "flac", key, artist, "Audit album",
                "FLAC", 44100, 16, 2, null, 20000, null, null, 100, 0, 1, true, null)
        }
        runBlocking { dao.upsertAll(songs) }
        val home = i.startActivitySync(Intent(context, PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(); click("切换到资料库"); click("艺人")
            assertTrue(rect(find(upper)).top < rect(find(lower)).top)
            click("排序与筛选"); click("歌曲数量")
            assertTrue(rect(find(lower)).top < rect(find(upper)).top)
            click("返回上一级"); click("更多选项"); click("本地管理"); click("音乐库分类：艺人")
            click(upper); find(songs.first().title)
            i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); settle()
            find(upper); find(lower); find("音乐库分类：艺人")
        } finally {
            i.runOnMainSync { home.finish() }
            runBlocking { songs.forEach { dao.removeFromLibrary(it.documentUri) } }
        }
    }

    @Test fun albumNameSearchOpensItsTrackList() {
        val context=i.targetContext
        val dao=com.qingyin.a306player.data.MusicLibraryDatabase.get(context).localTrackDao()
        val id="fixture-"+java.util.UUID.randomUUID()
        val title="Album "+id.takeLast(6)
        val song=com.qingyin.a306player.data.LocalTrackEntity("content://fixture/"+id,"test",id,id,id,"flac","Track without keyword","Artist",title,
            "FLAC",44100,16,2,null,20_000,null,null,100,0,1,true,null)
        kotlinx.coroutines.runBlocking {dao.upsertAll(listOf(song))}
        val home=i.startActivitySync(Intent(context,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(1000);click("切换到搜索");click("输入搜索关键词");click("资料库")
            val field=nodes(i.uiAutomation.rootInActiveWindow).first {it.isEditable}
            assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,title)
            }))
            settle();click("专辑");click("专辑 · Artist")
            find("Track without keyword");find("共享专辑");capture("album-details")
            click("专辑选项");find("关闭");capture("album-modal")
            // The unlabelled action menu closes by tapping outside. Its middle may contain an action.
            val outside=rect(find("关闭"))
            val down=SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN,outside.left+4f,outside.exactCenterY(),down)
            pointer(MotionEvent.ACTION_UP,outside.left+4f,outside.exactCenterY(),down)
            settle();click("返回上一级");find(title)
        } finally {i.runOnMainSync {home.finish()};kotlinx.coroutines.runBlocking {dao.removeFromLibrary(song.documentUri)}}
    }

    @Test fun libraryAlbumReturnsToItsCoverAfterTheSharedTransition() {
        val context = i.targetContext
        val dao = com.qingyin.a306player.data.MusicLibraryDatabase.get(context).localTrackDao()
        val id = java.util.UUID.randomUUID().toString()
        val album = "Album " + id.takeLast(6)
        val song = com.qingyin.a306player.data.LocalTrackEntity("content://fixture/$id", "test", id, id, id,
            "flac", "Navigation fixture", "Artist", album, "FLAC", 44100, 16, 2, null,
            20_000, null, null, 100, 0, Long.MAX_VALUE, true, null)
        kotlinx.coroutines.runBlocking { dao.upsertAll(listOf(song)) }
        val home = i.startActivitySync(Intent(context, PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            click("切换到资料库")
            click("专辑")
            click(album)
            find("共享专辑")
            find("Navigation fixture")
            click("Artist");find("共享艺人");find(album)
            click("返回上一级");find("共享专辑")
            click("返回上一级")
            find(album)
            click("返回上一级")
            find("最近添加")
        } finally {
            i.runOnMainSync { home.finish() }
            kotlinx.coroutines.runBlocking { dao.removeFromLibrary(song.documentUri) }
        }
    }

    @Test fun installedLauncherIconHasAdaptiveAndThemedLayers() {
        val ctx=i.targetContext
        val icon=ctx.packageManager.getApplicationIcon(ctx.packageName)
        assertTrue(icon is android.graphics.drawable.AdaptiveIconDrawable)
        if(android.os.Build.VERSION.SDK_INT>=33) assertNotNull((icon as android.graphics.drawable.AdaptiveIconDrawable).monochrome)
        val image=Bitmap.createBitmap(240,240,Bitmap.Config.ARGB_8888)
        icon.setBounds(0,0,240,240);icon.draw(android.graphics.Canvas(image))
        File(ctx.cacheDir,"musik-launcher-preview.png").outputStream().use {image.compress(Bitmap.CompressFormat.PNG,100,it)}
        image.recycle()
    }
    @Test fun accountFormsReturnToSettingsWithoutLegacyPage() {
        val c = i.targetContext
        val vault = com.qingyin.a306player.qq.QqCredentialVault(c)
        val fixture = vault.load() == null
        if (fixture) vault.save(com.qingyin.qqmusic.QqCredential(810006, "810006", "ui-fixture", "", 0))
        val home = i.startActivitySync(Intent(c, PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(1000); click("切换到设置"); click("QQ 音乐账号")
            find("退出账号"); capture("account-management")
            click("重新登录"); find("获取验证码"); click("关闭")
            click("退出账号"); click("取消"); click("关闭")
            assertTrue(control("切换到设置").isSelected)
            assertFalse(nodes(i.uiAutomation.rootInActiveWindow).any { it.text?.toString() == "在线搜索" })
        } finally {
            i.runOnMainSync { home.finish() }
            if (fixture) vault.clear()
        }
    }

    @Test fun searchAndAccountSettings() {
        val a=i.startActivitySync(Intent(i.targetContext,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(1200);click("切换到主页");click("管理主页固定项");click("关闭")
            click("切换到设置");click("QQ 音乐账号");click("关闭")
            click("切换到搜索");click("输入搜索关键词");click("退出搜索")
            assertTrue(control("切换到搜索").isSelected)
        } finally {i.runOnMainSync {a.finish()}}
    }
    @Test fun libraryAddOpensFormAndCreatesOneLocalPlaylist() {
        val context=i.targetContext
        val a=i.startActivitySync(Intent(context,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val repo=com.qingyin.a306player.collection.MusicCollection(context)
        val name="UI-"+java.util.UUID.randomUUID()
        try {
            settle(1000);click("切换到资料库");click("新建播放列表")
            find("播放列表名称")
            val field=nodes(i.uiAutomation.rootInActiveWindow).first {it.isEditable}
            val args=android.os.Bundle().apply {putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,name)}
            assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args))
            settle();click("创建")
            headingRect(name)
            assertEquals(1,kotlinx.coroutines.runBlocking {repo.playlists().count {it.name==name}})
        } finally {
            i.runOnMainSync {a.finish()}
            kotlinx.coroutines.runBlocking {repo.playlists().filter {it.name==name}.forEach {repo.dao.deletePlaylist(it.id)}}
        }
    }
    @Test fun starFromQqSearchRetainsPlayableMetadataAndBelongsToActiveAccount() = runBlocking {
        val c=i.targetContext
        val repo=MusicCollection(c)
        val vault=com.qingyin.a306player.qq.QqCredentialVault(c)
        val existing=vault.load()?.musicId
        val owner=existing ?: 810009L
        val remote=com.qingyin.qqmusic.QqSong("fixture-"+java.util.UUID.randomUUID(),89,"搜索曲目","测试艺人","测试专辑",64000,3,"ui-media-mid","ui-album-mid")
        val song=CollectionSong.online(remote,owner)
        // Media3 can deliver a controller a metadata-only representation.
        val item=song.mediaItem(c).buildUpon().setUri(null as android.net.Uri?).build()
        try {
            if(existing==null) vault.save(com.qingyin.qqmusic.QqCredential(owner,owner.toString(),"fixture","",0))
            repo.toggleLiked(item)
            assertEquals(remote,repo.playlistSongs(LIKED_PLAYLIST_ID).single {it.key==song.key}.online)
            val other=CollectionSong.online(remote,owner+1)
            assertTrue(runCatching {repo.toggleLiked(other.mediaItem(c))}.isFailure)
            assertTrue(repo.dao.entries(LIKED_PLAYLIST_ID).none {it.song==other.key})
            repo.toggleLiked(item)
            assertTrue(repo.dao.entries(LIKED_PLAYLIST_ID).none {it.song==song.key})
        } finally {
            repo.dao.remove(LIKED_PLAYLIST_ID,song.key);repo.dao.unsave(owner,remote.mid);if(existing==null) vault.clear()
        }
    }

    private fun png(color:Int):ByteArray {
        val bitmap=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        return java.io.ByteArrayOutputStream().use { buf->
            bitmap.compress(Bitmap.CompressFormat.PNG,100,buf); bitmap.recycle(); buf.toByteArray()
        }
    }
    // ID3v2.3 APIC with silent MPEG frames, so the normal artwork loader reads the cover.
    private fun fixture(folder: File, title:String, color:Int?, album: String = "测试专辑"): CollectionSong {
        val tag=color?.let {
            val picture=byteArrayOf(0)+"image/png".toByteArray()+byteArrayOf(0,3,0)+png(it)
            "APIC".toByteArray()+java.nio.ByteBuffer.allocate(4).putInt(picture.size).array()+byteArrayOf(0,0)+picture
        } ?: byteArrayOf()
        val file=File(folder,"$title.mp3")
        file.outputStream().use { out ->
            out.write("ID3".toByteArray()+byteArrayOf(3,0,0,0,0,(tag.size shr 7).toByte(),(tag.size and 127).toByte())+tag)
            repeat(100) {out.write(byteArrayOf(0xff.toByte(),0xfb.toByte(),0x90.toByte(),0)+ByteArray(413))}
        }
        return CollectionSong.local(LocalTrackEntity(android.net.Uri.fromFile(file).toString(),"test",title,title,file.name,"mp3",
            title,"测试艺人",album,"mp3",44100,null,2,128,2600,null,null,file.length(),1,1,true,null))
    }

    @Test fun playerStarUpdatesLikedPlaylistAndCoversFollowFirstSong() {
        val c=i.targetContext
        val repo=MusicCollection(c)
        val tracks=MusicLibraryDatabase.get(c).localTrackDao()
        val folder=File(c.cacheDir,"playlist-test-"+java.util.UUID.randomUUID()).apply {mkdirs()}
        val one=fixture(folder,"第一首",android.graphics.Color.RED); val two=fixture(folder,"第二首",android.graphics.Color.BLUE)
        val name="封面验证"+folder.name.takeLast(5)
        val id=runBlocking {
            tracks.upsertAll(listOf(one.local!!,two.local!!))
            repo.createPlaylist(name).also {repo.addToPlaylist(it,listOf(one,two))}
        }
        val key="list:$id"
        val connection=MediaController.Builder(c, SessionToken(c,android.content.ComponentName(c,PlaybackService::class.java)))
            .setApplicationLooper(android.os.Looper.getMainLooper()).buildAsync()
        val controller=connection.get(12,java.util.concurrent.TimeUnit.SECONDS)
        var home:PodHomeActivity?=null
        var player:NowPlayingActivity?=null
        fun appPlayer()=i.startActivitySync(Intent(c,NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as NowPlayingActivity
        fun checkCover(channel:(Int)->Int) {
            val deadline=SystemClock.uptimeMillis()+6000
            do {
                val y=rect(find(name)).centerY()
                val shot=requireNotNull(i.uiAutomation.takeScreenshot())
                val value=shot.getPixel((52*c.resources.displayMetrics.density).toInt(),y)
                shot.recycle()
                if(channel(value)>215 && listOf(android.graphics.Color.red(value),android.graphics.Color.green(value),android.graphics.Color.blue(value)).min()<50) return
                SystemClock.sleep(150)
            } while(SystemClock.uptimeMillis()<deadline)
            fail("Playlist cover did not update")
        }
        try {
            var empty=false
            i.runOnMainSync {empty=controller.mediaItemCount==0}
            org.junit.Assume.assumeTrue("Requires an unused test queue",empty)
            i.runOnMainSync {controller.setMediaItem(one.mediaItem(c))}
            home=i.startActivitySync(Intent(c,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as PodHomeActivity
            settle();click("切换到资料库");click("播放列表")
            assertTrue(headingRect("播放列表").bottom<rect(find("我喜欢")).centerY())
            checkCover(android.graphics.Color::red)
            player=appPlayer();settle();click("加入我喜欢");find("从我喜欢移除")
            i.runOnMainSync {player?.finish()};settle()
            click("我喜欢");find(one.title)
            player=appPlayer();settle();click("从我喜欢移除");find("加入我喜欢")
            i.runOnMainSync {player?.finish()};settle()
            find("这里还没有歌曲");click("返回上一级")
            runBlocking {repo.dao.remove(id,one.key)}
            checkCover(android.graphics.Color::blue)
            val image=File(folder,"custom.png").apply {writeBytes(png(android.graphics.Color.GREEN))}
            runBlocking {repo.dao.setCover(PlaylistCover(key,com.qingyin.a306player.importPlaylistCover(c,android.net.Uri.fromFile(image))))}
            checkCover(android.graphics.Color::green)
            click(name);click("更多选项");click("更换封面");click("使用第一首歌的封面");click("返回上一级")
            checkCover(android.graphics.Color::blue)
        } finally {
            i.runOnMainSync {
                if(controller.currentMediaItem?.mediaId==one.key) controller.clearMediaItems()
                MediaController.releaseFuture(connection)
                player?.let {if(!it.isDestroyed) it.finish()}
                home?.finish()
            }
            runBlocking {repo.dao.remove(LIKED_PLAYLIST_ID,one.key);repo.dao.deletePlaylist(id)
                tracks.removeFromLibrary(one.key);tracks.removeFromLibrary(two.key)}
            folder.listFiles()?.forEach {it.delete()};folder.delete()
        }
    }

    @Test fun keyboardKeepsLibraryDockOffscreenAndPlaylistFormCentered() {
        val home = i.startActivitySync(Intent(i.targetContext, PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun openKeyboard(label: String) {
            val bounds = rect(find(label))
            val t = SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN, bounds.exactCenterX(), bounds.exactCenterY(), t)
            pointer(MotionEvent.ACTION_UP, bounds.exactCenterX(), bounds.exactCenterY(), t)
            settle(1000)
            i.runOnMainSync { assertTrue(home.window.decorView.rootWindowInsets.isVisible(android.view.WindowInsets.Type.ime())) }
            assertFalse(nodes(i.uiAutomation.rootInActiveWindow).any { it.contentDescription == "切换到资料库" })
        }
        try {
            click("切换到资料库")
            val dock = rect(control("切换到资料库"))
            click("歌曲")
            openKeyboard("搜索歌曲")
            capture("v12-songs-ime")
            i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            settle()
            assertEquals(dock, rect(control("切换到资料库")))
            click("返回上一级")
            click("更多选项")
            find("导入音乐")
            assertFalse(nodes(i.uiAutomation.rootInActiveWindow).any { it.text == "资料库选项" || it.contentDescription == "关闭" })
            i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            settle()
            click("新建播放列表")
            val bounds = home.windowManager.currentWindowMetrics.bounds
            val field = rect(find("播放列表名称"))
            assertTrue(kotlin.math.abs(field.centerY() - bounds.centerY()) < bounds.height() * .10)
            capture("v12-centered-playlist")
            openKeyboard("播放列表名称")
            capture("v12-playlist-ime")
            i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            settle()
            click("关闭")
            assertEquals(dock, rect(control("切换到资料库")))
        } finally { i.runOnMainSync { home.finish() } }
    }

    @Test fun albumMenusStayReadableAtBothTintLimits() {
        val ctx = i.targetContext
        val appearance = com.qingyin.a306player.ui.UiAppearance
        val glass = com.qingyin.a306player.ui.glass.GlassOpacity
        val previousTheme = appearance.prefs(ctx).getInt("theme", 2)
        val previousTint = appearance.prefs(ctx).getFloat("glass-tint-strength", .35f)
        val dir = File(ctx.cacheDir, "contrast-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        val song = fixture(dir, "Glass study", android.graphics.Color.WHITE, "Bright sleeve")
        val dao = MusicLibraryDatabase.get(ctx).localTrackDao()
        runBlocking { dao.upsertAll(listOf(requireNotNull(song.local))) }
        var home: android.app.Activity? = null
        try {
            for ((mode, suffix) in listOf(2 to "dark", 1 to "light")) {
                i.runOnMainSync { appearance.setTheme(ctx, mode) }
                home = i.startActivitySync(Intent(ctx, PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                click("切换到搜索")
                i.runOnMainSync { glass.preview(.35f) }
                settle()
                capture("v12-dock-" + suffix)
                click("切换到资料库")
                click("专辑")
                click(song.album)
                click("专辑选项")
                for (tint in listOf(0f, 1f)) {
                    i.runOnMainSync { glass.preview(tint) }
                    settle(450)
                    val bitmap = requireNotNull(i.uiAutomation.takeScreenshot())
                    try {
                        for (label in listOf("随机播放", "接着播放整张专辑", "从资料库移除")) {
                            val bounds = rect(find(label))
                            val lightness = ArrayList<Double>(bounds.width() * bounds.height())
                            for (y in bounds.top until bounds.bottom) for (x in bounds.left until bounds.right) {
                                lightness.add(androidx.core.graphics.ColorUtils.calculateLuminance(bitmap.getPixel(x, y)))
                            }
                            lightness.sort()
                            val contrast = (lightness[lightness.lastIndex * 97 / 100] + .05) /
                                (lightness[lightness.lastIndex * 3 / 100] + .05)
                            assertTrue("$suffix tint=$tint $label contrast=$contrast", contrast >= 4.5)
                        }
                    } finally { bitmap.recycle() }
                    capture("v12-menu-" + suffix + "-" + tint.toInt())
                }
                i.runOnMainSync { home?.finish() }
                settle()
            }
        } finally {
            i.runOnMainSync {
                home?.finish()
                appearance.setTheme(ctx, previousTheme)
                glass.preview(previousTint)
                glass.save(ctx)
            }
            runBlocking { dao.removeFromLibrary(song.key) }
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun lightPlayerUsesBrightTransportOnItsArtworkCanvas() {
        val c = i.targetContext
        val appearance = com.qingyin.a306player.ui.UiAppearance
        val previousTheme = appearance.prefs(c).getInt("theme", 2)
        val dir = File(c.cacheDir, "player-glass-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        val song = fixture(dir, "White sleeve", android.graphics.Color.WHITE)
        val future = MediaController.Builder(c, SessionToken(c, android.content.ComponentName(c, PlaybackService::class.java)))
            .setApplicationLooper(android.os.Looper.getMainLooper()).buildAsync()
        val controller = future.get(12, java.util.concurrent.TimeUnit.SECONDS)
        var player: NowPlayingActivity? = null
        try {
            var empty = false
            i.runOnMainSync { empty = controller.mediaItemCount == 0 }
            org.junit.Assume.assumeTrue("Requires an unused test queue", empty)
            i.runOnMainSync {
                appearance.setTheme(c, 1)
                controller.setMediaItems(listOf(song.mediaItem(c),song.mediaItem(c),song.mediaItem(c)),1,0L)
                controller.prepare()
            }
            val activity = i.startActivitySync(Intent(c, NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as NowPlayingActivity
            player = activity
            find(song.title)
            settle(1000)
            i.runOnMainSync {
                val nightMask = android.content.res.Configuration.UI_MODE_NIGHT_MASK
                assertEquals(android.content.res.Configuration.UI_MODE_NIGHT_NO, activity.resources.configuration.uiMode and nightMask)
                for (id in listOf(R.id.playPauseButton, R.id.previousButton, R.id.nextButton)) {
                    val button = activity.findViewById<android.widget.ImageButton>(id)
                    assertTrue(androidx.core.graphics.ColorUtils.calculateLuminance(button.imageTintList!!.defaultColor) > .75)
                }
                val bars = activity.window.insetsController!!.systemBarsAppearance
                assertEquals(0, bars and android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
            }
            capture("v12-light-player")
        } finally {
            i.runOnMainSync {
                player?.finish()
                if(controller.currentMediaItem?.mediaId == song.key) controller.clearMediaItems()
                MediaController.releaseFuture(future)
                appearance.setTheme(c, previousTheme)
            }
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test fun aiInputClearsKeyboardAndModalOwnsDockFocus() {
        val a=i.startActivitySync(Intent(i.targetContext,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(1200);click("AI 小助手")
            val edit=rect(find("AI 聊天输入"))
            val down=SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN,edit.exactCenterX(),edit.exactCenterY(),down)
            pointer(MotionEvent.ACTION_UP,edit.exactCenterX(),edit.exactCenterY(),down)
            settle(1400)
            var imeHeight=0;var statusHeight=0;var imeVisible=false;var windowBottom=0
            i.runOnMainSync {
                imeVisible=a.window.decorView.rootWindowInsets.isVisible(android.view.WindowInsets.Type.ime())
                windowBottom=a.windowManager.currentWindowMetrics.bounds.bottom
                imeHeight=a.window.decorView.rootWindowInsets.getInsets(android.view.WindowInsets.Type.ime()).bottom
                statusHeight=a.window.decorView.rootWindowInsets.getInsets(android.view.WindowInsets.Type.statusBars()).top
            }
            assertTrue("IME is visible, including floating keyboards",imeVisible)
            val send=rect(find("发送 AI 消息"));val close=rect(control("关闭"))
            assertTrue("Input remains above keyboard",send.bottom<=windowBottom-imeHeight)
            assertTrue("Close stays below status bar",close.top>=statusHeight)
            assertFalse("Dock cannot cover the input",nodes(i.uiAutomation.rootInActiveWindow).any {it.contentDescription?.toString()=="切换到搜索"})
            capture("ai-keyboard-safe")
            i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);settle()
            click("关闭")
            assertTrue(control("切换到搜索").isClickable)
        } finally {i.runOnMainSync {a.finish()}}
    }

    @Test fun libraryCategoriesUseDockLensAndKeepRootSelection() {
        val a=i.startActivitySync(Intent(i.targetContext,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(1700);click("切换到资料库");click("更多选项")
            click("本地管理")
            val names=listOf("歌曲","专辑","艺人")
            listOf(2,1,0).forEach {index ->
                click("音乐库分类：${names[index]}")
                names.forEachIndexed {j,name ->
                    val n=control("音乐库分类：$name")
                    assertEquals("Category selection $name",j==index,n.isSelected)
                    assertTrue("48dp touch target",rect(n).height()>=48*a.resources.displayMetrics.density-1)
                }
                assertTrue(control("切换到资料库").isSelected)
            }
            capture("library-idle")
            val from=rect(control("音乐库分类：歌曲"));val to=rect(control("音乐库分类：专辑"))
            val down=SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN,from.exactCenterX(),from.exactCenterY(),down)
            repeat(16) {n ->
                pointer(MotionEvent.ACTION_MOVE,from.exactCenterX()+(to.exactCenterX()-from.exactCenterX())*(n+1)/16f,from.exactCenterY(),down)
                SystemClock.sleep(25)
            }
            settle(180);capture("library-lens-drag")
            pointer(MotionEvent.ACTION_UP,to.exactCenterX(),to.exactCenterY(),down);settle()
            assertTrue("Same dock lens gesture selects album category",control("音乐库分类：专辑").isSelected)
            assertTrue(control("切换到资料库").isSelected)
            click("音乐库分类：歌曲")
            click("导入音乐");capture("import-preserved")
            i.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); settle()
            find("音乐库分类：歌曲")
        } finally {i.runOnMainSync {a.finish()}}
    }
    @Test fun glassTintPersistsAndTopAloneExpandsDock() {
        val c=i.targetContext
        val prefs=com.qingyin.a306player.ui.UiAppearance.prefs(c)
        val previous=prefs.getFloat("glass-tint-strength",.35f)
        val home=i.startActivitySync(Intent(c,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            click("切换到搜索")
            val height=rect(control("切换到搜索")).top.toFloat()
            val x=c.resources.displayMetrics.widthPixels*.50f
            fun drag(from:Float,to:Float) {
                val t=SystemClock.uptimeMillis()
                pointer(MotionEvent.ACTION_DOWN,x,height*from,t)
                repeat(24) {j->pointer(MotionEvent.ACTION_MOVE,x,height*(from+(to-from)*(j+1)/24f),t);SystemClock.sleep(24)}
                SystemClock.sleep(120)
                pointer(MotionEvent.ACTION_UP,x,height*to,t)
                settle(400)
            }
            drag(.78f,.21f);drag(.78f,.21f)
            find("展开导航")
            drag(.35f,.44f)
            find("展开导航")
            repeat(5) {drag(.21f,.82f)}
            click("切换到设置")
            click("液态玻璃透明度")
            val slider=find("玻璃色调")
            val bounds=rect(slider)
            val t=SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN,bounds.exactCenterX(),bounds.exactCenterY(),t)
            pointer(MotionEvent.ACTION_MOVE,bounds.left+bounds.width()*.86f,bounds.exactCenterY(),t)
            pointer(MotionEvent.ACTION_UP,bounds.left+bounds.width()*.86f,bounds.exactCenterY(),t)
            settle()
            val changed=prefs.getFloat("glass-tint-strength",-1f)
            assertTrue("slider persisted ${changed}",changed>.70f)
            capture("v11-opacity")
            click("关闭");click("液态玻璃透明度");find("玻璃色调")
            assertEquals(changed,com.qingyin.a306player.ui.glass.GlassOpacity.strength,.01f)
        } finally {
            i.runOnMainSync {home.finish()}
            settle(150)
            i.runOnMainSync {com.qingyin.a306player.ui.glass.GlassOpacity.preview(previous);com.qingyin.a306player.ui.glass.GlassOpacity.save(c)}
        }
    }

    @Test fun songMenusShareLikedStateAndPreviewOnlyOnHold() {
        val c=i.targetContext
        val dao=com.qingyin.a306player.data.MusicLibraryDatabase.get(c).localTrackDao()
        val id=java.util.UUID.randomUUID().toString()
        val song=com.qingyin.a306player.data.LocalTrackEntity("content://fixture/$id","test",id,id,id,
            "flac","00 Menu ${id.take(6)}","Menu Artist","Menu Album","FLAC",44100,16,2,null,20000,null,null,100,0,Long.MAX_VALUE,true,null)
        val repo=com.qingyin.a306player.collection.MusicCollection(c)
        runBlocking {dao.upsertAll(listOf(song))}
        val home=i.startActivitySync(Intent(c,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            click("切换到资料库");click("歌曲");click("歌曲排序");click("名称")
            click("歌曲选项："+song.title)
            find("添加到播放列表")
            assertTrue(nodes(i.uiAutomation.rootInActiveWindow).none {it.text?.toString()==song.title})
            capture("v11-song-options")
            click("喜爱");click("歌曲筛选");click("喜爱")
            val row=rect(find(song.title))
            val t=SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN,row.exactCenterX(),row.exactCenterY(),t)
            SystemClock.sleep(750)
            pointer(MotionEvent.ACTION_UP,row.exactCenterX(),row.exactCenterY(),t);settle()
            find("撤销喜爱");find(song.title);capture("v11-song-preview")
            click("添加到播放列表");find("新建播放列表")
        } finally {
            i.runOnMainSync {home.finish()}
            runBlocking {repo.dao.remove(com.qingyin.a306player.collection.LIKED_PLAYLIST_ID,song.documentUri);dao.removeFromLibrary(song.documentUri)}
        }
    }

    @Test fun searchHeaderAndDockCollapseAndSettingsSheetStillWorks() {
        val a=i.startActivitySync(Intent(i.targetContext,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(1700)
            click("切换到搜索")
            val before=headingRect("搜索")
            val dock=rect(control("切换到搜索"))
            val start=dock.top*.80f
            val end=before.bottom+80*a.resources.displayMetrics.density
            val down=SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN,dock.exactCenterX(),start,down)
            repeat(24) {n->pointer(MotionEvent.ACTION_MOVE,dock.exactCenterX(),start+(end-start)*(n+1)/24f,down);SystemClock.sleep(20)}
            pointer(MotionEvent.ACTION_UP,dock.exactCenterX(),end,down);settle()
            assertTrue(control("展开导航").isClickable)
            assertTrue(control("输入搜索关键词").isClickable)
            capture("search-collapsed");click("展开导航");click("切换到设置")
            val until=SystemClock.uptimeMillis()+5000
            while(nodes(i.uiAutomation.rootInActiveWindow).none {it.text?.toString()=="关于 Musik"} && SystemClock.uptimeMillis()<until) {
                nodes(i.uiAutomation.rootInActiveWindow).firstOrNull {it.isScrollable}?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);settle(250)
            }
            val about=nodes(i.uiAutomation.rootInActiveWindow).first {it.text?.toString()=="关于 Musik"}
            var action=about
            while(!action.isClickable) action=requireNotNull(action.parent)
            assertTrue(action.performAction(AccessibilityNodeInfo.ACTION_CLICK));settle()
            capture("about-preserved");click("关闭")
        } finally {i.runOnMainSync {a.finish()}}
    }
}
