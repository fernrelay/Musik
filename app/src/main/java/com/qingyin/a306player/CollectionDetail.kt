package com.qingyin.a306player

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.qingyin.a306player.collection.*
import com.qingyin.a306player.qq.*
import com.qingyin.a306player.ui.ArtworkLoader
import com.qingyin.a306player.ui.glass.*
import com.qingyin.qqmusic.*
import kotlinx.coroutines.*
import com.kyant.backdrop.backdrops.*

@Composable internal fun catalogBitmap(url: String, edge: Int): Bitmap? {
    val context = LocalContext.current
    return key(url, edge) {
        produceState(QqPresentation.cachedArtwork(url, edge), url, edge) {
            if (value == null && url.isNotEmpty()) try {
                value = withContext(Dispatchers.IO) { QqPresentation.catalogArtwork(context, url, edge) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }.value
    }
}

internal fun CollectionSong.albumHit() = CatalogHit(CatalogType.ALBUM, online?.albumMid.orEmpty().ifEmpty { albumKey() },
    album, artist, QqArtwork.url(online?.albumMid.orEmpty()).orEmpty())

@Composable internal fun CatalogRow(hit: CatalogHit, localArt: CollectionSong?, hold:(()->Unit)?=null, click: () -> Unit) {
    val palette = LocalGlassPalette.current
    val size = Modifier.size(54.dp).clip(if(hit.type == CatalogType.ARTIST) CircleShape else RoundedCornerShape(6.dp))
    Row(Modifier.fillMaxWidth().mediaPress(hold=hold,anchor=true,click=click).heightIn(min=72.dp), verticalAlignment=Alignment.CenterVertically) {
        val image = catalogBitmap(hit.image,128)
        if (image != null) Image(image.asImageBitmap(),null,size,contentScale=ContentScale.Crop)
        else if(localArt!=null) SongArt(localArt,size)
        else Image(painterResource(R.drawable.album_placeholder),null,size,contentScale=ContentScale.Crop)
        Column(Modifier.weight(1f).padding(start=12.dp)) {
            Text(hit.title,color=palette.text,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=17.sp)
            Text(listOf(hit.type.label,hit.subtitle).filter(String::isNotBlank).joinToString(" · "),
                color=palette.secondary,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=14.sp)
        }
        Icon(painterResource(R.drawable.ic_glass_forward),null,Modifier.size(16.dp),tint=palette.secondary)
    }
    Divider(Modifier.padding(start=66.dp),color=palette.secondary.copy(alpha=.22f),thickness=Dp.Hairline)
}

private data class CatalogPage(val hit:CatalogHit,val tracks:List<CollectionSong>,val remote:Boolean)

@Composable internal fun CollectionDetail(hit:CatalogHit,initial:List<CollectionSong>,remote:Boolean,owner:Long?,back:()->Unit,
    play:CollectionPlayer,login:()->Unit,artMotion:Modifier=Modifier) {
    val path=remember(hit.type,hit.id){mutableStateListOf<CatalogPage>()}
    val holder=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val current=path.lastOrNull()
    val duration=if(com.qingyin.a306player.ui.PodMotion.enabled(androidx.compose.ui.platform.LocalView.current)) 240 else 0
    AnimatedContent(current,transitionSpec={pageSlide(targetState!=null,duration)},label="艺人与专辑") {page->
        val target=page?.hit ?: hit
        val active=page==current && LocalBrowserPageActive.current
        CompositionLocalProvider(LocalBrowserPageActive provides active) {
            holder.SaveableStateProvider("${target.type}:${target.id}") {
                CollectionDetailPage(target,page?.tracks ?: initial,page?.remote ?: remote,owner,
                    {if(path.isEmpty()) back() else path.removeAt(path.lastIndex)},play,login,
                    if(page==null) artMotion else Modifier) {next->
                    if(active && next.hit!=target) {
                        val index=path.indexOfFirst {it.hit.type==next.hit.type && it.hit.id==next.hit.id}
                        if(next.hit.type==hit.type && next.hit.id==hit.id) path.clear()
                        else if(index>=0) while(path.size>index+1) path.removeAt(path.lastIndex) else path.add(next)
                    }
                }
            }
        }
    }
}

@Composable private fun CollectionDetailPage(hit:CatalogHit,initial:List<CollectionSong>,remote:Boolean,owner:Long?,back:()->Unit,
    play:CollectionPlayer,login:()->Unit,artMotion:Modifier,navigate:(CatalogPage)->Unit) {
    val context=LocalContext.current
    var fetched by remember {mutableStateOf(emptyList<CollectionSong>())}
    var page by remember {mutableIntStateOf(1)}
    var retry by remember {mutableIntStateOf(0)}
    var more by remember {mutableStateOf(false)}
    var busy by remember {mutableStateOf(remote)}
    var error by remember {mutableStateOf("")}
    var menu by remember {mutableStateOf<CollectionSong?>(null)}
    var options by rememberSaveable {mutableStateOf(false)}
    val shown=fetched.ifEmpty {initial}
    val library by LocalRootSongs.current
    var selectedAlbum by remember {mutableStateOf<CollectionSong?>(null)}
    fun albumPage(song:CollectionSong):CatalogPage {
        val rows=(shown+library).filter {it.albumKey()==song.albumKey()}.distinctBy {it.key}
        return CatalogPage(song.albumHit(),rows,!song.online?.albumMid.isNullOrBlank())
    }
    fun artistPage(name:String):CatalogPage {
        val rows=(shown+library).filter {it.artist==name}.distinctBy {it.key}
        return CatalogPage(CatalogHit(CatalogType.ARTIST,name,name),rows,false)
    }
    LaunchedEffect(remote,page,retry,owner) {
        if(!remote) return@LaunchedEffect
        busy=true; error=""
        try {
            val client=QqRuntime.client(context)
            val credential=if(hit.type==CatalogType.PLAYLIST && owner!=null) QqCredentialVault(context).load()?.takeIf {it.musicId==owner} else null
            val result=if(credential!=null) {
                val list=client.getPlaylistTracks(credential,hit.id.toLong(),page)
                QqSearchPage(list.songs,page,list.hasMore)
            } else client.catalogTracks(hit,page)
            val rows=result.songs.map {song-> if(owner!=null) CollectionSong.online(song,owner)
                else CollectionSong("public:"+song.mid,song.title,song.artists,song.album,online=song) }
            val previous=if(page==1) emptyList() else fetched
            fetched=(previous+rows).distinctBy {it.key}
            more=result.hasMore && fetched.size>previous.size
            if(hit.type==CatalogType.ALBUM && more) page++
            if(hit.type==CatalogType.PLAYLIST && page==1 && hit.count>0 && rows.isEmpty()) {
                error=if(owner==null) "登录 QQ 音乐查看歌单曲目" else "QQ 音乐暂未返回歌单曲目，点此重试"
            }
        } catch(e:CancellationException){throw e}
        catch(_:Exception){error="曲目加载失败，点此重试"}
        finally {busy=false}
    }
    fun start(song:CollectionSong,queue:List<CollectionSong>,next:Boolean=false) {
        if(song.online!=null && song.account==null) login() else play(song,queue,next)
    }
    fun catalogUrl():String {
        val link=when(hit.type){
            CatalogType.ALBUM->"albumDetail";CatalogType.ARTIST->"singer";CatalogType.PLAYLIST->"playlist"
        }
        return "https://y.qq.com/n/ryqq/"+link+"/"+Uri.encode(hit.id)
    }
    fun share() {
        val message=listOf(hit.title,hit.subtitle,if(remote) catalogUrl() else "").filter(String::isNotBlank).joinToString("\n")
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,message),"共享"+hit.type.label))
    }
    val active=LocalBrowserPageActive.current
    BackHandler(active && menu==null && selectedAlbum==null && !options,onBack=back)
    val sample=initial.firstOrNull() ?: shown.firstOrNull()
    val url=if(hit.type==CatalogType.ALBUM && remote) QqArtwork.url(hit.id) ?: hit.image else hit.image
    val onlineCover=catalogBitmap(url,512)
    val track=sample?.local
    val localCover = key(track?.documentUri, track?.extension, track?.lastModified) {
        if (track == null) null else {
            val uri = remember(track.documentUri) { Uri.parse(track.documentUri) }
            val ncm = track.extension.equals("ncm", true)
            produceState(ArtworkLoader.cached(uri, ncm, 512, track.lastModified)) {
                if (value == null) value = withContext(Dispatchers.IO) {
                    try { ArtworkLoader.load(context, uri, ncm, 512, track.lastModified) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                }
            }.value
        }
    }
    val cover=onlineCover ?: localCover
    val tone=remember(cover) {
        if(cover==null) Color(0xff273948) else {
            val small=Bitmap.createScaledBitmap(cover,8,8,true)
            var red=0f; var green=0f; var blue=0f;var sum=0f
            for(y in 0..7) for(x in 0..7) {
                val c=Color(small.getPixel(x,y));val w=.15f+maxOf(c.red,c.green,c.blue)-minOf(c.red,c.green,c.blue)
                red+=c.red*w;green+=c.green*w;blue+=c.blue*w;sum+=w
            }
            Color(red/sum*.48f, green/sum*.48f, blue/sum*.48f)
        }
    }
    val background by androidx.compose.animation.animateColorAsState(tone,label="封面色")
    val secondary=Color.White.copy(alpha=.68f)
    val state=rememberLazyListState()
    val overlay=menu!=null || options || selectedAlbum!=null
    val scene=rememberLayerBackdrop()
    ObserveDockTop(state)
    DialogHost(overlay,content={
        Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().layerBackdrop(scene).background(Brush.verticalGradient(listOf(background,lerp(background,Color.Black,.48f)))).statusBarsPadding()){
            LazyColumn(state=state,contentPadding=PaddingValues(start=20.dp,end=20.dp,top=56.dp,bottom=160.dp)){
                item {
                    Column(Modifier.fillMaxWidth().padding(top=20.dp,bottom=20.dp),horizontalAlignment=Alignment.CenterHorizontally){
                        val art=Modifier.fillMaxWidth(.77f).aspectRatio(1f).then(artMotion).clip(if(hit.type==CatalogType.ARTIST) CircleShape else RoundedCornerShape(9.dp))
                        if(cover!=null) Image(cover.asImageBitmap(),null,art,contentScale=ContentScale.Crop)
                        else if(sample!=null) SongArt(sample,art,420)
                        else Image(painterResource(R.drawable.album_placeholder),null,art,contentScale=ContentScale.Crop)
                        Text(hit.title,Modifier.padding(top=20.dp),color=Color.White,fontSize=23.sp,fontWeight=FontWeight.Bold,textAlign=TextAlign.Center)
                        if(hit.subtitle.isNotEmpty()) Text(hit.subtitle,Modifier.then(if(hit.type==CatalogType.ALBUM && sample!=null) Modifier.mediaPress {navigate(artistPage(sample.artist))} else Modifier).padding(top=3.dp),color=Color.White,fontSize=19.sp,textAlign=TextAlign.Center)
                        Text(listOf(hit.date.take(4), (hit.count.takeIf {it>0} ?: shown.size.takeIf {it>0})?.let {"$it 首"}.orEmpty())
                            .filter(String::isNotBlank).joinToString(" · "),color=secondary,fontSize=13.sp)
                        Row(Modifier.padding(top=14.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically){
                            DetailControl(R.drawable.ic_browse_shuffle,"随机播放",{val q=shown.shuffled();q.firstOrNull()?.let {start(it,q)}},shown.isNotEmpty())
                            Row(Modifier.width(154.dp).height(48.dp).clip(CircleShape).background(Color.White)
                                .clickable(enabled=shown.isNotEmpty()){start(shown.first(),shown)},verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
                                Icon(painterResource(R.drawable.ic_glass_play),null,Modifier.size(20.dp),tint=background)
                                Text("播放",Modifier.padding(start=5.dp),color=background,fontSize=17.sp,fontWeight=FontWeight.Bold)
                            }
                            DetailControl(R.drawable.ic_glass_queue,"下一首播放",{shown.firstOrNull()?.let {start(it,listOf(it),true)}},shown.isNotEmpty())
                        }
                    }
                }
                if(busy) item { LinearProgressIndicator(Modifier.fillMaxWidth(),color=secondary) }
                if(hit.type==CatalogType.ARTIST) {
                    val albums=shown.filter {it.album.isNotBlank()}.distinctBy {it.albumKey()}
                    if(albums.isNotEmpty()) item {SectionHeading("专辑")}
                    items(albums.chunked(2),key={"album:"+it.first().albumKey()}) {pair->
                        Row(Modifier.fillMaxWidth().padding(bottom=12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            pair.forEach {song->AlbumTile(song,Modifier.weight(1f),Modifier,{selectedAlbum=song}){navigate(albumPage(song))}}
                            if(pair.size==1) Spacer(Modifier.weight(1f))
                        }
                    }
                    if(shown.isNotEmpty()) item {SectionHeading("歌曲")}
                }
                itemsIndexed(shown,key={_,s->s.key}){i,s->
                    Divider(color=secondary.copy(alpha=.2f),thickness=Dp.Hairline)
                    Row(Modifier.fillMaxWidth().mediaPress(hold={menu=s},anchor=true){start(s,shown)}.heightIn(min=62.dp),verticalAlignment=Alignment.CenterVertically){
                        Text((i+1).toString(),Modifier.width(32.dp),color=secondary,fontSize=14.sp)
                        Column(Modifier.weight(1f).padding(vertical=7.dp)){
                            Text(s.title,color=Color.White,fontSize=17.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                            Text(s.artist,color=secondary,fontSize=14.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                        }
                        Box(Modifier.size(46.dp).mediaPress(shape=CircleShape,anchor=true){menu=s},contentAlignment=Alignment.Center){Icon(painterResource(R.drawable.ic_glass_more),"歌曲选项："+s.title,tint=Color.White)}
                    }
                }
                if(error.isNotEmpty()) item {Text(error,Modifier.clickable {if(owner==null && error.startsWith("登录")) login() else retry++}.padding(14.dp),color=Color.White)}
                else if(more && !busy) item {Text("加载更多曲目",Modifier.clickable {page++}.padding(14.dp),color=Color.White)}
                else if(!busy && shown.isEmpty()) item { Text("暂无可显示的曲目",Modifier.padding(14.dp),color=secondary) }
            }
        }
        CompositionLocalProvider(LocalPageBackdrop provides scene) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                DetailControl(R.drawable.ic_glass_back,"返回上一级",back)
                Spacer(Modifier.weight(1f))
                DetailControl(R.drawable.ic_share_menu,"共享"+hit.type.label,{share()})
                Spacer(Modifier.width(8.dp))
                DetailControl(R.drawable.ic_glass_more,hit.type.label+"选项",{options=true})
            }
        }
        }
    }) {
        menu?.let {s-> MediaSongMenu(s,{menu=null},{start(s,listOf(s),true)},login=login,
            album={menu=null;navigate(albumPage(s))},artist={menu=null;navigate(artistPage(s.artist))})}
        selectedAlbum?.let {song->
            val page=albumPage(song)
            MediaAlbumMenu(page.hit,page.tracks,{selectedAlbum=null},play,{selectedAlbum=null;navigate(page)},login=login,remote=page.remote,
                complete=!page.remote)
        }
        if(options && hit.type==CatalogType.ALBUM) {
            MediaAlbumMenu(hit,shown,{options=false},play,share={share()},login=login,
                complete=!remote || !busy && !more && error.isEmpty(),remote=remote)
        } else if(options) FullFrostedDialog(hit.type.label+"选项",{options=false}) {
            ActionText("共享"+hit.type.label){options=false;share()}
            if(remote) ActionText("在 QQ 音乐中打开"){
                options=false
                try { context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(catalogUrl()))) }
                catch(_:android.content.ActivityNotFoundException){android.widget.Toast.makeText(context,"设备上没有可打开此链接的应用",0).show()}
            }
            if(shown.isNotEmpty()) ActionText("随机播放"){options=false;val q=shown.shuffled();start(q.first(),q)}
        }
    }
}

@Composable private fun DetailControl(icon:Int, label:String, click:()->Unit, enabled:Boolean=true) {
    LiquidGlassSurface(Modifier.size(46.dp),shape=CircleShape,surfaceColor=Color.White.copy(alpha=.13f)) {
        Box(Modifier.fillMaxSize().mediaPress(enabled,shape=CircleShape,anchor=true,click=click),contentAlignment=Alignment.Center) {
            Icon(painterResource(icon),label,Modifier.size(22.dp),tint=Color.White.copy(alpha=if(enabled) 1f else .38f))
        }
    }
}
