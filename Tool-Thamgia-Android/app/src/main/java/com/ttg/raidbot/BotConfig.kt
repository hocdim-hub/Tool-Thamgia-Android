package com.ttg.raidbot

import android.content.Context

object BotConfig {
    private const val PREF_NAME = "ttg_bot_config"
    private const val KEY_SPEED = "speed"
    private const val KEY_AUTO_CLAIM = "auto_claim"
    private const val KEY_AUTO_SCROLL = "auto_scroll"

    val SPEED_INTERVALS_MS = mapOf(
        "Nhanh" to 1200L,
        "Vừa" to 3000L,
        "Chậm" to 5000L,
    )

    fun getSpeed(context: Context): String {
        val v = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SPEED, "Vừa") ?: "Vừa"
        return if (SPEED_INTERVALS_MS.containsKey(v)) v else "Vừa"
    }

    fun setSpeed(context: Context, speed: String) {
        if (!SPEED_INTERVALS_MS.containsKey(speed)) return
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SPEED, speed)
            .apply()
        BotState.speedName = speed
    }

    fun isAutoClaim(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_CLAIM, true)
    }

    fun setAutoClaim(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_CLAIM, enabled)
            .apply()
        BotState.autoClaim = enabled
    }

    fun isAutoScroll(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_SCROLL, true)
    }

    fun setAutoScroll(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_SCROLL, enabled)
            .apply()
        BotState.autoScroll = enabled
    }
}
