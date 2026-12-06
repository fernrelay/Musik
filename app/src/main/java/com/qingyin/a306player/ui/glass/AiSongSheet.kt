package com.qingyin.a306player.ui.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musik.deepseek.DeepSeekClient
import com.musik.deepseek.AiTurn
import com.musik.deepseek.AiAction
import com.musik.deepseek.AiFailure
import com.musik.deepseek.AiPick
import com.musik.deepseek.AiAnswer
import com.musik.deepseek.LyricCandidate
import com.qingyin.a306player.ai.*
import com.qingyin.a306player.PodHomeActivity
import com.qingyin.a306player.R
import com.qingyin.a306player.automation.SleepTimer
import com.qingyin.a306player.CollectionPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun AiSongSheet(
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
    play: CollectionPlayer,
) {
    val context = LocalContext.current
    val p = LocalGlassPalette.current
    val keyboard=LocalSoftwareKeyboardController.current
    val focus=LocalFocusManager.current
    DisposableEffect(Unit) {onDispose {keyboard?.hide();focus.clearFocus()}}
    val scope = rememberCoroutineScope()
    val prefs = remember { AiPreferences(context) }
    val research = remember { PlayerResearch(context.applicationContext) }
    val turns = AiChatMemory.exchanges
    var sending by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var configured by remember { mutableStateOf(prefs.configured) }
    var consent by remember { mutableStateOf(prefs.consent) }
    var requestJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var applying by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    DisposableEffect(Unit) { onDispose { requestJob?.cancel() } }

    fun ask(input: String = AiChatMemory.draft, from: AiExchange? = null) {
        val text = input.trim()
        if (text.isEmpty() || sending || applying) return
        val researchRequest = AssistantLyrics.handles(text)
        if (!prefs.configured || !prefs.consent) {
            configured = prefs.configured
            consent = prefs.consent
            status = "请在设置中配置 DeepSeek 并允许分享歌曲信息"
            return
        }
        val prior = from ?: turns.lastOrNull()
        val catalog = LocalMusicCatalog(context.applicationContext, includeOnline = true, supportsActions = true, supportsSleep = true)
        val turn = AiExchange(text, catalog)
        val history = turns.mapNotNull { exchange -> exchange.answer?.let { AiTurn(exchange.prompt, it.reply) } }
        val picks = prior?.let { catalog.inheritPicks(it.catalog,it.answer?.picks.orEmpty()) }.orEmpty()
        if (from == null) AiChatMemory.draft = ""
        keyboard?.hide()
        focus.clearFocus()
        status = "DeepSeek 正在处理…"
        while (turns.size >= 6) turns.removeAt(0)
        turns += turn
        sending = true
        requestJob = scope.launch {
            try {
                if (researchRequest) {
                    AssistantLyrics.ask(turn, (context.findHostActivity() as? PodHomeActivity)?.assistantTrack(), picks, research)
                    status = "DeepSeek"
                } else {
                    val key = withContext(Dispatchers.IO) { prefs.loadKey() } ?: throw AiFailure("请在设置中配置 DeepSeek")
                    turn.answer = DeepSeekClient().ask(key, prefs.model, text, history, catalog,
                        previousPicks = picks, onLibraryQuery = { turn.query = it }) { status = it }
                    status = "DeepSeek Flash · 轻度"
                }
            } catch (e: CancellationException) {
                turn.notice = "本轮已取消，可重新发送"
                throw e
            } catch (e: AiFailure) {
                turn.notice = e.userMessage
                status = "请求未完成"
            } catch (_: Exception) {
                turn.notice = "DeepSeek 请求失败，请检查配置与网络后重试"
                status = "请求未完成"
            } finally {
                sending = false
                requestJob = null
            }
        }
    }

    fun selectLyrics(turn: AiExchange, candidate: LyricCandidate) {
        val track = turn.lyricTrack ?: return
        if (sending || applying) return
        sending = true
        status = "DeepSeek 正在读取并翻译歌词…"
        requestJob = scope.launch {
            try {
                val lyrics = research.select(turn.lyricCacheId, track, candidate) { original ->
                    turn.answer = AiAnswer(original.originals.joinToString("\n"), emptyList(), 0)
                }
                turn.answer = AiAnswer(if (lyrics.found.instrumental) "纯音乐" else lyrics.display.joinToString("\n"), emptyList(), 0)
                status = "歌词来源 · " + candidate.source.title
                turn.notice = null
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { turn.notice = (e as? AiFailure)?.userMessage ?: "读取或翻译失败，请重试" }
            finally { sending = false; requestJob = null }
        }
    }

    fun playSongs(turn: AiExchange, ids: List<String>) {
        scope.launch {
            try {
                val songs = turn.catalog.resolveSongs(ids)
                if (songs.isEmpty()) { status = "歌曲不可读，请重新查询"; return@launch }
                play(songs.first(), songs, false)
                status = when {
                    songs.size < ids.distinct().size -> "已跳过不可用的歌曲"
                    else -> "已提交播放"
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "无法播放，请检查歌曲权限" }
        }
    }

    fun confirm(turn: AiExchange, action: AiAction, selected: Set<String>) {
        if (applying || sending || action.id in turn.actionResults || turn.answer?.actions?.none { it === action } != false) return
        if (!prefs.consent || !prefs.configured) { status = "请先开启 AI 歌曲信息共享"; return }
        applying = true
        // Mark before launching: double taps and recompositions must not repeat writes.
        turn.actionResults[action.id] = "正在执行…"
        scope.launch {
            try {
                val result = when (action) {
                    is AiAction.SetSleep -> withContext(Dispatchers.IO) {
                        check(SleepTimer.set(context, action.minutes * 60_000L))
                        "已设置 ${action.minutes} 分钟后暂停播放"
                    }
                    is AiAction.CancelSleep -> withContext(Dispatchers.IO) {
                        check(SleepTimer.cancel(context)); "已取消睡眠定时"
                    }
                    else -> {
                        val filtered = when (action) {
                            is AiAction.AddToPlaylist -> action.copy(songs = action.songs.filter { it.id in selected })
                            is AiAction.CreatePlaylist -> action.copy(songs = action.songs.filter { it.id in selected })
                            is AiAction.SaveToLibrary -> action.copy(songs = action.songs.filter { it.id in selected })
                            else -> error("Unknown collection action")
                        }
                        turn.catalog.confirmCollectionAction(filtered)
                    }
                }
                turn.actionResults[action.id] = result
                status = result
            } catch (e: CancellationException) {
                turn.actionResults[action.id] = "操作已中断，请在音乐库或定时设置中检查结果"
                throw e
            } catch (e: AiFailure) { turn.actionResults[action.id] = e.userMessage }
            catch (_: Exception) { turn.actionResults[action.id] = "操作未全部完成，请检查音乐库或定时设置后重试" }
            finally { applying = false }
        }
    }

    fun cancelAction(turn: AiExchange, action: AiAction) {
        if (action.id !in turn.actionResults) turn.actionResults[action.id] = "已忽略"
    }

    val prompt = AiChatMemory.draft
    val latest = turns.lastOrNull()
    LaunchedEffect(latest, latest?.answer, latest?.notice, sending) {
        if (latest == null) return@LaunchedEffect
        withFrameNanos { }
        val layout = listState.layoutInfo
        val promptIndex = layout.visibleItemsInfo.firstOrNull { it.key == latest.id }?.index
        val answer = latest.answer
        val index = if (sending || latest.notice != null || !answer?.actions.isNullOrEmpty())
            layout.totalItemsCount - 1 else promptIndex
        if (index != null && index >= 0) listState.scrollToItem(index)
    }
    FullFrostedDialog("AI 小助手", { requestJob?.cancel(); onDismiss() }, scrollContent = false) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (turns.isEmpty()) {
                Text("可以搜资料库和 QQ 音乐、整理歌单，也可以查手记和歌词。", color = p.secondary, fontSize = 13.sp)
            }
            if (!configured || !consent) {
                DialogAction("配置 DeepSeek", Modifier.fillMaxWidth(), icon = R.drawable.ic_glass_settings) { onOpenSettings() }
            }
            if (turns.isNotEmpty()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    turns.forEach { turn ->
                        item(key = turn.id) {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                Text(turn.prompt, color = p.text, fontSize = 15.sp, lineHeight = 21.sp,
                                    modifier = Modifier.padding(start = 24.dp).background(p.accent.copy(alpha = .18f), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 10.dp))
                            }
                        }
                        turn.answer?.let { answer ->
                            item {
                                Text(answer.reply, color = p.text, fontSize = 15.sp, lineHeight = 22.sp)
                            }
                            turn.lyricChoices?.let { choices ->
                                items(choices.candidates) { candidate ->
                                    DialogAction(candidate.title, Modifier.fillMaxWidth(), enabled = !sending && !applying,
                                        detail = listOf(candidate.artist, candidate.album, candidate.source.title).filter(String::isNotBlank).joinToString(" · ")) {
                                        selectLyrics(turn, candidate)
                                    }
                                }
                            }
                            items(turn.sources) { source ->
                                val handler = androidx.compose.ui.platform.LocalUriHandler.current
                                DialogAction(source.title.ifBlank { android.net.Uri.parse(source.url).host.orEmpty() },
                                    Modifier.fillMaxWidth()) { runCatching { handler.openUri(source.url) } }
                            }
                            if (answer.actions.isEmpty()) {
                                items(answer.picks.size) { i ->
                                    val pick = answer.picks[i]
                                    AiPickRow(i + 1, pick, onClick = { playSongs(turn, listOf(pick.song.id)) })
                                }
                                if (answer.picks.isNotEmpty()) item {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        DialogAction("播放全部", Modifier.weight(1f)) { playSongs(turn, answer.picks.map { it.song.id }) }
                                        DialogAction("存入资料库", Modifier.weight(1f), enabled = !sending && !applying) { ask("把这些歌加入资料库", turn) }
                                    }
                                }
                                if (answer.picks.isNotEmpty()) item {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        DialogAction("加入本机歌单", Modifier.weight(1f), enabled = !sending && !applying) {
                                            ask("把这些歌加入本机歌单", turn)
                                        }
                                        if (answer.picks.all { it.song.source == "qq" })
                                            DialogAction("加入 QQ 歌单", Modifier.weight(1f), enabled = !sending && !applying) {
                                                ask("把这些歌加入 QQ 音乐歌单", turn)
                                            }
                                    }
                                }
                                if (turn.query.isNotBlank() && !turn.prompt.contains("QQ",ignoreCase = true)) item {
                                    DialogAction("搜索 QQ 音乐", Modifier.fillMaxWidth(), enabled = !sending && !applying) { ask("在 QQ 音乐搜索「" + turn.query + "」", turn) }
                                }
                            }
                            val destinations = answer.actions.filterIsInstance<AiAction.AddToPlaylist>()
                            if (destinations.size > 1) {
                                items(destinations.filter { turn.destinationId == null || it.id == turn.destinationId }) { action ->
                                    DialogAction(action.playlist.name, Modifier.fillMaxWidth(), selected = turn.destinationId == action.id,
                                        enabled = !sending && !applying) {
                                        turn.destinationId = if (turn.destinationId == action.id) null else action.id
                                    }
                                }
                            }
                            items(answer.actions.filter { destinations.size <= 1 || it.id == turn.destinationId }) { action ->
                                AiActionCard(action, turn.actionResults[action.id], !applying && !sending, turn.selection(action),
                                    onConfirm = { selected -> confirm(turn, action, selected) }, onCancel = { cancelAction(turn, action) })
                            }
                        }
                        turn.notice?.let { notice ->
                            item { Text(notice, color = p.accent, fontSize = 11.sp, lineHeight = 16.sp) }
                        }
                    }
                    if (sending) {
                        item { Text(status.ifBlank { "AI 正在整理…" }, color = p.secondary, fontSize = 11.sp) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DialogInput(prompt, { AiChatMemory.draft = it.take(1000) }, "说说想听什么…",
                    Modifier.weight(1f), label = "AI 聊天输入")
                DialogAction(if (sending) "发送中" else "发送", Modifier.semantics { contentDescription = "发送 AI 消息" },
                    selected = true, enabled = !sending && !applying && prompt.isNotBlank()) { ask() }
            }
            if (status.isNotBlank() && !sending) Text(status, color = p.secondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun AiActionCard(action: AiAction, result: String?, enabled: Boolean, turnSelection: androidx.compose.runtime.snapshots.SnapshotStateList<String>, onConfirm: (Set<String>) -> Unit, onCancel: () -> Unit) {
    val p = LocalGlassPalette.current
    val title = when (action) {
        is AiAction.CreatePlaylist -> "新建本机歌单「${action.name}」"
        is AiAction.AddToPlaylist -> "加入歌单「${action.playlist.name}」"
        is AiAction.SaveToLibrary -> "保存到本机资料库"
        is AiAction.SetSleep -> "${action.minutes} 分钟后暂停播放"
        is AiAction.CancelSleep -> "取消睡眠定时"
    }
    val songs = action.proposedSongs()
    GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), panelColor = p.accent.copy(alpha = .10f)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            val selected = turnSelection
            if (songs.size > 1 && result == null) {
                DialogAction(if (selected.size == songs.size) "取消全选" else "全选", enabled = enabled) {
                    if (selected.size == songs.size) selected.clear()
                    else { selected.clear(); selected.addAll(songs.map { it.id }) }
                }
            }
            songs.forEach { song ->
                if (result == null || song.id in selected) {
                    DialogAction(song.title, Modifier.fillMaxWidth(), selected = song.id in selected, check = true,
                        detail = listOf(song.artist, song.album, if (song.source == "qq") "QQ 音乐" else "本地")
                            .filter(String::isNotBlank).joinToString(" · "), enabled = enabled && result == null) {
                        if (!selected.remove(song.id)) selected.add(song.id)
                    }
                }
            }
            if (songs.any { it.source == "qq" }) Text("仅保存歌曲信息，不下载音频", color = p.secondary, fontSize = 10.sp)
            if (action is AiAction.SetSleep) Text("将替换当前睡眠定时，到时暂停播放", color = p.secondary, fontSize = 10.sp)
            if (result != null) Text(result, color = p.accent, fontSize = 11.sp)
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogAction("确认执行", Modifier.weight(1f), selected = true, enabled = enabled && (songs.isEmpty() || selected.isNotEmpty())) { onConfirm(selected.toSet()) }
                DialogAction("忽略", Modifier.weight(1f), enabled = enabled, click = onCancel)
            }
        }
    }
}

@Composable
private fun AiPickRow(index: Int, pick: AiPick, onClick: () -> Unit) {
    val p = LocalGlassPalette.current
    GlassSurface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        panelColor = p.glassTint.copy(alpha = .30f),
    ) {
        Row(Modifier.padding(horizontal = 11.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("$index. " + pick.song.title, color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${pick.song.artist} · ${pick.song.album} · ${if (pick.song.source == "qq") "QQ 音乐" else "本地"}", color = p.secondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                if (pick.reason.isNotBlank()) {
                    Text(pick.reason, color = p.secondary.copy(alpha = .85f), fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
            }
            Text("▶", color = p.accent, fontSize = 13.sp)
        }
    }
}
