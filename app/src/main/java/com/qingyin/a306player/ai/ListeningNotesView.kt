package com.qingyin.a306player.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.musik.deepseek.*
import com.qingyin.a306player.ui.glass.*
import kotlinx.coroutines.CancellationException

internal fun listeningNotesView(context: Context, track: TrackQuery, research: PlayerResearch) =
    ComposeView(context).apply {
        setContent {
            GlassTheme {
                val colors = LocalGlassPalette.current
                var attempt by remember { mutableIntStateOf(0) }
                var notes by remember { mutableStateOf<ListeningNote?>(null) }
                var error by remember { mutableStateOf("") }
                LaunchedEffect(attempt) {
                    error = ""
                    try { notes = research.notes(track) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = (e as? AiFailure)?.userMessage ?: "获取资料失败，请重试" }
                }
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(track.title, color=colors.text, fontSize=18.sp, fontWeight=FontWeight.Bold)
                    Text(listOf(track.artist,track.album).filter(String::isNotBlank).joinToString(" · "), color=colors.secondary, fontSize=13.sp)
                    if (notes == null) {
                        Text(error.ifEmpty { "正在整理手记，离开后会继续，完成后自动保存。" }, color=colors.text)
                        if (error.isNotEmpty()) DialogAction("重试", Modifier.fillMaxWidth()) { attempt++ }
                    }
                    notes?.let { note ->
                        Text(note.text, Modifier.padding(vertical=6.dp), color=colors.text, fontSize=16.sp, lineHeight=25.sp)
                        note.sources.forEach { source ->
                            val host=Uri.parse(source.url).host.orEmpty().removePrefix("www.")
                            val label=listOf(source.title,host).filter(String::isNotBlank).distinct().joinToString(" · ")
                            Text(label, Modifier.mediaPress {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(source.url))
                                runCatching { context.startActivity(intent) }
                            }.padding(vertical=4.dp), color=colors.accent, fontSize=13.sp)
                        }
                    }
                }
            }
        }
    }
