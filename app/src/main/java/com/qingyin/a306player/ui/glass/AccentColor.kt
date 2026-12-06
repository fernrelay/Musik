package com.qingyin.a306player.ui.glass

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** App-wide accent override. Stored as ARGB so legacy View chrome can use it too. */
object AccentColor {
    private const val PREFS = "musik-appearance"
    private const val KEY_ACCENT = "accent_argb"
    private const val KEY_RECENT = "recent_accents"
    private const val MAX_RECENT = 8

    private val mutable = MutableStateFlow<Int?>(null)
    val state: StateFlow<Int?> = mutable.asStateFlow()

    fun initialize(context: Context) {
        if (mutable.value == null) mutable.value = saved(context)
    }

    fun saved(context: Context): Int? =
        prefs(context).getInt(KEY_ACCENT, 0).takeIf { it != 0 }

    fun recents(context: Context): List<Int> =
        prefs(context).getString(KEY_RECENT, "").orEmpty()
            .split(',')
            .mapNotNull { it.toLongOrNull(16)?.toInt() }
            .filter { it != 0 }
            .distinct()
            .take(MAX_RECENT)

    fun set(context: Context, color: Color) {
        val argb = color.toArgb()
        if (argb == 0) return
        val next = (listOf(argb) + recents(context)).distinct().take(MAX_RECENT)
        prefs(context).edit()
            .putInt(KEY_ACCENT, argb)
            .putString(KEY_RECENT, next.joinToString(",") { Integer.toHexString(it) })
            .apply()
        mutable.value = argb
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_ACCENT).apply()
        mutable.value = null
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
