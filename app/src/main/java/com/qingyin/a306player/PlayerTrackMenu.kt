package com.qingyin.a306player

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.media3.common.MediaItem
import com.kyant.backdrop.backdrops.*
import com.qingyin.a306player.collection.*
import com.qingyin.a306player.data.MusicLibraryDatabase
import com.qingyin.a306player.qq.*
import com.qingyin.a306player.ui.PodMotion
import com.qingyin.a306player.ui.glass.*
import com.qingyin.qqmusic.QqSong
import kotlinx.coroutines.*

/** Capture the native player once so the lens can sample the sleeve at its actual on-screen position. */
internal fun showPlayerMenu(activity:NowPlayingActivity,page:View,anchor:View,item:MediaItem,source:String,
    mode:()->Unit,dismiss:()->Unit):View {
    val frame=page.parent as ViewGroup
    val panel=ComposeView(activity)
    val start=IntArray(2);page.getLocationInWindow(start)
    val button=IntArray(2);anchor.getLocationInWindow(button)
    val anchorX = button[0] + anchor.width / 2 - start[0]
    val anchorY = button[1] + anchor.height / 2 - start[1]
    val bounds=Rect(start[0],start[1],start[0]+page.width,start[1]+page.height)
    var snapshot by mutableStateOf<ImageBitmap?>(null)
    if(!bounds.isEmpty) {
        val bitmap=Bitmap.createBitmap((page.width/3).coerceAtLeast(1),(page.height/3).coerceAtLeast(1),Bitmap.Config.ARGB_8888)
        runCatching {PixelCopy.request(activity.window,bounds,bitmap,{result->
            if(result==PixelCopy.SUCCESS) snapshot=bitmap.asImageBitmap()
        },Handler(Looper.getMainLooper()))}
    }
    panel.setContent {
        GlassTheme {
            val layer=rememberLayerBackdrop {drawContent()}
            Box(Modifier.fillMaxSize()){
                snapshot?.let {Image(it,null,Modifier.fillMaxSize().graphicsLayer {alpha=.001f}.layerBackdrop(layer),contentScale=ContentScale.FillBounds)}
                CompositionLocalProvider(LocalPageBackdrop provides layer){
                    PlayerMenuContent(item,source,anchorX,anchorY,mode,dismiss)
                }
            }
        }
    }
    val blur=6f*page.resources.displayMetrics.density
    page.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(blur,blur,android.graphics.Shader.TileMode.CLAMP))
    page.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    frame.addView(panel,ViewGroup.LayoutParams(-1,-1))
    return panel
}

@Composable private fun PlayerMenuContent(item:MediaItem,source:String,anchorX:Int,anchorY:Int,mode:()->Unit,dismiss:()->Unit) {
    val c=LocalContext.current
    val repo=remember {MusicCollection(c)}
    val catalogState=remember {repo.observeSongs()}.collectAsState(emptyList())
    val catalog by catalogState
    val owner by remember {QqCredentialVault(c).observeAccount()}.collectAsState(initial=null)
    val song=catalog.find {it.key==item.mediaId} ?: remember(item,owner){item.onlineSong(owner)}
    val metadata=item.mediaMetadata
    val current=song ?: CollectionSong(item.mediaId,metadata.title?.toString().orEmpty(),
        metadata.artist?.toString().orEmpty(),metadata.albumTitle?.toString().orEmpty())
    val play=rememberCollectionPlayer()
    val host=remember(anchorX,anchorY) { BrowserMenuHost().apply {
        origin=MenuOrigin(androidx.compose.ui.geometry.Rect(anchorX.toFloat(),anchorY.toFloat(),anchorX.toFloat(),anchorY.toFloat()),false)
    } }
    CompositionLocalProvider(LocalBrowserMenus provides host,LocalRootSongs provides catalogState,LocalCollectionPlayer provides play) {
        MediaSongMenu(current,dismiss,{play(current,listOf(current),true)},mode=mode,source=source)
    }
}
