package com.qingyin.a306player.qq

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.qqmusic.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

/** Synthetic protocol tests, deliberately separate from QqLiveAcceptanceTest. */
class QqLibraryFailureTest {
    private val account = QqCredential(7, "7", "synthetic-not-a-ticket", "", 0)
    private val list = QqPlaylist(91, "fixture", "", 130, QqPlaylist.Kind.CREATED)
    private fun song(n: Int) = QqSong("fixture-$n", n.toLong(), "fixture", "", "", 1000)
    private class Remote(val fetch: suspend (Int) -> QqPlaylistPage) : QqLibraryGateway {
        var calls = 0
        override suspend fun created(c: QqCredential) = emptyList<QqPlaylist>()
        override suspend fun favorites(c: QqCredential, page: Int) = QqPlaylistCollectionPage(emptyList(), 0, false)
        override suspend fun tracks(c: QqCredential, list: QqPlaylist, page: Int): QqPlaylistPage { calls++; return fetch(page) }
    }
    private fun db() = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, QqLibraryDatabase::class.java).build()
    @Test fun completePagesAndOfflineRead(): Unit = runBlocking {
        val db = db()
        try {
            val remote = Remote { page -> QqPlaylistPage(list, 130, page == 1, (if (page == 1) 0 until 100 else 100 until 130).map(::song)) }
            val store = QqLibraryStore(db.snapshots(), remote)
            assertEquals(130, store.syncSongs(account, list).size)
            val calls = remote.calls
            assertEquals(130, store.songs(7, list)!!.first.size)
            assertEquals("Cache read must not call any network interface", calls, remote.calls)
            assertNull(store.songs(8, list))
        } finally { db.close() }
    }
    @Test fun createdListsRemainAccountScopedAndExcludeLikedAndFavorites(): Unit = runBlocking {
        val db=db()
        try {
            val remote=object:QqLibraryGateway {
                override suspend fun created(c:QqCredential)=listOf(list,list.copy(kind=QqPlaylist.Kind.LIKED),list.copy(kind=QqPlaylist.Kind.FAVORITE))
                override suspend fun favorites(c:QqCredential,page:Int):QqPlaylistCollectionPage=error("Unrelated request")
                override suspend fun tracks(c:QqCredential,list:QqPlaylist,page:Int):QqPlaylistPage=error("Unrelated request")
            }
            val store=QqLibraryStore(db.snapshots(),remote)
            assertEquals(listOf(list),store.syncCreatedPlaylists(account))
            assertEquals(listOf(list),store.createdPlaylists(account.musicId))
            assertNull(store.createdPlaylists(account.musicId+1))
        } finally {db.close()}
    }
    @Test fun failedSecondPageKeepsOldSnapshot(): Unit = runBlocking {
        val db = db()
        try {
            val remote = Remote { page -> if (page == 2) throw java.io.IOException("synthetic failure")
                else QqPlaylistPage(list, 130, true, (0 until 100).map(::song)) }
            val store = QqLibraryStore(db.snapshots(), remote)
            val old = QqSnapshot(7, store.key(list), "[]", 123)
            db.snapshots().save(old)
            assertTrue(runCatching { store.syncSongs(account, list) }.isFailure)
            assertEquals(old, db.snapshots().read(7, store.key(list)))
        } finally { db.close() }
    }
    @Test fun cancelledSecondPageKeepsOldSnapshot(): Unit = runBlocking {
        val db = db()
        try {
            val entered = CompletableDeferred<Unit>()
            val remote = Remote { page ->
                if (page == 2) { entered.complete(Unit); awaitCancellation() }
                QqPlaylistPage(list, 130, true, (0 until 100).map(::song))
            }
            val store = QqLibraryStore(db.snapshots(), remote)
            val old = QqSnapshot(7, store.key(list), "[]", 123)
            db.snapshots().save(old)
            val job = launch { store.syncSongs(account, list) }
            withTimeout(5000) { entered.await() }
            job.cancelAndJoin()
            assertEquals(old, db.snapshots().read(7, store.key(list)))
        } finally { db.close() }
    }
    @Test fun repeatingPageCannotBecomeCompleteCache(): Unit = runBlocking {
        val db = db()
        try {
            val remote = Remote { QqPlaylistPage(list, 130, true, (0 until 100).map(::song)) }
            val store = QqLibraryStore(db.snapshots(), remote)
            assertTrue(runCatching { store.syncSongs(account, list) }.isFailure)
            assertEquals(2, remote.calls)
            assertNull(store.songs(7, list))
        } finally { db.close() }
    }
}
