package com.qingyin.a306player.audio

import android.content.Context

/** Output-path preference. The sink format is fixed at service start, so a change takes
 * effect on the next playback service creation ("下次启动播放器生效"). */
object AudioOutputSettings {
    const val PREFS = "qingyin-audio"
    const val KEY_FLOAT_OUTPUT = "floatOutput"

    fun isFloat(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_FLOAT_OUTPUT, true)

    fun setFloat(context: Context, floatOutput: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_FLOAT_OUTPUT, floatOutput)
            .apply()
    }
}
