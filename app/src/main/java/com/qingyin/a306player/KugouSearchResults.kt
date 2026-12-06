package com.qingyin.a306player

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.qingyin.a306player.kugou.*
import com.qingyin.a306player.ui.glass.findHostActivity
import com.qingyin.a306player.ui.glass.LocalGlassPalette
import kotlinx.coroutines.*

@Composable
internal fun KugouSearchResults(term: String, list: LazyListState, keyboard: Boolean) {
    var page by remember { mutableIntStateOf(1) }
    var retry by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf(emptyList<KugouSong>()) }
    var more by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(page, retry) {
        busy = true
        failed = false
        try {
            val result = withContext(Dispatchers.IO) { KugouMusic.search(term, page) }
            rows = (rows + result.rows).distinctBy { it.hash }
            more = result.more
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { busy = false }
    }
    val play = rememberKugouAction()
    LazyColumn(state = list, contentPadding = PaddingValues(bottom = if (keyboard) 20.dp else 150.dp)) {
        items(rows, key = { it.hash }) { song -> KugouSongRow(song, play) }
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = LocalGlassPalette.current.accent) }
        else if (failed) item { ActionText("酷狗搜索失败，点此重试") { retry++ } }
        else if (rows.isEmpty()) item { Text("酷狗没有找到匹配的歌曲", color = LocalGlassPalette.current.secondary) }
        else if (more) item { ActionText("更多歌曲") { page++ } }
    }
}

@Composable
internal fun rememberKugouAction(owner: String? = null): (KugouSong, Boolean) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<Job?>(null) }
    return { song, enqueue ->
        pending?.cancel()
        pending = scope.launch {
            try {
                val (link, account) = withContext(Dispatchers.IO) {
                    val session = KugouAccount.read(context)
                    if (owner != null && session?.tag != owner) throw KugouUnavailable("请重新打开当前账号的歌单")
                    KugouMusic.resolve(context, song.hash, session, song.albumId, song.audioId) to session?.tag
                }
                (context.findHostActivity() as? PodHomeActivity)?.playKugou(song, link.cover, account, enqueue)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Toast.makeText(context, (e as? KugouUnavailable)?.message ?: "酷狗歌曲加载失败，请稍后再试", Toast.LENGTH_LONG).show()
            }
        }
    }
}

@Composable
internal fun KugouSongRow(song: KugouSong, play: (KugouSong, Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            BrowseRow(song.title, detail = listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" · ")) {
                play(song, false)
            }
        }
        IconButton(onClick = { play(song, true) }) {
            Icon(painterResource(R.drawable.ic_glass_queue), "加入队列 · ${song.title}",
                Modifier.size(22.dp), tint = LocalGlassPalette.current.secondary)
        }
    }
}
