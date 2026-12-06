package com.qingyin.a306player.collection

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.qq.*
import com.qingyin.qqmusic.QqPlaylist
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

class QqPlaylistSyncTest {
    @Test fun editsAreMergedFromBothSides() {
        val d = playlistDelta(setOf("both","remoteRemoved","localRemoved"),
            setOf("both","remoteRemoved","localNew"), setOf("both","localRemoved","remoteNew"))
        assertEquals(setOf("localNew"), d.add)
        assertEquals(setOf("localRemoved"), d.remove)
        assertEquals(setOf("remoteNew"), d.pull)
        assertEquals(setOf("remoteRemoved"), d.drop)
        val initial = playlistDelta(emptySet(), setOf("local"), setOf("alreadyOnQQ"))
        assertTrue(initial.remove.isEmpty())
        assertTrue(initial.drop.isEmpty())
    }

    @Test fun liveTemporaryMixedPlaylist(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("temporaryPlaylistWrite") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val c = checkNotNull(QqCredentialVault(app).load()) { "请在设备上登录 QQ 音乐" }
        val client = QqRuntime.client(app)
        val db = Room.inMemoryDatabaseBuilder(app, CollectionDatabase::class.java).build()
        val cache = Room.inMemoryDatabaseBuilder(app, QqLibraryDatabase::class.java).build()
        val sync = QqPlaylistSync(app, db, cache.snapshots())
        val title = "Musik同步测试-" + UUID.randomUUID().toString().take(8)
        var eligibleForCleanup = false
        try {
            val owned = client.getCreatedPlaylists(c)
            check(owned.none { it.title == title })
            val first = owned.firstOrNull { it.kind == QqPlaylist.Kind.CREATED && it.songCount > 0 }
            val track = first?.let { client.getPlaylistTracks(c,it.id,1,10).songs.firstOrNull { s -> (s.songId ?: 0) > 0 } }
                ?: client.searchSongs("晴天",1,c).songs.first { (it.songId ?: 0) > 0 }
            val dao = db.dao()
            val id = dao.create(UserPlaylist(name = title))
            val key = "qq:${c.musicId}:${track.mid}"
            val local = "content://fixture/local-only"
            dao.save(SavedOnline(c.musicId,track.mid,QqLibraryStore.songJson(track).toString()))
            dao.append(id,listOf(local,key))
            eligibleForCleanup = true
            sync.sync(c.musicId,id)
            val link = checkNotNull(dao.link(id,c.musicId))
            val target = client.getCreatedPlaylists(c).single { it.id == link.tid && it.title == title }
            assertEquals(listOf(track.mid),client.getPlaylistTracks(c,target.id).songs.map { it.mid })
            assertEquals(listOf(local,key),dao.entries(id).map { it.song })
            dao.remove(id,key)
            sync.sync(c.musicId,id)
            assertTrue(client.getPlaylistTracks(c,target.id).songs.isEmpty())
            assertEquals(listOf(local),dao.entries(id).map { it.song })
            client.addSongsToPlaylist(c,target,listOf(track))
            sync.sync(c.musicId,id)
            assertEquals(listOf(local,key),dao.entries(id).map { it.song })
            client.removeSongsFromPlaylist(c,target,listOf(track))
            sync.sync(c.musicId,id)
            assertEquals(listOf(local),dao.entries(id).map { it.song })
        } finally {
            try {
                if (eligibleForCleanup) {
                    val temp = client.getCreatedPlaylists(c).singleOrNull { it.kind == QqPlaylist.Kind.CREATED && it.title == title }
                    if (temp != null) client.deletePlaylist(c,temp)
                    assertTrue("临时歌单清理未确认",client.getCreatedPlaylists(c).none { it.title == title })
                }
            } finally { db.close(); cache.close() }
        }
    }
}
