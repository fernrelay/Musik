package com.qingyin.a306player.qq

import android.content.Context
import androidx.room.*
import com.qingyin.qqmusic.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

// One atomic snapshot per account/collection. No credentials or signed audio URLs.
@Entity(tableName = "qq_snapshots", primaryKeys = ["account", "collection"])
data class QqSnapshot(val account: Long, val collection: String, val payload: String, val savedAt: Long)
@Dao
interface QqSnapshotDao {
    @Query("SELECT * FROM qq_snapshots WHERE account=:account AND collection=:key")
    fun observeSnapshot(account: Long, key: String): kotlinx.coroutines.flow.Flow<QqSnapshot?>
    @Query("SELECT * FROM qq_snapshots WHERE account=:owner AND (collection IN ('lists','created') OR collection LIKE 'songs:%') ORDER BY collection")
    fun observeLibrary(owner: Long):kotlinx.coroutines.flow.Flow<List<QqSnapshot>>
    @Query("SELECT * FROM qq_snapshots")
    suspend fun all():List<QqSnapshot>
    @Query("SELECT * FROM qq_snapshots WHERE account = :account AND collection = :collection")
    suspend fun read(account: Long, collection: String): QqSnapshot?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(snapshot: QqSnapshot)
    @Query("DELETE FROM qq_snapshots WHERE account=:account AND collection LIKE :pattern")
    suspend fun invalidateBrowsePages(account:Long,pattern:String)
    @Transaction suspend fun replaceBrowse(snapshot:QqSnapshot,followingPages:String?) {
        if(followingPages!=null) invalidateBrowsePages(snapshot.account,followingPages)
        save(snapshot)
        trimBrowse(snapshot.account)
    }
    @Query("DELETE FROM qq_snapshots WHERE account = :account AND collection LIKE 'browse:%' AND collection NOT IN (SELECT collection FROM qq_snapshots WHERE account = :account AND collection LIKE 'browse:%' ORDER BY savedAt DESC, collection DESC LIMIT 32)")
    suspend fun trimBrowse(account:Long)
    @Query("DELETE FROM qq_snapshots WHERE account = :account")
    suspend fun clear(account: Long)
}
@Database(entities = [QqSnapshot::class], version = 1, exportSchema = false)
abstract class QqLibraryDatabase : RoomDatabase() {
    abstract fun snapshots(): QqSnapshotDao
    companion object {
        @Volatile private var instance: QqLibraryDatabase? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, QqLibraryDatabase::class.java, "qq-library.db")
                .build().also { instance = it }
        }
    }
}

interface QqLibraryGateway {
    suspend fun created(c: QqCredential): List<QqPlaylist>
    suspend fun favorites(c: QqCredential, page: Int): QqPlaylistCollectionPage
    suspend fun tracks(c: QqCredential, list: QqPlaylist, page: Int): QqPlaylistPage
}

class QqLibraryStore(private val dao: QqSnapshotDao, private val remote: QqLibraryGateway) {
    constructor(dao: QqSnapshotDao, client: QqMusicClient) : this(dao, object : QqLibraryGateway {
        override suspend fun created(c: QqCredential) = client.getCreatedPlaylists(c)
        override suspend fun favorites(c: QqCredential, page: Int) = client.getFavoritePage(c, page, 100)
        override suspend fun tracks(c: QqCredential, list: QqPlaylist, page: Int) =
            if (list.kind == QqPlaylist.Kind.LIKED) client.getLikedSongs(c, page, 100)
            else client.getPlaylistTracks(c, list.id, page, 100)
    })
    fun key(playlist: QqPlaylist) = "songs:${playlist.kind}:${playlist.id}"
    suspend fun playlists(account: Long): Pair<List<QqPlaylist>, Long>? =
        dao.read(account,"lists")?.let {decodeLists(it) to it.savedAt}

    suspend fun createdPlaylists(account:Long):List<QqPlaylist>? {
        val snapshot=listOfNotNull(dao.read(account,"created"),dao.read(account,"lists")).maxByOrNull {it.savedAt}
        return snapshot?.let {decodeLists(it).filter {list->list.kind==QqPlaylist.Kind.CREATED}}
    }

    suspend fun syncCreatedPlaylists(credential:QqCredential):List<QqPlaylist> {
        val lists=remote.created(credential).filter {it.kind==QqPlaylist.Kind.CREATED}.distinctBy {it.id}
        save(credential.musicId,"created",encodeLists(lists))
        return lists
    }

    private fun decodeLists(snapshot:QqSnapshot):List<QqPlaylist> {
        val a = JSONArray(snapshot.payload)
        return List(a.length()) { i -> a.getJSONObject(i).let {
            QqPlaylist(it.getLong("id"), it.getString("title"), it.getString("owner"), it.getInt("count"),
                QqPlaylist.Kind.valueOf(it.getString("kind")), it.optInt("dir"))
        } }
    }
    suspend fun songs(account: Long, playlist: QqPlaylist): Pair<List<QqSong>, Long>? =
        dao.read(account, key(playlist))?.let { snapshot ->
            val a = JSONArray(snapshot.payload)
            List(a.length()) { songFromJson(a.getJSONObject(it)) } to snapshot.savedAt
        }
    suspend fun syncPlaylists(credential: QqCredential): List<QqPlaylist> {
        val created = remote.created(credential)
        val favorites = mutableListOf<QqPlaylist>()
        var complete = false
        val signatures = hashSetOf<List<Long>>()
        for (page in 1..100) {
            currentCoroutineContext().ensureActive()
            val response = remote.favorites(credential, page)
            if (response.items.isNotEmpty()) check(signatures.add(response.items.map { it.id })) { "收藏歌单分页重复，保留本地副本" }
            favorites += response.items
            if (!response.hasMore) {
                check(response.total?.let { favorites.size >= it } != false) { "收藏歌单分页不完整，保留本地副本" }
                complete = true; break
            }
            check(response.items.isNotEmpty()) { "收藏歌单分页中断，保留本地副本" }
        }
        check(complete) { "收藏歌单分页超出安全上限，保留已保存歌单" }
        val liked = if (created.none { it.kind == QqPlaylist.Kind.LIKED })
            listOf(remote.tracks(credential, QqPlaylist(201, "我喜欢", "", 0, QqPlaylist.Kind.LIKED), 1).playlist) else emptyList()
        val result = (created + favorites + liked).distinctBy { "${it.kind}:${it.id}" }
        save(credential.musicId,"lists",encodeLists(result))
        return result
    }
    private fun encodeLists(lists:List<QqPlaylist>)=JSONArray().apply {
        lists.forEach { list->put(JSONObject().put("id",list.id).put("title",list.title).put("owner",list.owner)
            .put("count",list.songCount).put("kind",list.kind.name).put("dir",list.dirId)) }
    }
    suspend fun syncSongs(credential: QqCredential, playlist: QqPlaylist, progress: (Int, Int) -> Unit = { _, _ -> }): List<QqSong> = trackRefresh.withLock {
        val result = mutableListOf<QqSong>()
        var complete = false
        val pageSignatures = hashSetOf<List<String>>()
        for (page in 1..100) {
            currentCoroutineContext().ensureActive()
            val response = remote.tracks(credential, playlist, page)
            if (response.songs.isNotEmpty() && !pageSignatures.add(response.songs.map { it.mid }))
                error("服务端重复返回同一页，保留已保存歌曲")
            result += response.songs
            progress(result.size, response.total)
            if (!response.hasMore) {
                check(result.size >= response.total) { "歌曲分页不完整，保留已保存歌曲" }
                complete = true; break
            }
            check(response.songs.isNotEmpty()) { "歌曲分页中断，保留已保存歌曲" }
        }
        check(complete) { "歌曲分页超出安全上限，保留已保存歌曲" }
        save(credential.musicId, key(playlist), JSONArray().apply { result.forEach { put(songJson(it)) } })
        result
    }
    private suspend fun save(account: Long, key: String, array: JSONArray) {
        currentCoroutineContext().ensureActive()
        val payload = array.toString()
        check(payload.toByteArray().size <= 8 * 1024 * 1024) { "歌单过大，未替换本地副本" }
        dao.save(QqSnapshot(account, key, payload, System.currentTimeMillis()))
    }
    companion object {
        private val trackRefresh = Mutex()
        fun songJson(s: QqSong) = JSONObject().put("mid", s.mid).put("id", s.songId ?: JSONObject.NULL)
            .put("title", s.title).put("artists", s.artists).put("album", s.album)
            .put("duration", s.durationMs ?: JSONObject.NULL).put("type", s.songType).put("media", s.mediaMid).put("albumMid", s.albumMid)
        fun songFromJson(j: JSONObject) = QqSong(j.getString("mid"), if (j.isNull("id")) null else j.getLong("id"),
            j.getString("title"), j.getString("artists"), j.getString("album"),
            if (j.isNull("duration")) null else j.getLong("duration"), j.optInt("type"), j.optString("media"), j.optString("albumMid"))
    }
}
