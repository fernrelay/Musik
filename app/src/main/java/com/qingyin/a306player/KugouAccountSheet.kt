package com.qingyin.a306player

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingyin.a306player.kugou.*
import com.qingyin.a306player.ui.glass.*
import kotlinx.coroutines.*

@Composable
internal fun KugouAccountSheet(close: () -> Unit) {
    val context = LocalContext.current
    var session by remember { mutableStateOf<KugouAccount?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        session = withContext(Dispatchers.IO) { KugouAccount.read(context) }
        loaded = true
    }
    FullFrostedDialog("酷狗音乐", close, centered = true) {
        if (!loaded) CircularProgressIndicator(color = LocalGlassPalette.current.accent)
        else session?.let { account ->
            key(account.tag) { KugouPlaylists(account) }
            DialogAction("退出酷狗账号", Modifier.fillMaxWidth()) {
                KugouAccount.logout(context)
                session = null
            }
        } ?: KugouLogin { session = it }
    }
}

@Composable
private fun KugouLogin(connected: (KugouAccount) -> Unit) {
    val context = LocalContext.current
    var address by rememberSaveable { mutableStateOf(KugouAccount.prefs(context).getString("address", "").orEmpty()) }
    var attempt by remember { mutableIntStateOf(0) }
    var working by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var message by remember { mutableStateOf("") }
    Text("搜歌和公开曲目可直接使用。读取个人歌单时，请连接你信任的 KuGouMusicApi 服务，用酷狗 App 扫码授权。",
        color = LocalGlassPalette.current.secondary, fontSize = 14.sp, lineHeight = 21.sp)
    DialogInput(address, { address = it }, "HTTPS 服务地址", enabled = !working)
    if (attempt > 0) LaunchedEffect(attempt) {
        working = true
        code = null
        message = "正在获取二维码…"
        try {
            val account = KugouAccount.connect(address)
            val (qrKey, bitmap) = withContext(Dispatchers.IO) {
                val data = account.get("login/qr/key").getJSONObject("data")
                val key = data.optString("qrcode").ifBlank { data.getString("key") }
                val image = account.get("login/qr/create", "key" to key, "qrimg" to "true")
                    .getJSONObject("data").getString("base64").substringAfter(',')
                require(image.length <= 500_000)
                val bytes = Base64.decode(image, Base64.DEFAULT)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                require(bounds.outWidth in 1..1024 && bounds.outHeight in 1..1024)
                key to requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            }
            code = bitmap
            message = "请用酷狗 App 扫描二维码"
            repeat(90) {
                delay(2000)
                when (withContext(Dispatchers.IO) { account.poll(qrKey) }) {
                    0 -> { message = "二维码已过期"; return@LaunchedEffect }
                    2 -> message = "已扫码，请在酷狗 App 中确认"
                    4 -> {
                        withContext(Dispatchers.IO) { account.persist(context) }
                        KugouAccount.prefs(context).edit().putString("address", account.base.toString()).apply()
                        connected(account)
                        return@LaunchedEffect
                    }
                }
            }
            message = "登录等待超时，请重新获取二维码"
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { message = if (e is IllegalArgumentException) "请检查 HTTPS 服务地址及二维码格式" else "未能完成登录，请检查服务连接后重试" }
        finally { working = false; code = null }
    }
    code?.let { Image(it.asImageBitmap(), "酷狗登录二维码", Modifier.fillMaxWidth().height(180.dp)) }
    if (message.isNotBlank()) Text(message, color = LocalGlassPalette.current.text, fontSize = 14.sp)
    DialogAction(if (working) "取消登录" else "获取登录二维码", Modifier.fillMaxWidth(),
        enabled = working || address.isNotBlank()) {
        if (working) { attempt = 0; code = null; message = "" } else attempt++
    }
}

private data class KugouList(val id: String, val name: String)

@Composable
private fun KugouPlaylists(account: KugouAccount) {
    var selected by remember { mutableStateOf<KugouList?>(null) }
    val play = rememberKugouAction()
    Text(selected?.name ?: "我的歌单", color = LocalGlassPalette.current.text, fontSize = 19.sp)
    selected?.let { DialogAction("返回我的歌单", Modifier.fillMaxWidth()) { selected = null } }
    key(selected) {
        var query by rememberSaveable { mutableStateOf("") }
        DialogInput(query, { query = it }, if (selected == null) "筛选已加载的歌单" else "筛选已加载的歌曲")
        var page by remember { mutableIntStateOf(1) }
        var retry by remember { mutableIntStateOf(0) }
        var lists by remember { mutableStateOf(emptyList<KugouList>()) }
        var songs by remember { mutableStateOf(emptyList<KugouSong>()) }
        var busy by remember { mutableStateOf(true) }
        var failed by remember { mutableStateOf(false) }
        var more by remember { mutableStateOf(false) }
        LaunchedEffect(page,retry) {
            busy = true
            failed = false
            try {
                val id = selected?.id
                val rows = withContext(Dispatchers.IO) {
                    val paging = arrayOf("page" to page.toString(), "pagesize" to "30")
                    if (id == null) account.get("user/playlist", *paging).accountRows()
                    else account.get("playlist/track/all", "id" to id, *paging).accountRows()
                }
                if (id == null) lists = (lists + (0 until rows.length()).mapNotNull { i ->
                    val item = rows.optJSONObject(i) ?: return@mapNotNull null
                    val key = item.optString("global_collection_id")
                    if (key.isBlank()) null else KugouList(key, item.optString("name").ifBlank { item.optString("listname","未命名歌单") })
                }).distinctBy { it.id }
                else songs = (songs + KugouMusic.songs(rows)).distinctBy { it.hash }
                more = rows.length() >= 30
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
        val visibleLists = lists.filter { it.name.contains(query.trim(), true) }
        val visibleSongs = songs.filter { it.title.contains(query.trim(), true) || it.artist.contains(query.trim(), true) }
        visibleLists.forEach { item -> BrowseRow(item.name, R.drawable.ic_home_library) { selected = item } }
        visibleSongs.forEach { song -> KugouSongRow(song, play) }
        if (busy) CircularProgressIndicator(Modifier.size(26.dp), color = LocalGlassPalette.current.accent)
        else if (failed) DialogAction("读取失败，点此重试", Modifier.fillMaxWidth()) { retry++ }
        else if (more) DialogAction("加载更多", Modifier.fillMaxWidth()) { page++ }
        else if (visibleLists.isEmpty() && visibleSongs.isEmpty()) Text(if (query.isBlank()) "暂无内容" else "没有匹配结果", color = LocalGlassPalette.current.secondary)
    }
}
