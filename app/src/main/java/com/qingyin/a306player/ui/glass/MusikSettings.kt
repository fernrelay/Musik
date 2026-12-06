package com.qingyin.a306player.ui.glass

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.kyant.backdrop.backdrops.*
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.qingyin.a306player.BuildConfig
import com.qingyin.a306player.R
import com.qingyin.a306player.audio.AudioOutputSettings
import com.qingyin.a306player.audio.EqualizerSettings
import com.qingyin.a306player.ui.UiAppearance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class SettingsSheet { Account, Appearance, Color, Opacity, Background, WallpaperOpacity, Equalizer, AudioOutput, Diagnostics, Ai, Automation, About, Guide, Kugou }

@Composable fun GlassSettingsContent(
    onSheetOpenChanged: (Boolean) -> Unit = {},
    openAccountInitially: Boolean = false,
    header: (@Composable () -> Unit)? = null,
) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val owner by remember(context) {com.qingyin.a306player.qq.QqCredentialVault(context).observeAccount()}.collectAsState(initial=null)
    val custom=rememberCustomBackground()
    val bing by CustomBackground.bing.collectAsState()
    var busy by remember {mutableStateOf(false)}
    var theme by remember {mutableIntStateOf(UiAppearance.prefs(context).getInt("theme",2))}
    var floatOutput by remember {mutableStateOf(AudioOutputSettings.isFloat(context))}
    var sheet by androidx.compose.runtime.saveable.rememberSaveable {mutableStateOf(if(openAccountInitially) SettingsSheet.Account else null)}
    val latestSheetChanged by rememberUpdatedState(onSheetOpenChanged)
    LaunchedEffect(sheet) { latestSheetChanged(sheet != null) }
    DisposableEffect(Unit) { onDispose { latestSheetChanged(false) } }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {uri->
        if(uri!=null) scope.launch {
            busy=true
            try {CustomBackground.import(context.applicationContext,uri)}
            catch(e:CancellationException){throw e}
            catch(_:Exception){Toast.makeText(context,"图片无法读取，请选择另一张图片",Toast.LENGTH_LONG).show()}
            finally {busy=false}
        }
    }
    DialogHost(sheet!=null,content={
    val settingsScroll=rememberScrollState()
    val settingsRows: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { topInset ->
    ObserveDockTop(settingsScroll)
    Column(Modifier.fillMaxSize().verticalScroll(settingsScroll).padding(start=20.dp,end=20.dp,top=topInset+8.dp,bottom=8.dp)) {
        SettingsGroup("账号")
        SettingsLine("QQ 音乐账号",if(owner==null) "未登录" else "已登录",R.drawable.ic_glass_artist) {sheet=SettingsSheet.Account}
        SettingsLine("酷狗音乐账号", "短信、扫码登录与我的歌单", R.drawable.ic_glass_artist) { sheet=SettingsSheet.Kugou }
        SettingsGroup("个性化")
        SettingsLine("外观",listOf("跟随系统","浅色","深色")[theme.coerceIn(0,2)],R.drawable.ic_glass_sun) {sheet=SettingsSheet.Appearance}
        SettingsLine("颜色",if (bing) "跟随 Bing 壁纸" else "自定义应用强调色",R.drawable.ic_glass_palette,!bing) {sheet=SettingsSheet.Color}
        SettingsLine("液态玻璃透明度","通透与色调",R.drawable.ic_glass_palette) {sheet=SettingsSheet.Opacity}
        SettingsLine("背景",if(busy) "正在准备图片…" else if(bing) "Bing 每日壁纸" else if(custom!=null) "自定义图片" else "默认背景",R.drawable.ic_glass_album,!busy) {sheet=SettingsSheet.Background}
        SettingsLine("背景图不透明度", "${Math.round(WallpaperOpacity.amount * 100)}%", R.drawable.ic_glass_sun) { sheet=SettingsSheet.WallpaperOpacity }
        SettingsGroup("聆听")
        SettingsLine("均衡器","直接拖动频段调整",R.drawable.ic_glass_sound) {sheet=SettingsSheet.Equalizer}
        SettingsLine("音频输出",if(floatOutput) "浮点" else "整数兼容",R.drawable.ic_glass_sound) {sheet=SettingsSheet.AudioOutput}
        SettingsLine("音频诊断","查看实际播放路径",R.drawable.ic_glass_info) {sheet=SettingsSheet.Diagnostics}
        SettingsLine("AI 小助手","配置 DeepSeek 与歌曲信息共享",R.drawable.ic_glass_ai) {sheet=SettingsSheet.Ai}
        SettingsLine("智能定时","每日推荐 · 睡眠定时",R.drawable.ic_glass_ai) {sheet=SettingsSheet.Automation}
        SettingsGroup("Musik")
        SettingsLine("关于 Musik","版本 ${BuildConfig.VERSION_NAME}",R.drawable.ic_glass_info) {sheet=SettingsSheet.About}
        Spacer(Modifier.height(172.dp))
    }
    }
    if(header!=null) FrostedPage(title="设置",compactHeader={ Text("设置", color=LocalGlassPalette.current.text, fontSize=17.sp, fontWeight=FontWeight.SemiBold) },header=header,content=settingsRows)
    else Box(Modifier.fillMaxSize()) {settingsRows(0.dp)}
    }) {
    when(sheet) {
        SettingsSheet.Account -> QqAccountSheet(owner) { sheet = null }
        SettingsSheet.Appearance -> ChoiceDialog("外观",listOf("跟随系统","浅色","深色"),theme,{sheet=null}) {
            theme=it;sheet=null;UiAppearance.setTheme(context,it)
        }
        SettingsSheet.WallpaperOpacity -> WallpaperOpacityDialog { sheet=null }
        SettingsSheet.Opacity -> GlassOpacityDialog { sheet=null }
        SettingsSheet.Color -> ColorSheet {sheet=null}
        SettingsSheet.Background -> ChoiceDialog("背景",listOf("选择图片","Bing 每日壁纸","默认背景"),if(bing) 1 else if(custom==null) 2 else 0,{sheet=null}) {
            sheet=null
            if(it==0) picker.launch(arrayOf("image/*"))
            else if(it==1) scope.launch {
                busy = true
                try {
                    if (!CustomBackground.selectBing(context.applicationContext))
                        Toast.makeText(context, "暂时无法获取壁纸，将在联网后重试", Toast.LENGTH_SHORT).show()
                } finally { busy = false }
            }
            else scope.launch {busy=true;try{CustomBackground.reset(context.applicationContext)}finally{busy=false}}
        }
        SettingsSheet.AudioOutput -> ChoiceDialog("音频输出",listOf("浮点 · 支持均衡器","整数 · 兼容输出"),if(floatOutput)0 else 1,{sheet=null}) {
            floatOutput=it==0;AudioOutputSettings.setFloat(context,floatOutput)
            if(!floatOutput) EqualizerSettings.setEnabled(context,false)
            sheet=null;Toast.makeText(context,"重启播放器后生效",Toast.LENGTH_LONG).show()
        }
        SettingsSheet.Equalizer -> EqualizerSheet {sheet=null}
        SettingsSheet.Diagnostics -> DiagnosticsSheet {sheet=null}
        SettingsSheet.Ai -> AiSheet {sheet=null}
        SettingsSheet.Automation -> com.qingyin.a306player.automation.AutomationSheet {sheet=null}
        SettingsSheet.Kugou -> com.qingyin.a306player.KugouAccountSheet { sheet=null }
        SettingsSheet.Guide -> com.qingyin.a306player.WelcomeGuide { sheet=null }
        SettingsSheet.About -> FullFrostedDialog("关于 Musik",{sheet=null}) {
            Icon(painterResource(R.drawable.ic_home_library),null,tint=LocalGlassPalette.current.text,modifier=Modifier.align(Alignment.CenterHorizontally).size(52.dp))
            Text("Musik",color=LocalGlassPalette.current.text,fontSize=30.sp,fontWeight=FontWeight.Bold,modifier=Modifier.align(Alignment.CenterHorizontally).padding(top=12.dp))
            Text("版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）",color=LocalGlassPalette.current.secondary,fontSize=16.sp,modifier=Modifier.align(Alignment.CenterHorizontally).padding(top=8.dp))
            DialogAction("查看新手引导", Modifier.fillMaxWidth()) { sheet = SettingsSheet.Guide }
            Text("Designed by liam",color=LocalGlassPalette.current.secondary,fontSize=12.sp,modifier=Modifier.align(Alignment.CenterHorizontally).padding(top=18.dp))
            Text("Powered by Codex & DeepSeek",color=LocalGlassPalette.current.secondary.copy(alpha=.8f),fontSize=12.sp,modifier=Modifier.align(Alignment.CenterHorizontally).padding(top=5.dp,bottom=8.dp))
        }
        null -> Unit
    }
    }
}

@Composable private fun SettingsGroup(label:String) {
    Text(label,color=LocalGlassPalette.current.secondary,fontSize=13.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(top=20.dp,bottom=8.dp))
}

@Composable private fun SettingsLine(title:String,detail:String,icon:Int,enabled:Boolean=true,action:()->Unit) {
    val p=LocalGlassPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min=66.dp).mediaPress(enabled=enabled,click=action).padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
        Icon(painterResource(icon),null,tint=p.text,modifier=Modifier.size(24.dp))
        Column(Modifier.weight(1f).padding(horizontal=16.dp)) {
            Text(title,color=p.text,fontSize=17.sp,fontWeight=FontWeight.Medium)
            Text(detail,color=p.secondary,fontSize=13.sp,modifier=Modifier.padding(top=3.dp))
        }
        Text("›",color=p.secondary,fontSize=24.sp)
    }
}

@Composable private fun ChoiceDialog(title:String,options:List<String>,selected:Int,dismiss:()->Unit,select:(Int)->Unit) {
    FullFrostedDialog(title,dismiss) {
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed {index,label->
                ChoiceButton(label,index==selected){select(index)}
            }
        }
    }
}

@Composable internal fun DialogAction(label:String,modifier:Modifier=Modifier,selected:Boolean=false,
    enabled:Boolean=true,icon:Int?=null,check:Boolean=false,detail:String?=null,click:()->Unit) {
    val p=LocalGlassPalette.current
    val tint=when { !enabled->p.secondary.copy(alpha=.55f); selected->p.accent; else->p.text }
    Row(modifier.clip(RoundedCornerShape(16.dp)).background(if(selected) p.accent.copy(alpha=.18f) else p.text.copy(alpha=.075f))
        .mediaPress(enabled=enabled,shape=RoundedCornerShape(16.dp),click=click)
        .heightIn(min=48.dp).padding(horizontal=14.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=if(check || icon!=null) Arrangement.Start else Arrangement.Center) {
        if(icon!=null) {Icon(painterResource(icon),null,Modifier.size(20.dp),tint=tint); Spacer(Modifier.width(12.dp))}
        Column(Modifier.then(if(check) Modifier.weight(1f) else Modifier)) {
            Text(label, color=tint, fontSize=15.sp, lineHeight=20.sp)
            if(!detail.isNullOrBlank()) Text(detail, color=p.secondary, fontSize=12.sp, maxLines=1,
                overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        if(check && selected) Icon(painterResource(R.drawable.ic_glass_check),null,Modifier.size(20.dp),tint=tint)
    }
}
@Composable internal fun ChoiceButton(label:String,selected:Boolean=false,click:()->Unit) {
    DialogAction(label,Modifier.fillMaxWidth().semantics {contentDescription=if(selected) "$label，已选" else label},
        selected=selected,check=true,click=click)
}

/** In-page sheet: the page list is blurred by its parent; no Dialog dim. */
@Composable internal fun FullFrostedDialog(title:String,dismiss:()->Unit,scrollContent:Boolean=true,maxBodyHeight:androidx.compose.ui.unit.Dp=430.dp,centered:Boolean=false,content:@Composable ColumnScope.()->Unit) {
    if (!centered && LocalBrowserMenus.current != null) {
        BrowserPopover(dismiss, title=title, scrollContent=scrollContent) {
            CompositionLocalProvider(LocalSettingsDialog provides true) { content() }
        }
        return
    }
    val p=LocalGlassPalette.current
    val motion=com.qingyin.a306player.ui.PodMotion.enabled(LocalView.current)
    BackHandler(onBack = dismiss)
    var entered by remember {mutableStateOf(false)}
    LaunchedEffect(Unit) { entered=true }
    val progress by animateFloatAsState(if(entered)1f else 0f,tween(if(motion)240 else 0),label="floating full sheet")
    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
        .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,onClick=dismiss),contentAlignment=Alignment.Center) {
        val compact = maxHeight < 290.dp
        ReadableGlassPanel(Modifier.padding(horizontal=16.dp, vertical=if(compact) 4.dp else 16.dp).widthIn(max=420.dp).fillMaxWidth()
            .graphicsLayer {alpha=.78f+.22f*progress;scaleX=.97f+.03f*progress;scaleY=scaleX}
            .clickable(interactionSource=remember{MutableInteractionSource()},indication=null){}) {
            Column(Modifier.fillMaxWidth().padding(horizontal=if(compact) 16.dp else 20.dp, vertical=if(compact) 6.dp else 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(bottom=if(compact) 2.dp else 12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(title,color=p.text,fontSize=19.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                    GlassIconButton(R.drawable.ic_glass_close,"关闭",dismiss)
                }
                Column(Modifier.fillMaxWidth().heightIn(max=maxBodyHeight).then(if(scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier), verticalArrangement=Arrangement.spacedBy(if(compact) 3.dp else 8.dp)) {
                    CompositionLocalProvider(LocalSettingsDialog provides true) { content() }
                }
            }
        }
    }
}

// Record only the finished panel material. Controls inside sample this sibling layer,
// so a lens on a shortcut or form field cannot reveal the unshaded album underneath.
@Composable internal fun ReadableGlassPanel(modifier: Modifier, content: @Composable () -> Unit) {
    val material = rememberLayerBackdrop { drawContent() }
    val base = LocalGlassPalette.current
    val readable = remember(base) { base.copy(
        secondary = if (base.dark) Color(0xFFCECED3) else Color(0xFF404953),
        error = if (base.dark) Color(0xFFFFA5AA) else Color(0xFF971B31)
    ) }
    Box(modifier.clip(RoundedCornerShape(28.dp))) {
        Spacer(Modifier.matchParentSize().layerBackdrop(material).then(frostedDialogMaterial()))
        CompositionLocalProvider(LocalPageBackdrop provides material, LocalGlassPalette provides readable) { content() }
    }
}

@Composable internal fun frostedDialogMaterial(): Modifier {
    val source=LocalPageBackdrop.current
    val tint=if(LocalGlassPalette.current.dark) Color(0xFF17171B) else Color(0xFFF9F9FB)
    val shape=RoundedCornerShape(28.dp)
    val browser=LocalBrowserMenus.current!=null
    return if(source!=null) Modifier.drawBackdrop(source,shape={shape},effects={vibrancy();blur((if(browser) 12.dp else 16.dp).toPx());if(browser) lens(9.dp.toPx(),13.dp.toPx())},
        shadow=null,onDrawSurface={drawRect(GlassOpacity.tint(tint, GlassTreatment.Panel))})
    else Modifier.background(tint.copy(alpha=.94f),shape)
}

internal val LocalSettingsDialog=compositionLocalOf {false}

internal class DialogSlot {
    var body by mutableStateOf<(@Composable ()->Unit)?>(null)
}
internal val LocalDialogSlot=compositionLocalOf<DialogSlot?> {null}

/** Home renders its sheet above both the scrolling page and the persistent dock. */
@Composable internal fun DialogHost(open:Boolean,content:@Composable ()->Unit,dialog:@Composable ()->Unit) {
    val slot=LocalDialogSlot.current
    val active=com.qingyin.a306player.LocalBrowserPageActive.current
    if(slot!=null) {
        val latest=rememberUpdatedState(dialog)
        val render:@Composable ()->Unit=remember { {latest.value.invoke()} }
        DisposableEffect(open,active,slot) {
            if(open && active) slot.body=render
            onDispose {if(slot.body===render) slot.body=null}
        }
        content()
    } else {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().then(if(open) Modifier.blur(6.dp).clearAndSetSemantics {} else Modifier)){content()}
            if(open) dialog()
        }
    }
}
