package com.qingyin.a306player.collection

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

class CollectionDeviceTest {
    @Test fun mixedPlaylistPersistsOrderAndDeduplicates()= runBlocking {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val db=Room.inMemoryDatabaseBuilder(c,CollectionDatabase::class.java).build()
        try {
            val dao=db.dao()
            val id=dao.create(UserPlaylist(name="Local test"))
            dao.append(id,listOf("content://fixture/local","qq:11:song"))
            dao.append(id,listOf("qq:11:song","qq:22:song"))
            assertEquals(listOf("content://fixture/local","qq:11:song","qq:22:song"),dao.entries(id).map {it.song})
            dao.remove(id,"qq:11:song")
            assertEquals(2,dao.entries(id).size)
            dao.deletePlaylist(id)
            assertTrue(dao.entries(id).isEmpty())
        } finally {db.close()}
    }
    @Test fun upgradeKeepsCoversFavoritesAndConcurrentAppendOrder() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "collection-migration-${java.util.UUID.randomUUID()}.db"
        val cover = byteArrayOf(9, 3, 7)
        try {
            val legacy = Room.databaseBuilder(context, CollectionDatabase::class.java, name).build()
            try {
                val dao = legacy.dao()
                dao.create(UserPlaylist(LIKED_PLAYLIST_ID, "我喜欢"))
                dao.create(UserPlaylist(7, "Mixed"))
                dao.append(LIKED_PLAYLIST_ID, listOf("qq:42:one"))
                dao.insert(listOf(PlaylistEntry(7, "local", 2), PlaylistEntry(7, "qq:42:one", 12)))
                dao.setCover(PlaylistCover("list:7", cover))
                // V3 has the same tables, without the two V4 indices.
                legacy.openHelper.writableDatabase.apply {
                    execSQL("DROP INDEX index_playlist_entries_playlist_position")
                    execSQL("DROP INDEX index_playlist_entries_song")
                    version = 3
                }
            } finally { legacy.close() }
            val db = Room.databaseBuilder(context, CollectionDatabase::class.java, name)
                .addMigrations(CollectionDatabase.indexPlaylistEntries, CollectionDatabase.playlistSyncTables).build()
            try {
                    val dao = db.dao()
                    assertArrayEquals(cover, dao.observeCover("list:7").first())
                    assertEquals("qq:42:one", dao.entries(LIKED_PLAYLIST_ID).single().song)
                    assertEquals(listOf(2L, 12L), dao.entries(7).map { it.position })
                    coroutineScope {
                        repeat(3) { batch ->
                            launch { dao.append(7, listOf("local", "a$batch", "b$batch")) }
                        }
                    }
                    val entries = dao.observeEntries(7).first()
                    assertEquals(8, entries.size)
                    assertEquals(entries.size, entries.distinctBy { it.position }.size)
                    repeat(3) { batch ->
                        assertEquals(entries.indexOfFirst { it.song == "a$batch" } + 1,
                            entries.indexOfFirst { it.song == "b$batch" })
                    }
                    assertEquals(entries.last().position, dao.lastPosition(7))
            } finally { db.close() }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }

}
