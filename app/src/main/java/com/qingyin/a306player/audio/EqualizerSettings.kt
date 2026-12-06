package com.qingyin.a306player.audio

import android.content.Context

data class EqualizerConfig(
    val enabled: Boolean,
    val bandsMb: IntArray,
    val activePreset: String
)

object EqualizerSettings {
    const val BAND_COUNT = 10
    val FREQUENCIES_HZ = intArrayOf(31, 62, 125, 250, 500, 1_000, 2_000, 4_000, 8_000, 16_000)

    // A restrained IE 300 starting point, not a measurement or an official Sony profile.
    val IE300_REFERENCE_MB = intArrayOf(-100, -150, -200, -100, 0, 0, 0, -100, -200, -150)
    val FLAT_MB = IntArray(BAND_COUNT)

    private const val PREFS = "qingyin-equalizer"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_BANDS = "bands"
    private const val KEY_CUSTOM_BANDS = "customBands"
    private const val KEY_PRESET = "preset"
    private const val KEY_STATUS = "status"

    fun load(context: Context): EqualizerConfig {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val bands = IntArray(BAND_COUNT) { index -> preferences.getInt("$KEY_BANDS.$index", 0) }
        return EqualizerConfig(
            enabled = preferences.getBoolean(KEY_ENABLED, false),
            bandsMb = bands,
            activePreset = preferences.getString(KEY_PRESET, PRESET_CUSTOM) ?: PRESET_CUSTOM
        )
    }

    fun setEnabled(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()

    fun setBand(context: Context, index: Int, millibels: Int) {
        require(index in 0 until BAND_COUNT)
        val bounded = millibels.coerceIn(-1_200, 1_200)
        prefs(context).edit()
            .putInt("$KEY_BANDS.$index", bounded)
            .putInt("$KEY_CUSTOM_BANDS.$index", bounded)
            .putString(KEY_PRESET, PRESET_CUSTOM)
            .apply()
    }

    fun applyPreset(context: Context, bands: IntArray) {
        require(bands.size == BAND_COUNT)
        prefs(context).edit().apply {
            bands.forEachIndexed { index, value -> putInt("$KEY_BANDS.$index", value.coerceIn(-1_200, 1_200)) }
            putString(KEY_PRESET, if (bands.contentEquals(IE300_REFERENCE_MB)) PRESET_IE300 else PRESET_FLAT)
            putBoolean(KEY_ENABLED, true)
        }.apply()
    }

    fun applyCustom(context: Context) {
        val preferences = prefs(context)
        preferences.edit().apply {
            for (index in 0 until BAND_COUNT) {
                putInt("$KEY_BANDS.$index", preferences.getInt("$KEY_CUSTOM_BANDS.$index", 0))
            }
            putString(KEY_PRESET, PRESET_CUSTOM)
            putBoolean(KEY_ENABLED, true)
        }.apply()
    }

    fun saveCustom(context: Context) {
        val preferences = prefs(context)
        preferences.edit().apply {
            for (index in 0 until BAND_COUNT) {
                putInt("$KEY_CUSTOM_BANDS.$index", preferences.getInt("$KEY_BANDS.$index", 0))
            }
            putString(KEY_PRESET, PRESET_CUSTOM)
        }.apply()
    }

    fun status(context: Context): String = prefs(context).getString(KEY_STATUS, null)
        ?: "原声模式 · 等待播放器连接"

    fun setStatus(context: Context, status: String) = prefs(context).edit().putString(KEY_STATUS, status).apply()

    const val PRESET_IE300 = "ie300"
    const val PRESET_FLAT = "flat"
    const val PRESET_CUSTOM = "custom"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
