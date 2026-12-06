package com.qingyin.a306player.ui.glass

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingyin.a306player.R
import com.qingyin.a306player.diagnostics.AudioDiagnosticsRegistry
import com.qingyin.a306player.diagnostics.AudioDiagnosticsText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** In-window diagnostics page. Back returns to the current settings tab. */
@Composable
fun AudioDiagnosticsOverlay(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val palette = LocalGlassPalette.current
    val state by AudioDiagnosticsRegistry.state.collectAsState()
    val text = remember(state, context) { AudioDiagnosticsText.format(context, state) }
    val scope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(text) }
                }.isSuccess
            }
            Toast.makeText(context, if (ok) "诊断已导出" else "诊断导出失败", Toast.LENGTH_SHORT).show()
        }
    }
    BackHandler(onBack = onDismiss)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = .2f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        ReadableGlassPanel(Modifier.fillMaxWidth().heightIn(max = 640.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    GlassIconButton(R.drawable.ic_glass_back, "返回设置", onDismiss)
                    Text(
                        "音频诊断",
                        color = palette.text,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DiagnosticsAction("复制", palette) {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("音频诊断", text))
                        Toast.makeText(context, "诊断已复制", Toast.LENGTH_SHORT).show()
                    }
                    DiagnosticsAction("导出", palette) { export.launch("musik-audio-diagnostics.txt") }
                }
                Text(
                    text,
                    color = palette.secondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().weight(1f)
                        .verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun DiagnosticsAction(label: String, palette: GlassPalette, onClick: () -> Unit) {
    LiquidGlassSurface(
        modifier = Modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(50),
        interactionModifier = Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick,
        ),
    ) {
        Box(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
            Text(label, color = palette.text, fontSize = 14.sp)
        }
    }
}
