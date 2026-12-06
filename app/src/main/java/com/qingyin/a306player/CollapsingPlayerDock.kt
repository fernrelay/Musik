package com.qingyin.a306player

import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.qingyin.a306player.ui.glass.*
import com.qingyin.a306player.ui.glass.liquid.*

@Composable internal fun CollapsingPlayerDock(
    modifier:Modifier, compact:Boolean, motion:Boolean, page:Int, names:List<String>, icons:List<Int>,
    select:(Int)->Unit, expand:()->Unit, search:()->Unit, title:String, artist:String,
    art:ImageBitmap?, playing:Boolean, hasItem:Boolean, open:()->Unit, toggle:()->Unit, next:()->Unit,
) {
    val progress by animateFloatAsState(if(compact) 1f else 0f,
        animationSpec=tween(if(motion) 285 else 0,easing=FastOutSlowInEasing),label="dock collapse")
    val palette=LocalGlassPalette.current
    val backdrop=checkNotNull(LocalPageBackdrop.current)
    val selectedPage by rememberUpdatedState(page)
    val current=remember { {selectedPage} }
    BoxWithConstraints(modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal+WindowInsetsSides.Bottom))
        .padding(start=19.dp,end=19.dp,bottom=8.dp).widthIn(max=500.dp).fillMaxWidth()
        .height(118.dp-68.dp*progress)) {
        val width=maxWidth
        val circle=49.dp
        val gutter=if(width<290.dp) 5.dp else 12.dp
        val margin=(circle+gutter)*progress
        val railAlpha=(1f-progress*2.2f).coerceIn(0f,1f)
        val circleAlpha=((progress-.22f)/.78f).coerceIn(0f,1f)
        if(railAlpha>0f) {
            Box(Modifier.align(Alignment.BottomStart).width(width-(width-circle)*progress)
                .height(61.dp-12.dp*progress).graphicsLayer {alpha=railAlpha; clip=progress>0f; shape=CircleShape}) {
                val tabs:@Composable RowScope.()->Unit={
                    names.forEachIndexed { index,label ->
                        val color=if(!motion && index==page) palette.accent else palette.text
                        LiquidBottomTab(onClick={select(index)},modifier=Modifier.semantics {
                            contentDescription="切换到$label";selected=page==index
                        }) {
                            Icon(painterResource(icons[index]),null,Modifier.size(25.dp),tint=color)
                            Text(label,color=color,fontSize=11.sp,fontWeight=FontWeight.SemiBold,maxLines=1,
                                style=androidx.compose.ui.text.TextStyle(shadow=androidx.compose.ui.graphics.Shadow(
                                    if (palette.dark) androidx.compose.ui.graphics.Color.Black.copy(alpha=.65f)
                                    else androidx.compose.ui.graphics.Color.White.copy(alpha=.90f), blurRadius=2.5f)))
                        }
                    }
                }
                if(motion) LiquidBottomTabs(current,select,backdrop,names.size,modifier=Modifier.requiredWidth(width),height=61.dp,treatment=GlassTreatment.Navigation,content=tabs)
                else LiquidGlassSurface(Modifier.requiredWidth(width).height(61.dp),treatment=GlassTreatment.Navigation,blurRadius=1.25.dp) {
                    Row(Modifier.fillMaxSize().padding(4.dp),content=tabs)
                }
            }
        }
        if(circleAlpha>0f) {
            DockCircle(if(page==2) icons[1] else icons[page],"展开导航",page!=2,Modifier.align(Alignment.BottomStart)
                .graphicsLayer {alpha=circleAlpha;scaleX=.8f+.2f*progress;scaleY=scaleX},expand)
            DockCircle(R.drawable.ic_glass_search,if(page==1) "搜索资料库" else "搜索",page==2,Modifier.align(Alignment.BottomEnd)
                .graphicsLayer {alpha=circleAlpha;scaleX=.8f+.2f*progress;scaleY=scaleX},search)
        }
        Box(Modifier.align(Alignment.TopCenter).width(width-2*margin)) {
            MiniPlayer(title,artist,art,playing,hasItem,open,toggle,next,progress)
        }
    }
}

@Composable private fun DockCircle(icon:Int,label:String,selected:Boolean,modifier:Modifier,click:()->Unit) {
    val p=LocalGlassPalette.current
    LiquidGlassSurface(modifier.size(49.dp),shape=CircleShape,treatment=GlassTreatment.Navigation,blurRadius=1.25.dp,
        interactionModifier=Modifier.clip(CircleShape).clickable(onClick=click)) {
        Icon(painterResource(icon),label,Modifier.align(Alignment.Center).size(25.dp),tint=if(selected)p.accent else p.text)
    }
}
