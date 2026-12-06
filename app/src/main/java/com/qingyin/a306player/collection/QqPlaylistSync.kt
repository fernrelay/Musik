package com.qingyin.a306player.collection

import android.content.Context
import androidx.room.withTransaction
import com.qingyin.a306player.qq.*
import com.qingyin.qqmusic.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

internal data class PlaylistSyncIssue(val owner: Long, val list: Long?, val message: String)

internal data class PlaylistDelta(val add: Set<String>, val remove: Set<String>, val pull: Set<String>, val drop: Set<String>)

internal fun playlistDelta(base: Set<String>, local: Set<String>, remote: Set<String>) = PlaylistDelta(
    add = (local - base) - remote, remove = (base - local) intersect remote,
    pull = (remote - base) - local, drop = (base - remote) intersect local
)

internal class QqPlaylistSync(context: Context,
    private val db: CollectionDatabase = CollectionDatabase.get(context),
    snapshots: QqSnapshotDao = QqLibraryDatabase.get(context).snapshots(),
) {
    private val app = context.applicationContext
    private val dao = db.dao()
    private val vault = QqCredentialVault(app)
    private val client = QqRuntime.client(app)
    private val store = QqLibraryStore(snapshots, client)

    companion object {
        private val lock = Mutex()
        val issue = MutableStateFlow<PlaylistSyncIssue?>(null)
        private val liked = QqPlaylist(201, "我喜欢", "", 0, QqPlaylist.Kind.LIKED, 201)
    }

    private fun credential(owner: Long) = checkNotNull(vault.load()?.takeIf { it.musicId == owner }) { "QQ 音乐账号已切换" }

    fun schedule(id: Long, owner: Long) {
        PlaylistSyncJob.enqueue(app, owner, id)
    }

    suspend fun sync(owner: Long, only: Long? = null) = withContext(Dispatchers.IO) {
        lock.withLock {
            val account = credential(owner)
            val owned = store.syncCreatedPlaylists(account).associateBy { it.id }.toMutableMap()
            val lists = dao.playlists().filter { only == null || it.id == only }
            var failure: Exception? = null
            for (list in lists) {
                try { reconcile(account, list, owned) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { failure = e }
            }
            failure?.let { throw it }
            if (issue.value?.let { it.owner == owner && (only == null || only == it.list) } == true) issue.value = null
        }
    }

    private suspend fun reconcile(c: QqCredential, list: UserPlaylist, owned: MutableMap<Long, QqPlaylist>) {
        val owner = c.musicId
        val prefix = "qq:$owner:"
        val local = dao.entries(list.id).mapNotNull { it.song.takeIf { key -> key.startsWith(prefix) }?.removePrefix(prefix) }.toSet()
        var link = dao.link(list.id, owner)
        if (list.id != LIKED_PLAYLIST_ID && local.isEmpty() && link == null) return
        if (link != null && link.tid < 0) return
        if (link != null && link.tid > 0 && list.id > 0 && link.tid !in owned) {
            // A remote deletion must not upload this playlist again or discard local files.
            dao.putLink(link.copy(tid = -1, dir = 0))
            return
        }
        val target = when {
            list.id == LIKED_PLAYLIST_ID -> liked
            link != null && link.tid > 0 -> owned.getValue(link.tid)
            else -> {
                val pending = link
                val recovered = pending?.takeIf { it.attemptedAt > 0 }?.let { claim -> owned.values.singleOrNull { it.title == claim.name } }
                if (recovered != null) recovered else {
                    val occupied = owned.values.map { it.title }.toSet()
                    val name = pending?.takeIf { it.attemptedAt > 0 }?.name ?: if (list.name !in occupied) list.name else
                        generateSequence(2) { it + 1 }.map { "${list.name.take(50)} ($it)" }.first { it !in occupied }
                    val now = System.currentTimeMillis()
                    check(pending == null || now - pending.attemptedAt > 60_000) { "正在核对 QQ 新歌单，请稍后重试" }
                    dao.putLink(QqPlaylistLink(list.id, owner, 0, 0, name, attemptedAt = now))
                    client.createPlaylist(credential(owner), name).also { owned[it.id] = it }
                }
            }
        }
        if (link == null || link.tid == 0L) {
            link = QqPlaylistLink(list.id, owner, target.id, target.dirId, target.title)
            withContext(NonCancellable) { dao.putLink(link) }
            if (target.kind == QqPlaylist.Kind.CREATED) store.syncCreatedPlaylists(c)
        }
        val baseArray = JSONArray(link.baseline)
        val base = (0 until baseArray.length()).mapTo(hashSetOf()) { baseArray.getString(it) }
        val before = store.syncSongs(c, target).associateBy { it.mid }
        val delta = playlistDelta(base, local, before.keys)
        val additions = if (delta.add.isEmpty()) emptyList() else {
            val saved = dao.saved().filter { it.account == owner && it.mid in delta.add }.associateBy { it.mid }
            delta.add.map { mid -> QqLibraryStore.songFromJson(JSONObject(checkNotNull(saved[mid]) { "缺少待同步曲目的资料" }.payload)) }
        }
        write(target, additions, owner, true)
        write(target, delta.remove.map { before.getValue(it) }, owner, false)
        val after = if (delta.add.isEmpty() && delta.remove.isEmpty()) before else store.syncSongs(c, target).associateBy { it.mid }
        check(after.keys.containsAll(delta.add) && delta.remove.none(after::containsKey)) { "QQ 音乐尚未确认曲目变更，请稍后重试" }
        val merged = playlistDelta(base, local, after.keys)
        db.withTransaction {
            for (mid in merged.drop) dao.remove(list.id, prefix + mid)
            dao.append(list.id, merged.pull.map { prefix + it })
            val entries = dao.entries(list.id)
            val remoteOrder = after.keys.map { prefix + it }
            val slots = entries.filter { it.song.startsWith(prefix) }
            if (slots.map { it.song }.toSet() == remoteOrder.toSet()) {
                slots.zip(remoteOrder).forEach { (slot, key) ->
                    if (slot.song != key) dao.position(list.id, key, slot.position)
                }
            }
            if (list.id > 0 && list.name != target.title) dao.rename(list.id, target.title)
            dao.putLink(link.copy(name = target.title, baseline = JSONArray(after.keys.toList()).toString()))
        }
    }

    private suspend fun write(target: QqPlaylist, songs: List<QqSong>, owner: Long, add: Boolean) {
        for (batch in songs.distinctBy { it.mid }.chunked(50)) {
            val c = credential(owner)
            if (target.kind == QqPlaylist.Kind.LIKED) client.editLikedSongs(c, batch, add)
            else if (add) client.addSongsToPlaylist(c, target, batch)
            else client.removeSongsFromPlaylist(c, target, batch)
        }
    }

    suspend fun editCloud(owner: Long, target: QqPlaylist, songs: List<CollectionSong>, add: Boolean) = withContext(Dispatchers.IO) {
        val online = songs.filter { it.online != null }
        check(online.all { it.account == owner }) { "歌曲来自其他 QQ 音乐账号" }
        if (online.isEmpty()) return@withContext
        lock.withLock {
            val c = credential(owner)
            val before = store.syncSongs(c, target).map { it.mid }.toSet()
            val changed = online.mapNotNull { it.online }.filter { (it.mid in before) != add }
            write(target, changed, owner, add)
            if (changed.isNotEmpty()) {
                val actual = store.syncSongs(c, target).map { it.mid }.toSet()
                check(changed.all { (it.mid in actual) == add }) { "QQ 音乐尚未确认曲目变更，请刷新歌单" }
            }
            if (add) online.map { it.key }.chunked(500).forEach { dao.include(it) }
        }
    }

    suspend fun deleteLibrarySong(song: CollectionSong, removeLocal: suspend () -> Unit) = withContext(Dispatchers.IO) {
        val track = requireNotNull(song.online)
        val owner = requireNotNull(song.account)
        lock.withLock {
            val c = credential(owner)
            val targets = client.getCreatedPlaylists(c).filter { it.kind == QqPlaylist.Kind.CREATED } + liked
            for (target in targets) {
                val member = store.syncSongs(c, target).firstOrNull { it.mid == track.mid } ?: continue
                write(target, listOf(member), owner, false)
                check(store.syncSongs(c, target).none { it.mid == track.mid }) { "「${target.title}」尚未确认删除，请重试" }
            }
            removeLocal()
        }
    }

    suspend fun deleteLocalPlaylist(id: Long, owner: Long?) = withContext(Dispatchers.IO) {
        lock.withLock {
            val link = owner?.let { dao.link(id, it) }
            if (link != null && link.tid > 0 && id > 0) {
                val c = credential(link.account)
                val target = client.getCreatedPlaylists(c).firstOrNull { it.id == link.tid && it.kind == QqPlaylist.Kind.CREATED }
                if (target != null) client.deletePlaylist(c, target)
            }
            dao.deletePlaylist(id)
        }
    }
}
