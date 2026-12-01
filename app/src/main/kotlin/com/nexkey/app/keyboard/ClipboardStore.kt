package com.nexkey.app.keyboard

import org.json.JSONArray
import org.json.JSONObject

data class ClipEntry(val id: Long, val text: String, val pinned: Boolean)

/** Encrypted clipboard history. Capture karne ka faisla keyboard karta hai. */
class ClipboardStore(private val prefs: KeyboardPrefs) {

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
        if (text.isBlank() || text.length > 8000) return
        prune()
        if (items.firstOrNull()?.text == text) return
        val pinned = items.any { it.text == text && it.pinned }
        items.removeAll { it.text == text }
        items.add(0, ClipEntry(System.currentTimeMillis(), text, pinned))
        prune()
        save()
    }

    fun togglePin(entry: ClipEntry) {
        val index = items.indexOfFirst { it.id == entry.id }
        if (index < 0) return
        items[index] = items[index].copy(pinned = !items[index].pinned)
        save()
    }

    fun remove(entry: ClipEntry) {
        items.removeAll { it.id == entry.id }
        save()
    }

    fun clear() {
        items.clear()
        prefs.deleteClips()
    }

    fun prune() {
        val oldest = System.currentTimeMillis() - prefs.clipExpiryHours * 3_600_000L
        items.removeAll { !it.pinned && it.id < oldest }
        while (items.size > prefs.clipLimit) {
            val index = items.indexOfLast { !it.pinned }
            items.removeAt(if (index >= 0) index else items.lastIndex)
        }
    }

    private fun save() {
        val array = JSONArray()
        items.forEach {
            array.put(JSONObject().apply {
                put("id", it.id)
                put("text", it.text)
                put("pinned", it.pinned)
            })
        }
        val encrypted = SecureStore.encrypt(array.toString())
        if (encrypted == null) {
            prefs.deleteClips()
        } else {
            prefs.raw.edit().putString("clipboard_history_secure", encrypted).apply()
        }
    }
}
