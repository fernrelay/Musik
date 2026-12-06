package com.qingyin.a306player.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import kotlin.math.abs

/** The cover, atmosphere and controls share a clock. Reversing starts at the last drawn frame. */
internal class SleeveMotion(
    private val sleeve:View, private val wallpaper:View, private val controls:List<View>,
    private val origin:Rect, private val sheet:View, private val onClosed:()->Unit
) {
    private var animator:ValueAnimator?=null
    private var progress=0f
    private val destination=Rect()
    private var target=1f
    private var dragStart=Float.NaN

    init {
        sleeve.alpha=0f
        wallpaper.alpha=0f
        controls.forEach {it.alpha=0f}
        var parent=sleeve.parent as? ViewGroup
        while(parent!=null) {
            parent.clipChildren=false
            parent.clipToPadding=false
            parent=parent.parent as? ViewGroup
        }
    }

    fun open(animated:Boolean=true) {
        val xy=IntArray(2)
        sleeve.getLocationOnScreen(xy)
        destination.set(xy[0],xy[1],xy[0]+sleeve.width,xy[1]+sleeve.height)
        sleeve.pivotX=0f
        sleeve.pivotY=0f
        CoverTransition.showSource(false)
        sheet.pivotX=sheet.width*.5f
        sheet.pivotY=0f
        val radius=22f*sleeve.resources.displayMetrics.density
        sheet.outlineProvider=object:android.view.ViewOutlineProvider(){
            override fun getOutline(view:View,outline:android.graphics.Outline){
                outline.setRoundRect(0,0,view.width,view.height,radius)
            }
        }
        frame(if(animated) 0f else 1f)
        if(animated && target>0f) animateTo(1f) else if(target==0f) onClosed()
    }

    fun drag(fraction:Float) {
        if(destination.isEmpty) return
        if(dragStart.isNaN()) {
            animator?.removeAllListeners()
            animator?.cancel()
            dragStart=progress
        }
        frame((dragStart-fraction).coerceIn(0f,1f))
    }

    fun release(cancelled:Boolean=false,velocity:Float=0f) {
        if(dragStart.isNaN()) return
        val dismiss=!cancelled && (dragStart-progress>.16f || progress<.45f || velocity>1000f*sleeve.resources.displayMetrics.density)
        dragStart=Float.NaN
        animateTo(if(dismiss) 0f else 1f)
    }

    fun finishOpening() {
        if (target != 1f || progress == 1f || destination.isEmpty) return
        animator?.cancel()
        frame(1f)
    }

    fun close() {
        if(target==0f) return
        target=0f
        if(destination.isEmpty) onClosed() else animateTo(0f)
    }

    private fun animateTo(end:Float) {
        animator?.removeAllListeners()
        animator?.cancel()
        target=end
        animator=ValueAnimator.ofFloat(progress,end).apply {
            duration=if(PodMotion.enabled(sheet)) (395L*abs(end-progress)).toLong().coerceAtLeast(1) else 0L
            interpolator=PathInterpolator(.23f,.05f,.18f,1f)
            addUpdateListener {frame(it.animatedValue as Float)}
            addListener(object:AnimatorListenerAdapter(){
                override fun onAnimationEnd(animation:Animator) {if(end==0f) {CoverTransition.showSource(true);onClosed()}}
            })
            start()
        }
    }

    private fun frame(p:Float) {
        progress=p
        val collapsed=1f-p
        val sheetScale=1f-.06f*collapsed
        val slide=collapsed*(origin.top-destination.top*.45f)
        sheet.scaleX=sheetScale
        sheet.scaleY=sheetScale
        sheet.translationY=slide
        sheet.clipToOutline=p<.985f
        // The first half follows the finger as one sheet. Near the dock the sleeve
        // converges on the original thumbnail in screen coordinates.
        val morph=((.57f-p)/.57f).coerceIn(0f,1f).let {it*it*(3f-2f*it)}
        val leftInset=sheet.width*(1-sheetScale)/2f
        sleeve.pivotX=0f;sleeve.pivotY=0f
        sleeve.scaleX=1f+morph*(origin.width()/(destination.width()*sheetScale)-1f)
        sleeve.scaleY=1f+morph*(origin.height()/(destination.height()*sheetScale)-1f)
        sleeve.translationX=morph*((origin.left-leftInset)/sheetScale-destination.left)
        sleeve.translationY=morph*((origin.top-slide)/sheetScale-destination.top)
        sleeve.alpha=1f
        wallpaper.alpha=(p/.31f).coerceIn(0f,1f)
        val reveal=(p/.51f).coerceIn(0f,1f)
        controls.forEach {it.alpha=reveal;it.translationY=0f}
    }

    fun dispose() {
        CoverTransition.showSource(true)
        animator?.removeAllListeners()
        animator?.cancel()
    }
}
