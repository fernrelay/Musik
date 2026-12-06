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
import androidx.compose.ui.text.input.KeyboardType
import org.json.JSONObject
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
        } ?: run {
            var qr by rememberSaveable { mutableStateOf(false) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogAction("短信验证码", Modifier.weight(1f), selected = !qr) { qr = false }
                DialogAction("扫码登录", Modifier.weight(1f), selected = qr) { qr = true }
            }
            if (qr) KugouLogin { session = it } else KugouSmsLogin { session = it }
        }
    }
}

@Composable
private fun KugouSmsLogin(connected: (KugouAccount) -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { KugouAccount.prefs(context) }
    val scope = rememberCoroutineScope()
    var phone by remember { mutableStateOf("") }
    var captcha by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var until by remember { mutableLongStateOf(prefs.getLong("smsUntil", 0L)) }
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(until) {
        do {
            seconds = ((until - System.currentTimeMillis() + 999) / 1000).coerceIn(0, 60).toInt()
            if (seconds > 0) delay(500)
        } while (seconds > 0)
    }
    val validPhone = phone.length == 11 && phone.startsWith('1')
    fun submit(send: Boolean) {
        if (busy || !validPhone || (send && System.currentTimeMillis() < until) ||
            (!send && captcha.length !in 4..8)) return
        busy = true
        message = ""
        scope.launch {
            try {
                val args = JSONObject().put("phone", phone).put("mid", prefs.getString("smsMid", null))
                if (send) {
                    val result = KugouDart.request(context, "sendSms", args)
                    val sent = result.getBoolean("sent")
                    val error = result.optInt("code")
                    if (sent || error == 20016) {
                        until = System.currentTimeMillis() + 60_000
                        prefs.edit().putLong("smsUntil", until).putString("smsMid", result.getString("mid")).apply()
                    }
                    message = when {
                        sent -> "验证码已发送，请查看手机短信"
                        error == 20015 -> "该号码已达酷狗短信发送上限"
                        error == 20016 -> "发送过于频繁，请稍后重试"
                        error == 20017 -> "请检查手机号码"
                        else -> "酷狗未确认发送，请稍后再试"
                    }
                } else {
                    val reply = KugouDart.request(context, "verifySms", args.put("captcha", captcha))
                    if (reply.optBoolean("rejected")) message = "酷狗未确认登录，请检查验证码是否正确或已过期"
                    else {
                        val account = KugouAccount.fromLogin(reply)
                        withContext(Dispatchers.IO) { account.persist(context) }
                        captcha = ""
                        connected(account)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "未能连接酷狗，请检查网络后重试" }
            finally { busy = false }
        }
    }
    DialogInput(phone, { phone = it.filter { c -> c in '0'..'9' }.take(11); captcha = ""; message = "" },
        "11 位手机号", keyboard = KeyboardType.Phone, enabled = !busy)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        DialogInput(captcha, { captcha = it.filter { c -> c in '0'..'9' }.take(8) },
            "短信验证码", Modifier.weight(1f), keyboard = KeyboardType.Number, enabled = !busy,
            onDone = { submit(false) })
        DialogAction(if (seconds > 0) "${seconds} 秒后重发" else "获取验证码",
            enabled = validPhone && !busy && seconds == 0) { submit(true) }
    }
    if (message.isNotBlank()) Text(message, color = LocalGlassPalette.current.text, fontSize = 14.sp)
    DialogAction(if (busy) "处理中…" else "登录酷狗音乐", Modifier.fillMaxWidth(),
        enabled = validPhone && captcha.length in 4..8 && !busy) { submit(false) }
}

@Composable
private fun KugouLogin(connected: (KugouAccount) -> Unit) {
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    var code by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var message by remember { mutableStateOf("") }
    Text("用酷狗音乐 App 扫码，即可在资料库中查看自己的歌单。",
        color = LocalGlassPalette.current.secondary, fontSize = 14.sp, lineHeight = 21.sp)
    if (attempt > 0) LaunchedEffect(attempt) {
        try {
            message = "正在获取二维码…"
            val reply = KugouDart.request(context, "login") { update ->
                if (update.getString("state") == "scanned") message = "已扫码，请在酷狗 App 中确认"
                else {
                    val image = update.getString("image").substringAfter(',')
                    require(image.length in 1..500_000)
                    val bytes = Base64.decode(image, Base64.DEFAULT)
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    require(bounds.outWidth in 1..1024 && bounds.outHeight in 1..1024)
                    code = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                    message = "请用酷狗音乐 App 扫描二维码"
                }
            }
            if (reply.optBoolean("expired")) message = "二维码已过期，请重新获取"
            else {
                val account = KugouAccount.fromLogin(reply)
                withContext(Dispatchers.IO) { account.persist(context) }
                connected(account)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "登录未完成，请检查网络后重新获取二维码" }
        finally { code = null; attempt = 0 }
    }
    code?.let { Image(it.asImageBitmap(), "酷狗登录二维码", Modifier.fillMaxWidth().height(190.dp)) }
    if (message.isNotBlank()) Text(message, color = LocalGlassPalette.current.text, fontSize = 14.sp)
    DialogAction(if (attempt > 0) "取消登录" else "获取登录二维码", Modifier.fillMaxWidth()) {
        if (attempt > 0) { attempt = 0; code = null; message = "" } else attempt = 1
    }
}

private data class KugouList(val id: String, val name: String)

@Composable
private fun KugouPlaylists(account: KugouAccount) {
    var selected by remember { mutableStateOf<KugouList?>(null) }
    val play = rememberKugouAction(account.tag)
    val context = LocalContext.current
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
                val result = withContext(Dispatchers.IO) { account.page(context, id, page) }
                if (id == null) lists = (lists + result.rows.mapNotNull { item ->
                    val key = item.optString("global_collection_id")
                    if (key.isBlank()) null else KugouList(key, item.optString("name").ifBlank { item.optString("listname","未命名歌单") })
                }).distinctBy { it.id }
                else songs = (songs + KugouMusic.songs(org.json.JSONArray(result.rows))).distinctBy { it.hash }
                more = result.more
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
