package com.nexkey.app.keyboard

import android.content.Context
import android.content.SharedPreferences

/** Keyboard ke colors. App aur keyboard dono yahi use karte hain. Colors ARGB hain. */
data class KeyboardTheme(
    val name: String,
    val background: Int,
    val key: Int,
    val special: Int,
    val text: Int,
    val muted: Int,
    val accent: Int,
    val onAccent: Int
)

object KeyboardThemes {
    private fun c(value: Long) = value.toInt()

    // Pehle teen ka order purani settings jaisa hi hai.
    val all = listOf(
        KeyboardTheme("Purple", c(0xFF0F0E17), c(0xFF25232F), c(0xFF191722),
            c(0xFFF5F3FF), c(0xFF9D99B3), c(0xFF9B7BFF), c(0xFF140D2B)),
        KeyboardTheme("AMOLED", c(0xFF000000), c(0xFF191919), c(0xFF0D0D0D),
            c(0xFFFFFFFF), c(0xFF8E8E8E), c(0xFF7CF2C6), c(0xFF00261A)),
        KeyboardTheme("Light", c(0xFFE9EBF1), c(0xFFFFFFFF), c(0xFFD3D7E3),
            c(0xFF1B1C22), c(0xFF646877), c(0xFF5B4BD6), c(0xFFFFFFFF)),
        KeyboardTheme("Ocean", c(0xFF08151F), c(0xFF142B3B), c(0xFF0E202D),
            c(0xFFEAF7FF), c(0xFF86A8BD), c(0xFF4CC9F0), c(0xFF032230)),
        KeyboardTheme("Sunset", c(0xFF1C1014), c(0xFF35202A), c(0xFF271820),
            c(0xFFFFF1F0), c(0xFFBF9A9E), c(0xFFFF8A65), c(0xFF2E0D03))
    )
}

class KeyboardPrefs(context: Context) {

    companion object {
        const val MIN_SCALE = 70
        const val MAX_SCALE = 140
    }

    val raw: SharedPreferences =
        context.getSharedPreferences("nexkey", Context.MODE_PRIVATE)

    var themeIndex: Int
        get() = raw.getInt("theme", 0).coerceIn(0, KeyboardThemes.all.lastIndex)
        set(value) = raw.edit().putInt("theme", value).apply()

    val theme: KeyboardTheme get() = KeyboardThemes.all[themeIndex]

    /** 0 = chhota, 1 = medium, 2 = bada */
    var keySize: Int
        get() = raw.getInt("keySize", 1).coerceIn(0, 2)
        set(value) = raw.edit().putInt("keySize", value).apply()

    /** Resize se set hota hai, percent mein. */
    var keyScale: Int
        get() = raw.getInt("keyScale", 100).coerceIn(MIN_SCALE, MAX_SCALE)
        set(value) = raw.edit()
            .putInt("keyScale", value.coerceIn(MIN_SCALE, MAX_SCALE))
            .apply()

    var numberRow: Boolean
        get() = raw.getBoolean("numberRow", false)
        set(value) = put("numberRow", value)

    var haptics: Boolean
        get() = raw.getBoolean("haptics", true)
        set(value) = put("haptics", value)

    var sound: Boolean
        get() = raw.getBoolean("sound", false)
        set(value) = put("sound", value)

    var suggestions: Boolean
        get() = raw.getBoolean("suggestions", true)
        set(value) = put("suggestions", value)

    var autocorrect: Boolean
        get() = raw.getBoolean("autocorrect", true)
        set(value) = put("autocorrect", value)

    var glideTyping: Boolean
        get() = raw.getBoolean("glideTyping", true)
        set(value) = put("glideTyping", value)

    var personalization: Boolean
        get() = raw.getBoolean("personalizationEnabled", true)
        set(value) {
            put("personalizationEnabled", value)
            if (!value) deleteLearned()
        }

    var clipboardHistory: Boolean
        get() = raw.getBoolean("clipboardHistoryEnabled", false)
        set(value) {
            put("clipboardHistoryEnabled", value)
            if (!value) deleteClips()
        }

    var clipLimit: Int
        get() = raw.getInt("clipLimit", 20)
        set(value) = raw.edit().putInt("clipLimit", value).apply()

    var clipExpiryHours: Int
        get() = raw.getInt("clipExpiryHours", 1)
        set(value) = raw.edit().putInt("clipExpiryHours", value).apply()

    /** Badalne par keyboard apni memory se bhi learned data hata deta hai. */
    val clearToken: Long get() = raw.getLong("clearLearnedToken", 0L)

    fun deleteLearned() {
        raw.edit()
            .remove("learned_secure")
            .remove("learned")
            .putLong("clearLearnedToken", System.currentTimeMillis())
            .apply()
    }

    fun deleteClips() {
        raw.edit()
            .remove("clipboard_history_secure")
            .remove("clipboard_history")
            .apply()
    }

    private fun put(key: String, value: Boolean) =
        raw.edit().putBoolean(key, value).apply()
}