package com.qingyin.a306player

import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.qingyin.a306player.collection.CollectionSong
import com.qingyin.a306player.data.LocalTrackEntity
import com.qingyin.a306player.ui.ArtworkLoader
import com.qingyin.a306player.ui.PodMotion
import com.qingyin.a306player.ui.glass.*
import com.qingyin.a306player.ui.glass.liquid.LiquidBottomTab
import com.qingyin.a306player.ui.glass.liquid.LiquidBottomTabs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal val LocalRootSongs = staticCompositionLocalOf<State<List<CollectionSong>>> { error("Missing root catalog") }

private val pageNames = listOf("主页", "资料库", "搜索", "设置")
private val pageIcons = listOf(R.drawable.ic_tab_home, R.drawable.ic_home_library, R.drawable.ic_glass_search, R.drawable.ic_home_settings)

@Composable
internal fun MusikRootPages(
    title: State<String>, artist: State<String>, art: State<ImageBitmap?>,
    playing: State<Boolean>, hasItem: State<Boolean>,
    onOpenPlayer: () -> Unit, onTogglePlayback: () -> Unit, onNext: () -> Unit,
    onPlayTrack: (LocalTrackEntity,List<LocalTrackEntity>) -> Unit,
    onPlayNext: (LocalTrackEntity) -> Unit,
) {
    GlassTheme {
        val palette = LocalGlassPalette.current
        val entry = (LocalContext.current.findHostActivity() as? PodHomeActivity)?.entry
        val host = LocalContext.current
        val welcomePrefs = remember(host) { host.getSharedPreferences("musik-welcome", 0) }
        var welcome by rememberSaveable {
            mutableStateOf(entry == PodHomeActivity.Entry.Home && !welcomePrefs.getBoolean("finished", false) &&
                host.packageManager.getPackageInfo(host.packageName, 0).let { it.firstInstallTime == it.lastUpdateTime })
        }
        val launchAccount = entry == PodHomeActivity.Entry.Account
        var currentPage by rememberSaveable { mutableIntStateOf(if (launchAccount) 3 else 0) }
        var settingsSheetOpen by remember { mutableStateOf(false) }
        var librarySheetOpen by remember { mutableStateOf(false) }
        var homeOverlay by remember {mutableStateOf(false)}
        var onlineOverlay by remember {mutableStateOf(false)}
        val overlay = when(currentPage){0->homeOverlay;1->librarySheetOpen;2->onlineOverlay;else->settingsSheetOpen}
        val source = rememberLayerBackdrop { drawContent() }
        val pages = rememberLayerBackdrop { drawContent() }
        val navigationBackdrop = rememberCombinedBackdrop(source,pages)
        val motion = PodMotion.enabled(LocalView.current)
        var compact by rememberSaveable { mutableStateOf(false) }
        var libraryScope by rememberSaveable {mutableStateOf(false)}
        var searchRequest by rememberSaveable { mutableIntStateOf(0) }
        val threshold=with(LocalDensity.current) { 20.dp.toPx() }
        val scroll=remember(threshold,overlay,currentPage) {
            object: NestedScrollConnection {
                var travel=0f
                override fun onPreScroll(available:Offset, source:NestedScrollSource): Offset {
                    if(!overlay && source==NestedScrollSource.UserInput && available.y!=0f) {
                        if(travel*available.y<0f) travel=0f
                        travel=(travel+available.y).coerceIn(-threshold,threshold)
                        if(travel<=-threshold) compact=true

                    }
                    return Offset.Zero
                }
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (!overlay && available.y > .5f) compact=false
                    return Offset.Zero
                }
            }
        }
        val menuHost = remember { BrowserMenuHost() }
        val slot=remember {DialogSlot()}
        val modal=welcome || slot.body!=null
        val modalScene=if(modal) rememberModalBackdrop(source) else null
        val blurPx=with(LocalDensity.current){3.5.dp.toPx()}
        val blurEffect=remember(blurPx){androidx.compose.ui.graphics.BlurEffect(blurPx,blurPx,androidx.compose.ui.graphics.TileMode.Clamp)}
        val select: (Int) -> Unit = { index ->
            if (!overlay) { compact=false; currentPage=index }
        }
        val context = LocalContext.current
        val collection = remember(context) { com.qingyin.a306player.collection.MusicCollection(context) }
        val songs = remember(collection) { collection.observeSongs() }.collectAsState(emptyList())
        val transport = rememberCollectionPlayer()
        CompositionLocalProvider(LocalRootSongs provides songs, LocalCollectionPlayer provides transport) {
        Box(Modifier.fillMaxSize().background(palette.background)) {
            Box(Modifier.fillMaxSize().graphicsLayer {renderEffect=if(modalScene!=null) blurEffect else null}
                .then(if(modal) Modifier.clearAndSetSemantics {} else Modifier)) {
            // The dock samples the page BELOW it. It is never included in either
            // source recording; its own foreground labels remain crisp.
            Box(Modifier.fillMaxSize().layerBackdrop(source)) {
                if(rememberCustomBackground()!=null) GlassBackground(art.value) else Spacer(Modifier.fillMaxSize().background(palette.background))
            }
            CompositionLocalProvider(LocalPageBackdrop provides source,LocalDialogSlot provides slot) {
                RootTabContent(currentPage, Modifier.fillMaxSize().nestedScroll(scroll).imePadding().layerBackdrop(pages)) { page ->
                    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter) {
                        CompositionLocalProvider(LocalBrowserPageActive provides (currentPage==page),
                            LocalBrowserMenus provides (if(page in 1..2) menuHost else null), LocalExpandDock provides {compact=false}) {
                            Box(Modifier.widthIn(max=680.dp).fillMaxSize()) {
                                when(page) {
                                    0 -> ListeningHome(entry == PodHomeActivity.Entry.Assistant) {homeOverlay=it}
                                    1 -> CollectionHome(onPlayTrack,onPlayNext,onOverlayChanged={librarySheetOpen=it})
                                    2 -> SearchPage(searchRequest,libraryScope,{compact=false;currentPage=3}) {onlineOverlay=it}
                                    3 -> GlassSettingsContent(
                                        openAccountInitially=launchAccount, onSheetOpenChanged={settingsSheetOpen=it},
                                        header={RootHeading("设置","")}
                                    )
                                }
                            }
                        }
                    }
                }
                if (WindowInsets.ime.getBottom(LocalDensity.current) == 0) CompositionLocalProvider(LocalPageBackdrop provides navigationBackdrop) {
                    CollapsingPlayerDock(Modifier.align(Alignment.BottomCenter), compact, motion,
                        currentPage,pageNames,pageIcons,select,{compact=false},{
                            compact=false
                            libraryScope=currentPage==1;searchRequest++;currentPage=2
                        },title.value,artist.value,art.value,playing.value,hasItem.value,onOpenPlayer,onTogglePlayback,onNext)
                }
            }
            }
            if (welcome && modalScene != null) {
                CompositionLocalProvider(LocalPageBackdrop provides modalScene) {
                    WelcomeGuide {
                        welcomePrefs.edit().putBoolean("finished", true).apply()
                        welcome = false
                    }
                }
            } else if(modalScene!=null) slot.body?.let {sheet->CompositionLocalProvider(LocalPageBackdrop provides modalScene,
                LocalBrowserMenus provides (if(currentPage in 1..2) menuHost else null)) {sheet()}}
        }
        }
    }
}

/** Only the dock selects a root page. In particular, keyboard focus restoration
 * after a dialog closes cannot scroll the window to a neighbouring tab. */
@Composable private fun RootTabContent(current: Int, modifier: Modifier, content: @Composable (Int) -> Unit) {
    val state = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val first = maxOf(0, current - 1)
    val last = minOf(pageNames.lastIndex, current + 1)
    androidx.compose.ui.layout.Layout(modifier = modifier, content = {
        for (page in first..last) key(page) {
            state.SaveableStateProvider(page) { Box { content(page) } }
        }
    }) { pages, constraints ->
        // Keep adjacent tabs warm, but never lay out their focusable controls.
        val visible = pages[current - first].measure(constraints)
        layout(visible.width, visible.height) { visible.placeRelative(0, 0) }
    }
}

internal val RootHeadingVerticalPadding = 14.dp

@Composable internal fun RootHeading(title: String, detail: String, back:(()->Unit)?=null, action: (@Composable () -> Unit)? = null) {
    val p=LocalGlassPalette.current
    Row(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=RootHeadingVerticalPadding),verticalAlignment=Alignment.CenterVertically) {
        back?.let {GlassIconButton(R.drawable.ic_glass_back,"返回上一级",it);Spacer(Modifier.width(8.dp))}
        Column(Modifier.weight(1f)) {
            Text(title,color=p.text,fontSize=34.sp,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(detail.isNotBlank()) Text(detail,color=p.secondary,fontSize=13.sp,modifier=Modifier.padding(top=3.dp),maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        action?.invoke()
    }
}

@Composable internal fun SearchField(value:String,change:(String)->Unit,hint:String,submit:(()->Unit)?=null,focus:Boolean=false,onFocused:()->Unit={},transparent:Boolean=false,trailing:(@Composable ()->Unit)?=null) {
    val p=LocalGlassPalette.current
    val dialog=LocalSettingsDialog.current
    val requester=remember {androidx.compose.ui.focus.FocusRequester()}
    LaunchedEffect(focus){if(focus){requester.requestFocus();onFocused()}}
    val shape = if(dialog) RoundedCornerShape(16.dp) else CircleShape
    val row: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().heightIn(min=if(dialog) 48.dp else 46.dp).clip(shape)
            .padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_glass_search),null,Modifier.size(20.dp),tint=p.secondary)
            BasicTextField(value,change,singleLine=true,
                keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(imeAction=if(submit==null) androidx.compose.ui.text.input.ImeAction.Done else androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions=androidx.compose.foundation.text.KeyboardActions(onSearch={submit?.invoke()}),
                textStyle=TextStyle(color=p.text,fontSize=16.sp),cursorBrush=SolidColor(p.accent),
                modifier=Modifier.weight(1f).focusRequester(requester).padding(horizontal=9.dp,vertical=10.dp),
                decorationBox={field->Box {
                    if(value.isEmpty()) Text(hint,color=p.secondary,fontSize=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    field()
                }})
            if(value.isNotEmpty()) Icon(painterResource(R.drawable.ic_glass_close),"清除输入",
                Modifier.size(36.dp).clickable {change("")}.padding(9.dp),tint=p.secondary)
            else trailing?.invoke()
        }
    }
    if (transparent) row() else LiquidGlassSurface(Modifier.fillMaxWidth(), shape=shape, surfaceColor=p.searchTint,
        treatment=GlassTreatment.SearchField, blurRadius=3.dp) { row() }
}

@Composable internal fun LibraryHome(
    tracks:List<LocalTrackEntity>,
    play:(LocalTrackEntity,List<LocalTrackEntity>)->Unit,
    playNext:(LocalTrackEntity)->Unit,
    onOverlayChanged:(Boolean)->Unit,
    onReturn:(()->Unit)?=null,
) {
    val p=LocalGlassPalette.current
    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableIntStateOf(0) }
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    var parentKind by rememberSaveable { mutableIntStateOf(0) }
    var parentQuery by rememberSaveable { mutableStateOf("") }
    fun openArtist(artist: String) {
        if (group == null) {
            parentKind = kind
            parentQuery = query
        }
        group = artist
        kind = 0
        query = ""
    }
    fun closeArtist() {
        group = null
        kind = parentKind
        query = parentQuery
    }
    var importOpen by remember { mutableStateOf(false) }
    var menuUri by rememberSaveable { mutableStateOf<String?>(null) }
    val menuTrack = remember(menuUri,tracks) { tracks.firstOrNull { it.documentUri == menuUri } }
    val sheetOpen = importOpen || menuTrack != null
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember(context) { com.qingyin.a306player.data.MusicLibraryDatabase.get(context).localTrackDao() }
    fun save(action: suspend () -> Unit) {
        scope.launch {
            try { action() }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) { android.widget.Toast.makeText(context,"音乐库修改未保存，请重试",android.widget.Toast.LENGTH_SHORT).show() }
        }
    }
    LaunchedEffect(sheetOpen) { onOverlayChanged(sheetOpen) }
    DisposableEffect(Unit) { onDispose { onOverlayChanged(false) } }
    var albumId by rememberSaveable {mutableStateOf<String?>(null)}
    val albumRows=remember(tracks,albumId){if(albumId==null) emptyList() else tracks.filter {HomePins.albumKey(it)==albumId}.map {CollectionSong.local(it)}}
    if(albumRows.isNotEmpty()) {
        CollectionDetail(albumRows.first().albumHit(),albumRows,false,null,{albumId=null},
            {song,queue,next->song.local?.let {if(next) playNext(it) else play(it,queue.mapNotNull {row->row.local})}},
            {})
        return
    }
    androidx.activity.compose.BackHandler(LocalBrowserPageActive.current && group != null && !sheetOpen) { closeArtist() }
    val navigateBack: (() -> Unit)? = if (group != null) ::closeArtist else onReturn
    val filtered=remember(tracks,query,group) { tracks.filter { t ->
        (group==null || t.artist==group) &&
            (query.isBlank() || "${t.title} ${t.artist} ${t.album}".contains(query,true))
    } }
    DialogHost(sheetOpen,content={
        FrostedPage(title="音乐库",onBack=navigateBack, header={
            RootHeading("音乐库","${tracks.size} 首歌曲 · 本地收藏",back=navigateBack) {
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                    GlassIconButton(R.drawable.ic_glass_add,"导入音乐",{importOpen=true},size=56.dp,surfaceSize=48.dp,iconSize=28.dp)
                }
            }
            Column(Modifier.padding(horizontal=16.dp)) {
                SearchField(query,{query=it},"搜索歌曲、艺人或专辑")
                GlassCategories(kind,listOf("歌曲","专辑","艺人"),"音乐库分类") {kind=it;group=null}
                if(group!=null) Text("‹  ${group?.ifBlank { "未知艺术家" }}",
                    color=p.accent,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis,
                    modifier=Modifier.fillMaxWidth().clickable {closeArtist()}.padding(vertical=12.dp))
            }
            Spacer(Modifier.height(8.dp))
        }) { topHeight ->
        if(tracks.isEmpty()||filtered.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(top=topHeight)) {
                if(tracks.isEmpty()) EmptyCollection("你的音乐，从这里开始","添加文件夹或从系统媒体库导入音乐，\n全部格式统一导入。",R.drawable.ic_home_library,"导入音乐",{importOpen=true})
                else EmptyCollection("没有找到这首歌","试试其他歌名、艺人或专辑。",R.drawable.ic_glass_library,"清除搜索",{query="";group=null})
            }
        } else if(kind==0) {
            LibrarySongList(filtered,topHeight,play={play(it,filtered)},next=playNext,
                options={menuUri=it.documentUri}, dismissOptions={menuUri=null}, move={source,target ->
                    val visible=filtered.mapTo(HashSet()) { it.documentUri }
                    save { dao.moveWithin(visible,source,target) }
                })
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding=PaddingValues(start=16.dp,end=16.dp,top=topHeight+8.dp,bottom=172.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp),
            ) {
                val groups=filtered.groupBy { if(kind==1) HomePins.albumKey(it) else it.artist.ifBlank { "未知艺术家" } }
                items(groups.entries.toList(),key={it.key}) { entry ->
                    GlassSurface(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable {
                        if(kind==1) albumId=HomePins.albumKey(entry.value.first()) else openArtist(entry.value.first().artist)
                    },shape=RoundedCornerShape(18.dp)) {
                        Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically) {
                            LocalCover(entry.value.first(),Modifier.size(60.dp))
                            Column(Modifier.weight(1f).padding(start=14.dp)) {
                                Text(if(kind==1) entry.value.first().album.ifBlank {"未知专辑"} else entry.key,color=p.text,fontSize=17.sp,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                                Text("${entry.value.size} 首歌曲",color=p.secondary,fontSize=14.sp,modifier=Modifier.padding(top=5.dp))
                            }
                        }
                    }
                }
            }
        }

        }
    }) {
        if(menuTrack!=null) MediaSongMenu(com.qingyin.a306player.collection.CollectionSong.local(menuTrack),
            {menuUri=null},{playNext(menuTrack)},album={albumId=HomePins.albumKey(menuTrack);menuUri=null},
            artist={openArtist(menuTrack.artist);menuUri=null})
        if (importOpen) ImportMusicSheet { importOpen = false }

    }
}

@Composable internal fun GlassCategories(selected:Int,labels:List<String>,group:String,height:Dp=56.dp,verticalInset:Dp=12.dp,surfaceFinish:Modifier=Modifier,onSelect:(Int)->Unit) {
    val p=LocalGlassPalette.current
    val backdrop=checkNotNull(LocalPageBackdrop.current)
    val current by rememberUpdatedState(selected)
    val selection=remember { {current} }
    // The exact same rail, hidden coloured labels, optical lens and damped
    // gesture implementation as the bottom dock. Only height/content differ.
    LiquidBottomTabs(selection,onSelect,backdrop,labels.size,
        modifier=Modifier.fillMaxWidth().padding(vertical=verticalInset),height=height,surfaceFinish=surfaceFinish) {
        labels.forEachIndexed {index,label ->
            LiquidBottomTab(onClick={onSelect(index)},modifier=Modifier.semantics {
                contentDescription="$group：$label";this.selected=selected==index
            }) {
                Text(label,color=p.text,fontSize=15.sp,fontWeight=FontWeight.SemiBold,maxLines=1)
            }
        }
    }
}

private val coverReads=Semaphore(2)
@Composable internal fun LocalCover(track:LocalTrackEntity,modifier:Modifier,maxEdge:Int=128,radius:androidx.compose.ui.unit.Dp=12.dp) {
    val context=LocalContext.current
    val uri = remember(track.documentUri) { Uri.parse(track.documentUri) }
    val ncm = track.extension.equals("ncm", true)
    val image = key(uri, ncm, track.lastModified, maxEdge) {
        val cached = remember { ArtworkLoader.cached(uri, ncm, maxEdge, track.lastModified)?.asImageBitmap() }
        cached ?: produceState<ImageBitmap?>(null) {
            value = try {
                withContext(Dispatchers.IO) {
                    coverReads.withPermit { ArtworkLoader.load(context, uri, ncm, maxEdge, track.lastModified)?.asImageBitmap() }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        }.value
    }
    Image(image?.let {BitmapPainter(it)} ?: painterResource(R.drawable.album_placeholder),null,
        modifier.clip(RoundedCornerShape(radius)),contentScale=ContentScale.Crop)
}

@Composable internal fun SourceRow(title:String,detail:String,icon:Int,click:()->Unit) {
    val p=LocalGlassPalette.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick=click)
        .heightIn(min=72.dp).padding(horizontal=6.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).background(p.accent.copy(alpha=.13f),RoundedCornerShape(14.dp)),contentAlignment=Alignment.Center) {
            Icon(painterResource(icon),null,tint=p.accent,modifier=Modifier.size(25.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
            Text(title,color=p.text,fontSize=17.sp,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(detail,color=p.secondary,fontSize=14.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        Icon(painterResource(R.drawable.ic_glass_forward),null,tint=p.secondary,modifier=Modifier.size(16.dp))
    }
}

@Composable private fun EmptyCollection(title:String,detail:String,icon:Int,action:String,click:()->Unit) {
    val p=LocalGlassPalette.current
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start=24.dp,end=24.dp,top=20.dp,bottom=172.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Icon(painterResource(icon),null,tint=p.secondary,modifier=Modifier.size(48.dp))
        Text(title,color=p.text,fontSize=19.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(top=16.dp))
        Text(detail,color=p.secondary,fontSize=14.sp,textAlign=androidx.compose.ui.text.style.TextAlign.Center,modifier=Modifier.padding(top=8.dp,bottom=18.dp))
        LiquidGlassSurface(Modifier.fillMaxWidth().height(50.dp),interactionModifier=Modifier.clickable(
            interactionSource=remember{MutableInteractionSource()},indication=null,onClick=click)) {
            Text(action,color=p.text,fontSize=16.sp,modifier=Modifier.align(Alignment.Center))
        }
    }
}
