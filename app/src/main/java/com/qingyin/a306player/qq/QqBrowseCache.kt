package com.qingyin.a306player.qq

import com.qingyin.qqmusic.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

enum class BrowseKind { DAILY, SQUARE, SEARCH, PLAYLIST }
data class BrowsePage(val songs:List<QqSong> = emptyList(),val playlists:List<QqPlaylist> = emptyList(),
    val hasMore:Boolean=false,val savedAt:Long=System.currentTimeMillis(),val cached:Boolean=false)
interface QqBrowseGateway {
    suspend fun load(c:QqCredential,kind:BrowseKind,value:String,page:Int):BrowsePage
}
/** Bounded, account-scoped metadata snapshots. Failed/cancelled refresh never erases a saved page. */
class QqBrowseCache(private val dao:QqSnapshotDao,private val gateway:QqBrowseGateway) {
    constructor(dao:QqSnapshotDao,client:QqMusicClient):this(dao,object:QqBrowseGateway {
        override suspend fun load(c:QqCredential,kind:BrowseKind,value:String,page:Int):BrowsePage=when(kind) {
            BrowseKind.DAILY->BrowsePage(songs=client.dailySongs(c))
            BrowseKind.SQUARE->client.discoverPlaylists(c,page).let {BrowsePage(playlists=it,hasMore=it.isNotEmpty())}
            BrowseKind.SEARCH->client.searchSongs(value,page,c).let {BrowsePage(songs=it.songs,hasMore=it.hasMore)}
            BrowseKind.PLAYLIST->client.getPlaylistTracks(c,value.toLong(),page,100).let {BrowsePage(songs=it.songs,hasMore=it.hasMore)}
        }
    })
    private fun key(kind:BrowseKind,value:String,page:Int):String {
        val hash=MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") {"%02x".format(it)}
        return "browse:${kind.name}:$hash:$page"
    }
    suspend fun load(c:QqCredential,kind:BrowseKind,value:String="",page:Int=1,refresh:Boolean=false):BrowsePage {
        require(page in 1..100 && value.length<=100)
        val key=key(kind,value.trim(),page)
        if(!refresh) dao.read(c.musicId,key)?.let {snapshot->
            runCatching {decode(snapshot)}.getOrNull()?.let {return it}
        }
        val loaded=gateway.load(c,kind,value.trim(),page).copy(savedAt=System.currentTimeMillis(),cached=false)
        val json=JSONObject().put("more",loaded.hasMore)
            .put("songs",JSONArray().apply {loaded.songs.forEach {put(QqLibraryStore.songJson(it))}})
            .put("lists",JSONArray().apply {loaded.playlists.forEach {
                put(JSONObject().put("id",it.id).put("title",it.title).put("owner",it.owner)
                    .put("count",it.songCount).put("kind",it.kind.name).put("dir",it.dirId))
            }})
        val payload=json.toString()
        check(payload.toByteArray().size<=1024*1024) {"页面过大，未替换缓存"}
        currentCoroutineContext().ensureActive()
        dao.replaceBrowse(QqSnapshot(c.musicId,key,payload,loaded.savedAt),
            if(refresh && page==1) key.substringBeforeLast(":")+":%" else null)
        return loaded
    }
    private fun decode(snapshot:QqSnapshot):BrowsePage {
        val json=JSONObject(snapshot.payload);val songs=json.getJSONArray("songs");val lists=json.getJSONArray("lists")
        return BrowsePage(List(songs.length()) {QqLibraryStore.songFromJson(songs.getJSONObject(it))},
            List(lists.length()) {index->lists.getJSONObject(index).let {
                QqPlaylist(it.getLong("id"),it.getString("title"),it.getString("owner"),it.getInt("count"),
                    QqPlaylist.Kind.valueOf(it.getString("kind")),it.getInt("dir"))
            }},json.getBoolean("more"),snapshot.savedAt,true)
    }
}
