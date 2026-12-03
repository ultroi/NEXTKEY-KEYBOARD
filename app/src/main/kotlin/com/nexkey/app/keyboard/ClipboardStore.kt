package com.nexkey.app.keyboard

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

data class ClipEntry(val id: Long, val text: String, val pinned: Boolean)

/**
 * Encrypted clipboard history. Capture karne ka faisla keyboard karta hai.
 *
 * Rules:
 * - Pinned clips expire ya limit se kabhi auto-delete nahi hote.
 * - clipLimit sirf un-pinned clips par lagta hai; pinned ki apni upper limit MAX_PINNED hai.
 * - Text jaisa copy hua waisa hi rehta hai (trim nahi hota).
 */
class ClipboardStore(private val prefs: KeyboardPrefs) {

    companion object {
        const val MAX_PINNED = 30
        private const val MAX_LENGTH = 8000
    }

    private val items = mutableListOf<ClipEntry>()

    val entries: List<ClipEntry> get() = items

    fun load() {
        items.clear()
        if (!prefs.clipboardHistory) return
        val raw = SecureStore.decrypt(
            prefs.raw.getString("clipboard_history_secure", null)) ?: return
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val text = item.optString("text")
                if (text.isNotBlank()) {
                    items.add(ClipEntry(
                        item.optLong("id", 0L), text, item.optBoolean("pinned", false)))
                }
            }
        } catch (_: Exception) {
            items.clear()
        }
        prune()
    }

    /** Memory khali karo; saved data waisa hi rehta hai. */
    fun forget() = items.clear()

    fun add(text: String) {
        if (text.isBlank() || text.length > MAX_LENGTH) return
        val pinned = items.any { it.text == text && it.pinned }
        items.removeAll { it.text == text }
        // Dobara copy karne par naya timestamp milta hai, isliye expiry bhi refresh hoti hai.
        items.add(0, ClipEntry(newId(), text, pinned))
        trim()
        save()
    }

    fun togglePin(entry: ClipEntry) {
        val index = items.indexOfFirst { it.id == entry.id }
        if (index < 0) return
        val current = items[index]
        if (!current.pinned && items.count { it.pinned } >= MAX_PINNED) return
        items[index] = current.copy(pinned = !current.pinned)
        trim()
        save()
    }

    fun remove(entry: ClipEntry) {
        items.removeAll { it.id == entry.id }
        // User ne khud delete kiya hai: encrypt fail ho to purana data disk par na rahe.
        save(wipeIfCannotEncrypt = true)
    }

    fun clear() {
        items.clear()
        prefs.deleteClips()
    }

    /** Expired aur limit se bahar clips hatata hai; kuch badla ho to storage bhi update hota hai. */
    fun prune() {
        if (trim()) save()
    }

    /** True agar kuch hata. */
    private fun trim(): Boolean {
        val before = items.size
        val oldest = System.currentTimeMillis() - prefs.clipExpiryHours * 3_600_000L
        items.removeAll { !it.pinned && it.id < oldest }

        val limit = prefs.clipLimit.coerceAtLeast(1)
        var unpinned = items.count { !it.pinned }
        while (unpinned > limit) {
            items.removeAt(items.indexOfLast { !it.pinned })
            unpinned--
        }
        return items.size != before
    }

    private fun newId(): Long =
        maxOf(System.currentTimeMillis(), (items.maxOfOrNull { it.id } ?: 0L) + 1)

    private fun save(wipeIfCannotEncrypt: Boolean = false) {
        if (items.isEmpty()) {
            prefs.deleteClips()
            return
        }
        val array = JSONArray()
        items.forEach {
            array.put(JSONObject().apply {
                put("id", it.id)
                put("text", it.text)
                put("pinned", it.pinned)
            })
        }
        val encrypted = SecureStore.encrypt(array.toString())
        when {
            encrypted != null ->
                prefs.raw.edit().putString("clipboard_history_secure", encrypted).apply()
            // Plaintext kabhi save nahi hota. Temporary Keystore error par purana
            // encrypted data rehne do, sirf explicit delete par hata do.
            wipeIfCannotEncrypt -> prefs.deleteClips()
            else -> Log.w("NEXKEY", "Clipboard not saved: encryption unavailable")
        }
    }
}

