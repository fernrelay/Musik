package com.qingyin.a306player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.qingyin.a306player.collection.*
import com.qingyin.a306player.ui.glass.mediaPress
import com.qingyin.a306player.ui.glass.LocalGlassPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** Import a bounded copy so covers survive picker permission changes and provider renames. */
internal suspend fun importPlaylistCover(context:Context, uri:Uri):ByteArray = withContext(Dispatchers.IO) {
    val bitmap=ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver,uri)) { decoder,info,_ ->
        val size=info.size
        val scale=(512f/maxOf(size.width,size.height)).coerceAtMost(1f)
        decoder.setTargetSize((scale*size.width).toInt().coerceAtLeast(1),(scale*size.height).toInt().coerceAtLeast(1))
        decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
    }
    try {
        ByteArrayOutputStream().use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY,90,out)) { "无法保存图片" }
            out.toByteArray()
        }
    } finally { bitmap.recycle() }
}

@Composable internal fun PlaylistArtwork(route:String, first:CollectionSong?, dao:CollectionDao, modifier:Modifier) {
    val shape=RoundedCornerShape(6.dp)
    if(route=="list:$LIKED_PLAYLIST_ID") {
        Box(modifier.clip(shape).background(Color(0xffeeeeef)),contentAlignment=Alignment.Center) {
            Icon(painterResource(R.drawable.ic_player_star_filled),null,Modifier.fillMaxSize(.62f),tint=Color(0xffff1748))
        }
        return
    }
    val custom by remember(dao,route) {
        dao.observeCover(route).map { data -> data?.let { BitmapFactory.decodeByteArray(it,0,it.size)?.asImageBitmap() } }
            .flowOn(Dispatchers.IO)
    }.collectAsState(initial=null)
    val frame=modifier.clip(shape)
    val image=custom
    when {
        image!=null -> Image(image,null,frame,contentScale=ContentScale.Crop)
        first!=null -> SongArt(first,frame,240)
        else -> Image(painterResource(R.drawable.album_placeholder),null,frame,contentScale=ContentScale.Crop)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun PlaylistRow(route:String, name:String, first:CollectionSong?, dao:CollectionDao,
    options:()->Unit, divider:Boolean, open:()->Unit) {
    val palette=LocalGlassPalette.current
    Box(Modifier.fillMaxWidth().mediaPress(anchor=true,click=open)
        .padding(horizontal=20.dp)) {
        if(route=="list:$LIKED_PLAYLIST_ID") {
            Icon(painterResource(R.drawable.ic_player_star_filled),null,Modifier.align(Alignment.CenterStart)
                .offset(x=(-15).dp).size(11.dp),tint=Color(0xffffcc19))
        }
        Row(Modifier.fillMaxWidth().heightIn(min=78.dp),verticalAlignment=Alignment.CenterVertically) {
            PlaylistArtwork(route,first,dao,Modifier.size(64.dp))
            Text(name,Modifier.weight(1f).padding(start=12.dp,end=8.dp),color=palette.text,fontSize=17.sp,
                maxLines=2,overflow=TextOverflow.Ellipsis)
            Icon(painterResource(R.drawable.ic_glass_more),"管理$name",Modifier.size(44.dp).mediaPress(anchor=true,click=options).padding(12.dp),tint=palette.secondary)
        }
        if(divider) Divider(Modifier.align(Alignment.BottomCenter).padding(start=76.dp),
            color=palette.secondary.copy(alpha=.26f),thickness=Dp.Hairline)
    }
}
