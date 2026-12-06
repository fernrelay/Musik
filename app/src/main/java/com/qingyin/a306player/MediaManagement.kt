package com.qingyin.a306player

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.qingyin.a306player.collection.*
import com.qingyin.core.ncm.LrcParser
import com.qingyin.a306player.qq.*
import com.qingyin.a306player.ui.glass.*
import com.qingyin.qqmusic.*
import kotlinx.coroutines.*

@Composable internal fun MediaPreview(title:String, subtitle:String, art:@Composable ()->Unit, click:()->Unit) {
    Row(Modifier.fillMaxWidth().mediaPress(click=click),verticalAlignment=Alignment.CenterVertically) {
        art()
        Column(Modifier.weight(1f).padding(start=10.dp)) {
            Text(title,color=LocalGlassPalette.current.text,fontWeight=FontWeight.SemiBold,fontSize=15.sp,maxLines=3,overflow=TextOverflow.Ellipsis)
            Text(subtitle,color=LocalGlassPalette.current.secondary,fontSize=13.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        Icon(painterResource(R.drawable.ic_glass_forward),null,Modifier.size(15.dp),tint=LocalGlassPalette.current.secondary)
    }
}

@Composable internal fun MediaAction(label:String, icon:Int, detail:String="", destructive:Boolean=false, click:()->Unit) {
    val p=LocalGlassPalette.current
    val tint=if(destructive) p.error else p.text
    Row(Modifier.fillMaxWidth().mediaPress(click=click).heightIn(min=44.dp).padding(horizontal=12.dp,vertical=6.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Icon(painterResource(icon),null,Modifier.size(19.dp),tint=tint)
        Column(Modifier.weight(1f).padding(start=13.dp)) {
            Text(label,color=tint,fontSize=16.sp,lineHeight=21.sp)
            if(detail.isNotBlank()) Text(detail,color=p.secondary,fontSize=13.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
    }
}

@Composable internal fun MediaDivider() = Divider(Modifier.padding(horizontal=8.dp,vertical=5.dp),
    color=LocalGlassPalette.current.secondary.copy(alpha=.25f),thickness=Dp.Hairline)

@Composable internal fun RowScope.MediaShortcut(label:String,icon:Int,click:()->Unit) {
    LiquidGlassSurface(Modifier.weight(1f),shape=RoundedCornerShape(16.dp),surfaceColor=LocalGlassPalette.current.glassTint.copy(alpha=.17f)) {
    Column(Modifier.fillMaxWidth().mediaPress(click=click).heightIn(min=54.dp).padding(vertical=4.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
        Icon(painterResource(icon),null,Modifier.size(21.dp),tint=LocalGlassPalette.current.text)
        Text(label,Modifier.padding(top=4.dp),fontSize=12.sp,color=LocalGlassPalette.current.text)
    }
    }
}

@Composable internal fun MediaSongMenu(song:CollectionSong, dismiss:()->Unit, next:()->Unit,
    playlistId:Long?=null, album:(()->Unit)?=null, artist:(()->Unit)?=null,
    login:(()->Unit)?=null, mode:(()->Unit)?=null, source:String="", cloudPlaylist:QqPlaylist?=null) {
    val context=LocalContext.current
    val repo=remember(context){MusicCollection(context)}
    val scope=rememberCoroutineScope()
    val play=rememberCollectionPlayer()
    val local=song.local
    val online=song.online
    val owner=song.account
    val known=local!=null || owner!=null && online!=null
    val liked by remember(repo,song.key){repo.dao.observeMembership(LIKED_PLAYLIST_ID,song.key)}.collectAsState(false)
    val saved=if(owner!=null && online!=null) remember(repo,owner,online.mid){repo.dao.isSaved(owner,online.mid)}.collectAsState(false).value else false
    var step by remember(song.key){mutableStateOf("")}
    var busy by remember {mutableStateOf(false)}
    val pinned=song.key in HomePins.read(context)
    fun commit(action:suspend ()->Unit) {
        if(busy) return
        busy=true
        scope.launch {
            try { action();dismiss() }
            catch(e:CancellationException){throw e}
            catch(e:Exception){Toast.makeText(context,e.message ?: "操作失败",Toast.LENGTH_SHORT).show()}
            finally {busy=false}
        }
    }
    fun requireSong(action:()->Unit) { if(known) action() else if(login!=null){dismiss();login()} }
    val rootSongs = LocalRootSongs.current.value
    val inLibrary = remember(rootSongs, song.key) { rootSongs.any { it.key == song.key } }
    val fromPlaylist = playlistId != null || cloudPlaylist != null
    val deleteLabel = if (fromPlaylist) "从此播放列表移除" else "从资料库删除"
    val back={step=""}
    fun deleteFile(uri: android.net.Uri) {
        commit {
            withContext(Dispatchers.IO) {
                val original = android.net.Uri.parse(requireNotNull(local).documentUri)
                require(uri.authority == original.authority &&
                    android.provider.DocumentsContract.getDocumentId(uri) == android.provider.DocumentsContract.getDocumentId(original)) { "请选择这首歌的原文件" }
                check(android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri)) { "文件删除失败" }
                repo.deleteSong(song)
            }
        }
    }
    val fileAccess = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result -> if (result.resultCode == android.app.Activity.RESULT_OK) result.data?.data?.let(::deleteFile) }
    val mediaDelete = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()
    ) { result -> if (result.resultCode == android.app.Activity.RESULT_OK) commit { repo.deleteSong(song) } }
    when(step) {
        "定时" -> com.qingyin.a306player.automation.AutomationSheet(back)
        "制作人员" -> SongCredits(song,back)
        "歌词" -> ShareLyrics(song,back,dismiss)
        "歌单" -> PlaylistPicker(listOf(song),dismiss,back)
        "专辑","艺人" -> {
            val library by remember(repo){repo.observeSongs()}.collectAsState(emptyList())
            val isAlbum=step=="专辑"
            val rows=remember(library,song,isAlbum){(library.filter {if(isAlbum) it.albumKey()==song.albumKey() else it.artist==song.artist}+song).distinctBy {it.key}}
            val hit=if(isAlbum) song.albumHit() else CatalogHit(CatalogType.ARTIST,song.artist,song.artist)
            CollectionDetail(hit,rows,isAlbum && !online?.albumMid.isNullOrEmpty(),owner,back,play,login ?: {})
        }
        "信息" -> FullFrostedDialog("歌曲信息",back) {
            Text(song.title,color=LocalGlassPalette.current.text,fontSize=18.sp,fontWeight=FontWeight.Bold)
            if(local!=null) TrackProperties(local) else listOf(song.artist,song.album,source).filter(String::isNotBlank).forEach {
                Text(it,color=LocalGlassPalette.current.secondary)
            }
        }
        "移除" -> FullFrostedDialog(deleteLabel,back) {
            val detail = when {
                cloudPlaylist != null -> "从 QQ 音乐歌单「${cloudPlaylist.title}」移除「${song.title}」？"
                playlistId != null && online != null -> "从此播放列表移除「${song.title}」并同步到 QQ 音乐？"
                playlistId != null -> "从此播放列表移除「${song.title}」？"
                online != null -> "删除「${song.title}」？这首歌也会从当前 QQ 音乐账号的自建歌单和「我喜欢」中移除。"
                else -> "从资料库和本机歌单移除「${song.title}」？音频文件将保留。"
            }
            Text(detail,color=LocalGlassPalette.current.text)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            MediaAction(if (fromPlaylist) "确认移除" else "确认删除",R.drawable.ic_trash_menu,destructive=true) {
                commit {
                    when {
                        cloudPlaylist != null -> QqPlaylistSync(context).editCloud(requireNotNull(owner),cloudPlaylist,listOf(song),false)
                        playlistId != null -> repo.removeFromPlaylist(playlistId,song)
                        else -> repo.deleteSong(song)
                    }
                }
            }
            if (!fromPlaylist && local != null && local.documentUri.startsWith("content://")) {
                val uri = android.net.Uri.parse(local.documentUri)
                MediaAction("连同音频文件删除",R.drawable.ic_trash_menu,"由系统确认删除原文件",destructive=true) {
                    if (!busy) try {
                        if (uri.authority == android.provider.MediaStore.AUTHORITY) {
                            val pending = android.provider.MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
                            mediaDelete.launch(androidx.activity.result.IntentSenderRequest.Builder(pending.intentSender).build())
                        } else {
                            fileAccess.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                                .putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, uri))
                        }
                    } catch (e: Exception) { Toast.makeText(context,"系统无法删除这个文件",Toast.LENGTH_SHORT).show() }
                }
            }
            MediaAction("取消",R.drawable.ic_glass_back,click=back)
        }
        else -> {
            val preview=LocalBrowserMenus.current?.origin?.preview==true
            BrowserPopover(dismiss,preview=if(preview) ({
                MediaPreview(song.title,song.artist,{SongArt(song,Modifier.size(58.dp).clip(RoundedCornerShape(9.dp)))}) {
                    if(album!=null) album() else step="专辑"
                }
            }) else null) {
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    if(mode!=null) MediaShortcut("模式",R.drawable.ic_browse_shuffle){mode();dismiss()}
                    else MediaShortcut(if(local!=null) "已下载" else if(saved) "已保存" else "保存",
                        if(local!=null) R.drawable.ic_browse_download else R.drawable.ic_glass_library) {
                        if(local!=null || saved || !known && login==null) step="信息" else requireSong {commit {repo.saveOnline(song)}}
                    }
                    if(mode!=null) MediaShortcut("定时",R.drawable.ic_timer_menu){step="定时"}
                    else if(known || login!=null) MediaShortcut(if(liked) "撤销喜爱" else "喜爱",if(liked) R.drawable.ic_player_star_filled else R.drawable.ic_player_star) {
                        requireSong {commit {repo.toggleLiked(song.mediaItem(context))}}
                    }
                    MediaShortcut("共享",R.drawable.ic_share_menu) {
                        val link=online?.mid?.let {"https://y.qq.com/n/ryqq/songDetail/"+android.net.Uri.encode(it)}
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT,listOfNotNull(song.title,song.artist,link).joinToString(" · ")),"共享歌曲"))
                        dismiss()
                    }
                }
                if(known || login!=null) {
                    MediaDivider()
                    MediaAction(if(pinned)"取消置顶" else "置顶歌曲",R.drawable.ic_player_star) {
                        requireSong {commit {
                            if(!pinned && online!=null) repo.saveOnline(song)
                            val pins=HomePins.read(context)
                            HomePins.write(context,if(pinned) pins-song.key else (pins+song.key).distinct())
                        }}
                    }
                    MediaAction("添加到播放列表",R.drawable.ic_glass_add){requireSong {step="歌单"}}
                    if (fromPlaylist || local != null || saved || inLibrary) {
                        MediaAction(deleteLabel,R.drawable.ic_trash_menu,destructive=true){step="移除"}
                    }
                    MediaDivider()
                    MediaAction("插播",R.drawable.ic_glass_queue,"下一首播放"){requireSong {next();dismiss()}}
                    MediaAction("创建电台",R.drawable.ic_browse_shuffle,"使用资料库中的相关歌曲"){requireSong {commit {
                        val muted=context.getSharedPreferences("musik-radio",0).getStringSet("less-albums",emptySet()).orEmpty()
                        val related=repo.allSongs().filter {it.key!=song.key && it.albumKey() !in muted}
                        check(related.isNotEmpty()) {"资料库中还没有其他歌曲"}
                        val (artistTracks,others)=related.partition {song.artist.isNotBlank() && it.artist==song.artist}
                        val queue=listOf(song)+(artistTracks.shuffled()+others.shuffled()).take(39)
                        play(song,queue,false)
                    }}}

                }
                MediaDivider()
                if(song.album.isNotBlank()) MediaAction("前往专辑",R.drawable.ic_glass_album,song.album){if(album!=null) album() else step="专辑"}
                if(song.artist.isNotBlank()) MediaAction("前往艺人",R.drawable.ic_browse_artist,song.artist){if(artist!=null) artist() else step="艺人"}
                MediaAction("查看制作人员",R.drawable.ic_browse_artist){step="制作人员"}
                MediaAction("歌曲信息",R.drawable.ic_glass_info){step="信息"}
                if(!local?.lyricUri.isNullOrBlank() || online!=null && owner!=null)
                    MediaAction("共享歌词",R.drawable.ic_share_menu){step="歌词"}
                if(mode!=null && known) MediaAction(if(liked) "撤销喜爱" else "喜爱歌曲",R.drawable.ic_player_star){commit {repo.toggleLiked(song.mediaItem(context))}}
                if(mode!=null && online!=null && !saved && known) MediaAction("保存到资料库",R.drawable.ic_glass_library){commit {repo.saveOnline(song)}}

            }
        }
    }
}

@Composable internal fun PlaylistPicker(songs:List<CollectionSong>, dismiss:()->Unit, back:()->Unit) {
    val c=LocalContext.current
    val repo=remember(c){MusicCollection(c)}
    val local by remember(repo){repo.dao.observePlaylists()}.collectAsState(emptyList())
    val scope=rememberCoroutineScope()
    val remoteSongs = remember(songs) { songs.filter { it.online != null } }
    val owner = remoteSongs.firstOrNull()?.account
    val cloudAllowed = owner != null && remoteSongs.all { it.account == owner }
    var cloud by remember {mutableStateOf(false)}
    var lists by remember {mutableStateOf(emptyList<QqPlaylist>())}
    var name by remember {mutableStateOf("")}
    var create by remember {mutableStateOf(false)}
    var busy by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf("")}
    var reload by remember {mutableIntStateOf(0)}
    fun credential()=requireNotNull(QqCredentialVault(c).load()).also {check(it.musicId==owner){"QQ 音乐账号已切换"}}
    LaunchedEffect(cloud,reload) {
        if(!cloud) return@LaunchedEffect
        busy=true;error=""
        try { lists=withContext(Dispatchers.IO){QqRuntime.client(c).getCreatedPlaylists(credential()).filter {it.kind==QqPlaylist.Kind.CREATED}} }
        catch(e:CancellationException){throw e}
        catch(e:Exception){error=e.message ?: "歌单加载失败"}
        finally {busy=false}
    }
    fun add(action:suspend ()->Unit) {
        if(busy)return
        busy=true;error=""
        scope.launch {
            try {withContext(Dispatchers.IO){action()};dismiss()}
            catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message ?: "添加失败"}
            finally {busy=false}
        }
    }
    FullFrostedDialog(if(create)"新建播放列表" else "添加到播放列表",if(create) ({create=false}) else back,centered=create) {
        if(create) {
            fun submit() { if(name.isNotBlank()) add {repo.createWithSongs(name,songs)} }
            DialogInput(name,{name=it.take(60)},"播放列表名称",onDone=::submit)
            DialogAction("创建并加入",Modifier.fillMaxWidth(),enabled=name.isNotBlank()&&!busy){submit()}
        } else {
            if(cloudAllowed) Row {
                MediaShortcut("本机歌单",if(!cloud) R.drawable.ic_glass_check else R.drawable.ic_glass_library){if(!busy){cloud=false;error=""}}
                MediaShortcut("QQ 音乐",if(cloud) R.drawable.ic_glass_check else R.drawable.ic_browse_song){if(!busy){cloud=true;error=""}}
            }
            if(!cloud) {
                MediaAction("新建播放列表",R.drawable.ic_glass_add){create=true}
                local.forEach {list->MediaAction(list.name,R.drawable.ic_glass_queue){add {repo.addToPlaylist(list.id,songs)}}}
            } else {
                if (remoteSongs.size < songs.size) Text("同步 ${remoteSongs.size} 首 QQ 音乐，跳过 ${songs.size-remoteSongs.size} 首本地歌曲",color=LocalGlassPalette.current.secondary)
                if(!busy && error.isEmpty() && lists.isEmpty()) Text("暂无自建歌单",color=LocalGlassPalette.current.secondary)
                lists.forEach {list->MediaAction(list.title,R.drawable.ic_glass_queue){add {
                    QqPlaylistSync(c).editCloud(requireNotNull(owner),list,songs,true)
                }}}
            }
        }
        if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotBlank()) Text(error,Modifier.mediaPress {reload++}.padding(8.dp),color=LocalGlassPalette.current.secondary)
    }
}

@Composable internal fun MediaAlbumMenu(hit:CatalogHit, songs:List<CollectionSong>, dismiss:()->Unit,
    play:(CollectionSong,List<CollectionSong>,Boolean)->Unit, open:(()->Unit)?=null, share:(()->Unit)?=null,
    login:(()->Unit)?=null, complete:Boolean=true, remote:Boolean=false,status:String="") {
    val context=LocalContext.current
    val repo=remember(context){MusicCollection(context)}
    val scope=rememberCoroutineScope()
    val saved by remember(repo){repo.dao.observeSavedKeys()}.collectAsState(emptyList())
    val removable=remember(songs,saved){
        val savedKeys=saved.toHashSet()
        songs.filter {it.local!=null || it.key in savedKeys}
    }
    var downloads by remember(hit.id){mutableStateOf(false)}
    var confirmRemoval by remember(hit.id){mutableStateOf(false)}
    var picker by remember(hit.id){mutableStateOf(false)}
    var saving by remember {mutableStateOf(false)}
    val first=songs.firstOrNull()
    val key=first?.albumKey()
    val pinned=key!=null && key in HomePins.read(context)
    val radio=remember(context){context.getSharedPreferences("musik-radio",0)}
    val lessRecommended=key in radio.getStringSet("less-albums",emptySet()).orEmpty()
    val guest=remote && (first==null || first.online!=null && first.account==null)
    fun act(action:()->Unit) {
        if(guest && login!=null){dismiss();login()} else action()
    }
    if(downloads) {
        FullFrostedDialog("已下载",{downloads=false},scrollContent=false) {
            val size=songs.sumOf {it.local?.sizeBytes?.coerceAtLeast(0) ?: 0L}
            Text("${songs.size} 首 · ${android.text.format.Formatter.formatFileSize(context,size)}",color=LocalGlassPalette.current.secondary)
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max=280.dp)) {
                items(songs.size,key={songs[it].key}) {index->
                    val track=songs[index]
                    MediaAction(track.title,R.drawable.ic_browse_song,track.artist){play(track,songs,false);dismiss()}
                }
            }
        }
        return
    }
    if(confirmRemoval) {
        FullFrostedDialog("从资料库移除专辑",{confirmRemoval=false}) {
            Text("移除「${hit.title}」的 ${removable.size} 首本机资料库曲目及其本机歌单记录？音频文件将保留。",color=LocalGlassPalette.current.text)
            MediaAction("确认移除",R.drawable.ic_trash_menu,destructive=true){
                if(!saving) {saving=true;scope.launch {
                    try {repo.removeFromDeviceLibrary(removable);dismiss()}
                    catch(e:CancellationException){throw e}
                    catch(e:Exception){Toast.makeText(context,e.message ?: "移除失败",0).show()}
                    finally {saving=false}
                }}
            }
        }
        return
    }
    if(picker) {PlaylistPicker(songs,dismiss,{picker=false});return}
    BrowserPopover(dismiss,preview=if(LocalBrowserMenus.current?.origin?.preview==true) ({
        MediaPreview(hit.title,hit.subtitle.ifEmpty {first?.artist.orEmpty()},{
            val modifier=Modifier.size(62.dp).clip(RoundedCornerShape(8.dp))
            if(first!=null) SongArt(first,modifier)
            else {
                val image=catalogBitmap(hit.image,128)
                if(image!=null) androidx.compose.foundation.Image(image.asImageBitmap(),null,modifier)
                else Icon(painterResource(R.drawable.ic_glass_album),null,modifier)
            }
        },open ?: dismiss)
    }) else null) {
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
            if(songs.isNotEmpty() && songs.all {it.local!=null}) MediaShortcut("已下载",R.drawable.ic_browse_download){
                downloads=true
            }
            if(first!=null && complete) MediaShortcut("喜爱歌曲",R.drawable.ic_player_star){act {
                if(!saving) {saving=true;scope.launch {
                    try {repo.addToPlaylist(LIKED_PLAYLIST_ID,songs);dismiss()}
                    catch(e:CancellationException){throw e}
                    catch(e:Exception){Toast.makeText(context,e.message ?: "操作失败",0).show()}
                    finally {saving=false}
                }}
            }}
            MediaShortcut("共享",R.drawable.ic_share_menu) {
                if(share!=null) share() else {
                    val link=if(remote || first?.online!=null) "https://y.qq.com/n/ryqq/albumDetail/"+android.net.Uri.encode(first?.online?.albumMid?.takeIf(String::isNotBlank) ?: hit.id) else ""
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT,listOf(hit.title,hit.subtitle,link).filter(String::isNotBlank).joinToString(" · ")),"共享专辑"))
                }
                dismiss()
            }
        }
        MediaDivider()
        if(status.isNotBlank()) Text(status,Modifier.padding(8.dp),color=LocalGlassPalette.current.secondary,fontSize=13.sp)
        if(open!=null) MediaAction("前往专辑",R.drawable.ic_glass_album,hit.title,click=open)
        if(first!=null && complete) {
            MediaAction("播放",R.drawable.ic_glass_play){act {play(first,songs,false);dismiss()}}
            MediaAction("随机播放",R.drawable.ic_browse_shuffle){act {val queue=songs.shuffled();play(queue.first(),queue,false);dismiss()}}
            MediaDivider()
            MediaAction("添加到播放列表",R.drawable.ic_glass_add){act {picker=true}}
            MediaAction(if(pinned) "取消置顶" else "置顶专辑",R.drawable.ic_player_star){act {
                if(!saving) {saving=true;scope.launch {
                    try {
                        if(!pinned && first.online!=null) repo.saveOnline(first)
                        val pins=HomePins.read(context)
                        HomePins.write(context,if(pinned) pins-first.albumKey() else (pins+first.albumKey()).distinct())
                        dismiss()
                    } catch(e:CancellationException){throw e}
                    catch(e:Exception){Toast.makeText(context,e.message ?: "操作失败",0).show()}
                    finally {saving=false}
                }}
            }}
            MediaDivider()
            MediaAction("插播",R.drawable.ic_glass_queue,"接着播放整张专辑"){act {play(first,songs,true);dismiss()}}
            MediaAction(if(lessRecommended) "恢复推荐" else "减少推荐",R.drawable.ic_browse_sort,"资料库电台"){
                val previous=radio.getStringSet("less-albums",emptySet()).orEmpty()
                val album=first.albumKey()
                radio.edit().putStringSet("less-albums",if(lessRecommended) previous-album else previous+album).apply()
                dismiss()
            }
            if(removable.isNotEmpty()) {
                MediaDivider()
                MediaAction("从资料库移除",R.drawable.ic_trash_menu,destructive=true){confirmRemoval=true}
            }
        }
    }
}

@Composable private fun ShareLyrics(song:CollectionSong,back:()->Unit,dismiss:()->Unit) {
    val context=LocalContext.current
    var lines by remember(song.key){mutableStateOf(emptyList<String>())}
    var loading by remember {mutableStateOf(true)}
    var error by remember {mutableStateOf("")}
    var retry by remember {mutableIntStateOf(0)}
    var selected by remember(song.key){mutableStateOf(emptySet<Int>())}
    LaunchedEffect(song.key,retry) {
        loading=true;error=""
        try {
            lines=withContext(Dispatchers.IO) {
                val data=if(song.online!=null) {
                    QqPresentation.lyrics(context,requireNotNull(song.account),song.online.mid,song.online.songId).original.toByteArray()
                } else {
                    val uri=android.net.Uri.parse(requireNotNull(song.local?.lyricUri))
                    requireNotNull(context.contentResolver.openInputStream(uri)).use {input->
                        val out=java.io.ByteArrayOutputStream()
                        val buf=ByteArray(8192)
                        while(true) {
                            val count=input.read(buf)
                            if(count<0) break
                            require(out.size()+count<=1024*1024) {"歌词文件过大"}
                            out.write(buf,0,count)
                        }
                        out.toByteArray()
                    }
                }
                LrcParser.parse(data).lines.map {it.text.trim()}.filter(String::isNotEmpty)
            }
        } catch(e:CancellationException){throw e}
        catch(e:Exception){error="歌词读取失败，点此重试"}
        finally {loading=false}
    }
    FullFrostedDialog("共享歌词",back,scrollContent=false) {
        if(loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if(error.isNotBlank()) ActionText(error){retry++}
        else if(lines.isEmpty()) Text("这首歌暂无歌词",Modifier.padding(12.dp),color=LocalGlassPalette.current.secondary)
        else {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max=260.dp)) {
                items(lines.size) {index->
                    ChoiceButton(lines[index],index in selected) {
                        selected=if(index in selected) selected-index else selected+index
                    }
                }
            }
            DialogAction("共享",Modifier.fillMaxWidth(),enabled=selected.isNotEmpty()) {
                val text=selected.sorted().joinToString("\n"){lines[it]}+"\n— "+song.title+" · "+song.artist
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,text),"共享歌词"))
                dismiss()
            }
        }
    }
}

@Composable private fun SongCredits(song:CollectionSong,back:()->Unit) {
    val context=LocalContext.current
    val details by produceState(emptyList<Pair<String,String>>(),song.key) {
        val track=song.local ?: return@produceState
        value=withContext(Dispatchers.IO) {
            val metadata=android.media.MediaMetadataRetriever()
            try {
                metadata.setDataSource(context,android.net.Uri.parse(track.documentUri))
                listOf("作曲" to android.media.MediaMetadataRetriever.METADATA_KEY_COMPOSER,
                    "作者" to android.media.MediaMetadataRetriever.METADATA_KEY_AUTHOR,
                    "专辑艺人" to android.media.MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).mapNotNull {(label,key)->
                    metadata.extractMetadata(key)?.takeIf(String::isNotBlank)?.let {label to it}
                }
            } catch(_:RuntimeException){emptyList()} finally {metadata.release()}
        }
    }
    FullFrostedDialog("制作人员",back) {
        Text(song.title,Modifier.padding(vertical=8.dp),color=LocalGlassPalette.current.text,fontSize=18.sp,fontWeight=FontWeight.Bold)
        val credits=listOf("艺人" to song.artist).filter {it.second.isNotBlank()}+details
        if(credits.isEmpty()) Text("暂无署名信息",color=LocalGlassPalette.current.secondary)
        credits.forEach {(role,name)->
            Text(role,Modifier.padding(top=8.dp),color=LocalGlassPalette.current.secondary,fontSize=13.sp)
            Text(name,Modifier.padding(bottom=6.dp),color=LocalGlassPalette.current.text,fontSize=16.sp)
        }
    }
}
