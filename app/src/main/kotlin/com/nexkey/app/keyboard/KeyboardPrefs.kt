package com.nexkey.app.keyboard

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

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
    val custom = KeyboardTheme(
        "Custom",
        c(0xFF101820), c(0xFF243447), c(0xFF18232F),
        c(0xFFF3F6FA), c(0xFFAAB7C4), c(0xFF49D6B3), c(0xFF06251E)
    )

    // The first six entries retain their original indices for existing installations.
    // These additional ready-made packs let users change the whole keyboard at once.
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
            c(0xFFFFF1F0), c(0xFFBF9A9E), c(0xFFFF8A65), c(0xFF2E0D03)),
        custom,
        KeyboardTheme("Midnight", c(0xFF0A1020), c(0xFF18233A), c(0xFF111A2D),
            c(0xFFEAF0FF), c(0xFF91A0C0), c(0xFF7C9DFF), c(0xFF08132E)),
        KeyboardTheme("Rose", c(0xFF211219), c(0xFF38202C), c(0xFF291923),
            c(0xFFFFF0F4), c(0xFFD0A7B6), c(0xFFFF7AAE), c(0xFF3B1024)),
        KeyboardTheme("Forest", c(0xFF0C1914), c(0xFF1B3026), c(0xFF13251D),
            c(0xFFE8F7EF), c(0xFF9AB8A5), c(0xFF63D69A), c(0xFF092919)),
        KeyboardTheme("Cyberpunk", c(0xFF100D20), c(0xFF24183A), c(0xFF1A1230),
            c(0xFFF8F0FF), c(0xFFB7A4D5), c(0xFFFF4FD8), c(0xFF260B2D)),
        KeyboardTheme("Mint", c(0xFF10201F), c(0xFF1D3532), c(0xFF162A28),
            c(0xFFEFFFFA), c(0xFF9FC7BC), c(0xFF5CE0C1), c(0xFF06352D)),
        KeyboardTheme("Graphite", c(0xFF17191D), c(0xFF292D33), c(0xFF20242A),
            c(0xFFF4F5F7), c(0xFFADB3BD), c(0xFFB4C0D0), c(0xFF151A21)),
        KeyboardTheme("Cherry", c(0xFF1E0C13), c(0xFF351522), c(0xFF28111B),
            c(0xFFFFF0F3), c(0xFFD1A2AD), c(0xFFFF5277), c(0xFF3A0718)),
        KeyboardTheme("Sand", c(0xFF211D17), c(0xFF393226), c(0xFF2C261E),
            c(0xFFFFF6E6), c(0xFFC8B99C), c(0xFFE9B96E), c(0xFF38240B)),
        KeyboardTheme("Lavender", c(0xFF171327), c(0xFF2A2442), c(0xFF201B35),
            c(0xFFF4F0FF), c(0xFFB2A8D0), c(0xFFB69CFF), c(0xFF21103F)),
        KeyboardTheme("Arctic", c(0xFF101B24), c(0xFF203644), c(0xFF172A36),
            c(0xFFEAF8FF), c(0xFF9AB5C3), c(0xFF62D7F2), c(0xFF082B3A))
    )

    val customIndex: Int get() = 5
}

class KeyboardPrefs(context: Context) {

    companion object {
        const val MIN_SCALE = 70
        const val MAX_SCALE = 140
        const val IMPORTED_THEME_BASE = 100
        private const val IMPORTED_THEME_PACKS_KEY = "imported_theme_packs"

        private val IMPORTED_THEME_COMPONENTS = setOf(
            "background", "key", "special", "text", "muted", "accent", "onAccent"
        )

        private val CUSTOM_THEME_COMPONENTS = setOf(
            "background", "key", "special", "text", "muted", "accent", "onAccent"
        )
    }

    val raw: SharedPreferences =
        context.getSharedPreferences("nexkey", Context.MODE_PRIVATE)

    /** Imported theme packs are stored together so users can keep multiple designs. */
    val importedThemes: List<KeyboardTheme>
        get() = loadImportedThemePacks()

    val hasImportedTheme: Boolean
        get() = importedThemes.isNotEmpty()

    var themeIndex: Int
        get() {
            val stored = raw.getInt("theme", 0)
            if (stored >= IMPORTED_THEME_BASE) {
                val importedIndex = stored - IMPORTED_THEME_BASE
                return if (importedIndex in importedThemes.indices) stored else 0
            }
            return stored.coerceIn(0, KeyboardThemes.all.lastIndex)
        }
        set(value) {
            val safeValue = when {
                value >= IMPORTED_THEME_BASE && value - IMPORTED_THEME_BASE in importedThemes.indices -> value
                value >= IMPORTED_THEME_BASE -> 0
                else -> value.coerceIn(0, KeyboardThemes.all.lastIndex)
            }
            raw.edit().putInt("theme", safeValue).apply()
        }

    val theme: KeyboardTheme
        get() {
            val index = themeIndex
            return when {
                index >= IMPORTED_THEME_BASE ->
                    importedThemes.getOrElse(index - IMPORTED_THEME_BASE) { KeyboardThemes.all[0] }
                index == KeyboardThemes.customIndex -> KeyboardThemes.custom.copy(
                    background = customThemeColor("background"),
                    key = customThemeColor("key"),
                    special = customThemeColor("special"),
                    text = customThemeColor("text"),
                    muted = customThemeColor("muted"),
                    accent = customThemeColor("accent"),
                    onAccent = customThemeColor("onAccent")
                )
                else -> KeyboardThemes.all[index]
            }
        }

    private fun loadImportedThemePacks(): List<KeyboardTheme> {
        val saved = raw.getString(IMPORTED_THEME_PACKS_KEY, null)
        if (!saved.isNullOrBlank()) {
            try {
                val array = JSONArray(saved)
                return (0 until array.length()).map { index ->
                    val item = array.getJSONObject(index)
                    KeyboardTheme(
                        name = item.optString("name", "Imported").take(40),
                        background = item.optInt("background", KeyboardThemes.custom.background),
                        key = item.optInt("key", KeyboardThemes.custom.key),
                        special = item.optInt("special", KeyboardThemes.custom.special),
                        text = item.optInt("text", KeyboardThemes.custom.text),
                        muted = item.optInt("muted", KeyboardThemes.custom.muted),
                        accent = item.optInt("accent", KeyboardThemes.custom.accent),
                        onAccent = item.optInt("onAccent", KeyboardThemes.custom.onAccent)
                    )
                }
            } catch (_: Exception) {
                // Fall through to the old single-import format if the saved list is damaged.
            }
        }

        // Migrate the previous one-import format without losing the user's saved theme.
        val legacyName = raw.getString("importedTheme_name", null)
        if (legacyName.isNullOrBlank()) return emptyList()
        return listOf(
            KeyboardTheme(
                name = legacyName.take(40),
                background = raw.getInt("importedTheme_background", KeyboardThemes.custom.background),
                key = raw.getInt("importedTheme_key", KeyboardThemes.custom.key),
                special = raw.getInt("importedTheme_special", KeyboardThemes.custom.special),
                text = raw.getInt("importedTheme_text", KeyboardThemes.custom.text),
                muted = raw.getInt("importedTheme_muted", KeyboardThemes.custom.muted),
                accent = raw.getInt("importedTheme_accent", KeyboardThemes.custom.accent),
                onAccent = raw.getInt("importedTheme_onAccent", KeyboardThemes.custom.onAccent)
            )
        )
    }

    private fun saveImportedThemePacks(themes: List<KeyboardTheme>) {
        val array = JSONArray()
        themes.forEach { theme ->
            array.put(JSONObject().apply {
                put("name", theme.name)
                put("background", theme.background)
                put("key", theme.key)
                put("special", theme.special)
                put("text", theme.text)
                put("muted", theme.muted)
                put("accent", theme.accent)
                put("onAccent", theme.onAccent)
            })
        }
        raw.edit()
            .putString(IMPORTED_THEME_PACKS_KEY, array.toString())
            .remove("importedTheme_name")
            .remove("importedTheme_background")
            .remove("importedTheme_key")
            .remove("importedTheme_special")
            .remove("importedTheme_text")
            .remove("importedTheme_muted")
            .remove("importedTheme_accent")
            .remove("importedTheme_onAccent")
            .apply()
    }

    /** Add or replace a named pack, then select it. */
    fun importThemePack(theme: KeyboardTheme) {
        val name = theme.name.trim().take(40).ifBlank { "Imported theme" }
        val pack = theme.copy(name = name)
        val packs = importedThemes.toMutableList()
        val existingIndex = packs.indexOfFirst { it.name.equals(name, ignoreCase = true) }
        val selectedIndex = if (existingIndex >= 0) {
            packs[existingIndex] = pack
            existingIndex
        } else {
            packs.add(pack)
            packs.lastIndex
        }
        saveImportedThemePacks(packs)
        raw.edit().putInt("theme", IMPORTED_THEME_BASE + selectedIndex).apply()
    }

    /** Remove one imported pack and keep the selected index valid. */
    fun removeImportedTheme(index: Int) {
        val packs = importedThemes.toMutableList()
        if (index !in packs.indices) return
        val activeIndex = themeIndex
        packs.removeAt(index)
        saveImportedThemePacks(packs)

        val nextIndex = when {
            packs.isEmpty() -> 0
            activeIndex == IMPORTED_THEME_BASE + index ->
                IMPORTED_THEME_BASE + minOf(index, packs.lastIndex)
            activeIndex > IMPORTED_THEME_BASE + index -> activeIndex - 1
            else -> activeIndex
        }
        raw.edit().putInt("theme", nextIndex).apply()
    }

    /** Custom theme ke individual ARGB color values. */
    fun customThemeColor(component: String): Int {
        val fallback = when (component) {
            "background" -> KeyboardThemes.custom.background
            "key" -> KeyboardThemes.custom.key
            "special" -> KeyboardThemes.custom.special
            "text" -> KeyboardThemes.custom.text
            "muted" -> KeyboardThemes.custom.muted
            "accent" -> KeyboardThemes.custom.accent
            "onAccent" -> KeyboardThemes.custom.onAccent
            else -> return KeyboardThemes.custom.background
        }
        return raw.getInt("customTheme_$component", fallback)
    }

    fun setCustomThemeColor(component: String, color: Int) {
        if (component !in CUSTOM_THEME_COMPONENTS) return
        raw.edit()
            .putInt("customTheme_$component", color)
            .putInt("theme", KeyboardThemes.customIndex)
            .apply()
    }

    fun resetCustomThemeColors() {
        raw.edit().apply {
            CUSTOM_THEME_COMPONENTS.forEach { remove("customTheme_$it") }
            putInt("theme", KeyboardThemes.customIndex)
        }.apply()
    }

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