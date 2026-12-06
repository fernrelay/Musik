package com.qingyin.a306player

import androidx.compose.foundation.layout.*
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingyin.a306player.ui.glass.DialogAction
import com.qingyin.a306player.ui.glass.FullFrostedDialog
import com.qingyin.a306player.ui.glass.LocalGlassPalette

private data class GuidePage(val icon: Int, val title: String, val body: String)

private val guidePages = listOf(
    GuidePage(R.drawable.ic_home_library, "从资料库开始", "在「资料库」浏览歌曲、专辑和播放列表。听到喜欢的歌，点播放页的星号就能收藏。"),
    GuidePage(R.drawable.ic_glass_search, "找下一首想听的歌", "打开「搜索」，可以查资料库或 QQ 音乐。选择「酷狗音乐」，输入歌名或歌手，即可试听酷狗提供播放的曲目。"),
    GuidePage(R.drawable.ic_glass_ai, "让 AI 帮你选歌", "在「设置 → AI 小助手」配置 DeepSeek，再回到主页描述想听的音乐。播放时点星号左边的手记按钮，还能阅读歌曲背后的故事。")
)

@Composable
internal fun WelcomeGuide(dismiss: () -> Unit) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val page = guidePages[index]
    FullFrostedDialog("欢迎使用 Musik", dismiss, centered = true) {
        val palette = LocalGlassPalette.current
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(page.icon), null, Modifier.size(36.dp), tint = palette.accent)
            Text("第 ${index + 1} 步，共 ${guidePages.size} 步", color = palette.secondary, fontSize = 14.sp)
            Text(page.title, Modifier.semantics { heading() }, color = palette.text,
                fontWeight = FontWeight.Bold, fontSize = 23.sp, lineHeight = 30.sp)
            Text(page.body, color = palette.text, fontSize = 16.sp, lineHeight = 24.sp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DialogAction(if (index == 0) "跳过" else "上一步", Modifier.weight(1f)) {
                if (index == 0) dismiss() else index--
            }
            DialogAction(if (index == guidePages.lastIndex) "开始使用" else "下一步",
                Modifier.weight(1f), selected = true) {
                if (index == guidePages.lastIndex) dismiss() else index++
            }
        }
    }
}
