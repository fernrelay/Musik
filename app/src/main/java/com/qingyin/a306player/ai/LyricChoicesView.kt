package com.qingyin.a306player.ai

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.Divider
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.musik.deepseek.*
import com.qingyin.a306player.ui.glass.*

internal fun lyricChoicesView(context:Context, choices:LyricChoices, selected:String, refresh:()->Unit, choose:(LyricCandidate)->Unit) =
    ComposeView(context).apply {
        setContent {
            GlassTheme {
                val p=LocalGlassPalette.current
                LazyColumn(Modifier.fillMaxWidth().heightIn(max=360.dp)) {
                    item { DialogAction("重新检索",Modifier.fillMaxWidth(),click=refresh) }
                    if (choices.warning.isNotBlank()) item { Text(choices.warning,color=p.secondary,fontSize=13.sp) }
                    items(choices.candidates,key={it.source.url}) { version ->
                        val found=version.lyrics
                        val format=when {
                            found?.instrumental==true -> "纯音乐"
                            !found?.synced.isNullOrBlank() -> "同步歌词"
                            found!=null -> "文本歌词"
                            else -> "网页歌词"
                        }
                        Column(Modifier.fillMaxWidth().mediaPress {choose(version)}.padding(horizontal=8.dp,vertical=10.dp)) {
                            Text((if(selected.isNotEmpty() && selected==version.source.url) "✓  " else "") + version.title,
                                color=p.text,fontSize=16.sp,fontWeight=FontWeight.SemiBold)
                            Text(listOf(version.album,version.artist).filter(String::isNotBlank).joinToString(" · "),color=p.secondary,fontSize=14.sp)
                            val preview=version.comparison.ifBlank { found?.plain?.lineSequence()?.firstOrNull(String::isNotBlank).orEmpty() }
                            if(preview.isNotBlank()) Text(preview,color=p.secondary,fontSize=13.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                            val duration=version.seconds.takeIf { it>0 }?.let { "%d:%02d".format(it/60,it%60) }
                            Text(listOfNotNull(format,duration,android.net.Uri.parse(version.source.url).host).joinToString(" · "),color=p.accent,fontSize=12.sp)
                        }
                        Divider(color=p.secondary.copy(alpha=.18f))
                    }
                }
            }
        }
    }
