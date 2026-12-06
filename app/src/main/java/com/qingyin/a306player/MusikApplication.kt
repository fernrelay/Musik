package com.qingyin.a306player

import android.app.Application
import com.qingyin.a306player.ui.UiAppearance

/** Applies the saved Musik appearance before the first window is inflated. */
class MusikApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        UiAppearance.apply(this)
        Thread({
            val oldWeights = "qwen2.5-0.5b-74a4da8c9fdb.gguf"
            java.io.File(noBackupFilesDir, oldWeights).delete()
            java.io.File(noBackupFilesDir, "$oldWeights.part").delete()
        }, "remove-retired-model").start()
    }
}
