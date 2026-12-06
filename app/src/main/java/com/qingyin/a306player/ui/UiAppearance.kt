package com.qingyin.a306player.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

object UiAppearance {
    fun prefs(context: Context) = context.getSharedPreferences("qingyin-ui", Context.MODE_PRIVATE)
    fun apply(context: Context) {
        // Android 14 rejects setApplicationNightMode from a standard activity that was launched
        // into the HOME task ("Can't change activity type once set"). The home activity applies
        // the saved mode on cold start; other pages must never crash over a theme preference.
        runCatching {
            context.getSystemService(UiModeManager::class.java).setApplicationNightMode(
                when (prefs(context).getInt("theme", 2)) {
                    1 -> UiModeManager.MODE_NIGHT_NO
                    2 -> UiModeManager.MODE_NIGHT_YES
                    else -> UiModeManager.MODE_NIGHT_AUTO
                })
        }
    }
    fun setTheme(context: Context, mode: Int) {
        prefs(context).edit().putInt("theme", mode).apply()
        runCatching { apply(context) }
    }
    fun animate(view: View) {
        PodMotion.fade(view)
    }
    fun actionFeedback(view: View) {
        val value=android.util.TypedValue()
        if(view.context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,value,true))
            view.setBackgroundResource(value.resourceId)
    }
    fun hideSystemBars(activity: Activity, root: View) {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        WindowInsetsControllerCompat(activity.window, root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.statusBars())
            show(WindowInsetsCompat.Type.navigationBars())
        }
    }

    /** Edge-to-edge home: keep the transparent status bar visible over the glass. */
    fun showStatusBar(activity: Activity, root: View, darkCanvas: Boolean = false) {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        activity.window.statusBarColor = android.graphics.Color.TRANSPARENT
        val light = !darkCanvas && activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK !=
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(activity.window, root).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
            show(WindowInsetsCompat.Type.statusBars())
            show(WindowInsetsCompat.Type.navigationBars())
        }
    }
    fun window(activity: Activity, root: View, fullscreen: Boolean = true, horizontalDp: Int = 16, applyInsets: Boolean = true) {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        activity.window.attributes = activity.window.attributes.apply {
            layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        activity.window.statusBarColor = android.graphics.Color.TRANSPARENT
        activity.window.navigationBarColor = android.graphics.Color.TRANSPARENT
        activity.window.navigationBarDividerColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= 29) activity.window.isNavigationBarContrastEnforced = false
        val controls = WindowInsetsControllerCompat(activity.window, root)
        val light = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
        controls.isAppearanceLightStatusBars = light
        controls.isAppearanceLightNavigationBars = light
        controls.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (fullscreen) {
            controls.hide(WindowInsetsCompat.Type.statusBars())
            // Keep the transparent gesture pill visible so Walkman's back/home/recents gestures
            // are discoverable and handled by the system.
            controls.show(WindowInsetsCompat.Type.navigationBars())
        } else controls.show(WindowInsetsCompat.Type.systemBars())
        val horizontal = (horizontalDp * activity.resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            val gestures = insets.getInsets(WindowInsetsCompat.Type.systemGestures() or WindowInsetsCompat.Type.mandatorySystemGestures())
            if(applyInsets) view.setPadding(horizontal + safe.left, safe.top, horizontal + safe.right, maxOf(safe.bottom, gestures.bottom))
            else view.setPadding(0,0,0,0)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }
}
