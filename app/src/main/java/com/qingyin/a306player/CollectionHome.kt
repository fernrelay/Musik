package com.qingyin.a306player

import android.content.ComponentName
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.media3.session.*
import com.qingyin.a306player.collection.*
import com.qingyin.a306player.data.LocalTrackEntity
import com.qingyin.a306player.playback.*
import com.qingyin.a306player.ui.glass.*
import kotlinx.coroutines.*

internal typealias CollectionPlayer = (CollectionSong, List<CollectionSong>, Boolean) -> Unit
internal val LocalCollectionPlayer = staticCompositionLocalOf<CollectionPlayer?> { null }

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable internal fun rememberCollectionPlayer():(CollectionSong,List<CollectionSong>,Boolean)->Unit {
    LocalCollectionPlayer.current?.let { return it }
    val context=LocalContext.current
    var controller by remember {mutableStateOf<MediaController?>(null)}
    DisposableEffect(context) {
        val future=MediaController.Builder(context,SessionToken(context,ComponentName(context,PlaybackService::class.java))).buildAsync()
        future.addListener({runCatching {future.get()}.onSuccess {controller=it}},ContextCompat.getMainExecutor(context))
        onDispose {controller=null;MediaController.releaseFuture(future)}
    }
    return remember(context) { {song,queue,next->
        val player=controller
        if(player==null) android.widget.Toast.makeText(context,"播放器连接中，请稍后重试",0).show()
        else if(next) {
            val result=player.sendCustomCommand(LocalPlayNext.command,LocalPlayNext.arguments(queue.ifEmpty {listOf(song)}.map {it.mediaItem(context)}))
            result.addListener({
                val ok=runCatching {result.get().resultCode==SessionResult.RESULT_SUCCESS}.getOrDefault(false)
                android.widget.Toast.makeText(context,if(ok) "已安排下一首播放" else "未能加入队列，请检查登录或歌曲权限",0).show()
            },ContextCompat.getMainExecutor(context))
        }
        else {
            player.setMediaItems(queue.map {it.mediaItem(context)},queue.indexOfFirst {it.key==song.key}.coerceAtLeast(0),0)
            player.prepare();player.play()
        }
    } }
}
@Composable internal fun ActionText(label:String,modifier:Modifier=Modifier,action:()->Unit) {
    if(LocalBrowserMenus.current!=null && LocalSettingsDialog.current) {
        Text(label,modifier.fillMaxWidth().mediaPress(click=action).padding(horizontal=12.dp,vertical=12.dp),
            color=LocalGlassPalette.current.text,fontSize=16.sp)
        return
    }
    if(LocalSettingsDialog.current) {
        Box(modifier.padding(vertical=3.dp)) {ChoiceButton(label,click=action)}
        return
    }
    Text(label,color=LocalGlassPalette.current.accent,fontSize=15.sp,
        modifier=modifier.fillMaxWidth().heightIn(min=48.dp).clickable(onClick=action).padding(horizontal=8.dp,vertical=12.dp))
}
