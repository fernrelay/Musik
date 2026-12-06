package com.qingyin.a306player.ai

import android.content.Context
import android.net.Uri
import com.musik.deepseek.*
import com.qingyin.a306player.collection.CollectionSong
import com.qingyin.a306player.collection.MusicCollection
import com.qingyin.a306player.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import com.qingyin.a306player.qq.*
import com.qingyin.qqmusic.QqPlaylist
import kotlinx.coroutines.CancellationException

/** Only explicitly projected metadata crosses into the network module. One instance per AI turn. */
class LocalMusicCatalog(
    context: Context,
    private val dao: LocalTrackDao = MusicLibraryDatabase.get(context).localTrackDao(),
    private val includeOnline: Boolean = false,
    override val supportsActions: Boolean = false,
    override val supportsSleep: Boolean = false,
) : LocalCatalog, ArtistPlaylistCatalog, QqPlaylistCatalog {
    private val app = context.applicationContext
    private val collection by lazy { MusicCollection(app) }
    private val songById = linkedMapOf<String, CollectionSong>()
    private val idByKey = hashMapOf<String, String>()
    private val playlistById = hashMapOf<String, Long>()
    private val playlistIdByKey = hashMapOf<Long, String>()
    private val qqDestinations = mutableMapOf<String, Pair<Long, QqPlaylist>>()

    internal fun inheritPicks(previous: LocalMusicCatalog, picks: List<AiPick>): List<AiPick> =
        picks.take(DeepSeekClient.MAX_PICKS).filter { pick ->
            val song = previous.songById[pick.song.id] ?: return@filter false
            songById[pick.song.id] = song
            idByKey[song.key] = pick.song.id
            true
        }

    override suspend fun qqPlaylists(): List<LibraryPlaylist> = withContext(Dispatchers.IO) {
        check(includeOnline && supportsActions)
        val credential = QqCredentialVault(app).load() ?: throw AiFailure("请先在设置中登录 QQ 音乐")
        QqRuntime.client(app).getCreatedPlaylists(credential)
            .filter { it.kind == QqPlaylist.Kind.CREATED && it.dirId > 0 && it.dirId != 201 }
            .map { list ->
                val id = UUID.randomUUID().toString()
                qqDestinations[id] = credential.musicId to list
                LibraryPlaylist(id, "QQ 音乐 · " + list.title)
            }
    }

    override val supportsQqSearch get() = includeOnline && com.qingyin.a306player.qq.QqCredentialVault(app).load()!=null
    override suspend fun searchQq(query:String,page:Int):OnlineSearchPage {
        require(includeOnline && query.length in 1..80 && page in 1..100)
        val credential=com.qingyin.a306player.qq.QqCredentialVault(app).load() ?: throw AiFailure("请先登录 QQ 音乐")
        val results=com.qingyin.a306player.qq.QqRuntime.client(app).searchSongs(query,page,credential)
        return OnlineSearchPage(results.songs.map {observe(CollectionSong.online(it,credential.musicId))},results.hasMore)
    }

    override suspend fun overview(): LibraryOverview = withContext(Dispatchers.IO) {
        if (!includeOnline) LibraryOverview(dao.aiCount(""), dao.aiArtists())
        else collection.allSongs().let { rows -> LibraryOverview(rows.size, rows.map { it.artist }.distinct().take(30)) }
    }

    private fun observe(song: CollectionSong): LibrarySong {
        val id = idByKey.getOrPut(song.key) { UUID.randomUUID().toString() }
        songById[id] = song
        return LibrarySong(id, song.title, song.artist, song.album,
            song.local?.durationMs ?: song.online?.durationMs, if(song.online!=null) "qq" else "local")
    }

    override suspend fun search(query: String, offset: Int): LibraryPage = withContext(Dispatchers.IO) {
        require(query.length <= 80 && offset in 0..100000)
        if (includeOnline) {
            val terms = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
            val rows = collection.allSongs().filter { song ->
                terms.all { term -> song.title.contains(term, true) || song.artist.contains(term, true) || song.album.contains(term, true) }
            }
            LibraryPage(rows.size, rows.drop(offset).take(DeepSeekClient.PAGE_SIZE).map(::observe))
        } else {
            val rows = dao.aiPage(query, offset, DeepSeekClient.PAGE_SIZE)
            val songs = rows.mapNotNull { row -> dao.find(row.documentUri)?.takeIf { it.readable } }
            LibraryPage(dao.aiCount(query), songs.map { observe(CollectionSong.local(it)) })
        }
    }

    override suspend fun artistSongs(artist: String): List<LibrarySong> = withContext(Dispatchers.IO) {
        collection.allSongs().filter { song ->
            song.artist.trim().equals(artist,true) || song.artist.split(Regex("""\s+(?:feat\.?|ft\.?|&|x|and)\s+|[,，、;/；／]""",RegexOption.IGNORE_CASE))
                .any { it.trim().equals(artist,true) }
        }.map(::observe)
    }

    override suspend fun playlists(): List<LibraryPlaylist> = withContext(Dispatchers.IO) {
        check(supportsActions)
        collection.playlists().map { row ->
            val id = playlistIdByKey.getOrPut(row.id) { UUID.randomUUID().toString() }
            playlistById[id] = row.id
            LibraryPlaylist(id, row.name)
        }
    }

    /** Resolve again on device; never accept a model-supplied URI or provider song id. */
    suspend fun resolveSongs(ids: List<String>): List<CollectionSong> = withContext(Dispatchers.IO) {
        val owner by lazy { com.qingyin.a306player.qq.QqCredentialVault(app).load()?.musicId }
        ids.distinct().mapNotNull { id ->
            val song = songById[id] ?: return@mapNotNull null
            if(song.online!=null) return@mapNotNull song.takeIf {includeOnline && it.account==owner}
            val uri = song.local?.documentUri ?: return@mapNotNull null
            val track = dao.find(uri)?.takeIf { it.readable } ?: return@mapNotNull null
            val readable = runCatching {
                app.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false
            }.getOrDefault(false)
            if (readable) CollectionSong.local(track) else null
        }
    }

    /** Compatibility for the existing local-only AI activity and callback. */
    suspend fun resolve(ids: List<String>): List<LocalTrackEntity> = resolveSongs(ids).mapNotNull { it.local }

    /** Called ONLY by the sheet's confirm button, never from an AI tool invocation. */
    suspend fun confirmCollectionAction(action: AiAction): String = withContext(Dispatchers.IO) {
        check(supportsActions)
        if (!AiPreferences(app).consent) throw AiFailure("歌曲信息共享已关闭，请重新开启后操作")
        val selected = when (action) {
            is AiAction.CreatePlaylist -> action.songs
            is AiAction.AddToPlaylist -> action.songs
            is AiAction.SaveToLibrary -> action.songs
            else -> throw AiFailure("不支持的音乐库操作")
        }
        val wholeArtist = action is AiAction.CreatePlaylist && action.allByArtist
        if ((!wholeArtist && selected.size > DeepSeekClient.MAX_PICKS) || selected.map { it.id }.distinct().size != selected.size ||
            selected.any { it.id !in songById }) throw AiFailure("歌曲已超出本轮查询范围，请重新搜索")
        val resolved = resolveSongs(selected.map { it.id })
        if (resolved.size != selected.size) throw AiFailure("歌曲不可读，请重新查询")
        when (action) {
            is AiAction.CreatePlaylist -> {
                collection.createWithSongs(action.name, resolved)
                "已创建歌单「${action.name}」 · ${resolved.size} 首"
            }
            is AiAction.AddToPlaylist -> {
                qqDestinations[action.playlist.id]?.let { (owner, playlist) ->
                    val credential = QqCredentialVault(app).load()
                    if (credential?.musicId != owner) throw AiFailure("QQ 音乐账号已切换")
                    val online = resolved.filter { it.online != null }
                    if (online.isEmpty()) return@withContext "已跳过本地歌曲，QQ 歌单没有变更"
                    com.qingyin.a306player.collection.QqPlaylistSync(app).editCloud(owner,playlist,resolved,true)
                    return@withContext "已添加 ${online.size} 首到 QQ 歌单「${playlist.title}」，跳过 ${resolved.size-online.size} 首本地歌曲"
                }
                val id = playlistById[action.playlist.id] ?: throw AiFailure("歌单已失效，请重新查询")
                if (collection.playlists().none { it.id == id && it.name == action.playlist.name })
                    throw AiFailure("歌单已更改，请重新查询后确认")
                collection.addToPlaylist(id, resolved)
                "已添加 ${resolved.size} 首到「${action.playlist.name}」"
            }
            is AiAction.SaveToLibrary -> {collection.saveOnlineSongs(resolved); "已保存到资料库"}
            else -> throw AiFailure("不支持的音乐库操作")
        }
    }
}
