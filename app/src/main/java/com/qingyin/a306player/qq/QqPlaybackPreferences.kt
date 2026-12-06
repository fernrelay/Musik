package com.qingyin.a306player.qq

import android.content.Context
import com.qingyin.qqmusic.QqFileType

/** Same preference file as Activity.getPreferences, usable before the account UI opens. */
object QqPlaybackPreferences {
    fun preferences(context:Context):android.content.SharedPreferences {
        val name=QqVerificationActivity::class.java.name
        val local=if(name.startsWith(context.packageName+".")) name.removePrefix(context.packageName+".") else name
        return context.getSharedPreferences(local,Context.MODE_PRIVATE)
    }
    fun setQuality(context: Context, quality: QqFileType, lossless: Boolean) {
        preferences(context).edit().putBoolean("qualityDefaultFlac", true)
            .putString("quality", quality.name).putBoolean("losslessOnly", lossless).apply()
        QqPlaybackPolicy.losslessOnly = lossless
    }

    fun losslessOnly(context:Context)=preferences(context).getBoolean("losslessOnly",false)
    fun quality(context:Context):QqFileType {
        val prefs=preferences(context)
        if(losslessOnly(context) || !prefs.getBoolean("qualityDefaultFlac",false)) return QqFileType.FLAC
        return runCatching {QqFileType.valueOf(prefs.getString("quality","FLAC")!!)}.getOrDefault(QqFileType.FLAC)
    }
}
