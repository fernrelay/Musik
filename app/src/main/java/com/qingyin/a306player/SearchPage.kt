package com.qingyin.a306player

import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.qingyin.a306player.collection.*
import com.qingyin.a306player.qq.*
import com.qingyin.a306player.ui.glass.*
import kotlinx.coroutines.*
import com.qingyin.qqmusic.*
import com.kyant.backdrop.backdrops.*
import com.qingyin.a306player.ui.PodMotion
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

private enum class SearchSource(val label: String, val history: String) {
    QQ("QQ 音乐", "qq"), LIBRARY("资料库", "library"), KUGOU("酷狗音乐", "kugou")
}

private val genres=listOf(
    "古典音乐" to R.drawable.genre_classical, "国际流行" to R.drawable.genre_pop,
    "C-Pop" to R.drawable.genre_cpop, "国语流行" to R.drawable.genre_mandopop,
    "K-Pop" to R.drawable.genre_kpop, "粤语流行" to R.drawable.genre_canto,
    "嘻哈／说唱" to R.drawable.genre_hiphop, "R&B" to R.drawable.genre_rb,
    "睡觉" to R.drawable.genre_sleep, "创作与制作" to R.drawable.genre_studio,
    "假期" to R.drawable.genre_vacation, "运动" to R.drawable.genre_sport,
    "乡村音乐" to R.drawable.genre_country, "摇滚" to R.drawable.genre_rock,
    "通勤" to R.drawable.genre_commute, "户外" to R.drawable.genre_outdoor,
)

@Composable internal fun SearchPage(request:Int,libraryScope:Boolean,settings:()->Unit,onOverlay:(Boolean)->Unit) {
    val c=LocalContext.current
    val owner by remember(c){QqCredentialVault(c).observeAccount()}.collectAsState(initial=null)
    key(owner) {SearchContent(owner,request,libraryScope,settings,onOverlay)}
}

@OptIn(ExperimentalFoundationApi::class,ExperimentalMaterialApi::class)
@Composable private fun SearchContent(owner:Long?,request:Int,libraryScope:Boolean,settings:()->Unit,onOverlay:(Boolean)->Unit) {
    val c=LocalContext.current
    val palette=LocalGlassPalette.current
    val keyboard=LocalSoftwareKeyboardController.current
    val cache=remember(c){QqBrowseCache(QqLibraryDatabase.get(c).snapshots(),QqRuntime.client(c))}
    val repo=remember(c){MusicCollection(c)}
    val library by LocalRootSongs.current
    val play=rememberCollectionPlayer()
    val prefs=remember(owner){c.getSharedPreferences("music-search-"+(owner ?: "guest"),0)}
    var editing by rememberSaveable {mutableStateOf(false)}
    var source by rememberSaveable { mutableStateOf(SearchSource.QQ) }
    val local = source == SearchSource.LIBRARY
    var typed by rememberSaveable {mutableStateOf("")}
    var focus by remember {mutableStateOf(false)}
    var submitted by rememberSaveable {mutableStateOf("")}
    var handled by rememberSaveable {mutableIntStateOf(0)}
    var albumMenu by remember {mutableStateOf<CatalogHit?>(null)}
    var menu by remember {mutableStateOf<CollectionSong?>(null)}
    var online by remember(submitted,local) {mutableStateOf(emptyList<CollectionSong>())}
    var page by remember(submitted,local) {mutableIntStateOf(1)}
    var revision by remember(submitted,local) {mutableIntStateOf(0)}
    var more by remember(submitted,local) {mutableStateOf(false)}
    var busy by remember {mutableStateOf(false)}
    var status by remember(submitted,local) {mutableStateOf("")}
    var filter by rememberSaveable {mutableStateOf("最佳结果")}
    var detail by remember {mutableStateOf<CatalogHit?>(null)}
    var catalog by remember(submitted,local) {mutableStateOf(emptyList<CatalogHit>())}
    var catalogPage by remember(submitted,local) {mutableIntStateOf(1)}
    var catalogMore by remember(submitted,local) {mutableStateOf(emptySet<CatalogType>())}
    var catalogBusy by remember(submitted,local) {mutableStateOf(false)}
    var catalogError by remember(submitted,local) {mutableStateOf(false)}
    val playlists by remember(repo){repo.dao.observePlaylists()}.collectAsState(emptyList())
    val cloudLists by produceState(emptyList<QqPlaylist>(),owner,local,editing) {
        if(owner!=null && local && editing) {
            val store=QqLibraryStore(QqLibraryDatabase.get(c).snapshots(),QqRuntime.client(c))
            value=store.createdPlaylists(owner).orEmpty()
        }
    }
    val groups=remember(library,local){
        if(!local) emptyMap() else buildMap<Pair<CatalogType,String>,List<CollectionSong>> {
            library.filter {it.album.isNotBlank()}.groupBy {it.albumKey()}.forEach {(id,rows)->put(CatalogType.ALBUM to id,rows)}
            library.filter {it.artist.isNotBlank()}.groupBy {it.artist}.forEach {(id,rows)->put(CatalogType.ARTIST to id,rows)}
        }
    }
    val catalogGroups = remember(groups) {
        groups.map { (key, songs) ->
            val (type, id) = key
            if (type == CatalogType.ALBUM) songs.first().albumHit().copy(id = id, count = songs.size)
            else CatalogHit(type, id, id, count = songs.size)
        }
    }
    val localHits=remember(catalogGroups,typed,playlists,cloudLists,local) {
        val term=typed.trim()
        if(!local || term.isBlank()) emptyList() else buildList {
            catalogGroups.filterTo(this) { it.title.contains(term,true) || it.subtitle.contains(term,true) }
            playlists.filter {it.name.contains(term,true)}.forEach {add(CatalogHit(CatalogType.PLAYLIST,"local:"+it.id,it.name,"本地播放列表"))}
            cloudLists.filter {it.title.contains(term,true)}.forEach {add(CatalogHit(CatalogType.PLAYLIST,it.id.toString(),it.title,"QQ 音乐",count=it.songCount))}
        }
    }
    val historyKey = source.history
    var history by remember(historyKey,prefs){mutableStateOf(runCatching {
        val array=JSONArray(prefs.getString(historyKey,"[]"))
        List(array.length()){array.getJSONObject(it)}
    }.getOrDefault(emptyList()))}
    fun saveHistory(rows:List<JSONObject>,key:String=historyKey) {
        val recent=rows.take(24)
        if(key==historyKey) history=recent
        prefs.edit().putString(key,JSONArray(recent).toString()).apply()
    }
    fun record(term:String,song:CollectionSong?=null,key:String=historyKey) {
        val id=song?.key ?: "query:$term"
        val row=JSONObject().put("id",id).put("term",term)
        song?.online?.let {row.put("qq",QqLibraryStore.songJson(it))}
        val previous=if(key==historyKey) history else JSONArray(prefs.getString(key,"[]")).let {a->List(a.length()){a.getJSONObject(it)}}
        saveHistory(listOf(row)+previous.filterNot {it.optString("id")==id},key)
    }
    fun submit(text:String,key:String=historyKey) {
        val term=text.trim().take(100)
        if(term.isEmpty()) return
        editing=true;focus=false;typed=term;submitted=term;page=1
        catalogPage=1;filter="最佳结果";revision++;record(term,key=key);keyboard?.hide()
    }
    fun close() {editing=false;typed="";submitted="";focus=false;keyboard?.hide()}
    val active=LocalBrowserPageActive.current
    BackHandler(active && editing && menu==null && albumMenu==null && detail==null){close()}
    LaunchedEffect(request){if(request>handled){handled=request;editing=true;focus=true;source=if(libraryScope) SearchSource.LIBRARY else SearchSource.QQ}}
    LaunchedEffect(menu,albumMenu){onOverlay(menu!=null || albumMenu!=null)}
    DisposableEffect(Unit){onDispose {onOverlay(false)}}
    val speech=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {r->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let {submit(it)}
    }
    fun dictate() {
        try {speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))}
        catch(_:ActivityNotFoundException){editing=true;focus=true;Toast.makeText(c,"设备未安装语音输入，请输入关键词",Toast.LENGTH_SHORT).show()}
    }
    LaunchedEffect(submitted,page,revision,source,owner,editing) {
        busy=false
        if(!editing || submitted.isEmpty() || source != SearchSource.QQ) return@LaunchedEffect
        if(owner==null) {
            busy=true
            try {
                online=QqPresentation.songSuggestions(c,submitted).map {song->
                    CollectionSong("public:"+song.mid,song.title,song.artists,song.album,online=song)
                }
            } catch(e:CancellationException){throw e}
            catch(_:Exception){status="歌曲加载失败，点此重试"}
            finally {busy=false}
            return@LaunchedEffect
        }
        val credential=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { QqCredentialVault(c).load() }?.takeIf {it.musicId==owner} ?: return@LaunchedEffect
        busy=true;status=""
        try {
            val result=cache.load(credential,BrowseKind.SEARCH,submitted,page,revision>1 && page==1)
            online=((if(page==1) emptyList() else online)+result.songs.map {CollectionSong.online(it,owner)}).distinctBy {it.key}
            more=result.hasMore
            if(online.isEmpty()) status="没有找到匹配的歌曲"
        } catch(e:CancellationException){throw e}
        catch(_:Exception){
            if(page==1) {
                online=library.filter {it.account==owner && it.matchesSearch(submitted)}
                if(online.isEmpty()) {
                    try {online=QqPresentation.songSuggestions(c,submitted).map {CollectionSong.online(it,owner)}}
                    catch(cancel:CancellationException){throw cancel} catch(_:Exception){}
                    status=if(online.isEmpty()) "QQ 音乐暂时未返回结果，点此重试" else "显示 QQ 音乐搜索建议，点此重试完整结果"
                } else status="显示资料库中的匹配歌曲，点此重试"
            } else status="本页加载失败，点此重试"
            more=false
        } finally {busy=false}
    }
    LaunchedEffect(submitted,catalogPage,revision,source,editing) {
        if(source != SearchSource.QQ || !editing || submitted.isBlank()) return@LaunchedEffect
        catalogBusy=true;catalogError=false
        try {
            val found=QqRuntime.client(c).searchCatalog(submitted,catalogPage)
            catalog=((if(catalogPage==1) emptyList() else catalog)+found).distinctBy {it.type to it.id}
            catalogMore=found.groupBy {it.type}.filterValues {it.size>=20}.keys
        } catch(e:CancellationException){throw e}
        catch(_:Exception){catalogError=true}
        finally {catalogBusy=false}
    }
    val results=if(local) remember(library,typed){if(typed.isBlank()) emptyList() else library.filter {it.matchesSearch(typed.trim())}} else online
    val browseState=rememberLazyListState()
    val resultState=rememberLazyListState()
    LaunchedEffect(source,submitted,filter){resultState.scrollToItem(0)}
    val imeVisible=WindowInsets.ime.getBottom(LocalDensity.current)>0
    if(detail==null) ObserveDockTop(if(editing) resultState else browseState)
    val duration = if (PodMotion.enabled(LocalView.current)) 340 else 0
    AnimatedContent(detail, transitionSpec = { pageSlide(targetState != null, duration) },
        label = "搜索结果详情") { selected ->
        if(selected!=null) {
            val isLocalList=local && selected.type==CatalogType.PLAYLIST && selected.id.startsWith("local:")
            val rows = if (isLocalList) {
                val id = selected.id.substringAfter(':').toLongOrNull()
                if (id == null) emptyList() else {
                    val entries by remember(repo, id) { repo.dao.observeEntries(id) }.collectAsState(emptyList())
                    val index = remember(library) { library.associateBy { it.key } }
                    remember(index, entries) { entries.mapNotNull { index[it.song] } }
                }
            } else groups[selected.type to selected.id].orEmpty()
            val useRemote=!local || (selected.type==CatalogType.PLAYLIST && !isLocalList) ||
                (selected.type==CatalogType.ALBUM && rows.firstOrNull()?.online?.albumMid?.isNotBlank()==true)
            val target=if(local && useRemote && selected.type==CatalogType.ALBUM) rows.first().albumHit() else selected
            CollectionDetail(target,rows,useRemote,owner,{detail=null},play,settings)
            return@AnimatedContent
        }
        DialogHost(menu!=null || albumMenu!=null,content={
            SearchScene(
                editing = editing, browseState = browseState, searchSource = source,
                selectScope = { index ->
                    source = SearchSource.entries[index]
                    if (typed.isNotBlank()) {
                        submitted = typed.trim()
                        page = 1
                        keyboard?.hide()
                    }
                },
                close = ::close,
                field = {
                    if (editing) SearchField(typed, {
                        typed = it.take(100)
                        if (typed != submitted) submitted = ""
                    }, "艺人、歌曲、专辑以及更多内容", submit = { submit(typed) },
                        focus = focus, onFocused = { focus = false }, transparent = true,
                        trailing = { SpeechButton { dictate() } })
                    else BrowseSearchBar({ editing = true; focus = true }, ::dictate)
                },
                browse = { inset ->
                LazyColumn(state=browseState,modifier=Modifier.fillMaxSize(),contentPadding=PaddingValues(top=inset,bottom=154.dp)) {
                    items(genres.chunked(2)) {pair->
                        Row(Modifier.fillMaxWidth().padding(start=20.dp,end=20.dp,top=10.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            pair.forEach {(label,image)->
                                Box(Modifier.weight(1f).aspectRatio(1.78f).clip(RoundedCornerShape(13.dp))
                                    .clickable {source=SearchSource.QQ;submit(label,"qq")},contentAlignment=Alignment.BottomStart){
                                    Image(painterResource(image),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                                    Spacer(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.24f)))))
                                    Text(label,color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=17.sp,modifier=Modifier.padding(12.dp))
                                }
                            }
                        }
                    }
                }
            }) {
                if(source != SearchSource.KUGOU && typed.isNotBlank() && (local || submitted.isNotEmpty())) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                        listOf("最佳结果","艺人","专辑","歌曲","播放列表").forEach {label->
                            Text(label,Modifier.clip(CircleShape).background(if(label==filter) palette.accent else Color.Transparent)
                                .selectable(selected=label==filter,role=Role.Tab){filter=label;keyboard?.hide()}.padding(horizontal=13.dp,vertical=9.dp),
                                color=if(label==filter) palette.accent.contrastingText() else palette.text,fontSize=15.sp,fontWeight=FontWeight.Medium)
                        }
                    }
                }
                if (source == SearchSource.KUGOU && submitted.isNotBlank()) {
                    key(submitted, revision) { KugouSearchResults(submitted, resultState, imeVisible) }
                } else LazyColumn(state=resultState,contentPadding=PaddingValues(bottom=if(imeVisible) 20.dp else 150.dp)){
                    if(typed.isBlank()) {
                        item {Row(Modifier.fillMaxWidth().padding(vertical=13.dp),verticalAlignment=Alignment.CenterVertically){
                            Text("最近搜索",Modifier.weight(1f),color=palette.text,fontWeight=FontWeight.Bold,fontSize=18.sp)
                            if(history.isNotEmpty()) Text("清除",Modifier.clickable {saveHistory(emptyList())}.padding(8.dp),color=Color(0xffef536b))
                        }}
                        items(history,key={it.getString("id")}) {row->
                            val recent=if(row.has("qq") && owner!=null) CollectionSong.online(QqLibraryStore.songFromJson(row.getJSONObject("qq")),owner)
                                else library.find {it.key==row.optString("id")}
                            if(recent!=null) CollectionSongRow(recent,{play(recent,listOf(recent),false)},{menu=recent},searchResult=true)
                            else BrowseRow(row.getString("term"),R.drawable.ic_glass_search){submit(row.getString("term"))}
                        }
                        if(history.isEmpty()) item {Text("暂无搜索记录",color=palette.secondary,fontSize=14.sp)}
                    } else if (source == SearchSource.KUGOU) {
                        item { BrowseRow("搜索“$typed”", R.drawable.ic_glass_search) { submit(typed) } }
                    } else if(!local && submitted.isEmpty()) {
                        item {BrowseRow("搜索“$typed”",R.drawable.ic_glass_search){submit(typed)}}
                    } else {
                        val hits=if(local) localHits else catalog
                        val best=filter=="最佳结果"
                        val showTracks=best || filter=="歌曲"
                        fun LazyListScope.trackRows(rows:List<CollectionSong>) {
                            items(rows,key={it.key}) {song->CollectionSongRow(song,{keyboard?.hide();if(song.online!=null && song.account==null) settings() else {record(typed,song);play(song,results,false)}},{keyboard?.hide();menu=song},searchResult=true)}
                        }
                        if(busy || catalogBusy) item {LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=8.dp),color=palette.accent)}
                        if(best) trackRows(results.take(1))
                        val groupRows=if(best) CatalogType.values().mapNotNull {type->hits.firstOrNull {it.type==type}}
                            else hits.filter {best || it.type.label==filter}
                        items(groupRows,key={it.type.name+":"+it.id}) {hit->
                            CatalogRow(hit,groups[hit.type to hit.id]?.firstOrNull(),hold=if(hit.type==CatalogType.ALBUM) ({keyboard?.hide();albumMenu=hit}) else null){focus=false;keyboard?.hide();detail=hit}
                        }
                        if(showTracks) trackRows(if(best) results.drop(1) else results)
                        if(!local && owner==null && showTracks) item {ActionText("登录 QQ 音乐以查看更多歌曲和播放"){keyboard?.hide();settings()}}
                        if(!local && status.isNotEmpty() && showTracks && (filter=="歌曲" || results.isNotEmpty() || groupRows.isEmpty())) item {ActionText(status){revision++}}
                        if(!local && catalogError && filter!="歌曲") item {ActionText("目录加载失败，点此重试"){revision++}}
                        if(!busy && !catalogBusy && groupRows.isEmpty() && (!showTracks || results.isEmpty()) &&
                            (local || (status.isEmpty() && !catalogError && !(owner==null && showTracks)))) item {
                            Text("没有找到匹配的"+(if(best) "结果" else filter),Modifier.padding(vertical=18.dp),color=palette.secondary)
                        }
                        if(!local && showTracks && more && !busy) item {ActionText("更多歌曲"){page++}}
                        if(!local && !catalogBusy && filter!="最佳结果" && catalogMore.any {it.label==filter})
                            item {ActionText("加载更多"+filter){catalogPage++}}
                    }
                }
            }
        }) {
            albumMenu?.let {hit->
                val initial=groups[hit.type to hit.id].orEmpty()
                var rows by remember(hit,owner){mutableStateOf(initial)}
                var loaded by remember(hit,owner){mutableStateOf(local)}
                var failed by remember(hit,owner){mutableStateOf(false)}
                LaunchedEffect(hit,owner,local) {
                    if(local) return@LaunchedEffect
                    val songs=linkedMapOf<String,CollectionSong>()
                    try {
                        var pageNumber=1
                        do {
                            val result=QqRuntime.client(c).catalogTracks(hit,pageNumber++)
                            val before=songs.size
                            for(track in result.songs) songs[track.mid]=if(owner!=null) CollectionSong.online(track,owner)
                                else CollectionSong("public:"+track.mid,track.title,track.artists,track.album,online=track)
                            check(!result.hasMore || songs.size>before) {"专辑分页重复"}
                        } while(result.hasMore)
                        rows=songs.values.toList();loaded=true
                    } catch(e:CancellationException){throw e} catch(_:Exception){failed=true}
                }
                MediaAlbumMenu(hit,rows,{albumMenu=null},play,{albumMenu=null;detail=hit},login=settings,complete=loaded,remote=!local,
                    status=if(loaded) "" else if(failed) "曲目加载失败，可前往专辑重试" else "正在读取专辑曲目…")
            }
            menu?.let {song->MediaSongMenu(song,{menu=null},{play(song,listOf(song),true)},login=settings)}
        }
    }
}

private fun CollectionSong.matchesSearch(text:String)=title.contains(text,true)||artist.contains(text,true)||album.contains(text,true)

@Composable private fun SpeechButton(click:()->Unit) {
    IconButton(click,Modifier.size(40.dp)){Icon(painterResource(R.drawable.ic_search_mic),"语音搜索",Modifier.size(21.dp),tint=LocalGlassPalette.current.text)}
}

@Composable private fun BrowseSearchBar(open:()->Unit,speech:()->Unit) {
    val p=LocalGlassPalette.current
    Row(Modifier.fillMaxWidth().height(46.dp).clip(CircleShape).clickable(onClick=open)
        .padding(start=13.dp,end=5.dp),verticalAlignment=Alignment.CenterVertically){
        Icon(painterResource(R.drawable.ic_glass_search),"输入搜索关键词",Modifier.size(20.dp),tint=p.text)
        Text("艺人、歌曲、专辑以及更多内容",Modifier.weight(1f).padding(horizontal=8.dp),fontSize=16.sp,color=p.text.copy(alpha=.78f),maxLines=1,overflow=TextOverflow.Ellipsis)
        SpeechButton(speech)
    }
}

/** One lens follows the title while browsing and stays mounted when the keyboard opens. */
@Composable private fun SearchScene(
    editing: Boolean,
    browseState: LazyListState,
    searchSource: SearchSource,
    selectScope: (Int) -> Unit,
    close: () -> Unit,
    field: @Composable () -> Unit,
    browse: @Composable (Dp) -> Unit,
    results: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalGlassPalette.current
    val motion = PodMotion.enabled(LocalView.current)
    val editingFraction by animateFloatAsState(
        if (editing) 1f else 0f, tween(if (motion) 310 else 0, easing = FastOutSlowInEasing),
        label = "搜索展开"
    )
    val scene = rememberLayerBackdrop()
    val wallpaper = LocalPageBackdrop.current
    val source = if (wallpaper == null) scene else rememberCombinedBackdrop(wallpaper, scene)
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val finish = remember(palette.dark) { Modifier.searchGlassFinish(palette.dark) }
    val barHeight = 46.dp
    val selectorHeight = 40.dp
    val titleTop = status + 4.dp
    SearchHeaderLayout(browseState, editingFraction, titleTop) { titleHeight, visibleTitleHeight ->
        val headerBottom = titleTop + visibleTitleHeight + barHeight
        Box(Modifier.fillMaxSize().layerBackdrop(scene)) {
            if (editingFraction < 1f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - editingFraction }) {
                browse(status + titleHeight + barHeight + 6.dp)
            }
            if (editingFraction > 0f || editing) {
                Column(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp,
                    top = headerBottom + selectorHeight + 14.dp)
                    .graphicsLayer { alpha = editingFraction; translationY = (1f - editingFraction) * 12.dp.toPx() },
                    content = results)
            }
        }
        // Keep the moving artwork in the optical source, excluding the chrome itself.
        Spacer(Modifier.fillMaxWidth().height(headerBottom + 5.dp).background(
            Brush.verticalGradient(listOf(palette.background.copy(alpha = .85f), Color.Transparent))))
        CompositionLocalProvider(LocalPageBackdrop provides source) {
            Column(Modifier.fillMaxWidth().padding(top = status + 4.dp)) {
                Spacer(Modifier.height(visibleTitleHeight))
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    LiquidGlassSurface(modifier = Modifier.weight(1f).height(barHeight),
                        shape = CircleShape, surfaceColor = palette.searchTint, treatment = GlassTreatment.SearchField, blurRadius = 3.dp) {
                        Box(Modifier.fillMaxSize().then(finish)) { field() }
                    }
                    if (editingFraction > 0f) {
                        Spacer(Modifier.width(8.dp * editingFraction))
                        Box(Modifier.width(barHeight * editingFraction).height(barHeight)
                            .graphicsLayer { alpha = editingFraction; scaleX = .65f + .35f * editingFraction
                                scaleY = scaleX }, contentAlignment = Alignment.CenterEnd) {
                            GlassIconButton(R.drawable.ic_glass_close, "退出搜索", close,
                                modifier = Modifier.requiredSize(barHeight), size = barHeight, surfaceSize = barHeight)
                        }
                    }
                }
                if (editingFraction > 0f) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
                        .graphicsLayer { alpha = editingFraction; translationY = (1f - editingFraction) * 10.dp.toPx() }) {
                        GlassCategories(searchSource.ordinal, SearchSource.entries.map { it.label }, "搜索范围",
                            height = selectorHeight, verticalInset = 0.dp, surfaceFinish = finish, onSelect = selectScope)
                    }
                }
            }
        }
    }
}

// Measure the same heading the user sees, including CJK font metrics and system font scaling.
@Composable
private fun SearchHeaderLayout(
    browseState: LazyListState,
    editingFraction: Float,
    titleTop: Dp,
    content: @Composable BoxScope.(fullHeight: Dp, visibleHeight: Dp) -> Unit,
) {
    SubcomposeLayout(Modifier.fillMaxSize()
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) { bounds ->
        val title = subcompose("title") { RootHeading("搜索", "") }
            .single().measure(bounds.copy(minHeight = 0))
        val scroll = if (browseState.firstVisibleItemIndex == 0) browseState.firstVisibleItemScrollOffset else title.height
        val visible = ((title.height - scroll).coerceAtLeast(0) * (1f - editingFraction)).roundToInt()
        val page = subcompose("page") { Box(Modifier.fillMaxSize()) { content(title.height.toDp(), visible.toDp()) } }
            .single().measure(bounds)
        val inset = (title.height - visible) / 2f
        val opacity = (1f - inset / RootHeadingVerticalPadding.toPx()).coerceIn(0f, 1f)
        layout(bounds.maxWidth, bounds.maxHeight) {
            page.placeRelative(0, 0)
            if (opacity > 0f) title.placeRelativeWithLayer(0, titleTop.roundToPx() - inset.roundToInt()) { alpha = opacity }
        }
    }
}

// In an empty search history the backdrop can be pure black. Keep the two curved
// edges legible there as well as over the moving, refracted genre artwork.
private fun Modifier.searchGlassFinish(dark: Boolean) = drawWithCache {
    val radius = androidx.compose.ui.geometry.CornerRadius(size.height * .5f)
    val stroke = .8.dp.toPx()
    val sheen = Brush.verticalGradient(
        0f to Color.White.copy(alpha = if (dark) .15f else .30f),
        .24f to Color.White.copy(alpha = .035f),
        .66f to Color.Transparent,
        1f to Color.White.copy(alpha = .065f)
    )
    val edge = Brush.linearGradient(listOf(Color.White.copy(alpha = .44f),
        Color.White.copy(alpha = .06f), Color.White.copy(alpha = .25f)))
    onDrawWithContent {
        drawRoundRect(sheen, cornerRadius = radius)
        drawRoundRect(edge, topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
            size = androidx.compose.ui.geometry.Size((size.width - stroke).coerceAtLeast(0f),
                (size.height - stroke).coerceAtLeast(0f)), cornerRadius = radius,
            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
        drawContent()
    }
}
