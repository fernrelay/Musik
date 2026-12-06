package com.qingyin.a306player

import com.qingyin.a306player.collection.*
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.qingyin.a306player.automation.*
import com.qingyin.a306player.data.LocalTrackEntity
import com.qingyin.a306player.ui.glass.*
import org.json.JSONArray

internal object HomePins {
    private fun prefs(c:Context)=c.getSharedPreferences("musik-home",Context.MODE_PRIVATE)
    fun observePins(c:Context,listener:SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs(c).registerOnSharedPreferenceChangeListener(listener)
    }
    fun stopObserving(c:Context,listener:SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs(c).unregisterOnSharedPreferenceChangeListener(listener)
    }
    fun rememberPlayed(c:Context,uri:String){
        val recent=listOf(uri)+recent(c).filterNot {it==uri}
        prefs(c).edit().putString("recent",JSONArray(recent.take(12)).toString()).apply()
    }
    fun recent(c:Context):List<String> {
        val rows=JSONArray(prefs(c).getString("recent","[]"))
        return (0 until rows.length()).map(rows::getString)
    }
    fun read(c:Context):List<String> {
        val ids=JSONArray(prefs(c).getString("pins","[]"))
        return (0 until ids.length()).map(ids::getString)
    }
    fun write(c:Context,ids:List<String>){prefs(c).edit().putString("pins",JSONArray(ids).toString()).apply()}
    fun albumKey(track:LocalTrackEntity)="album:"+JSONArray(listOf(track.album,track.treeUri,track.relativePath.substringBeforeLast('/',""))).toString()
    fun matches(track:LocalTrackEntity,pin:String)=track.documentUri==pin || albumKey(track)==pin
}

@Composable internal fun ListeningHome(openAssistant: Boolean = false, onOverlay:(Boolean)->Unit) {
    val c=LocalContext.current
    val p=LocalGlassPalette.current
    var pins by remember {mutableStateOf(HomePins.read(c))}
    var songMenu by remember {mutableStateOf<CollectionSong?>(null)}
    DisposableEffect(c) {
        val listener=SharedPreferences.OnSharedPreferenceChangeListener {_,key->if(key=="pins") pins=HomePins.read(c)}
        HomePins.observePins(c,listener)
        onDispose {HomePins.stopObserving(c,listener)}
    }
    var editor by rememberSaveable {mutableStateOf(false)}
    var schedule by remember {mutableStateOf(false)}
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var historyDay by rememberSaveable { mutableStateOf<String?>(null) }
    var historyRevision by remember { mutableIntStateOf(0) }
    var result by remember {mutableStateOf(DailyRecommendations.latestResult(c))}
    var plan by remember { mutableStateOf(DailyRecommendations.settings(c)) }
    val ai = remember(c) { com.qingyin.a306player.ai.AiPreferences(c) }
    var ready by remember { mutableStateOf(ai.configured && ai.consent) }
    DisposableEffect(c){
        val prefs=c.getSharedPreferences(AutomationStore.PREFS,Context.MODE_PRIVATE)
        val listen=SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "result") {
                result = DailyRecommendations.latestResult(c)
                historyRevision++
            }
            if (key == null || key in setOf("enabled","hour","minute")) plan = DailyRecommendations.settings(c)
        }
        prefs.registerOnSharedPreferenceChangeListener(listen)
        val aiPrefs = c.getSharedPreferences("musik-ai-settings", Context.MODE_PRIVATE)
        val aiChange = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> ready = ai.configured && ai.consent }
        aiPrefs.registerOnSharedPreferenceChangeListener(aiChange)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listen)
            aiPrefs.unregisterOnSharedPreferenceChangeListener(aiChange)
        }
    }
    var assistant by rememberSaveable { mutableStateOf(openAssistant) }
    var aiConfig by rememberSaveable { mutableStateOf(false) }
    val hasOverlay = editor || schedule || songMenu != null || assistant || historyOpen
    LaunchedEffect(hasOverlay) { onOverlay(hasOverlay) }
    DisposableEffect(Unit){onDispose {onOverlay(false)}}
    val available by LocalRootSongs.current
    val play=rememberCollectionPlayer()
    val cards=remember(pins,available){pins.mapNotNull {id->available.firstOrNull {it.key==id || it.albumKey()==id}?.let {id to it}}}
    val recommended=remember(result,available){
        val byUri=available.associateBy {it.key}
        result?.picks.orEmpty().mapNotNull {pick->result?.songKeysById?.get(pick.song.id)?.let(byUri::get)}
    }
    var selectedAlbum by androidx.compose.runtime.saveable.rememberSaveable {mutableStateOf<String?>(null)}
    val album=remember(available,selectedAlbum){if(selectedAlbum==null) emptyList() else available.filter {it.albumKey()==selectedAlbum}}
    if(album.isNotEmpty()) {
        val first=album.first()
        CollectionDetail(first.albumHit(),album,first.online?.albumMid?.isNotBlank()==true,first.account,{selectedAlbum=null},play,
            {android.widget.Toast.makeText(c,"请在设置中登录 QQ 音乐",0).show()})
        return
    }
    DialogHost(hasOverlay,content={
        FrostedPage(title="主页",compactHeader={ Text("主页", color=p.text, fontSize=17.sp, fontWeight=FontWeight.SemiBold) },header={RootHeading("主页","") {
            GlassIconButton(R.drawable.ic_glass_add,"管理主页固定项",{editor=true})
        }}) {top->
            val pageScroll = androidx.compose.foundation.lazy.rememberLazyListState()
            ObserveDockTop(pageScroll)
            LazyColumn(state=pageScroll,contentPadding=PaddingValues(top=top+4.dp,bottom=168.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                item {
                    if(cards.isEmpty()) Hero(null,"固定喜欢的音乐","选择歌曲或专辑",Modifier.padding(horizontal=16.dp).fillMaxWidth()){editor=true}
                    else BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val width=maxWidth-(if(cards.size>1) 60.dp else 32.dp)
                        LazyRow(contentPadding=PaddingValues(horizontal=16.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            items(cards,key={it.first}) {(id,track)->
                                val album=id.startsWith("album:")
                                Hero(track,if(album) track.album else track.title,track.artist,Modifier.width(width)) {
                                    if(album) selectedAlbum=id else play(track,listOf(track),false)
                                }
                            }
                        }
                    }
                }
                item(key = "assistant") {
                    Box(Modifier.padding(horizontal = 16.dp)) {
                        SourceRow("AI 小助手", "按心情或场景找歌", R.drawable.ic_glass_ai) { assistant = true }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().padding(start=20.dp,end=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("每日歌单",color=p.text,fontWeight=FontWeight.Bold,fontSize=23.sp)
                            val time = "%02d:%02d".format(plan.hour, plan.minute)
                            val subtitle = when {
                                !plan.enabled -> "自动推荐已关闭"
                                !ready -> "配置 AI 小助手后，每天 $time 更新"
                                result?.status == DailyRunStatus.SUCCESS -> result?.day.orEmpty()
                                else -> "每天 $time 更新"
                            }
                            Text(subtitle, color = p.secondary, fontSize = 13.sp)
                        }
                        GlassIconButton(R.drawable.ic_glass_settings,"每日推荐设置",{schedule=true})
                    }
                    if(recommended.isEmpty()) SourceRow(if(plan.enabled) "查看推荐计划" else "设置每日推荐","选择生成时间",R.drawable.ic_deepseek,{schedule=true})
                }
                items(recommended,key={it.key}) {track->
                    Box(Modifier.padding(horizontal=20.dp)){CollectionSongRow(track,{play(track,recommended,false)},{songMenu=track})}
                }
                item(key = "recommendation-history") {
                    Box(Modifier.padding(horizontal = 16.dp)) {
                        SourceRow("历史歌单", "按日期查看推荐", R.drawable.ic_glass_library) { historyOpen = true }
                    }
                }
            }
        }
    }) {
        if (historyOpen) {
            val store = remember(c) { AutomationStore(c) }
            val days = remember(historyRevision) { store.days() }
            val entry = remember(historyRevision, historyDay) { historyDay?.let(store::forDay) }
            val byKey = remember(available) { available.associateBy { it.key } }
            val queue = remember(entry, byKey) { entry?.picks.orEmpty().mapNotNull { byKey[entry?.songKeysById?.get(it.song.id)] }.distinctBy { it.key } }
            FullFrostedDialog(historyDay ?: "历史歌单", {
                if (historyDay != null) historyDay = null else historyOpen = false
            }, scrollContent = false) {
                if (days.isEmpty()) Text("生成后的每日歌单会保存在这里", color = p.secondary)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (entry == null) items(days, key = { it }) { day ->
                        DialogAction(day, Modifier.fillMaxWidth()) { historyDay = day }
                    } else items(entry.picks) { pick ->
                        val track = byKey[entry.songKeysById[pick.song.id]]
                        DialogAction(pick.song.title, Modifier.fillMaxWidth(), enabled = track != null,
                            detail = listOfNotNull(pick.song.artist.takeIf { it.isNotBlank() }, pick.reason.takeIf { it.isNotBlank() },
                                if (track == null) "当前资料库不可播放" else null).joinToString(" · ")) {
                            track?.let { play(it, queue, false) }
                        }
                    }
                }
            }
        }
        if (assistant) {
            if (aiConfig) AiSheet { aiConfig = false }
            else AiSongSheet(onDismiss = { assistant = false }, onOpenSettings = { aiConfig = true }, play = play)
        }
        if(editor) PinPicker(available,pins,{updated->HomePins.write(c,updated);pins=updated},{editor=false})
        songMenu?.let {s->MediaSongMenu(s,{songMenu=null},{play(s,listOf(s),true)})}
        if(schedule) AutomationSheet {schedule=false}
    }
}

@Composable private fun Hero(track:CollectionSong?,title:String,artist:String,modifier:Modifier,click:()->Unit) {
    Box(modifier.aspectRatio(1.25f).clip(RoundedCornerShape(26.dp)).background(Color(0xff172133)).clickable(onClick=click)) {
        if(track!=null) SongArt(track,Modifier.fillMaxSize(),640)
        else Image(painterResource(R.drawable.album_placeholder),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.12f),Color.Black.copy(alpha=.88f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(22.dp)) {
            Text(title,color=Color.White,fontWeight=FontWeight.Bold,fontSize=26.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(artist,color=Color.White.copy(alpha=.82f),fontSize=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
}

@Composable private fun PinPicker(tracks:List<CollectionSong>,pins:List<String>,save:(List<String>)->Unit,dismiss:()->Unit) {
    var album by remember {mutableStateOf(false)}
    var query by rememberSaveable {mutableStateOf("")}
    val candidates=remember(tracks,album,query){
        val rows=if(album) tracks.filter {it.album.isNotBlank()}.distinctBy(CollectionSong::albumKey) else tracks
        rows.filter {"${it.title} ${it.album} ${it.artist}".contains(query,true)}
    }
    FullFrostedDialog("固定到主页",dismiss) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DialogAction("歌曲", Modifier.weight(1f), selected = !album) { album = false }
            DialogAction("专辑", Modifier.weight(1f), selected = album) { album = true }
        }
        SearchField(query,{query=it},"搜索资料库")
        if(candidates.isEmpty()) Text("没有匹配的音乐",color=LocalGlassPalette.current.secondary)
        if(candidates.isNotEmpty()) LazyColumn(Modifier.heightIn(max=230.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(candidates,key={it.key}) {track->
                val id=if(album) track.albumKey() else track.key
                DialogAction(if(album) track.album else track.title, Modifier.fillMaxWidth(),
                    selected = id in pins, icon = if(id in pins) R.drawable.ic_glass_check else R.drawable.ic_glass_add,
                    detail = track.artist) { save(if(id in pins) pins-id else pins+id) }
            }
        }
    }
}

@Composable internal fun MiniPlayer(title:String,artist:String,art:ImageBitmap?,playing:Boolean,hasItem:Boolean,
                                    open:()->Unit,toggle:()->Unit,next:()->Unit,collapse:Float=0f) {
    val p=LocalGlassPalette.current
    val ink = androidx.compose.ui.text.TextStyle(shadow=androidx.compose.ui.graphics.Shadow(
        if (p.dark) Color.Black.copy(alpha=.6f) else Color.White.copy(alpha=.95f), blurRadius=2.5f))
    var cover by remember {mutableStateOf<android.widget.ImageView?>(null)}
    val context=LocalContext.current
    val activity=remember(context) {generateSequence(context) {(it as? android.content.ContextWrapper)?.baseContext}.filterIsInstance<PodHomeActivity>().firstOrNull()}
    val openDetail={
        val v=cover
        if(v!=null && activity!=null) activity.openPlayerFromCover(v) else open()
    }
    LiquidGlassSurface(Modifier.fillMaxWidth().height(50.dp),shape=RoundedCornerShape(50),treatment=GlassTreatment.Navigation,blurRadius=1.25.dp) {
        Row(Modifier.fillMaxSize().padding(start=10.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically) {
            Row(Modifier.weight(1f).fillMaxHeight().clickable(onClickLabel="打开正在播放",onClick=openDetail),verticalAlignment=Alignment.CenterVertically) {
                androidx.compose.ui.viewinterop.AndroidView(modifier=Modifier.size(33.dp).clip(RoundedCornerShape(6.dp)),
                    factory={ctx->android.widget.ImageView(ctx).apply {
                        scaleType=android.widget.ImageView.ScaleType.CENTER_CROP
                        transitionName=com.qingyin.a306player.ui.CoverTransition.NAME
                        importantForAccessibility=android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        cover=this
                    }},update={v->if(art==null) v.setImageResource(R.drawable.album_placeholder) else v.setImageBitmap(art.asAndroidBitmap())})
                Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                    Text(if(hasItem) title else "未在播放",color=p.text,style=ink,fontSize=16.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(hasItem && artist.isNotBlank()) Text(artist,color=p.text,style=ink,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick=toggle,enabled=hasItem){Icon(painterResource(if(playing) R.drawable.ic_player_pause else R.drawable.ic_player_play),if(playing) "暂停" else "播放",Modifier.size(22.dp),tint=p.text.copy(alpha=if(hasItem) 1f else .45f))}
            if(collapse<.98f) Box(Modifier.width(44.dp*(1f-collapse)).clipToBounds(),contentAlignment=Alignment.Center) { IconButton(onClick=next,enabled=hasItem && collapse<.5f){Icon(painterResource(R.drawable.ic_player_next),"下一首",Modifier.size(22.dp),tint=p.text.copy(alpha=(if(hasItem) 1f else .45f)*(1f-collapse)))} }
        }
    }
}
