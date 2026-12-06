package com.qingyin.a306player

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import android.content.Context
import android.content.Intent
import androidx.compose.material.pullrefresh.*
import com.qingyin.qqmusic.QqPlaylist
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.qingyin.a306player.collection.*
import com.qingyin.a306player.data.LocalTrackEntity
import com.qingyin.a306player.qq.*
import com.qingyin.a306player.ui.glass.*
import kotlinx.coroutines.*

private data class PlaylistPreview(val route:String,val name:String,val first:CollectionSong?)
private val categories=listOf(
    "播放列表" to R.drawable.ic_glass_queue, "艺人" to R.drawable.ic_browse_artist,
    "专辑" to R.drawable.ic_browse_album, "歌曲" to R.drawable.ic_browse_song,
    "已下载" to R.drawable.ic_browse_download,
)
internal fun CollectionSong.albumKey() = local?.let(HomePins::albumKey) ?: "album:qq:$account:"+
    (online?.albumMid?.takeIf {it.isNotBlank()} ?: "$album|$artist")
@OptIn(ExperimentalMaterialApi::class)
@Composable internal fun CollectionHome(
    localPlay:(LocalTrackEntity,List<LocalTrackEntity>)->Unit,localNext:(LocalTrackEntity)->Unit,onOverlayChanged:(Boolean)->Unit) {
    val c=LocalContext.current
    val repo=remember {MusicCollection(c)}
    val all by LocalRootSongs.current
    val playlists by remember {repo.dao.observePlaylists()}.collectAsState(emptyList())
    val memberships by remember {repo.dao.observeEntries()}.collectAsState(emptyList())
    val owner by remember {QqCredentialVault(c).observeAccount()}.collectAsState(initial=null)
    var path by rememberSaveable {mutableStateOf(arrayListOf<String>())}
    val route=path.lastOrNull() ?: "资料库"
    val downloaded="已下载" in path
    fun enter(id:String){ path=ArrayList(path+id) }
    fun back(){path=ArrayList(path.dropLast(1))}
    val localManager=route=="本地管理"
    var sheet by rememberSaveable {mutableStateOf("")}
    var menu by remember {mutableStateOf<CollectionSong?>(null)}
    var albumMenu by remember {mutableStateOf<CollectionSong?>(null)}
    var songFilter by rememberSaveable {mutableIntStateOf(0)}
    val entriesByList = remember(memberships) { memberships.groupBy { it.playlist } }
    val likedKeys = remember(entriesByList) { entriesByList[LIKED_PLAYLIST_ID].orEmpty().mapTo(hashSetOf()) { it.song } }
    var source by rememberSaveable {mutableIntStateOf(0)}
    var artistSort by rememberSaveable { mutableIntStateOf(0) }
    var sort by rememberSaveable {mutableIntStateOf(0)}
    var songSort by rememberSaveable {mutableIntStateOf(1)}
    var name by remember {mutableStateOf("")}
    var error by remember {mutableStateOf("")}
    var creating by remember {mutableStateOf(false)}
    val ordering = remember(c) { PlaylistOrdering(c) }
    var managed by remember { mutableStateOf<PlaylistPreview?>(null) }
    var managedOrder by remember { mutableStateOf(emptyList<String>()) }
    var playlistSort by rememberSaveable {mutableIntStateOf(0)}
    var coverTarget by rememberSaveable {mutableStateOf("")}
    var pickerTarget by rememberSaveable {mutableStateOf("")}
    fun newPlaylist() { name=""; error=""; sheet="新建播放列表" }
    fun editCover(target:String) { coverTarget=target; error=""; sheet="播放列表封面" }
    val player=rememberCollectionPlayer()
    val scope=rememberCoroutineScope()
    val pickCover=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        val target=pickerTarget
        pickerTarget=""
        if(uri!=null && target.isNotEmpty()) scope.launch {
            try {
                repo.dao.setCover(PlaylistCover(target,importPlaylistCover(c,uri)))
                if(coverTarget==target && sheet=="播放列表封面") sheet=""
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { error="无法读取这张图片，请重新选择" }
        }
    }
    val overlay=sheet.isNotEmpty() || menu!=null || albumMenu!=null
    LaunchedEffect(overlay,localManager){if(!localManager) onOverlayChanged(overlay)}
    DisposableEffect(Unit){onDispose {onOverlayChanged(false)}}
    LaunchedEffect(owner){if(menu?.online!=null && menu?.account!=owner) menu=null}
    val active=LocalBrowserPageActive.current
    BackHandler(active && path.isNotEmpty() && !overlay){back()}
    if (localManager) {
        val localTracks by remember(c) {
            com.qingyin.a306player.data.MusicLibraryDatabase.get(c).localTrackDao().observeAll()
        }.collectAsState(emptyList())
        LibraryHome(localTracks, localPlay, localNext, onOverlayChanged, ::back)
        return
    }

    val store=remember(c) {QqLibraryStore(QqLibraryDatabase.get(c).snapshots(),QqRuntime.client(c))}
    val linked by remember(repo, owner) { repo.dao.observeLinks(owner ?: 0L) }.collectAsState(emptyList())
    val syncIssue by QqPlaylistSync.issue.collectAsState()
    val cloudRoute=route.startsWith("qq-list:")
    val cloudVisible=!downloaded && source!=1 && (route=="播放列表" || cloudRoute)
    var cloudLists by remember(owner) {mutableStateOf(emptyList<QqPlaylist>())}
    var cloudCovers by remember(owner) {mutableStateOf(emptyMap<Long,CollectionSong>())}
    var loadedPlaylist by remember(owner) { mutableStateOf<Pair<String, List<CollectionSong>>?>(null) }
    var cloudError by remember(owner,route) {mutableStateOf("")}
    var loading by remember(owner,route) {mutableStateOf(false)}
    var refresh by remember(owner,route) {mutableIntStateOf(0)}
    val mirrorId = route.removePrefix("list:").toLongOrNull()
    LaunchedEffect(owner, route, refresh) {
        val account = owner ?: return@LaunchedEffect
        if (downloaded || (route != "播放列表" && mirrorId == null)) return@LaunchedEffect
        try { QqPlaylistSync(c).sync(account, mirrorId) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { QqPlaylistSync.issue.value = PlaylistSyncIssue(account,mirrorId,e.message ?: "歌单同步未完成") }
    }
    LaunchedEffect(owner,cloudRoute,route) {
        val account = owner ?: return@LaunchedEffect
        if (!cloudRoute) return@LaunchedEffect
        val tid = route.substringAfterLast(':').toLongOrNull() ?: return@LaunchedEffect
        QqLibraryDatabase.get(c).snapshots().observeSnapshot(account, "songs:CREATED:$tid").collect { snapshot ->
            if (snapshot != null) {
                val songs = withContext(Dispatchers.Default) {
                    val array = org.json.JSONArray(snapshot.payload)
                    List(array.length()) { CollectionSong.online(QqLibraryStore.songFromJson(array.getJSONObject(it)), account) }.distinctBy { it.key }
                }
                loadedPlaylist = route to songs
            }
        }
    }
    LaunchedEffect(owner,cloudVisible,route,refresh) {
        if(!cloudVisible) return@LaunchedEffect
        val credential=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { QqCredentialVault(c).load() }?.takeIf {it.musicId==owner} ?: return@LaunchedEffect
        loading=true
        cloudError=""
        try {
            val cached=store.createdPlaylists(credential.musicId)
            if(cached!=null) cloudLists=cached
            val lists=store.syncCreatedPlaylists(credential)
            cloudLists=lists
            if(cloudRoute) {
                val list=cloudLists.find {route=="qq-list:$owner:${it.id}"} ?: return@LaunchedEffect
                store.syncSongs(credential,list)
            } else {
                val missing=mutableListOf<QqPlaylist>()
                val cachedCovers=withContext(Dispatchers.IO) {
                    buildMap {
                        for(list in lists) {
                            val saved=store.songs(credential.musicId,list)
                            if (saved == null || refresh > 0 || saved.first.size != list.songCount ||
                                System.currentTimeMillis() - saved.second > 60_000L) missing.add(list)
                            saved?.first?.firstOrNull()?.let {put(list.id,CollectionSong.online(it,credential.musicId))}
                        }
                    }
                }
                cloudCovers=cachedCovers
                for(list in missing) {
                    val first=withContext(Dispatchers.IO) {store.syncSongs(credential,list).firstOrNull()}
                    cloudCovers = if(first!=null) cloudCovers+(list.id to CollectionSong.online(first,credential.musicId)) else cloudCovers-list.id
                }
            }
        } catch(e:CancellationException){throw e}
        catch(e:Exception){cloudError="QQ 音乐同步未完成，点此重试"}
        finally {loading=false}
    }
    LaunchedEffect(owner,route) {
        if(cloudRoute && owner!=null && !route.startsWith("qq-list:$owner:")) back()
    }
    val listId=route.removePrefix("list:").toLongOrNull()
    val p=LocalGlassPalette.current
    val holder=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    DialogHost(overlay,content={
        LibraryNavigation(path) { pagePath, coverMotion ->
            val route = pagePath.lastOrNull() ?: "资料库"
            val downloaded = "已下载" in pagePath
            val root = route == "资料库" || route == "已下载"
            val cloudRoute = route.startsWith("qq-list:")
            val cloudVisible = !downloaded && source != 1 && (route == "播放列表" || cloudRoute)
            val listId = route.removePrefix("list:").toLongOrNull()
            val rows = remember(all, source, downloaded) {
                when {
                    downloaded || source == 1 -> all.filter { it.local != null }
                    source == 2 -> all.filter { it.online != null }
                    else -> all
                }
            }
            val showAlbumGrid = root || route == "专辑"
            val needAlbums = showAlbumGrid || route.startsWith("album:")
            val albums = remember(rows, needAlbums) {
                if (needAlbums) rows.filter { it.album.isNotBlank() }.groupBy { it.albumKey() } else emptyMap()
            }
            val previews=remember(route,rows,all,playlists,memberships,cloudLists,cloudCovers,owner,source,downloaded,playlistSort,ordering.order,ordering.hidden,linked) {
                if(route!="播放列表") emptyList() else {
                    val index=all.associateBy {it.key}
                    val visibleKeys=rows.mapTo(hashSetOf()) {it.key}
                    val regular=buildList {
                        val mirrored = linked.filter { it.playlist > 0 && it.tid > 0 }.associateBy { it.tid }
                        if(cloudVisible && owner!=null) cloudLists.filterNot { it.id in mirrored }.forEach {
                            add(PlaylistPreview("qq-list:$owner:${it.id}",it.title,cloudCovers[it.id]))
                        }
                        playlists.filter { it.id!=LIKED_PLAYLIST_ID && (source!=2 || downloaded || linked.any { link -> link.playlist == it.id }) }.forEach { list ->
                            val songs=entriesByList[list.id].orEmpty()
                            if(!downloaded || songs.any {it.song in visibleKeys}) {
                                val first=songs.firstNotNullOfOrNull { index[it.song] }
                                add(PlaylistPreview("list:${list.id}",list.name,first))
                            }
                        }
                    }
                    val visible=(listOf(PlaylistPreview("list:$LIKED_PLAYLIST_ID","我喜欢",null))+regular).filterNot { it.route in ordering.hidden }
                    val ranks=ordering.order.withIndex().associate { it.value to it.index }
                    when(playlistSort) {
                        1 -> visible.sortedBy {it.name.lowercase()}
                        2 -> visible.sortedByDescending {it.name.lowercase()}
                        else -> visible.sortedBy { ranks[it.route] ?: Int.MAX_VALUE }
                    }
                }
            }
            val filtered=remember(route,rows,memberships,loadedPlaylist,albums){
                when {
                    route.startsWith("album:") && route!="专辑" -> albums[route.removePrefix("album:")].orEmpty()
                    route.startsWith("artist:")->rows.filter {it.artist==route.removePrefix("artist:")}
                    cloudRoute->loadedPlaylist?.takeIf { it.first == route }?.second.orEmpty()
                    listId!=null -> {
                        val index=rows.associateBy {it.key}
                        entriesByList[listId].orEmpty().mapNotNull {index[it.song]}
                    }
                    else->rows
                }
            }
            val heading=when {
                cloudRoute->cloudLists.find {route=="qq-list:$owner:${it.id}"}?.title ?: "播放列表"
                listId==LIKED_PLAYLIST_ID->"我喜欢"
                listId!=null->playlists.find {it.id==listId}?.name ?: "播放列表"
                route.startsWith("album:")->filtered.firstOrNull()?.album ?: "专辑"
                route.startsWith("artist:")->route.substringAfter(':').ifBlank {"未知艺人"}
                else->route
            }
            val backAction:(()->Unit)?=if(pagePath.isEmpty()) null else ({back()})
            holder.SaveableStateProvider(pagePath.joinToString("/")) {
                var query by rememberSaveable {mutableStateOf("")}
                val listState=rememberLazyListState()
                val sort=if(route=="歌曲") songSort else sort
                if(route.startsWith("album:") && filtered.isNotEmpty()) {
                    val first=filtered.first()
                    CollectionDetail(first.albumHit(),filtered,first.online?.albumMid?.isNotBlank()==true && !downloaded,owner,
                        {back()},player,{android.widget.Toast.makeText(c,"请在设置中登录 QQ 音乐",0).show()}, coverMotion(first.albumKey()))
                    return@SaveableStateProvider
                }
                if(route.startsWith("artist:")) {
                    CollectionDetail(com.qingyin.qqmusic.CatalogHit(com.qingyin.qqmusic.CatalogType.ARTIST,heading,heading),filtered,false,owner,
                        {back()},player,{android.widget.Toast.makeText(c,"请在设置中登录 QQ 音乐",0).show()})
                    return@SaveableStateProvider
                }
                val isSongs = !root && route !in listOf("播放列表", "艺人", "专辑")
                val matchingTracks = remember(filtered, query, songFilter, likedKeys, route) {
                    if (!isSongs && route != "专辑") return@remember emptyList<CollectionSong>()
                    val visible = when {
                        route != "歌曲" -> filtered
                        songFilter == 1 -> filtered.filter { it.key in likedKeys }
                        songFilter == 2 -> filtered.filter { it.local != null }
                        else -> filtered
                    }
                    if (query.isBlank()) visible else visible.filter {
                        it.title.contains(query, true) || it.artist.contains(query, true) || it.album.contains(query, true)
                    }
                }
                val groups = remember(matchingTracks, isSongs, sort) {
                    if (isSongs && sort in 1..2) SongNameIndex.sections(matchingTracks, byArtist = sort == 2)
                    else emptyMap()
                }
                val tracks = remember(matchingTracks, groups, sort) {
                    when {
                        groups.isNotEmpty() -> groups.values.flatten()
                        sort == 3 -> matchingTracks.sortedByDescending { it.addedAt }
                        sort == 1 -> matchingTracks.sortedBy { it.title.lowercase() }
                        sort == 2 -> matchingTracks.sortedBy { it.artist.lowercase() }
                        else -> matchingTracks
                    }
                }
                val grid=remember(albums,root,sort){
                    val entries=albums.values.map {group->group.maxBy {it.addedAt}}
                    when {root && sort==0->entries.sortedByDescending {it.addedAt}
                        sort==2->entries.sortedBy {it.artist};else->entries.sortedBy {it.album}}
                }
                val gridRows = remember(grid) { grid.chunked(2) }
                val artists = remember(rows, route, artistSort) {
                    if (route != "艺人") emptyList() else {
                        val names = compareBy<Map.Entry<String, List<CollectionSong>>, String>(String.CASE_INSENSITIVE_ORDER) { it.key }.thenBy { it.key }
                        val order = when (artistSort) {
                            1 -> names.reversed()
                            2 -> compareByDescending<Map.Entry<String, List<CollectionSong>>> { it.value.size }.then(names)
                            else -> names
                        }
                        rows.groupBy { it.artist }.entries.sortedWith(order)
                    }
                }
                val actions:@Composable ()->Unit={
                    Row(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                        LiquidGlassSurface(shape=CircleShape,surfaceColor=p.glassTint.copy(alpha=.62f)) {
                            Row {
                                if(route=="资料库" || route=="播放列表") ToolIcon(R.drawable.ic_glass_add,"新建播放列表",::newPlaylist)
                                if(route=="歌曲") {
                                    ToolIcon(R.drawable.ic_browse_sort,"歌曲排序"){sheet="歌曲排序"}
                                    ToolIcon(R.drawable.ic_glass_more,"歌曲筛选"){sheet="歌曲筛选"}
                                } else if(route!="资料库") ToolIcon(R.drawable.ic_browse_sort,"排序与筛选"){sheet="排序与筛选"}
                                if(route!="播放列表" && route!="歌曲") ToolIcon(R.drawable.ic_glass_more,"更多选项"){sheet="资料库选项"}
                            }
                        }
                        if(route=="播放列表") GlassIconButton(R.drawable.ic_glass_more,"更多选项",{sheet="资料库选项"},surfaceSize=44.dp)
                    }
                }
                val hasSearch=isSongs
                FrostedPage(title=heading,hideCompactHeader=pagePath.isEmpty(),restingFrostOverlap=20.dp,onBack=backAction,onTop={scope.launch {listState.animateScrollToItem(0)}},compactActions=actions,header={
                    if(pagePath.isEmpty()) RootHeading("资料库","",action=actions)
                    else {
                        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically) {
                            GlassIconButton(R.drawable.ic_glass_back,"返回上一级",{back()},surfaceSize=44.dp)
                            Spacer(Modifier.weight(1f));actions()
                        }
                        Text(heading,color=p.text,fontSize=33.sp,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis,
                            modifier=Modifier.padding(start=20.dp,end=20.dp,top=if(route=="播放列表") 12.dp else 6.dp,bottom=9.dp))
                    }
                }) {inset->
                    ObserveDockTop(listState)
                    val pull=rememberPullRefreshState(loading,{refresh++})
                    Box(Modifier.fillMaxSize().then(if(cloudVisible && owner!=null) Modifier.pullRefresh(pull) else Modifier)) {
                    val sideInset=if(route=="播放列表") 0.dp else 20.dp
                    val drag=remember { PlaylistDrag() }
                    val keys=remember(previews) { previews.map { it.route } }
                    fun manage(key:String) {
                        managed=previews.firstOrNull { it.route==key } ?: return
                        managedOrder=keys
                        sheet="管理播放列表"
                    }
                    val gestures=if(route=="播放列表") playlistGestures(listState,drag,keys,::manage) { from,to ->
                        ordering.move(keys,from,to)
                        playlistSort=0
                    } else Modifier
                    LazyColumn(state=listState,modifier=Modifier.fillMaxSize().then(gestures),contentPadding=PaddingValues(start=sideInset,end=sideInset,top=inset+8.dp,bottom=154.dp)){
                        if(cloudRoute && cloudError.isNotEmpty()) item {ActionText(cloudError){refresh++}}
                        if ((route=="播放列表" || listId!=null) && owner!=null && syncIssue?.owner==owner)
                            item { ActionText("${syncIssue?.message ?: "QQ 音乐待同步"} · 重试"){refresh++} }
                        if(hasSearch) item {SearchField(query,{query=it},"搜索歌曲")}
                        if(isSongs || route=="专辑") item {
                            PlayButtons(tracks.isNotEmpty(),{player(tracks.first(),tracks,false)},{
                                val shuffled=tracks.shuffled();player(shuffled.first(),shuffled,false)
                            })
                        }
                        if(root) {
                            items(categories.filterNot {downloaded && it.first=="已下载"}) {(label,icon)->BrowseRow(label,icon){enter(label)}}
                            item { SectionHeading(if(sort!=0) "专辑" else if(downloaded) "最近下载" else "最近添加") }
                        }
                        when {
                            root || route=="专辑" -> {
                                items(gridRows,key={it.first().key}) {pair->
                                    Row(Modifier.fillMaxWidth().padding(bottom=18.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                                        pair.forEach {s-> AlbumTile(s,Modifier.weight(1f),coverMotion(s.albumKey()),{albumMenu=s}){enter("album:"+s.albumKey())} }
                                        if(pair.size==1) Spacer(Modifier.weight(1f))
                                    }
                                }
                                if(grid.isEmpty()) item { LibraryEmpty("还没有专辑") }
                            }
                            route=="艺人" -> {
                                items(artists,key={it.key}) {(name,songs)->
                                    BrowseRow(name.ifBlank {"未知艺人"},art=songs.first(),circle=true){enter("artist:"+name)}
                                }
                                if(artists.isEmpty()) item {LibraryEmpty("还没有艺人")}
                            }
                            route=="播放列表" -> {
                                itemsIndexed(previews,key={_,list->list.route}) { index,list ->
                                    Box(Modifier.fillMaxWidth().graphicsLayer { alpha=if(drag.moving && drag.key==list.route) .25f else 1f }) {
                                        PlaylistRow(list.route,list.name,list.first,repo.dao,{manage(list.route)},divider=index<previews.lastIndex) { enter(list.route) }
                                        if(drag.moving && drag.target==list.route) Divider(Modifier.align(
                                            if(index<keys.indexOf(drag.key)) Alignment.TopCenter else Alignment.BottomCenter),color=p.accent,thickness=2.dp)
                                    }
                                }
                                if(cloudVisible && cloudError.isNotEmpty()) item {
                                    ActionText(cloudError,Modifier.padding(horizontal=20.dp)){refresh++}
                                }
                                item(key="kugou-account-playlists") { BrowseRow("酷狗音乐歌单", R.drawable.ic_home_library) { sheet="酷狗音乐歌单" } }
                            }
                            else ->{
                                fun LazyListScope.songs(group:List<CollectionSong>) {
                                    items(group,key={it.key}) {song->CollectionSongRow(song,{player(song,tracks,false)},{menu=song},{player(song,listOf(song),true)})}
                                }
                                if(groups.isEmpty()) songs(tracks) else groups.forEach {(letter,items)->
                                    item(key="index:$letter") {Text(letter,Modifier.padding(vertical=8.dp),color=p.text,fontSize=18.sp,fontWeight=FontWeight.Bold)}
                                    songs(items)
                                }
                                if(tracks.isEmpty()) item {LibraryEmpty(if(query.isBlank()) "这里还没有歌曲" else "没有找到匹配的歌曲")}
                            }
                        }
                    }
                    if(drag.moving) previews.find { it.route==drag.key }?.let { lifted ->
                        Box(Modifier.offset { IntOffset(0,(drag.y-drag.grab).toInt()) }.fillMaxWidth().padding(horizontal=12.dp)
                            .clip(RoundedCornerShape(14.dp)).background(p.glassTint.copy(alpha=.95f))) {
                            PlaylistRow(lifted.route,lifted.name,lifted.first,repo.dao,{},false) {}
                        }
                    }
                    if(cloudVisible && owner!=null) PullRefreshIndicator(loading,pull,Modifier.align(Alignment.TopCenter).padding(top=inset),backgroundColor=p.glassTint,contentColor=p.accent)
                    if(groups.size > 1) Column(Modifier.align(Alignment.CenterEnd).width(19.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        var offset=2 + (if(cloudRoute && cloudError.isNotEmpty()) 1 else 0) + (if(listId!=null && owner!=null && syncIssue?.owner==owner) 1 else 0)
                        groups.forEach {(letter,songs)->
                            val index=offset
                            offset+=songs.size+1
                            Text(letter,color=p.accent,fontSize=10.sp,maxLines=1,modifier=Modifier.clickable {scope.launch {listState.scrollToItem(index)}})
                        }
                    }
                    }
                }
            }
        }
    }) {
        menu?.let {s->
            MediaSongMenu(s,{menu=null},{player(s,listOf(s),true)},listId,
                cloudPlaylist=cloudLists.singleOrNull { cloudRoute && route=="qq-list:$owner:${it.id}" },
                album={menu=null;enter("album:"+s.albumKey())},artist={menu=null;enter("artist:"+s.artist)})
        }
        albumMenu?.let {s->
            val songs=remember(all,s,source,downloaded){all.filter {it.albumKey()==s.albumKey() && (!downloaded || it.local!=null)}}
            MediaAlbumMenu(s.albumHit(),songs,{albumMenu=null},player,{albumMenu=null;enter("album:"+s.albumKey())})
        }
        when(sheet) {
            "酷狗音乐歌单" -> KugouAccountSheet { sheet="" }
            "歌曲排序","歌曲筛选" -> BrowserPopover({sheet=""}) {
                val sorting=sheet=="歌曲排序"
                val choices=if(sorting) listOf(1 to "名称",3 to "添加日期",2 to "艺人") else listOf(0 to "所有歌曲",1 to "喜爱",2 to "下载")
                choices.forEach { (value,label)->
                    val selected=if(sorting) songSort==value else songFilter==value
                    Row(Modifier.fillMaxWidth().mediaPress {if(sorting) songSort=value else songFilter=value;sheet=""}
                        .height(44.dp).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.size(18.dp)) { if(selected) Icon(painterResource(R.drawable.ic_glass_check),"已选择",Modifier.fillMaxSize(),tint=p.text) }
                        if(!sorting) {
                            Icon(painterResource(listOf(R.drawable.ic_browse_song,R.drawable.ic_player_star,R.drawable.ic_browse_download)[value]),null,Modifier.padding(start=8.dp).size(17.dp),tint=p.text)
                        }
                        Text(label,Modifier.weight(1f).padding(start=9.dp),color=p.text,fontSize=16.sp)
                    }
                }
            }
            "管理播放列表" -> managed?.let { list ->
                val key=list.route
                val local=key.startsWith("list:") && key!="list:$LIKED_PLAYLIST_ID"
                BrowserPopover({sheet=""}, preview={
                    MediaPreview(list.name,"播放列表",{PlaylistArtwork(key,list.first,repo.dao,Modifier.size(64.dp))}) {
                        sheet="";enter(key)
                    }
                }) {
                    MediaAction("打开播放列表",R.drawable.ic_glass_queue){sheet="";enter(key)}
                    if(key!="list:$LIKED_PLAYLIST_ID") MediaAction("更换封面",R.drawable.ic_glass_album){editCover(key)}
                    val index=managedOrder.indexOf(key)
                    for ((offset,label) in listOf(-1 to "上移",1 to "下移")) {
                        managedOrder.getOrNull(index+offset)?.let { target ->
                            MediaAction(label,R.drawable.ic_browse_sort){ordering.move(managedOrder,key,target);playlistSort=0;sheet=""}
                        }
                    }
                    MediaDivider()
                    MediaAction(if(local) "删除播放列表" else "从本机列表隐藏",R.drawable.ic_trash_menu,destructive=true) {
                        error="";sheet="确认移除播放列表"
                    }
                }
            }
            "确认移除播放列表" -> managed?.let { list ->
                val localId=list.route.removePrefix("list:").toLongOrNull()?.takeIf { it>0 }
                FullFrostedDialog(if(localId!=null) "删除播放列表" else "隐藏播放列表",{sheet=""},centered=true) {
                    Text(if(localId!=null && linked.any { it.playlist==localId && it.tid>0 }) "删除「${list.name}」及 QQ 音乐中对应的歌单？歌曲将保留。" else if(localId!=null) "删除「${list.name}」？歌曲会保留在资料库中。" else "隐藏「${list.name}」？可从播放列表的更多选项恢复显示。",color=p.text)
                    if(error.isNotEmpty()) LibraryEmpty(error)
                    DialogAction("确认",Modifier.fillMaxWidth()){
                        scope.launch {
                            try {
                                if(localId!=null) { QqPlaylistSync(c).deleteLocalPlaylist(localId,owner); ordering.forget(list.route);refresh++ }
                                else ordering.hide(list.route)
                                sheet=""
                            } catch(e:CancellationException){throw e}
                            catch(e:Exception){error="操作未完成，请重试"}
                        }
                    }
                    DialogAction("取消",Modifier.fillMaxWidth()){sheet=""}
                }
            }
            "资料库选项"->FullFrostedDialog(sheet,{sheet=""}) {
                if(cloudRoute || (listId!=null && listId!=LIKED_PLAYLIST_ID)) {
                    ActionText("更换封面"){editCover(route)}
                }
                if(route=="播放列表") {
                    val hidden=ordering.hidden.filter { it=="list:$LIKED_PLAYLIST_ID" || (owner!=null && it.startsWith("qq-list:$owner:")) }.toSet()
                    if(hidden.isNotEmpty()) ActionText("恢复隐藏的播放列表"){ordering.restore(hidden);sheet=""}
                }
                ActionText("导入音乐"){sheet="导入"}
                ActionText("新建播放列表"){name="";error="";sheet="新建播放列表"}
                ActionText("排序与筛选"){sheet="排序与筛选"}
                ActionText("本地管理"){sheet="";enter("本地管理")}
                ActionText("智能定时"){sheet="定时"}
            }
            "排序与筛选"->FullFrostedDialog(sheet,{sheet=""}) {
                if(route=="播放列表") {
                    listOf("手动顺序","名称升序","名称降序").forEachIndexed {index,label ->
                        ActionText((if(playlistSort==index)"✓  " else "")+label){playlistSort=index;sheet=""}
                    }
                } else if(route=="艺人") {
                    listOf("名称升序","名称降序","歌曲数量").forEachIndexed {index,label ->
                        ActionText((if(artistSort==index)"✓  " else "")+label){artistSort=index;sheet=""}
                    }
                } else listOf("资料库顺序","按名称","按艺人").forEachIndexed {i,label->ActionText((if(sort==i)"✓  " else "")+label){sort=i;sheet=""}}
                if(!downloaded) listOf("全部来源","本地","QQ 音乐").forEachIndexed {i,label->ActionText((if(source==i)"✓  " else "")+label){source=i;sheet=""}}
            }
            "播放列表封面"->FullFrostedDialog(sheet,{sheet=""}) {
                DialogAction("选择图片",Modifier.fillMaxWidth()) {
                    pickerTarget=coverTarget
                    pickCover.launch("image/*")
                }
                DialogAction("使用第一首歌的封面",Modifier.fillMaxWidth()) {
                    val target=coverTarget
                    scope.launch { repo.dao.clearCover(target);sheet="" }
                }
                if(error.isNotEmpty()) LibraryEmpty(error)
            }
            "新建播放列表"->FullFrostedDialog(sheet,{sheet=""},centered=true) {
                fun create() {
                    if(name.isNotBlank() && !creating) {
                        creating=true
                        scope.launch {
                            try {
                                val id=repo.createPlaylist(name)
                                sheet="";name="";error="";path=arrayListOf("播放列表","list:"+id)
                            } catch(e:CancellationException){throw e}
                            catch(e:Exception){error=e.message ?: "创建失败，请重试"}
                            finally {creating=false}
                        }
                    }
                }
                if (WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) == 0)
                    Text(if(owner!=null) "自动同步到 QQ 音乐，本地歌曲仅保存在本机" else "保存至本机资料库",color=p.secondary,fontSize=14.sp)
                DialogInput(name,{name=it.take(60)},"播放列表名称",onDone=::create)
                if(error.isNotBlank()) LibraryEmpty(error)
                DialogAction(if(creating)"正在创建…" else "创建",Modifier.fillMaxWidth(),selected=true,enabled=name.isNotBlank() && !creating){create()}
            }
            "导入"->ImportMusicSheet {sheet=""}
            "定时"->com.qingyin.a306player.automation.AutomationSheet {sheet=""}
        }
    }
}

internal fun pageSlide(forward: Boolean, duration: Int): ContentTransform =
    (slideInHorizontally(tween(duration)) { if (forward) it else -it / 3 } + fadeIn(tween(duration))) togetherWith
        (slideOutHorizontally(tween(duration)) { if (forward) -it / 3 else it } + fadeOut(tween(duration)))

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable private fun LibraryNavigation(
    path: List<String>,
    content: @Composable (List<String>, @Composable (String) -> Modifier) -> Unit,
) {
    val motion = com.qingyin.a306player.ui.PodMotion.enabled(androidx.compose.ui.platform.LocalView.current)
    SharedTransitionLayout {
        AnimatedContent(path, transitionSpec = {
            val forward = targetState.size >= initialState.size
            val album = (if (forward) targetState else initialState).lastOrNull()?.startsWith("album:") == true
            val duration = if (motion) 340 else 0
            if (album) fadeIn(tween(duration)) togetherWith fadeOut(tween(duration))
            else pageSlide(forward, duration)
        }, label = "资料库导航") { visiblePath ->
            val parent = if (visiblePath.lastOrNull()?.startsWith("album:") == true) visiblePath.dropLast(1) else visiblePath
            val active = LocalBrowserPageActive.current && visiblePath == path
            CompositionLocalProvider(LocalBrowserPageActive provides active) {
                content(visiblePath) { album ->
                    if (motion) Modifier.sharedElement(rememberSharedContentState(parent to album),
                        animatedVisibilityScope = this@AnimatedContent,
                        boundsTransform = { _, _ -> tween(340) }) else Modifier
                }
            }
        }
    }
}

internal val LocalBrowserPageActive=compositionLocalOf {true}

@Composable internal fun SectionHeading(label:String) {
    Text(label,Modifier.padding(top=22.dp,bottom=12.dp),color=LocalGlassPalette.current.text,
        fontSize=22.sp,fontWeight=FontWeight.Bold)
}

@Composable private fun LibraryEmpty(message:String) {
    Text(message,Modifier.padding(vertical=16.dp),color=LocalGlassPalette.current.secondary,fontSize=15.sp)
}

@Composable internal fun ToolIcon(icon:Int,label:String,click:()->Unit) {
    Box(Modifier.size(46.dp).mediaPress(shape=CircleShape,anchor=true,click=click),contentAlignment=Alignment.Center) {Icon(painterResource(icon),label,Modifier.size(23.dp),tint=LocalGlassPalette.current.text)}
}

@Composable internal fun BrowseRow(label:String,icon:Int?=null,detail:String?=null,art:CollectionSong?=null,circle:Boolean=false,click:()->Unit) {
    val p=LocalGlassPalette.current
    Column(Modifier.fillMaxWidth().mediaPress(anchor=true,click=click)) {
        Row(Modifier.fillMaxWidth().heightIn(min=if(art!=null) 57.dp else 52.dp).padding(vertical=3.dp),
            verticalAlignment=Alignment.CenterVertically) {
            if(art!=null) {
                SongArt(art,Modifier.size(48.dp).clip(if(circle) CircleShape else RoundedCornerShape(5.dp)))
                Spacer(Modifier.width(12.dp))
            } else if(icon!=null) {
                Icon(painterResource(icon),null,Modifier.size(24.dp),tint=p.text)
                Spacer(Modifier.width(17.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(label,color=p.text,fontSize=18.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                if(detail!=null) Text(detail,color=p.secondary,fontSize=13.sp)
            }
            Icon(painterResource(R.drawable.ic_glass_forward),null,Modifier.size(16.dp),tint=p.secondary.copy(alpha=.55f))
        }
        Divider(Modifier.padding(start=if(art!=null) 60.dp else if(icon!=null) 41.dp else 0.dp),color=p.secondary.copy(alpha=.29f),thickness=Dp.Hairline)
    }
}

@Composable internal fun AlbumTile(song:CollectionSong,modifier:Modifier,coverMotion:Modifier,hold:()->Unit,click:()->Unit) {
    val p=LocalGlassPalette.current
    Column(modifier.mediaPress(hold=hold,anchor=true,click=click)){
        SongArt(song,Modifier.fillMaxWidth().aspectRatio(1f).then(coverMotion).clip(RoundedCornerShape(8.dp)),420)
        Text(song.album,Modifier.padding(top=6.dp),color=p.text,fontSize=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Medium)
        Text(song.artist,color=p.secondary,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

@Composable internal fun SongArt(song:CollectionSong,modifier:Modifier,edge:Int=128) {
    val c=LocalContext.current
    if(song.local!=null) LocalCover(song.local,modifier,edge,0.dp)
    else {
        val url=com.qingyin.qqmusic.QqArtwork.url(song.online?.albumMid.orEmpty()).orEmpty()
        val art=catalogBitmap(url,edge)?.asImageBitmap()
        Image(art?.let { BitmapPainter(it) } ?: painterResource(R.drawable.album_placeholder),null,modifier,contentScale=ContentScale.Crop)
    }
}

@Composable private fun PlayButtons(enabled:Boolean,play:()->Unit,shuffle:()->Unit) {
    val p=LocalGlassPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical=16.dp),horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        listOf(Triple("播放",R.drawable.ic_glass_play,play),Triple("随机播放",R.drawable.ic_browse_shuffle,shuffle)).forEach {(label,icon,click)->
            Row(Modifier.weight(1f).height(48.dp).clip(CircleShape).background(p.glassTint.copy(alpha=.72f)).clickable(enabled=enabled,onClick=click),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center){
                Icon(painterResource(icon),null,Modifier.size(18.dp),tint=p.text)
                Text(label,Modifier.padding(start=5.dp),fontWeight=FontWeight.SemiBold,fontSize=16.sp,color=p.text)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun CollectionSongRow(song:CollectionSong,play:()->Unit,options:()->Unit,next:(()->Unit)?=null,searchResult:Boolean=false) {
    val p=LocalGlassPalette.current
    val onNext by rememberUpdatedState(next)
    val gesture=if(next==null) Modifier else Modifier.pointerInput(song.key) {
        var dx=0f
        detectHorizontalDragGestures(onDragStart={dx=0f},onDragEnd={if(dx>64.dp.toPx()) onNext?.invoke()}) {change,x->
            dx+=x;change.consume()
        }
    }
    Column {
        Row(Modifier.fillMaxWidth().then(gesture).mediaPress(anchor=true,hold=options,click=play).heightIn(min=if(searchResult) 72.dp else 56.dp),
            verticalAlignment=Alignment.CenterVertically) {
            SongArt(song,Modifier.size(if(searchResult) 54.dp else 48.dp).clip(RoundedCornerShape(5.dp)))
            Column(Modifier.weight(1f).padding(start=12.dp,end=4.dp)) {
                Text(song.title,color=p.text,fontSize=17.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text((if(searchResult) listOf("歌曲",song.artist) else listOf(song.artist,if(song.local!=null)"本地" else "QQ 音乐")).filter(String::isNotBlank).joinToString(" · "),
                    color=p.secondary,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            ToolIcon(R.drawable.ic_glass_more,"歌曲选项：${song.title}",options)
        }
        Divider(Modifier.padding(start=if(searchResult) 66.dp else 60.dp),color=p.secondary.copy(alpha=.29f),thickness=Dp.Hairline)
    }
}
