package com.qingyin.a306player.ui

/** The two windows share the current thumbnail until the full-size sleeve is ready. */
object CoverTransition {
    const val NAME="musik-album"
    const val EXTRA="musik-cover-transition"
    private var origin=java.lang.ref.WeakReference<android.widget.ImageView>(null)
    fun setSource(view:android.view.View) { origin=java.lang.ref.WeakReference(view as? android.widget.ImageView) }
    fun showSource(visible:Boolean) {
        origin.get()?.let {view->
            if(visible) sleeve.get()?.let(view::setImageBitmap)
            view.alpha=if(visible) 1f else 0f
        }
    }
    private var artworkKey:String?=null
    private var sleeve=java.lang.ref.WeakReference<android.graphics.Bitmap>(null)
    fun rememberArtwork(key:String?,bitmap:android.graphics.Bitmap?) {
        artworkKey=key
        sleeve=java.lang.ref.WeakReference(bitmap)
    }
    fun artwork(key:String?)=if(key!=null && key==artworkKey) sleeve.get() else null
}
