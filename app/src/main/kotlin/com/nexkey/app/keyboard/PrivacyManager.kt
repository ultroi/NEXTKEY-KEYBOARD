package com.nexkey.app.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * Ek hi jagah tay hota hai ki current field mein kya allowed hai.
 * Apps galat ya adhoori jaankari de sakti hain, isliye har sensitive field
 * pehchanna possible nahi. Uske liye manual incognito mode hai.
 */
class PrivacyManager {

    /** Sirf memory mein rehta hai; keyboard process band hone par OFF. */
    var incognito = false

    /** Private mode: na padhna, na seekhna, na suggest karna, na clipboard. */
    fun isPrivate(info: EditorInfo?): Boolean {
        if (info == null || incognito) return true
        val type = info.inputType
        val variation = type and InputType.TYPE_MASK_VARIATION
        val password = when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT ->
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER ->
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
        return password ||
            info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
    }

    /** Suggestions, autocorrect aur learning ke liye. */
    fun allowsAssistance(info: EditorInfo?): Boolean {
        if (info == null || isPrivate(info)) return false
        val type = info.inputType
        if (type and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
        if (type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0) return false
        val variation = type and InputType.TYPE_MASK_VARIATION
        return variation != InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_URI
    }

    /** Glide typing ke liye: Instagram jaise NO_SUGGESTIONS fields allow karta hai, passwords/incognito block rakhta hai. */
    fun allowsGlide(info: EditorInfo?): Boolean {
        if (info == null || isPrivate(info)) return false
        val type = info.inputType
        if (type and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
        val variation = type and InputType.TYPE_MASK_VARIATION
        return variation != InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_URI
    }
}