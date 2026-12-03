package com.nexkey.app.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * Field capabilities are derived from Android's EditorInfo rather than app-name hacks.
 * Social apps often use slightly different editor flags for chats, captions, comments,
 * search boxes and handles, so every field is evaluated independently.
 */
class PrivacyManager {

    /** In-memory only; reset when the keyboard process is recreated. */
    var incognito = false

    fun isPrivate(info: EditorInfo?): Boolean {
        if (info == null || incognito) return true
        val type = info.inputType
        val inputClass = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        val password = when (inputClass) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER ->
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
        return password ||
            (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
    }

    /** Dictionary suggestions are disabled when the editor explicitly opts out. */
    fun allowsSuggestions(info: EditorInfo?): Boolean {
        if (info == null || isPrivate(info)) return false
        val type = info.inputType
        if ((type and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false

        val variation = type and InputType.TYPE_MASK_VARIATION
        if (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_URI ||
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_FILTER) return false

        // NO_SUGGESTIONS and AUTO_COMPLETE belong to the host editor's contract.
        if ((type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0) return false
        if ((type and InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE) != 0) return false
        return true
    }

    /** Compatibility name retained for the existing IME code. */
    fun allowsAssistance(info: EditorInfo?): Boolean = allowsSuggestions(info)

    /** Only correct automatically when the target field explicitly requests it. */
    fun allowsAutoCorrect(info: EditorInfo?): Boolean {
        if (!allowsSuggestions(info)) return false
        return (info!!.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT) != 0
    }

    /**
     * Glide typing is allowed in ordinary text fields even when NO_SUGGESTIONS is set.
     * It remains off for private, email, URL and non-text inputs.
     */
    fun allowsGlide(info: EditorInfo?): Boolean {
        if (info == null || isPrivate(info)) return false
        val type = info.inputType
        if ((type and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false
        val variation = type and InputType.TYPE_MASK_VARIATION
        return variation != InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_URI &&
            variation != InputType.TYPE_TEXT_VARIATION_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
    }
}
