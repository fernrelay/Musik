package com.qingyin.a306player.automation

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import android.Manifest
import android.content.Intent
import android.content.ComponentName
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.qingyin.a306player.playback.PlaybackService
import com.qingyin.a306player.ai.AiPreferences
import com.qingyin.a306player.ui.glass.FullFrostedDialog
import com.qingyin.a306player.ui.glass.LocalGlassPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Public parent entry point: AutomationSheet { close() }. Never enables a schedule or calls AI on opening. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun AutomationSheet(dismiss: () -> Unit) {
    val context = LocalContext.current
    val palette = LocalGlassPalette.current
    val initial = remember { DailyRecommendations.settings(context) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var hour by remember { mutableStateOf(initial.hour) }
    var minute by remember { mutableStateOf(initial.minute) }
    var notifications by remember { mutableStateOf(initial.notifications) }
    var notificationAllowed by remember { mutableStateOf(DailyNotifications.allowed(context)) }
    var ready by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf("30") }
    var deadline by remember { mutableStateOf(SleepTimer.deadlineMillis(context)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var result by remember { mutableStateOf<DailyRecommendationResult?>(null) }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var openingPlayback by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DisposableEffect(context) {
        var disposed = false
        val pending = MediaController.Builder(context,
            SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        pending.addListener({
            if (!disposed) controller = runCatching { pending.get() }.getOrNull()
        }, ContextCompat.getMainExecutor(context))
        onDispose { disposed = true; controller = null; MediaController.releaseFuture(pending) }
    }
    fun play(daily: DailyRecommendationResult, ids: Set<String>) {
        if (openingPlayback) return
        openingPlayback = true
        scope.launch {
            try {
                val songs = DailyRecommendations.resolveSongs(context, daily.copy(picks = daily.picks.filter { it.song.id in ids }))
                val player = controller
                status = when {
                    songs.isEmpty() -> "歌曲已移除或不可读"
                    player == null -> "播放器连接中，请稍后重试"
                    else -> {
                        player.setMediaItems(songs.map { it.mediaItem(context) })
                        player.prepare()
                        player.play()
                        if (songs.size < ids.size) "已跳过不可用的歌曲" else "已提交播放"
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "无法播放，请检查歌曲权限" }
            finally { openingPlayback = false }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationAllowed = DailyNotifications.allowed(context)
    }
    DisposableEffect(context) {
        val daily = context.getSharedPreferences(AutomationStore.PREFS, Context.MODE_PRIVATE)
        val sleep = SleepTimer.preferences(context)
        val changed = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (prefs === daily && (key == null || key == "result")) result = DailyRecommendations.latestResult(context)
            if (prefs === sleep) deadline = SleepTimer.deadlineMillis(context)
        }
        daily.registerOnSharedPreferenceChangeListener(changed)
        sleep.registerOnSharedPreferenceChangeListener(changed)
        result = DailyRecommendations.latestResult(context)
        deadline = SleepTimer.deadlineMillis(context)
        onDispose {
            daily.unregisterOnSharedPreferenceChangeListener(changed)
            sleep.unregisterOnSharedPreferenceChangeListener(changed)
        }
    }
    var aiSettings by remember { mutableStateOf(false) }
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    LaunchedEffect(lifecycle, deadline, aiSettings) {
        lifecycle?.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            notificationAllowed = DailyNotifications.allowed(context)
            val ai = AiPreferences(context)
            ready = ai.configured && ai.consent
            if (!aiSettings && deadline != null) {
                while (true) {
                    now = System.currentTimeMillis()
                    delay(1000)
                }
            }
        }
    }
    if (aiSettings) {
        com.qingyin.a306player.ui.glass.AiSheet { aiSettings = false }
        return
    }
    var editTime by remember {mutableStateOf(false)}
    if(editTime) {
        var draftHour by remember {mutableIntStateOf(hour)}
        var draftMinute by remember {mutableIntStateOf(minute)}
        FullFrostedDialog("修改推荐时间",{editTime=false}) {
            DailyTimeWheel(draftHour, draftMinute, { draftHour = it }, { draftMinute = it })
            AutomationGlassButton("完成", {
                hour = draftHour
                minute = draftMinute
                status = when (DailyRecommendations.updateTime(context, hour, minute)) {
                    ScheduleSaveResult.SAVED -> "已保存推荐时间"
                    ScheduleSaveResult.NEEDS_AI_SETUP -> "请完成 AI 配置后保存每日计划"
                    else -> "保存失败，请重试"
                }
                editTime = false
            }, modifier = Modifier.fillMaxWidth())
        }
        return
    }
    FullFrostedDialog("每日推荐与睡眠定时", dismiss) {
        Text("每日推荐", color = palette.text, fontSize = 16.sp)
        Text("完成 AI 配置后，每天按设定时间使用你的 DeepSeek 账户生成歌单，按账户用量计费。",
            color = palette.secondary, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
        AutomationToggle("启用每日推荐", enabled) { enabled = it }
        TextButton(onClick = {
            editTime=true
        }) { Text("每天 ${String.format(Locale.getDefault(), "%02d:%02d", hour, minute)} · 修改时间", color = palette.accent) }
        Text("将在所选时间附近生成。离线、Doze 或系统省电限制可能延后；恢复联网后由系统安排。重启后恢复已启用的计划，强制停止后重新打开应用即可恢复。",
            color = palette.secondary, fontSize = 12.sp)
        AutomationToggle("生成完成后通知", notifications) { notifications = it }
        if (notifications && !notificationAllowed) {
            Text("通知未获允许；推荐仍会保存在此处。", color = palette.secondary, fontSize = 12.sp)
            if (Build.VERSION.SDK_INT >= 33) {
                TextButton(onClick = {
                    DailyNotifications.ensureChannel(context)
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }) { Text("请求通知权限", color = palette.accent) }
            }
            TextButton(onClick = {
                DailyNotifications.ensureChannel(context)
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }) { Text("系统通知设置", color = palette.accent) }
        }
        if (!ready) {
            Text("请先保存 DeepSeek Key 并允许分享歌曲元数据。", color = palette.secondary, fontSize = 12.sp)
            TextButton(onClick = { aiSettings = true }) {
                Text("打开 AI 设置", color = palette.accent)
            }
        }
        AutomationGlassButton(label = "保存每日计划", onClick = {
            status = when (DailyRecommendations.configure(context, DailySchedule(enabled, hour, minute, notifications))) {
                ScheduleSaveResult.SAVED -> if (enabled) "已保存；从下一个所选时间开始安排" else "每日推荐已关闭"
                ScheduleSaveResult.NEEDS_AI_SETUP -> "未启用：请先完成 AI 配置与授权"
                ScheduleSaveResult.STORAGE_ERROR -> "保存失败，请重试"
                ScheduleSaveResult.SCHEDULING_ERROR -> "设置已保存，但系统未能安排任务，请重试保存"
            }
        }, modifier = Modifier.fillMaxWidth())

        Spacer(Modifier.height(18.dp))
        Text("睡眠定时", color = palette.text, fontSize = 16.sp)
        Text("到时暂停当前播放器，不会自动开始播放。", color = palette.secondary, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
            BasicTextField(value = minutes, onValueChange = { value ->
                if (value.length <= 4 && value.all { it.isDigit() }) minutes = value
            }, textStyle = TextStyle(color = palette.text, fontSize = 18.sp), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.width(80.dp).heightIn(min = 48.dp).padding(vertical = 12.dp))
            Text("分钟（1–1440）", color = palette.secondary, fontSize = 12.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 30, 60).forEach { value ->
                TextButton(onClick = { minutes = value.toString() }) { Text("$value 分", color = palette.accent) }
            }
        }
        AutomationGlassButton(label = if (deadline == null) "设置睡眠定时" else "替换睡眠定时", onClick = {
            val duration = minutes.toLongOrNull()?.takeIf { it in 1..1440 }
            status = when {
                duration == null -> "请输入 1–1440 分钟"
                SleepTimer.set(context, duration * 60_000L) -> "睡眠定时已设置"
                else -> "保存定时失败，请重试"
            }
            deadline = SleepTimer.deadlineMillis(context)
        }, modifier = Modifier.fillMaxWidth())
        deadline?.let { end ->
            val seconds = ((end - now).coerceAtLeast(0) + 999) / 1000
            Text("截止 ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(end))} · 剩余 ${seconds / 60} 分 ${seconds % 60} 秒",
                color = palette.secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            TextButton(onClick = {
                status = if (SleepTimer.cancel(context)) "睡眠定时已取消" else "取消失败，请重试"
                deadline = SleepTimer.deadlineMillis(context)
            }) { Text("取消睡眠定时", color = palette.accent) }
        }
        if (status.isNotEmpty()) Text(status, color = palette.accent, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
        result?.let { daily ->
            Spacer(Modifier.height(16.dp))
            val state = when (daily.status) {
                DailyRunStatus.RUNNING -> "处理中；若应用被终止，本次不会自动重复请求"
                DailyRunStatus.SUCCESS -> "已完成"
                DailyRunStatus.FAILED -> "生成失败，下一天再安排"
                DailyRunStatus.INTERRUPTED -> "已中断，下一天再安排"
                DailyRunStatus.NEEDS_AI_SETUP -> "缺少 AI 配置或授权，本次未请求"
            }
            Text("${daily.day} · $state", color = palette.text, fontSize = 14.sp)
            Text("${daily.model} · 本地音乐库", color = palette.secondary, fontSize = 11.sp)
            if (daily.reply.isNotBlank()) Text(daily.reply, color = palette.secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            if (daily.songKeysById.isNotEmpty()) {
                AutomationGlassButton(label = "播放全部", onClick = { play(daily, daily.picks.map { it.song.id }.toSet()) },
                    enabled = !openingPlayback && controller != null, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            daily.picks.forEach { pick ->
                Text("${pick.song.title} · ${pick.song.artist}", color = palette.text, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                Text(pick.reason, color = palette.secondary, fontSize = 11.sp)
                if (pick.song.id in daily.songKeysById) TextButton(
                    onClick = { play(daily, setOf(pick.song.id)) }, enabled = !openingPlayback && controller != null,
                ) { Text("播放", color = palette.accent) }
            }
        }
    }
}

@Composable
private fun AutomationGlassButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    com.qingyin.a306player.ui.glass.DialogAction(label,modifier,enabled=enabled,click=onClick)
}

@Composable
private fun AutomationToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val palette = LocalGlassPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = palette.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedThumbColor = palette.accent))
    }
}
