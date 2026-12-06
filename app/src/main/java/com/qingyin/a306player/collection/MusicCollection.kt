package com.qingyin.a306player.collection

import com.qingyin.a306player.qq.*
import com.qingyin.qqmusic.*
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.room.*
import com.qingyin.a306player.data.*
import com.qingyin.a306player.playback.PlaybackMediaItem
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

data class CollectionSong(
    val key:String, val title:String, val artist:String, val album:String,
    val local:LocalTrackEntity?=null, val online:QqSong?=null, val account:Long?=null, val addedAt:Long=0,
) {
    fun mediaItem(context:Context?=null):MediaItem = local?.let(PlaybackMediaItem::fromTrack) ?: QqMediaItems.item(requireNotNull(account),requireNotNull(online),context?.let(QqPlaybackPreferences::quality) ?: QqFileType.FLAC)
    companion object {
        fun online(song:QqSong,owner:Long)=CollectionSong("qq:$owner:${song.mid}",song.title,song.artists,song.album,online=song,account=owner)
        fun local(track:LocalTrackEntity)=CollectionSong(track.documentUri,track.title,track.artist,track.album,local=track)
    }
}
@Entity(tableName="library_arrivals")
data class LibraryArrival(@PrimaryKey val song:String,val addedAt:Long)

@Entity(tableName="saved_online",primaryKeys=["account","mid"])
data class SavedOnline(val account:Long,val mid:String,val payload:String)
@Entity(tableName="user_playlists")
data class UserPlaylist(@PrimaryKey(autoGenerate=true) val id:Long=0,val name:String)
@Entity(tableName="playlist_entries",primaryKeys=["playlist","song"],
    indices=[Index(value=["playlist","position"]), Index(value=["song"])],foreignKeys=[
    ForeignKey(entity=UserPlaylist::class,parentColumns=["id"],childColumns=["playlist"],onDelete=ForeignKey.CASCADE)
])
data class PlaylistEntry(val playlist:Long,val song:String,val position:Long)
const val LIKED_PLAYLIST_ID = -1L

@Entity(tableName="playlist_covers")
data class PlaylistCover(@PrimaryKey val route: String, val image: ByteArray)

@Entity(tableName="qq_playlist_links", primaryKeys=["playlist","account"], foreignKeys=[
    ForeignKey(entity=UserPlaylist::class,parentColumns=["id"],childColumns=["playlist"],onDelete=ForeignKey.CASCADE)
])
data class QqPlaylistLink(val playlist: Long, val account: Long, val tid: Long, val dir: Int,
    val name: String, val baseline: String = "[]", val attemptedAt: Long = 0)

@Entity(tableName="library_exclusions")
data class LibraryExclusion(@PrimaryKey val song: String)

@Dao
interface CollectionDao {
    @Query("SELECT * FROM qq_playlist_links WHERE account=:owner")
    fun observeLinks(owner: Long): Flow<List<QqPlaylistLink>>
    @Query("SELECT * FROM qq_playlist_links WHERE playlist=:id AND account=:owner")
    suspend fun link(id: Long, owner: Long): QqPlaylistLink?
    @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun putLink(link: QqPlaylistLink)
    @Query("SELECT song FROM library_exclusions") fun exclusions(): Flow<List<String>>
    @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun exclude(row: LibraryExclusion)
    @Query("DELETE FROM library_exclusions WHERE song IN (:keys)") suspend fun include(keys: List<String>)

    @Query("SELECT * FROM library_arrivals") suspend fun arrivals():List<LibraryArrival>
    @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun recordArrivals(rows:List<LibraryArrival>)
    @Query("DELETE FROM library_arrivals WHERE song IN (:keys)") suspend fun forgetArrivals(keys:List<String>)
    @Query("SELECT * FROM saved_online WHERE account=:owner") fun observeSaved(owner:Long):Flow<List<SavedOnline>>
    @Query("SELECT 'qq:' || account || ':' || mid FROM saved_online") fun observeSavedKeys():Flow<List<String>>
    @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun saveAll(rows:List<SavedOnline>)
    @Query("DELETE FROM saved_online WHERE account=:owner AND mid IN (:mids)") suspend fun unsaveAll(owner:Long,mids:List<String>)
    @Query("SELECT * FROM saved_online") suspend fun saved():List<SavedOnline>
    @Query("SELECT EXISTS(SELECT 1 FROM saved_online WHERE account=:owner AND mid=:mid)") fun isSaved(owner:Long,mid:String):Flow<Boolean>
    @Query("DELETE FROM saved_online WHERE account=:owner AND mid=:mid") suspend fun unsave(owner:Long,mid:String)
    @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun save(row:SavedOnline)
    @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun saveIfMissing(row:SavedOnline)
    @Query("SELECT * FROM user_playlists ORDER BY id DESC") fun observePlaylists():Flow<List<UserPlaylist>>
    @Query("SELECT * FROM user_playlists ORDER BY id DESC") suspend fun playlists():List<UserPlaylist>
    @Insert suspend fun create(row:UserPlaylist):Long
    @Query("SELECT * FROM playlist_entries WHERE playlist=:id ORDER BY position") suspend fun entries(id:Long):List<PlaylistEntry>
    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_entries WHERE playlist=:id") suspend fun lastPosition(id:Long):Long
    @Query("SELECT * FROM playlist_entries WHERE playlist=:id ORDER BY position") fun observeEntries(id:Long):Flow<List<PlaylistEntry>>
    @Query("SELECT * FROM playlist_entries ORDER BY playlist, position") fun observeEntries():Flow<List<PlaylistEntry>>
    @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun insert(rows:List<PlaylistEntry>)
    @Transaction suspend fun append(id:Long,keys:List<String>) {
        if (keys.isEmpty()) return
        val start = lastPosition(id) + 1
        insert(keys.distinct().mapIndexed {index,key -> PlaylistEntry(id,key,start+index)})
    }
    @Query("DELETE FROM playlist_entries WHERE playlist=:id AND song=:key") suspend fun remove(id:Long,key:String):Int
    @Query("UPDATE playlist_entries SET position=:position WHERE playlist=:id AND song=:key")
    suspend fun position(id: Long, key: String, position: Long)
    @Query("DELETE FROM playlist_entries WHERE song IN (:keys) AND playlist NOT IN (SELECT playlist FROM qq_playlist_links WHERE account=:owner)")
    suspend fun removeUnlinked(owner: Long, keys: List<String>)
    @Query("DELETE FROM playlist_entries WHERE song IN (:keys)") suspend fun removeFromLists(keys:List<String>)
    @Query("SELECT EXISTS(SELECT 1 FROM playlist_entries WHERE playlist=:id AND song=:song)")
    fun observeMembership(id:Long, song:String):Flow<Boolean>
    @Transaction suspend fun toggleLiked(key:String, online:SavedOnline?) {
        if (remove(LIKED_PLAYLIST_ID,key) == 0) {
            online?.let { saveIfMissing(it) }
            append(LIKED_PLAYLIST_ID,listOf(key))
        }
    }
    @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun setCover(cover:PlaylistCover)
    @Query("SELECT image FROM playlist_covers WHERE route=:route") fun observeCover(route:String):Flow<ByteArray?>
    @Query("DELETE FROM playlist_covers WHERE route=:route") suspend fun clearCover(route:String)
    @Query("DELETE FROM user_playlists WHERE id=:id AND id > 0") suspend fun deleteUserList(id:Long)
    @Transaction suspend fun deletePlaylist(id:Long) {
        if(id > 0) { clearCover("list:$id"); deleteUserList(id) }
    }
    @Query("UPDATE user_playlists SET name=:name WHERE id=:id AND id > 0") suspend fun rename(id:Long,name:String)
}
@Database(entities=[SavedOnline::class,UserPlaylist::class,PlaylistEntry::class,PlaylistCover::class,LibraryArrival::class,QqPlaylistLink::class,LibraryExclusion::class],version=5,exportSchema=false)
abstract class CollectionDatabase:RoomDatabase() {
    abstract fun dao():CollectionDao
    companion object {
        internal val playlistSyncTables = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS qq_playlist_links (playlist INTEGER NOT NULL, account INTEGER NOT NULL, tid INTEGER NOT NULL, dir INTEGER NOT NULL, name TEXT NOT NULL, baseline TEXT NOT NULL, attemptedAt INTEGER NOT NULL, PRIMARY KEY(playlist,account), FOREIGN KEY(playlist) REFERENCES user_playlists(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE TABLE IF NOT EXISTS library_exclusions (song TEXT NOT NULL PRIMARY KEY)")
            }
        }
        internal val indexPlaylistEntries = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_playlist_entries_playlist_position ON playlist_entries(playlist, position)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_playlist_entries_song ON playlist_entries(song)")
            }
        }
        @Volatile private var instance:CollectionDatabase?=null
        private fun seedLiked(db:androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL("INSERT OR IGNORE INTO user_playlists(id,name) VALUES(?,?)",arrayOf(LIKED_PLAYLIST_ID,"我喜欢"))
        }
        fun get(context:Context)=instance ?: synchronized(this) {
            val app=context.applicationContext
            instance ?: Room.databaseBuilder(app,CollectionDatabase::class.java,"musik-collections.db")
                .addCallback(object:Callback() {
                    override fun onCreate(db:androidx.sqlite.db.SupportSQLiteDatabase) { seedLiked(db) }
                })
                .addMigrations(object:androidx.room.migration.Migration(1,2) {
                    override fun migrate(db:androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE playlist_covers (route TEXT NOT NULL PRIMARY KEY, image BLOB NOT NULL)")
                        seedLiked(db)
                        // The old player star and the home picker shared song pins. Albums are separate.
                        com.qingyin.a306player.HomePins.read(app)
                            .filter { it.startsWith("qq:") || it.startsWith("content:") || it.startsWith("file:") }
                            .forEachIndexed { index, key ->
                                db.execSQL("INSERT OR IGNORE INTO playlist_entries(playlist,song,position) VALUES(?,?,?)",
                                    arrayOf(LIKED_PLAYLIST_ID,key,index))
                            }
                    }
                },object:androidx.room.migration.Migration(2,3) {
                    override fun migrate(db:androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS library_arrivals (song TEXT NOT NULL PRIMARY KEY, addedAt INTEGER NOT NULL)")
                    }
                },indexPlaylistEntries,playlistSyncTables).build().also {instance=it}
        }
    }
}
class MusicCollection(private val context:Context) {
    val dao=CollectionDatabase.get(context).dao()
    private val local=MusicLibraryDatabase.get(context).localTrackDao()
    private val snapshots=QqLibraryDatabase.get(context).snapshots()
    private val vault=QqCredentialVault(context)
    private fun cachedPlaylistSongs(owner: Long, cache: List<QqSnapshot>): List<CollectionSong> {
        val lists = cache.firstOrNull { it.collection == "lists" }
        val created = cache.firstOrNull { it.collection == "created" && it.savedAt >= (lists?.savedAt ?: 0) }
        val activeLists = buildSet {
            add("songs:LIKED:201")
            listOfNotNull(lists, created).forEach { snapshot ->
                val names = JSONArray(snapshot.payload)
                for (i in 0 until names.length()) {
                    val list = names.getJSONObject(i)
                    val kind = list.getString("kind")
                    if (snapshot === lists && created != null && kind == "CREATED") continue
                    add("songs:$kind:${list.getLong("id")}")
                }
            }
        }
        return buildList {
            cache.filter { it.collection in activeLists }.forEach { snapshot ->
                val rows = JSONArray(snapshot.payload)
                for (i in 0 until rows.length()) {
                    val song = QqLibraryStore.songFromJson(rows.getJSONObject(i))
                    add(CollectionSong.online(song, owner).copy(addedAt = snapshot.savedAt))
                }
            }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun onlineLibrary(): Flow<List<CollectionSong>> = vault.observeAccount().distinctUntilChanged().flatMapLatest { owner ->
        if (owner == null) return@flatMapLatest flowOf(emptyList())
        val saved = dao.observeSaved(owner).distinctUntilChanged().map { rows ->
            rows.map { CollectionSong.online(QqLibraryStore.songFromJson(JSONObject(it.payload)), owner) }
        }
        val cached = snapshots.observeLibrary(owner).distinctUntilChanged().map { cachedPlaylistSongs(owner, it) }
        combine(saved, cached, dao.exclusions()) { direct, fromLists, excluded ->
            val hidden = excluded.toHashSet()
            (direct + fromLists).distinctBy { it.key }.filterNot { it.key in hidden }
        }
    }

    fun observeSongs(): Flow<List<CollectionSong>> =
        combine(local.observeAll().map { rows -> rows.filter { it.readable }.map(CollectionSong::local) }, onlineLibrary()) { localSongs, onlineSongs ->
            localSongs + onlineSongs
        }.map {songs->
            // Keep first import/sync dates stable across rescans and account changes.
            val times=CollectionDatabase.get(context).withTransaction {
                val known=dao.arrivals().associateTo(mutableMapOf()) {it.song to it.addedAt}
                val now=System.currentTimeMillis()
                val new=songs.filterNot {it.key in known}.map {song->
                    val date=song.local?.scanGeneration?.takeIf {it in 1..now} ?: song.addedAt.takeIf {it>0} ?: now
                    LibraryArrival(song.key,date).also {known[song.key]=date}
                }
                if(new.isNotEmpty()) dao.recordArrivals(new)
                known
            }
            songs.map {it.copy(addedAt=times.getValue(it.key))}
        }.flowOn(kotlinx.coroutines.Dispatchers.IO)
    suspend fun allSongs()=observeSongs().first()
    suspend fun saveOnline(song:CollectionSong) = saveOnlineSongs(listOf(song))

    suspend fun saveOnlineSongs(songs: List<CollectionSong>) {
        val online = songs.filter { it.online != null }
        if (online.isEmpty()) return
        val owner = vault.load()?.musicId
        check(owner != null && online.all { it.account == owner }) { "QQ 音乐账号已切换" }
        online.map { it.key }.chunked(500).forEach { dao.include(it) }
        dao.saveAll(online.map {
            val track = requireNotNull(it.online)
            SavedOnline(owner, track.mid, QqLibraryStore.songJson(track).toString())
        })
    }
    private suspend fun rememberLikedRemoval(owner: Long, mid: String) {
        val link = dao.link(LIKED_PLAYLIST_ID,owner) ?: QqPlaylistLink(LIKED_PLAYLIST_ID,owner,201,201,"我喜欢")
        val base = JSONArray(link.baseline)
        if ((0 until base.length()).none { base.getString(it) == mid }) dao.putLink(link.copy(baseline=base.put(mid).toString()))
    }

    suspend fun toggleLiked(item:MediaItem) {
        val key=item.mediaId
        check(!key.startsWith("kugou:")) { "酷狗歌单当前仅支持读取，可在酷狗 App 中收藏" }
        if(key.startsWith("qq:")) {
            val owner=checkNotNull(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {vault.load()?.musicId}) {"请在设置中登录 QQ 音乐"}
            val song=checkNotNull(item.onlineSong(owner)?.online) {"QQ 音乐账号已切换"}
            CollectionDatabase.get(context).withTransaction {
                dao.include(listOf(key))
                if (dao.remove(LIKED_PLAYLIST_ID,key) > 0) rememberLikedRemoval(owner,song.mid)
                else {
                    dao.saveIfMissing(SavedOnline(owner,song.mid,QqLibraryStore.songJson(song).toString()))
                    dao.append(LIKED_PLAYLIST_ID,listOf(key))
                }
            }
            QqPlaylistSync(context).schedule(LIKED_PLAYLIST_ID, owner)
        } else {
            check(local.find(key)?.readable==true) {"请先将这首歌导入资料库"}
            dao.toggleLiked(key,null)
        }
    }
    suspend fun playlists()=dao.playlists()
    suspend fun createPlaylist(name: String): Long = createWithSongs(name, emptyList())

    suspend fun createWithSongs(name: String, songs: List<CollectionSong>): Long {
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= 60) { "歌单名称需为 1–60 字" }
        val owner = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { vault.load()?.musicId }
        val id = CollectionDatabase.get(context).withTransaction {
            val id = dao.create(UserPlaylist(name = clean))
            saveOnlineSongs(songs)
            dao.append(id, songs.map { it.key })
            if (owner != null && (songs.isEmpty() || songs.any { it.online != null })) {
                dao.putLink(QqPlaylistLink(id, owner, 0, 0, clean))
            }
            id
        }
        if (owner != null && (songs.isEmpty() || songs.any { it.online != null })) QqPlaylistSync(context).schedule(id, owner)
        return id
    }

    suspend fun removeFromPlaylist(id: Long, song: CollectionSong) {
        CollectionDatabase.get(context).withTransaction {
            if (id == LIKED_PLAYLIST_ID && song.online != null && song.account != null) rememberLikedRemoval(song.account,song.online.mid)
            dao.remove(id, song.key)
        }
        if (song.online != null) song.account?.let { QqPlaylistSync(context).schedule(id, it) }
    }

    suspend fun deleteSong(song: CollectionSong) {
        if (song.online == null) removeFromDeviceLibrary(song)
        else QqPlaylistSync(context).deleteLibrarySong(song) { removeFromDeviceLibrary(listOf(song), cloudRemoved = true) }
    }

    suspend fun removeFromDeviceLibrary(song:CollectionSong) = removeFromDeviceLibrary(listOf(song))

    suspend fun removeFromDeviceLibrary(songs:List<CollectionSong>, cloudRemoved: Boolean = false) {
        val remote=songs.filter {it.online!=null}
        if(remote.isNotEmpty()) {
            val owner=vault.load()?.musicId
            check(owner!=null && remote.all {it.account==owner}) {"QQ 音乐账号已切换"}
        }
        MusicLibraryDatabase.get(context).withTransaction {
            songs.mapNotNull { it.local?.documentUri }.distinct().chunked(500).forEach { local.removeAllFromLibrary(it) }
        }
        CollectionDatabase.get(context).withTransaction {
            if (remote.isNotEmpty()) {
                remote.forEach { dao.exclude(LibraryExclusion(it.key)) }
                val owner = requireNotNull(remote.first().account)
                remote.map { requireNotNull(it.online).mid }.distinct().chunked(500).forEach { dao.unsaveAll(owner, it) }
            }
            val removed = if (cloudRemoved) songs else songs.filter { it.online == null }
            removed.map { it.key }.chunked(500).forEach { dao.removeFromLists(it) }
            if (!cloudRemoved && remote.isNotEmpty()) {
                remote.map { it.key }.chunked(500).forEach { dao.removeUnlinked(requireNotNull(remote.first().account), it) }
            }
            songs.map { it.key }.chunked(500).forEach { dao.forgetArrivals(it) }
        }
        val keys=songs.mapTo(hashSetOf()){it.key}
        val pins=com.qingyin.a306player.HomePins.read(context)
        if(pins.any {it in keys}) com.qingyin.a306player.HomePins.write(context,pins.filterNot {it in keys})
    }

    suspend fun addToPlaylist(playlistId: Long, songs: List<CollectionSong>) {
        CollectionDatabase.get(context).withTransaction {
            saveOnlineSongs(songs)
            dao.append(playlistId, songs.map { it.key })
        }
        songs.firstOrNull { it.online != null }?.account?.let { QqPlaylistSync(context).schedule(playlistId, it) }
    }
    suspend fun playlistSongs(id:Long):List<CollectionSong> {
        val available=allSongs().associateBy {it.key}
        return dao.entries(id).mapNotNull {available[it.song]}
    }
}

internal fun MediaItem.onlineSong(owner:Long?):CollectionSong? {
    val id=mediaId.split(":",limit=3)
    if(owner==null || id.size!=3 || id[0]!="qq" || id[1].toLongOrNull()!=owner) return null
    val m=mediaMetadata
    val uri=localConfiguration?.uri
    return CollectionSong.online(QqSong(id[2],m.extras?.getLong("qqSongId")?.takeIf {it>0},m.title.toString(),
        m.artist?.toString().orEmpty(),m.albumTitle?.toString().orEmpty(),m.extras?.getLong("qqDurationMs"),
        uri?.getQueryParameter("type")?.toIntOrNull() ?: m.extras?.getInt("qqSongType") ?: 0,
        uri?.getQueryParameter("media") ?: m.extras?.getString("qqMediaMid").orEmpty(),m.extras?.getString("qqAlbumMid").orEmpty()),owner)
}
