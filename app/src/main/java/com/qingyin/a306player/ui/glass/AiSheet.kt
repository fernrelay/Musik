package com.qingyin.a306player.ui.glass

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musik.deepseek.DeepSeekClient
import com.qingyin.a306player.ai.AiChatMemory
import com.qingyin.a306player.ai.AiPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AiSheet(dismiss: () -> Unit) {
    val context = LocalContext.current
    val p = LocalGlassPalette.current
    val prefs = remember { AiPreferences(context) }
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var autoLyrics by remember { mutableStateOf(prefs.autoLyrics) }
    var consent by remember { mutableStateOf(prefs.consent) }
    var configured by remember { mutableStateOf(prefs.configured) }
    var status by remember { mutableStateOf(if (prefs.configured) "Key 已加密保存在本机" else "尚未配置") }
    var saving by remember { mutableStateOf(false) }
    var removeConfirm by remember { mutableStateOf(false) }
    val activity = remember(context) { context.findHostActivity() }

    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    fun save() {
        val value = key.trim()
        if (value.isEmpty() && !configured) {
            status = "请先粘贴 DeepSeek API Key"
            return
        }
        if (value.isNotEmpty() && (value.length !in 16..512 || value.any { it.isWhitespace() || it.isISOControl() })) {
            status = "Key 格式不正确，请从官方平台完整复制"
            return
        }
        saving = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { if (value.isNotEmpty()) prefs.saveKey(value) }
                prefs.consent = consent
                prefs.autoLyrics = consent && autoLyrics
                if (!consent) AiChatMemory.clear()
                configured = prefs.configured
                key = ""
                status = "已保存 · 仅保存在本机"
                dismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status = "无法保存 Key，请重试"
            } finally {
                saving = false
            }
        }
    }

    FullFrostedDialog("AI 小助手", dismiss) {
        Text(
            "用你自己的 DeepSeek API Key，按官方账户用量计费。",
            color = p.text,
            fontSize = 13.sp,
        )
        Text(
            "选歌会向 DeepSeek 发送聊天内容与歌曲标签。手记和歌词比对使用 Flash Max 联网检索，会发送专辑、曲名和艺人，并查询时间轴歌词库。选定版本后才翻译。模型与搜索、网页读取按 DeepSeek 账户用量计费。",
            color = p.secondary,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            modifier = Modifier.padding(top = 5.dp, bottom = 12.dp),
        )

        Text("API Key", color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        GlassSurface(
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(top = 6.dp),
            shape = RoundedCornerShape(16.dp),
            panelColor = p.glassTint.copy(alpha = .28f),
        ) {
            BasicTextField(
                value = key,
                onValueChange = { key = it },
                singleLine = true,
                textStyle = TextStyle(color = p.text, fontSize = 14.sp),
                cursorBrush = SolidColor(p.accent),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 15.dp),
                decorationBox = { field ->
                    Box {
                        if (key.isEmpty()) {
                            Text(
                                if (configured) "已保存 · 留空保留现有 Key" else "粘贴 DeepSeek API Key",
                                color = p.secondary,
                                fontSize = 14.sp,
                            )
                        }
                        field()
                    }
                },
            )
        }

        Text("普通指令与翻译 · Flash 轻度\n歌曲手记与歌词检索 · Flash Max", color = p.secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))

        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { consent = !consent },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("允许分享歌曲元数据", color = p.text, fontSize = 13.sp)
                Text("用于选歌、歌词匹配与在线资料查询。", color = p.secondary, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
            }
            Switch(
                checked = consent,
                onCheckedChange = { consent = it },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = p.accent,
                    checkedTrackColor = p.accent.copy(alpha = .42f),
                    uncheckedThumbColor = p.secondary,
                    uncheckedTrackColor = p.glassTint.copy(alpha = .5f),
                ),
            )
        }

        Row(Modifier.fillMaxWidth().padding(top=8.dp), verticalAlignment=Alignment.CenterVertically) {
            Text("进入播放页时自动查找歌词候选", Modifier.weight(1f), color=p.text, fontSize=13.sp)
            Switch(checked=consent && autoLyrics, enabled=consent, onCheckedChange={ autoLyrics=it },
                colors=SwitchDefaults.colors(checkedThumbColor=p.accent))
        }

        DialogAction(if(saving) "正在保存…" else "保存",Modifier.fillMaxWidth().padding(top=12.dp),selected=true,enabled=!saving){save()}

        Text(status, color = if (status.startsWith("无法") || status.startsWith("请先") || status.startsWith("Key 格式")) p.accent else p.secondary,
            fontSize = 11.sp, modifier = Modifier.padding(top = 9.dp))

        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Key 状态", color = p.secondary, fontSize = 11.sp, modifier = Modifier.weight(1f))
            if (!removeConfirm) {
                DialogAction("移除 Key 与对话"){removeConfirm=true}
            } else {
                Text("确认移除？", color = p.accent, fontSize = 11.sp)
                AiPill("取消", selected = false) { removeConfirm = false }
                Spacer(Modifier.width(6.dp))
                AiPill("移除", selected = true) {
                    prefs.clear(); AiChatMemory.clear(); key = ""; consent = false; autoLyrics=false; configured = false
                    status = "已移除"; removeConfirm = false
                }
            }
        }
    }
}

@Composable
private fun AiPill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    expand: Boolean = false,
    onClick: () -> Unit,
) {
    DialogAction(label,modifier,selected=selected,click=onClick)
}

internal fun Context.findHostActivity(): Activity? {
    var current: Context? = this
    while (current != null) {
        if (current is Activity) return current
        current = (current as? ContextWrapper)?.baseContext
    }
    return null
}
