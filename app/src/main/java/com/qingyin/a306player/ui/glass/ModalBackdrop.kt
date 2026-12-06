package com.qingyin.a306player.ui.glass

import android.app.Activity
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.*
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** A menu samples one composed frame, including the Dock. It never holds a reference to a live page layer. */
private class WindowFrame(val pixels:ImageBitmap,val dimensions:IntSize) : Backdrop {
    override val isCoordinatesDependent=true
    override fun DrawScope.drawBackdrop(density:Density,coordinates:LayoutCoordinates?,layerBlock:(GraphicsLayerScope.()->Unit)?) {
        if(coordinates?.isAttached!=true) return
        val origin=coordinates.positionInWindow()
        drawImage(pixels,dstSize=dimensions,dstOffset=IntOffset(-origin.x.roundToInt(),-origin.y.roundToInt()))
    }
}

@Composable internal fun rememberModalBackdrop(fallback:Backdrop):Backdrop? {
    val view=LocalView.current
    return produceState<Backdrop?>(null,view) {
        val activity=generateSequence(view.context){(it as? ContextWrapper)?.baseContext}.filterIsInstance<Activity>().firstOrNull()
        val root=activity?.window?.decorView
        if(activity==null || root==null || root.width<=0 || root.height<=0) {value=fallback;return@produceState}
        val size=IntSize(root.width,root.height)
        val image=Bitmap.createBitmap((size.width/3).coerceAtLeast(1),(size.height/3).coerceAtLeast(1),Bitmap.Config.ARGB_8888)
        val captured=suspendCancellableCoroutine<Boolean> {waiting->
            try {
                PixelCopy.request(activity.window,image,{result->if(waiting.isActive) waiting.resume(result==PixelCopy.SUCCESS)},Handler(Looper.getMainLooper()))
            } catch(_:IllegalArgumentException){waiting.resume(false)}
        }
        value=if(captured) WindowFrame(image.asImageBitmap(),size) else fallback
    }.value
}
