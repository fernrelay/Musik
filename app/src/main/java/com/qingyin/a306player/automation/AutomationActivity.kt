package com.qingyin.a306player.automation

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import com.qingyin.a306player.ui.glass.GlassTheme
import com.qingyin.a306player.ui.glass.LocalGlassPalette

/** Direct notification destination; no dependency on the parent's navigation state. */
class AutomationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            GlassTheme {
                Box(Modifier.fillMaxSize().background(LocalGlassPalette.current.background).safeDrawingPadding()) {
                    AutomationSheet { finish() }
                }
            }
        }
    }
}
