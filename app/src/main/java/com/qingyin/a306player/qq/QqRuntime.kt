package com.qingyin.a306player.qq

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.qingyin.qqmusic.*

object QqRuntime {
    @Volatile private var instance: QqMusicClient? = null
    fun client(context: Context): QqMusicClient = instance ?: synchronized(this) {
        instance ?: run {
            val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
            val open = "qingyin-${id.takeLast(16)}"
            QqMusicClient(QqDeviceProfile(id, open, "$open-2", Build.MODEL, Build.BRAND,
                Build.MANUFACTURER, Build.PRODUCT, Build.DEVICE, Build.BOARD, Build.VERSION.RELEASE,
                Build.VERSION.SDK_INT, Build.VERSION.INCREMENTAL, Build.FINGERPRINT,
                System.getProperty("os.version").orEmpty(), Build.HOST, Build.VERSION.SDK_INT))
        }.also { instance = it }
    }
}
