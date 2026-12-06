package com.qingyin.a306player.audio

import android.content.Context
import android.content.SharedPreferences

/** Settings bridge only. No system audio effect is attached to the high-resolution session. */
class EqualizerController(private val context: Context) {
    private val preferences = context.getSharedPreferences("qingyin-equalizer", Context.MODE_PRIVATE)
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key != "status") apply() }
    init { preferences.registerOnSharedPreferenceChangeListener(listener); apply() }
    fun attach(@Suppress("UNUSED_PARAMETER") audioSessionId: Int) = Unit
    private fun apply() {
        val config = EqualizerSettings.load(context)
        EqualizerRuntime.config = config
        if (EqualizerRuntime.integerMode) {
            EqualizerSettings.setStatus(context, "整数输出模式 · 未应用均衡/浮点转换\n24bit 曲目可能被平台降位，见音频诊断")
            return
        }
        val active = config.enabled && config.bandsMb.any { it != 0 }
        val margin = if (active) EqualizerDsp.estimateHeadroomDb(config.bandsMb) else 0.0
        val marginText = String.format(java.util.Locale.ROOT, "%.1f", margin)
        EqualizerSettings.setStatus(context, if (active)
            "浮点十段调音 · " + if (margin > 0.0)
                "峰值预衰减 $marginText dB（按 48 kHz 估算）\n切换时平滑过渡；只有存在提升时才衰减。"
            else
                "无预衰减（所有频段均为衰减或平直）\n切换时平滑过渡，不改变总响度。"
        else "原声模式 · 不施加均衡、不归一化\n应用层仍为浮点输出；系统重采样见诊断")
    }
    fun close() = preferences.unregisterOnSharedPreferenceChangeListener(listener)
}
