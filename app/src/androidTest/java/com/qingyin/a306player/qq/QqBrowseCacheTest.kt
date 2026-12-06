package com.qingyin.a306player.qq
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.qqmusic.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class QqBrowseCacheTest {
    private val c get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun owner(id:Long)=QqCredential(musicId=id,stringMusicId=id.toString(),musicKey="fixture",encryptUin="",loginType=1)
    @Test fun reopenUsesCacheAndRefreshReplacesOnlyCurrentAccount()=runBlocking {
        val db=Room.inMemoryDatabaseBuilder(c,QqLibraryDatabase::class.java).build()
        try {
            var calls=0
            val gateway=object:QqBrowseGateway {override suspend fun load(c:QqCredential,kind:BrowseKind,value:String,page:Int):BrowsePage {
                calls++;return BrowsePage(songs=listOf(QqSong("song$calls",calls.toLong(),"fixture","","",1000L)))
            }}
            val a=QqBrowseCache(db.snapshots(),gateway).load(owner(1),BrowseKind.DAILY)
            val cached=QqBrowseCache(db.snapshots(),gateway).load(owner(1),BrowseKind.DAILY)
            assertEquals(1,calls);assertTrue(cached.cached);assertEquals(a.songs,cached.songs)
            val b=QqBrowseCache(db.snapshots(),gateway).load(owner(2),BrowseKind.DAILY)
            assertEquals(2,calls);assertNotEquals(a.songs,b.songs)
            val refreshed=QqBrowseCache(db.snapshots(),gateway).load(owner(1),BrowseKind.DAILY,refresh=true)
            assertEquals(3,calls);assertFalse(refreshed.cached);assertNotEquals(a.songs,refreshed.songs)
            assertEquals(b.songs,QqBrowseCache(db.snapshots(),gateway).load(owner(2),BrowseKind.DAILY).songs)
            assertEquals(3,calls)
        } finally {db.close()}
    }
    @Test fun failedOrCancelledRefreshKeepsPreviousPageAndCacheIsBounded()=runBlocking {
        val db=Room.inMemoryDatabaseBuilder(c,QqLibraryDatabase::class.java).build()
        try {
            var mode=0
            val gateway=object:QqBrowseGateway {override suspend fun load(c:QqCredential,kind:BrowseKind,value:String,page:Int):BrowsePage {
                if(mode==1) throw java.io.IOException("fixture")
                if(mode==2) throw CancellationException()
                return BrowsePage(songs=listOf(QqSong("song$page",page.toLong(),"fixture","","",1000L)),hasMore=page<40)
            }}
            val cache=QqBrowseCache(db.snapshots(),gateway)
            val prior=cache.load(owner(1),BrowseKind.SEARCH,"fixture",1)
            for(failure in 1..2) {
                mode=failure
                try {cache.load(owner(1),BrowseKind.SEARCH,"fixture",1,true);fail("Refresh must fail")}
                catch(_:java.io.IOException){} catch(_:CancellationException){}
                assertEquals(prior.songs,cache.load(owner(1),BrowseKind.SEARCH,"fixture",1).songs)
            }
            mode=0
            db.snapshots().save(QqSnapshot(1,"lists","[]",0))
            for(page in 2..40) cache.load(owner(1),BrowseKind.SEARCH,"fixture",page)
            assertEquals(32,db.snapshots().all().count {it.collection.startsWith("browse:")})
            assertNotNull(db.snapshots().read(1,"lists"))
        } finally {db.close()}
    }
    @Test fun refreshingFirstPageInvalidatesStaleFollowingPagesOnlyAfterSuccess()=runBlocking {
        val db=Room.inMemoryDatabaseBuilder(c,QqLibraryDatabase::class.java).build()
        try {
            var calls=0;var broken=false
            val cache=QqBrowseCache(db.snapshots(),object:QqBrowseGateway {
                override suspend fun load(c:QqCredential,kind:BrowseKind,value:String,page:Int):BrowsePage {
                    calls++;if(broken) throw java.io.IOException("fixture")
                    return BrowsePage(songs=listOf(QqSong("song$calls",null,"fixture","","",1000L)),hasMore=true)
                }
            })
            cache.load(owner(1),BrowseKind.SEARCH,"fixture",1)
            val oldPage=cache.load(owner(1),BrowseKind.SEARCH,"fixture",2)
            broken=true
            try {cache.load(owner(1),BrowseKind.SEARCH,"fixture",1,true);fail("Expected failure")} catch(_:java.io.IOException){}
            assertEquals(oldPage.songs,cache.load(owner(1),BrowseKind.SEARCH,"fixture",2).songs)
            broken=false;cache.load(owner(1),BrowseKind.SEARCH,"fixture",1,true)
            assertEquals(1,db.snapshots().all().count {it.collection.startsWith("browse:SEARCH:")})
            assertNotEquals(oldPage.songs,cache.load(owner(1),BrowseKind.SEARCH,"fixture",2).songs)
        } finally {db.close()}
    }

}
