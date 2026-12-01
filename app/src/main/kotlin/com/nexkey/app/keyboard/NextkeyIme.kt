package com.nexkey.app.keyboard

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot

class NexkeyIme : InputMethodService() {

    private enum class Layout { LETTERS, SYMBOLS, SYMBOLS_ALT, EMOJI, SETTINGS, CLIPBOARD }

    private enum class KeyType {
        CHARACTER, SHIFT, DELETE, MODE, SYMBOL_PAGE, EMOJI, SPACE, ENTER
    }

    private data class KeySpec(
        val label: String,
        val weight: Float = 1f,
        val type: KeyType = KeyType.CHARACTER,
        val alternate: String? = null
    )

    private data class Correction(val original: String, val replaced: String)

    private data class HitBox(
        val value: String, val x: Float, val y: Float,
        val halfWidth: Float, val halfHeight: Float
    )

    /** Dabi hui key jo abhi type honi baaki hai (fast typing ke liye). */
    private class Press(val action: () -> Unit)

    private val longPressAlternates = mapOf(
        "q" to "1", "w" to "2", "e" to "3", "r" to "4", "t" to "5",
        "y" to "6", "u" to "7", "i" to "8", "o" to "9", "p" to "0",
        "a" to "@", "s" to "#", "d" to "₹", "f" to "_", "g" to "&",
        "h" to "-", "j" to "+", "k" to "(", "l" to ")",
        "z" to "*", "x" to "\"", "c" to "'", "v" to ":",
        "b" to ";", "n" to "!", "m" to "?"
    )

    private val emojiCategories = listOf(
        "🔥" to ("😭 😂 🤣 ❤️ 🥹 😍 🥰 😊 🙏 ✨ 🔥 💀 🥺 😅 👍 🫶 💔 😘 🤔 🙄 😎 🤡 👀 💯 🎉 " +
            "🥲 😩 😤 😡 🤯 🫡 🤝 👏 💪 ✅ 🤍 🩷 💕 😁 😉 🙂 🙃 😴 🤗 🤭 😳 🥳 😏 👌 🌹"),
        "😀" to ("😀 😃 😄 😆 😇 😋 😛 😜 🤪 🤨 🧐 🤓 😒 😞 😔 😟 😕 🙁 😣 😖 😫 😢 😠 🤬 " +
            "😱 😨 😰 😥 😓 🤥 😶 😐 😑 😬 🤐 🤢 🤮 🤧 😷 🤒"),
        "👋" to ("👋 🤚 ✋ 🖖 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 👇 👎 ✊ 👊 🤛 🤜 🙌 👐 🤲 ✍️ 🧠 👑"),
        "🐶" to ("🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐯 🦁 🐮 🐷 🐸 🐵 🐔 🐧 🦋 🐝 🌸 🌻 🌳 🌙 ⭐ 🌈"),
        "🍕" to ("🍎 🍌 🍇 🍉 🥭 🍓 🍕 🍔 🍟 🌭 🍿 🍩 🍪 🎂 🍫 🍦 ☕ 🍵 🥤 🍛 🍚 🥗 🌶️ 🧀"),
        "⚽" to ("⚽ 🏏 🏀 🎾 🏆 🎮 🎧 🎵 📱 💻 📷 💡 📚 ✏️ 📌 💰 🚗 🚲 ✈️ 🚀 🏠 ⏰ 🎁 🔒")
    )

    private lateinit var prefs: KeyboardPrefs
    private lateinit var clips: ClipboardStore
    private lateinit var clipboard: ClipboardManager
    private val privacy = PrivacyManager()

    private var engine = TypingEngine()
    private val handler = Handler(Looper.getMainLooper())
    private val dictionaryHandler = Handler(Looper.getMainLooper())
    private var learnedDirty = false
    private var seenClearToken = 0L

    private var currentLayout = Layout.LETTERS
    private var shiftMode = 0 // 0 = normal, 1 = one-shot, 2 = caps lock
    private var shownShift = -1
    private var lastShiftTap = 0L
    private var lastSpaceTap = 0L
    private var lastCorrection: Correction? = null
    private var pending: Press? = null
    private var emojiCategory = 0
    private var resizing = false

    private var root: LinearLayout? = null
    private val suggestionViews = mutableListOf<TextView>()
    private var statusView: TextView? = null
    private val letterKeys = mutableListOf<Pair<KeyView, String>>()
    private var shiftKey: KeyView? = null
    private val hitBoxes = mutableListOf<HitBox>()
    private val glidePath = mutableListOf<String>()
    private var clipListening = false

    private val theme get() = prefs.theme

    private val refresh = Runnable { updateSuggestions() }

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        handler.post {
            captureClip()
            if (currentLayout == Layout.CLIPBOARD) render()
        }
    }

    // App mein theme ya size badle to keyboard turant update ho.
    private val prefListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "theme" || key == "keySize" || key == "numberRow") {
                handler.post { render() }
            }
        }

    // --------------------------------------------------
    // Lifecycle
    // --------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        prefs = KeyboardPrefs(this)
        clips = ClipboardStore(prefs)
        clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        seenClearToken = prefs.clearToken

        // Purana plaintext data: learned ko encrypt karo, clipboard ko hata do.
        val legacy = prefs.raw.getString("learned", null).orEmpty()
        val saved = SecureStore.decrypt(prefs.raw.getString("learned_secure", null))
        if (prefs.personalization) {
            engine.import(saved ?: legacy)
            if (saved == null && legacy.isNotBlank()) learnedDirty = true
        }
        saveLearning()
        prefs.raw.edit().remove("learned").remove("clipboard_history").apply()

        prefs.raw.registerOnSharedPreferenceChangeListener(prefListener)
        loadDictionary()
    }

    private fun loadDictionary() {
        Thread({
            try {
                val loaded = TypingEngine()
                assets.open("dictionary_en.txt").bufferedReader().use {
                    loaded.loadDictionary(it)
                }
                dictionaryHandler.post {
                    // Load hote waqt jo seekha, wo bhi saath le jao.
                    loaded.import(engine.export(), rebuild = false)
                    engine = loaded
                    updateSuggestions()
                }
            } catch (error: Exception) {
                Log.e("NEXKEY", "Could not load dictionary_en.txt", error)
            }
        }, "NEXKEY-Dictionary").apply {
            isDaemon = true
            start()
        }
    }

    override fun onCreateInputView(): View {
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(3), dp(3), dp(3), dp(6))
        }
        view.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            val bottom = insets.systemWindowInsetBottom
            v.setPadding(dp(3), dp(3), dp(3), dp(6) + bottom)
            insets
        }
        root = view
        render()
        return view
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        syncLearningSettings()

        if (prefs.clipboardHistory && !privacy.isPrivate(info)) {
            clips.load()
            captureClip()
        } else {
            clips.forget()
        }
        updateClipListener()

        val inputClass = (info?.inputType ?: 0) and InputType.TYPE_MASK_CLASS
        currentLayout = if (
            inputClass == InputType.TYPE_CLASS_NUMBER ||
            inputClass == InputType.TYPE_CLASS_PHONE ||
            inputClass == InputType.TYPE_CLASS_DATETIME
        ) Layout.SYMBOLS else Layout.LETTERS

        resizing = false
        shiftMode = 0
        lastShiftTap = 0L
        lastSpaceTap = 0L
        lastCorrection = null
        updateAutoCap()
        render()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        handler.removeCallbacksAndMessages(null)
        pending = null
        stopClipListener()
        saveLearning()
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        dictionaryHandler.removeCallbacksAndMessages(null)
        prefs.raw.unregisterOnSharedPreferenceChangeListener(prefListener)
        stopClipListener()
        super.onDestroy()
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int
    ) {
        super.onUpdateSelection(
            oldSelStart, oldSelEnd, newSelStart, newSelEnd,
            candidatesStart, candidatesEnd)
        // Abhi-abhi haath se dabaya shift na hate.
        if (SystemClock.uptimeMillis() - lastShiftTap > 300) updateAutoCap()
        scheduleSuggestions()
    }

    private fun syncLearningSettings() {
        if (prefs.clearToken != seenClearToken) {
            seenClearToken = prefs.clearToken
            engine.clearLearned()
            learnedDirty = false
        }
    }

    /** Learned data mein sirf non-private fields ke words hote hain. */
    private fun saveLearning() {
        syncLearningSettings()
        if (!learnedDirty || !prefs.personalization) return
        val encrypted = SecureStore.encrypt(engine.export()) ?: return
        prefs.raw.edit().putString("learned_secure", encrypted).apply()
        learnedDirty = false
    }

    // --------------------------------------------------
    // Rendering
    // --------------------------------------------------

    private fun rowHeight(): Int {
        val landscape =
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val size = if (landscape) intArrayOf(38, 42, 46) else intArrayOf(48, 54, 60)
        return dp(size[prefs.keySize]) * prefs.keyScale / 100
    }

    private fun keysHeight() = rowHeight() * if (prefs.numberRow) 5 else 4

    private fun render() {
        val view = root ?: return
        pending = null
        view.removeAllViews()
        letterKeys.clear()
        shiftKey = null
        shownShift = -1
        view.setBackgroundColor(theme.background)

        if (resizing) addResizeBar(view) else addToolbar(view)
        when (currentLayout) {
            Layout.LETTERS -> renderLetters(view)
            Layout.SYMBOLS -> renderSymbols(view, false)
            Layout.SYMBOLS_ALT -> renderSymbols(view, true)
            Layout.EMOJI -> renderEmoji(view)
            Layout.SETTINGS -> renderSettings(view)
            Layout.CLIPBOARD -> renderClipboard(view)
        }
    }

    private fun addToolbar(parent: LinearLayout) {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        suggestionViews.clear()

        fun chip(value: String, weight: Float, action: ((TextView) -> Unit)?): TextView {
            val chip = text(value, 16f, theme.text)
            chip.ellipsize = TextUtils.TruncateAt.END
            chip.setPadding(dp(4), 0, dp(4), 0)
            if (action != null) chip.setOnClickListener {
                feedback(it)
                flushPending()
                action(chip)
            }
            bar.addView(chip, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, weight))
            return chip
        }

        chip("⚙", 0.5f) { toggle(Layout.SETTINGS) }
        statusView = chip("NEXKEY", 3f, null).apply {
            textSize = 12f
            setTextColor(theme.muted)
            letterSpacing = 0.15f
        }
        repeat(3) { index ->
            val view = chip("", 1f) { applySuggestion(it.text.toString()) }
            if (index == 1) view.setTextColor(theme.accent)
            view.visibility = View.GONE
            suggestionViews.add(view)
        }
        chip("🕶", 0.5f) {
            privacy.incognito = !privacy.incognito
            if (privacy.incognito) {
                clips.forget()
                stopClipListener()
            } else if (prefs.clipboardHistory && !isPrivate()) {
                clips.load()
                updateClipListener()
            }
            render()
        }.alpha = if (privacy.incognito) 1f else 0.4f
        chip("📋", 0.5f) { toggle(Layout.CLIPBOARD) }
        chip("↕", 0.5f) { startResize() }

        parent.addView(bar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))
        updateSuggestions()
    }

    // --------------------------------------------------
    // Resize
    // --------------------------------------------------

    private fun startResize() {
        resizing = true
        currentLayout = Layout.LETTERS
        render()
    }

    /** Toolbar ki jagah: drag handle, minus, plus, reset aur done. */
    private fun addResizeBar(parent: LinearLayout) {
        statusView = null
        suggestionViews.clear()

        val bar = LinearLayout(this)
        fun button(value: String, weight: Float, action: (() -> Unit)?): TextView {
            val view = text(value, 15f, theme.accent)
            if (action != null) view.setOnClickListener {
                feedback(it)
                action()
            }
            bar.addView(view, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, weight))
            return view
        }

        lateinit var handle: TextView
        fun show() {
            handle.text = "⇕ Drag  ${prefs.keyScale}%"
        }
        fun resizeTo(percent: Int) {
            prefs.keyScale = percent
            applyRowHeight()
            show()
        }

        button("−", 1f) { resizeTo(prefs.keyScale - 5) }
        handle = button("", 3f, null)
        handle.background = rounded(theme.key)
        button("+", 1f) { resizeTo(prefs.keyScale + 5) }
        button("Reset", 1.3f) { resizeTo(100) }
        button("✓ Done", 1.5f) {
            resizing = false
            render()
        }
        show()

        var startY = 0f
        var startScale = 100
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    startScale = prefs.keyScale
                    feedback(handle)
                }
                MotionEvent.ACTION_MOVE -> {
                    // Upar kheencho to bada, neeche to chhota.
                    val change = ((startY - event.rawY) / dp(3)).toInt()
                    val target = (startScale + change)
                        .coerceIn(KeyboardPrefs.MIN_SCALE, KeyboardPrefs.MAX_SCALE)
                    if (target != prefs.keyScale) resizeTo(target)
                }
            }
            true
        }

        parent.addView(bar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))
    }

    /** Views dobara banaye bina height badlo, taaki drag na toote. */
    private fun applyRowHeight() {
        val view = root ?: return
        val height = rowHeight()
        for (i in 1 until view.childCount) {
            val row = view.getChildAt(i) as? LinearLayout ?: continue
            for (j in 0 until row.childCount) {
                val key = row.getChildAt(j)
                val params = key.layoutParams
                params.height = height
                key.layoutParams = params
            }
        }
    }

    private fun toggle(layout: Layout) =
        switchTo(if (currentLayout == layout) Layout.LETTERS else layout)

    private fun keys(row: String) = row.split(" ").map { KeySpec(it) }

    private fun letters(row: String) = row.map {
        val letter = it.toString()
        KeySpec(letter, alternate = longPressAlternates[letter])
    }

    private fun renderLetters(parent: LinearLayout) {
        if (prefs.numberRow) addKeyRow(parent, keys("1 2 3 4 5 6 7 8 9 0"))
        addKeyRow(parent, letters("qwertyuiop"))
        addKeyRow(parent, letters("asdfghjkl"), sideSpace = 0.5f)
        addKeyRow(parent,
            listOf(KeySpec("⇧", 1.5f, KeyType.SHIFT)) +
                letters("zxcvbnm") +
                KeySpec("⌫", 1.5f, KeyType.DELETE))
        addBottomRow(parent, KeySpec("?123", 1.5f, KeyType.MODE))
        updateShiftViews()
    }

    private fun renderSymbols(parent: LinearLayout, alternate: Boolean) {
        if (alternate) {
            addKeyRow(parent, keys("~ ` | • √ π ÷ × ¶ Δ"))
            addKeyRow(parent, keys("£ ¢ € ¥ ^ ° = { } \\"))
        } else {
            addKeyRow(parent, keys("1 2 3 4 5 6 7 8 9 0"))
            addKeyRow(parent, keys("@ # ₹ % & - + ( ) /"))
        }
        addKeyRow(parent,
            listOf(KeySpec(if (alternate) "123" else "=\\<", 1.5f, KeyType.SYMBOL_PAGE)) +
                keys(if (alternate) "[ ] < > _ $ © ®" else "= * \" ' : ; ! ?") +
                KeySpec("⌫", 1.5f, KeyType.DELETE))
        addBottomRow(parent, KeySpec("ABC", 1.5f, KeyType.MODE))
    }

    private fun addBottomRow(parent: LinearLayout, mode: KeySpec) {
        val type = currentInputEditorInfo?.inputType ?: 0
        val isText = type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT
        val variation = type and InputType.TYPE_MASK_VARIATION
        val comma = when {
            isText && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS) -> "@"
            isText && variation == InputType.TYPE_TEXT_VARIATION_URI -> "/"
            else -> ","
        }
        addKeyRow(parent, listOf(
            mode,
            KeySpec(comma),
            KeySpec("☺", type = KeyType.EMOJI),
            KeySpec("NEXKEY", 4.2f, KeyType.SPACE),
            KeySpec("."),
            KeySpec(enterLabel(), 1.5f, KeyType.ENTER)))
    }

    private fun addKeyRow(parent: LinearLayout, specs: List<KeySpec>, sideSpace: Float = 0f) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        specs.forEachIndexed { index, spec ->
            val key = createKey(spec)
            var weight = spec.weight
            // Kinaare ki khali jagah bhi pehli/aakhri key pakadti hai.
            if (sideSpace > 0f && (index == 0 || index == specs.lastIndex)) {
                weight += sideSpace
                if (index == 0) key.startFraction = sideSpace / weight
                else key.endFraction = sideSpace / weight
            }
            row.addView(key, LinearLayout.LayoutParams(0, rowHeight(), weight))
        }
        parent.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun createKey(spec: KeySpec): KeyView {
        val fill = when (spec.type) {
            KeyType.CHARACTER, KeyType.SPACE -> theme.key
            KeyType.ENTER -> theme.accent
            else -> theme.special
        }
        val textColor = when (spec.type) {
            KeyType.ENTER -> theme.onAccent
            KeyType.SPACE -> theme.muted
            else -> theme.text
        }
        val size = when {
            spec.type == KeyType.SPACE -> 12f
            spec.label.length > 2 && spec.type != KeyType.CHARACTER -> 14f
            else -> 22f
        }
        val key = KeyView(this, fill, textColor, theme.muted, size)
        key.label = spec.label
        key.hint = spec.alternate
        key.isClickable = true
        // TalkBack jaise tools click bhejte hain.
        key.setOnClickListener { handleKey(spec) }

        val isLetter = currentLayout == Layout.LETTERS &&
            spec.type == KeyType.CHARACTER &&
            spec.label.length == 1 && spec.label[0].isLetter()
        if (isLetter) letterKeys.add(key to spec.label)
        if (spec.type == KeyType.SHIFT) shiftKey = key

        when {
            spec.type == KeyType.SPACE -> setupSpace(key)
            spec.type == KeyType.DELETE -> setupDelete(key)
            else -> setupKey(key, spec, isLetter)
        }
        return key
    }

    // --------------------------------------------------
    // Touch: tap, long press, glide
    // --------------------------------------------------

    private fun setupKey(key: KeyView, spec: KeySpec, isLetter: Boolean) {
        var press: Press? = null
        var gliding = false
        var downX = 0f
        var downY = 0f

        val longPress = Runnable {
            val alternate = spec.alternate
            if (alternate != null && press != null && pending === press) {
                pending = null
                feedback(key)
                commitText(alternate)
            }
        }

        key.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Agli key dabte hi pichhli type ho jaati hai.
                    flushPending()
                    key.isPressed = true
                    feedback(key)
                    gliding = false
                    downX = event.rawX
                    downY = event.rawY
                    if (isLetter) measureLetters()

                    if (spec.type == KeyType.CHARACTER) {
                        press = Press { handleKey(spec) }
                        pending = press
                        if (spec.alternate != null) handler.postDelayed(longPress, 350L)
                    } else if (spec.type == KeyType.SHIFT) {
                        toggleShift()
                    }
                }

                MotionEvent.ACTION_MOVE -> if (isLetter) {
                    val farEnough = hypot(
                        (event.rawX - downX).toDouble(),
                        (event.rawY - downY).toDouble()) > dp(24)
                    if (!gliding && farEnough && prefs.glideTyping && canAssist() &&
                        pending === press && nearestLetter(event.rawX, event.rawY) != spec.label
                    ) {
                        gliding = true
                        pending = null
                        handler.removeCallbacks(longPress)
                        glidePath.clear()
                        glidePath.add(spec.label)
                    }
                    if (gliding) {
                        val dx = event.rawX - event.x
                        val dy = event.rawY - event.y
                        for (i in 0 until event.historySize) {
                            recordGlide(
                                event.getHistoricalX(0, i) + dx,
                                event.getHistoricalY(0, i) + dy)
                        }
                        recordGlide(event.rawX, event.rawY)
                    }
                }

                MotionEvent.ACTION_UP -> {
                    key.isPressed = false
                    handler.removeCallbacks(longPress)
                    when {
                        gliding -> commitGlide(glidePath.joinToString(""))
                        spec.type == KeyType.CHARACTER ->
                            if (pending === press) flushPending()
                        spec.type != KeyType.SHIFT -> {
                            flushPending()
                            handleKey(spec)
                        }
                    }
                }

                MotionEvent.ACTION_CANCEL -> {
                    key.isPressed = false
                    handler.removeCallbacks(longPress)
                    if (pending === press) pending = null
                }
            }
            true
        }
    }

    private fun flushPending() {
        val press = pending ?: return
        pending = null
        press.action()
    }

    private fun measureLetters() {
        hitBoxes.clear()
        val location = IntArray(2)
        letterKeys.forEach { (view, value) ->
            if (view.width > 0) {
                view.getLocationOnScreen(location)
                hitBoxes.add(HitBox(
                    value,
                    location[0] + view.visibleCenterX(),
                    location[1] + view.height / 2f,
                    view.visibleWidth() / 2f,
                    view.height / 2f))
            }
        }
    }

    private fun nearestLetter(x: Float, y: Float): String? =
        hitBoxes.minByOrNull {
            val dx = (x - it.x) / it.halfWidth.coerceAtLeast(1f)
            val dy = (y - it.y) / it.halfHeight.coerceAtLeast(1f)
            dx * dx + dy * dy
        }?.value

    private fun recordGlide(x: Float, y: Float) {
        val letter = nearestLetter(x, y) ?: return
        if (glidePath.lastOrNull() != letter) glidePath.add(letter)
    }

    private fun commitGlide(path: String) {
        glidePath.clear()
        if (!canAssist()) return
        val connection = currentInputConnection ?: return
        val word = engine.suggestSwipe(path) ?: return
        val output = when (shiftMode) {
            2 -> word.uppercase()
            1 -> word.replaceFirstChar { it.uppercase() }
            else -> word
        }
        connection.beginBatchEdit()
        // Pehle se likha word delete nahi hota, bas space lagta hai.
        if (currentWord(textBefore()).isNotEmpty()) connection.commitText(" ", 1)
        val before = textBefore()
        connection.commitText("$output ", 1)
        connection.endBatchEdit()
        learn(output, before)

        lastCorrection = null
        lastSpaceTap = 0L
        if (shiftMode == 1) shiftMode = 0
        afterTyping()
    }

    private fun setupDelete(key: KeyView) {
        var count = 0
        val repeatTask = object : Runnable {
            override fun run() {
                count++
                if (count > 14) deleteWord() else deleteOne()
                handler.postDelayed(this, if (count > 14) 180L else 60L)
            }
        }
        key.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    flushPending()
                    key.isPressed = true
                    count = 0
                    feedback(key)
                    deleteOne()
                    handler.postDelayed(repeatTask, 380L)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    key.isPressed = false
                    handler.removeCallbacks(repeatTask)
                }
            }
            true
        }
    }

    private fun setupSpace(key: KeyView) {
        var anchor = 0f
        var moved = false
        var press: Press? = null

        key.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    flushPending()
                    key.isPressed = true
                    anchor = event.rawX
                    moved = false
                    press = Press { commitSpace() }
                    pending = press
                    feedback(key)
                }
                MotionEvent.ACTION_MOVE -> {
                    val step = dp(14)
                    val steps = ((event.rawX - anchor) / step).toInt()
                    if (steps != 0) {
                        moved = true
                        if (pending === press) pending = null
                        lastCorrection = null
                        val code = if (steps < 0) {
                            KeyEvent.KEYCODE_DPAD_LEFT
                        } else {
                            KeyEvent.KEYCODE_DPAD_RIGHT
                        }
                        repeat(abs(steps)) { sendDownUpKeyEvents(code) }
                        anchor += (steps * step).toFloat()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    key.isPressed = false
                    if (!moved && pending === press) flushPending()
                }
                MotionEvent.ACTION_CANCEL -> {
                    key.isPressed = false
                    if (pending === press) pending = null
                }
            }
            true
        }
    }

    // --------------------------------------------------
    // Key handling
    // --------------------------------------------------

    private fun handleKey(spec: KeySpec) {
        when (spec.type) {
            KeyType.CHARACTER -> commitText(
                if (currentLayout == Layout.LETTERS && shiftMode > 0) {
                    spec.label.uppercase()
                } else {
                    spec.label
                })
            KeyType.SHIFT -> toggleShift()
            KeyType.DELETE -> deleteOne()
            KeyType.SPACE -> commitSpace()
            KeyType.ENTER -> handleEnter()
            KeyType.EMOJI -> switchTo(Layout.EMOJI)
            KeyType.MODE -> switchTo(
                if (currentLayout == Layout.LETTERS) Layout.SYMBOLS else Layout.LETTERS)
            KeyType.SYMBOL_PAGE -> switchTo(
                if (currentLayout == Layout.SYMBOLS) Layout.SYMBOLS_ALT else Layout.SYMBOLS)
        }
    }

    private fun switchTo(layout: Layout) {
        resizing = false
        currentLayout = layout
        render()
    }

    private fun toggleShift() {
        val now = SystemClock.uptimeMillis()
        shiftMode = when {
            shiftMode == 2 -> 0
            now - lastShiftTap < 400 -> 2
            shiftMode == 1 -> 0
            else -> 1
        }
        lastShiftTap = now
        updateShiftViews()
    }

    private fun updateShiftViews() {
        if (shiftMode == shownShift) return
        shownShift = shiftMode
        letterKeys.forEach { (view, letter) ->
            view.label = if (shiftMode > 0) letter.uppercase() else letter
        }
        shiftKey?.label = if (shiftMode == 2) "⇪" else "⇧"
        shiftKey?.setFill(
            if (shiftMode > 0) blendWithAccent(theme.special) else theme.special)
    }

    private fun blendWithAccent(color: Int) = Color.rgb(
        (Color.red(color) + Color.red(theme.accent)) / 2,
        (Color.green(color) + Color.green(theme.accent)) / 2,
        (Color.blue(color) + Color.blue(theme.accent)) / 2)

    private fun commitText(value: String) {
        val connection = currentInputConnection ?: return
        lastCorrection = null
        lastSpaceTap = 0L
        connection.beginBatchEdit()
        if (value in listOf(".", ",", "!", "?", ";", ":")) finishWord()
        connection.commitText(value, 1)
        connection.endBatchEdit()
        if (shiftMode == 1) shiftMode = 0
        afterTyping()
    }

    /** Current word ko correct aur learn karta hai. */
    private fun finishWord(): Correction? {
        if (!canAssist()) return null
        val connection = currentInputConnection ?: return null
        val before = textBefore()
        val word = currentWord(before)
        if (word.isEmpty()) return null

        val fixed = if (prefs.autocorrect) engine.correction(word) else null
        if (fixed != null) {
            connection.deleteSurroundingText(word.length, 0)
            connection.commitText(fixed, 1)
        }
        learn(fixed ?: word, before.dropLast(word.length))
        return fixed?.let { Correction(word, it) }
    }

    private fun commitSpace() {
        val connection = currentInputConnection ?: return
        val now = SystemClock.uptimeMillis()
        val doubleTap = now - lastSpaceTap < 500 && canAssist()
        val before = if (doubleTap) {
            connection.getTextBeforeCursor(2, 0)?.toString().orEmpty()
        } else {
            ""
        }

        connection.beginBatchEdit()
        if (before.length == 2 && before[1] == ' ' && before[0].isLetterOrDigit()) {
            connection.deleteSurroundingText(1, 0)
            connection.commitText(". ", 1)
            lastSpaceTap = 0L
            lastCorrection = null
        } else {
            val correction = finishWord()
            connection.commitText(" ", 1)
            lastCorrection = correction
            lastSpaceTap = now
        }
        connection.endBatchEdit()
        afterTyping()
    }

    private fun deleteOne() {
        val connection = currentInputConnection ?: return
        lastSpaceTap = 0L
        val correction = lastCorrection
        lastCorrection = null

        // Autocorrect ke turant baad backspace = original word wapas
        if (correction != null && !isPrivate()) {
            val expected = correction.replaced + " "
            if (connection.getTextBeforeCursor(expected.length, 0)?.toString() == expected &&
                connection.getSelectedText(0).isNullOrEmpty()
            ) {
                connection.beginBatchEdit()
                connection.deleteSurroundingText(expected.length, 0)
                connection.commitText(correction.original, 1)
                connection.endBatchEdit()
                afterTyping()
                return
            }
        }
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        afterTyping()
    }

    private fun deleteWord() {
        if (isPrivate()) {
            deleteOne()
            return
        }
        val connection = currentInputConnection ?: return
        lastCorrection = null
        if (!connection.getSelectedText(0).isNullOrEmpty()) {
            connection.commitText("", 1)
            return
        }
        val before = connection.getTextBeforeCursor(200, 0)?.toString() ?: return
        val boundary = before.trimEnd().indexOfLast { it.isWhitespace() }
        val count = before.length - boundary - 1
        if (count > 0) connection.deleteSurroundingText(count, 0)
        afterTyping()
    }

    private fun handleEnter() {
        val connection = currentInputConnection ?: return
        lastCorrection = null
        finishWord()
        val action = enterAction()
        if (action != EditorInfo.IME_ACTION_NONE) {
            connection.performEditorAction(action)
        } else {
            sendKeyChar('\n')
        }
        afterTyping()
    }

    private fun enterAction(): Int {
        val options = currentInputEditorInfo?.imeOptions ?: return EditorInfo.IME_ACTION_NONE
        if (options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) {
            return EditorInfo.IME_ACTION_NONE
        }
        val action = options and EditorInfo.IME_MASK_ACTION
        return if (action == EditorInfo.IME_ACTION_UNSPECIFIED) {
            EditorInfo.IME_ACTION_NONE
        } else {
            action
        }
    }

    private fun enterLabel(): String = when (enterAction()) {
        EditorInfo.IME_ACTION_SEARCH -> "🔍"
        EditorInfo.IME_ACTION_SEND -> "➤"
        EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> "→"
        EditorInfo.IME_ACTION_DONE -> "✓"
        else -> "↵"
    }

    // --------------------------------------------------
    // Suggestions and text context
    // --------------------------------------------------

    private fun isPrivate() = privacy.isPrivate(currentInputEditorInfo)

    private fun canAssist() = privacy.allowsAssistance(currentInputEditorInfo)

    private fun textBefore(): String =
        currentInputConnection?.getTextBeforeCursor(100, 0)?.toString().orEmpty()

    private fun isWordChar(c: Char) = c.isLetter() || c == '\''

    private fun currentWord(text: String) = text.takeLastWhile { isWordChar(it) }

    /** (pichhla word, usse pichhla word) */
    private fun context(text: String): Pair<String?, String?> {
        val rest = text.dropLastWhile { isWordChar(it) }.trimEnd(' ')
        val previous = rest.takeLastWhile { isWordChar(it) }
        val older = rest.dropLast(previous.length).trimEnd(' ')
            .takeLastWhile { isWordChar(it) }
        return previous.ifEmpty { null } to older.ifEmpty { null }
    }

    private fun learn(word: String, textBeforeWord: String) {
        if (!prefs.personalization || !canAssist()) return
        val (previous, older) = context(textBeforeWord)
        engine.learn(word, previous, older)
        learnedDirty = true
    }

    private fun updateSuggestions() {
        val status = statusView ?: return
        val private = isPrivate()
        val words = if (private || !prefs.suggestions || !canAssist()) {
            emptyList()
        } else {
            val before = textBefore()
            val (previous, older) = context(before)
            engine.suggest(currentWord(before), previous, older)
        }

        status.text = when {
            privacy.incognito -> "🔒 INCOGNITO"
            private -> "🔒 PRIVATE"
            else -> "NEXKEY"
        }
        status.visibility = if (words.isEmpty()) View.VISIBLE else View.GONE
        suggestionViews.forEachIndexed { index, view ->
            view.text = words.getOrNull(index).orEmpty()
            view.visibility = if (words.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun scheduleSuggestions() {
        handler.removeCallbacks(refresh)
        handler.postDelayed(refresh, 90L)
    }

    private fun applySuggestion(candidate: String) {
        if (candidate.isEmpty() || !canAssist()) return
        val connection = currentInputConnection ?: return
        val before = textBefore()
        val word = currentWord(before)
        connection.beginBatchEdit()
        if (word.isNotEmpty()) connection.deleteSurroundingText(word.length, 0)
        connection.commitText("$candidate ", 1)
        connection.endBatchEdit()
        learn(candidate, before.dropLast(word.length))
        lastCorrection = null
        afterTyping()
    }

    private fun updateAutoCap() {
        // Private field mein text nahi padhte.
        if (shiftMode == 2 || isPrivate()) return
        val info = currentInputEditorInfo ?: return
        val caps = currentInputConnection?.getCursorCapsMode(info.inputType) ?: 0
        shiftMode = if (caps != 0) 1 else 0
        updateShiftViews()
    }

    private fun afterTyping() {
        updateAutoCap()
        updateShiftViews()
        scheduleSuggestions()
    }

    // --------------------------------------------------
    // Emoji
    // --------------------------------------------------

    private fun recentEmojis(): List<String> =
        prefs.raw.getString("recent_emojis", "").orEmpty()
            .split(" ").filter { it.isNotEmpty() }

    private fun commitEmoji(emoji: String) {
        currentInputConnection?.commitText(emoji, 1)
        lastCorrection = null
        if (!isPrivate()) {
            val recent = (listOf(emoji) + recentEmojis()).distinct().take(24)
            prefs.raw.edit().putString("recent_emojis", recent.joinToString(" ")).apply()
        }
        afterTyping()
    }

    private fun renderEmoji(parent: LinearLayout) {
        val recent = if (isPrivate()) emptyList() else recentEmojis()
        val pages = listOf("🕘" to recent) +
            emojiCategories.map { it.first to it.second.split(" ") }
        if (emojiCategory == 0 && recent.isEmpty()) emojiCategory = 1

        val tabs = LinearLayout(this)
        pages.forEachIndexed { index, page ->
            val tab = text(page.first, 18f, theme.text)
            if (index == emojiCategory) tab.background = rounded(theme.key)
            tab.setOnClickListener {
                feedback(it)
                emojiCategory = index
                render()
            }
            tabs.addView(tab, LinearLayout.LayoutParams(0, dp(38), 1f))
        }
        parent.addView(tabs)

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pages[emojiCategory].second.chunked(8).forEach { chunk ->
            val row = LinearLayout(this)
            repeat(8) { column ->
                val emoji = chunk.getOrNull(column).orEmpty()
                val cell = text(emoji, 24f, theme.text)
                if (emoji.isNotEmpty()) cell.setOnClickListener {
                    feedback(it)
                    commitEmoji(emoji)
                }
                row.addView(cell, LinearLayout.LayoutParams(0, dp(46), 1f))
            }
            grid.addView(row)
        }
        val scroll = ScrollView(this)
        scroll.addView(grid)
        parent.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            keysHeight() - rowHeight() - dp(38)))

        addKeyRow(parent, listOf(
            KeySpec("ABC", 2f, KeyType.MODE),
            KeySpec("space", 4f, KeyType.SPACE),
            KeySpec("⌫", 2f, KeyType.DELETE)))
    }

    // --------------------------------------------------
    // Clipboard
    // --------------------------------------------------

    private fun updateClipListener() {
        val wanted = prefs.clipboardHistory && !isPrivate()
        if (wanted && !clipListening) {
            clipboard.addPrimaryClipChangedListener(clipListener)
            clipListening = true
        } else if (!wanted) {
            stopClipListener()
        }
    }

    private fun stopClipListener() {
        if (clipListening) {
            clipboard.removePrimaryClipChangedListener(clipListener)
            clipListening = false
        }
    }

    private fun captureClip() {
        if (!prefs.clipboardHistory || isPrivate()) return
        try {
            val clip = clipboard.primaryClip ?: return
            if (clip.itemCount <= 0) return
            // Password ya OTP jaisi sensitive marked clip save nahi hoti.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                clip.description.extras
                    ?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
            ) return
            val value = clip.getItemAt(0).coerceToText(this)?.toString()?.trim() ?: return
            clips.add(value)
        } catch (error: Exception) {
            Log.e("NEXKEY", "Clipboard read failed", error)
        }
    }

    private fun renderClipboard(parent: LinearLayout) {
        val list = panel(parent, keysHeight() - rowHeight())
        when {
            isPrivate() -> note(list, "Clipboard is Disabled in Private Mode")
            !prefs.clipboardHistory -> {
                note(list, "Clipboard History Currently off " +
                    "encrypted save hota hai.")
                settingRow(list, "To on clipboard history", "ON") {
                    prefs.clipboardHistory = true
                    captureClip()
                    updateClipListener()
                    render()
                }
            }
            else -> {
                clips.prune()
                if (clips.entries.isEmpty()) note(list, "Empty")
                clips.entries.forEach { entry -> clipRow(list, entry) }
                if (clips.entries.isNotEmpty()) {
                    settingRow(list, "Delete All clips", "CLEAR") {
                        clips.clear()
                        render()
                    }
                }
            }
        }
        addKeyRow(parent, listOf(
            KeySpec("ABC", 2f, KeyType.MODE),
            KeySpec("space", 4f, KeyType.SPACE),
            KeySpec("⌫", 2f, KeyType.DELETE)))
    }

    private fun clipRow(parent: LinearLayout, entry: ClipEntry) {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(theme.key)
        }
        fun cell(value: String, color: Int, action: () -> Unit) =
            text(value, 18f, color).apply {
                setOnClickListener {
                    feedback(it)
                    action()
                }
            }

        val preview = cell(entry.text.replace('\n', ' '), theme.text) {
            if (!isPrivate()) {
                currentInputConnection?.commitText(entry.text, 1)
                lastCorrection = null
                switchTo(Layout.LETTERS)
                afterTyping()
            }
        }
        preview.textSize = 13f
        preview.gravity = Gravity.CENTER_VERTICAL
        preview.ellipsize = TextUtils.TruncateAt.END
        preview.setPadding(dp(12), 0, dp(6), 0)

        row.addView(preview, LinearLayout.LayoutParams(0, dp(46), 1f))
        row.addView(cell(if (entry.pinned) "★" else "☆", theme.accent) {
            clips.togglePin(entry)
            render()
        }, LinearLayout.LayoutParams(dp(42), dp(46)))
        row.addView(cell("×", theme.muted) {
            clips.remove(entry)
            render()
        }, LinearLayout.LayoutParams(dp(42), dp(46)))
        parent.addView(row, spaced(dp(46)))
    }

    // --------------------------------------------------
    // Quick settings
    // --------------------------------------------------

    private fun renderSettings(parent: LinearLayout) {
        val list = panel(parent, keysHeight())
        fun onOff(value: Boolean) = if (value) "ON" else "OFF"
        fun row(title: String, value: String, action: () -> Unit) =
            settingRow(list, title, value) {
                action()
                render()
            }

        row("← Keyboard par wapas", "") { currentLayout = Layout.LETTERS }
        row("Theme", theme.name) {
            prefs.themeIndex = (prefs.themeIndex + 1) % KeyboardThemes.all.size
        }
        row("Key size", listOf("Small", "Medium", "Large")[prefs.keySize]) {
            prefs.keySize = (prefs.keySize + 1) % 3
        }
        row("Keyboard resize", "${prefs.keyScale}%") {
            resizing = true
            currentLayout = Layout.LETTERS
        }
        row("Number row", onOff(prefs.numberRow)) { prefs.numberRow = !prefs.numberRow }
        row("Suggestions", onOff(prefs.suggestions)) { prefs.suggestions = !prefs.suggestions }
        row("Auto-correction", onOff(prefs.autocorrect)) {
            prefs.autocorrect = !prefs.autocorrect
        }
        row("Glide typing", onOff(prefs.glideTyping)) {
            prefs.glideTyping = !prefs.glideTyping
        }
        row("Vibration", onOff(prefs.haptics)) { prefs.haptics = !prefs.haptics }
        row("Key sound", onOff(prefs.sound)) { prefs.sound = !prefs.sound }
        row("Personalized learning", onOff(prefs.personalization)) {
            prefs.personalization = !prefs.personalization
            syncLearningSettings()
        }
        row("Clipboard history", onOff(prefs.clipboardHistory)) {
            prefs.clipboardHistory = !prefs.clipboardHistory
            if (!prefs.clipboardHistory) clips.forget()
            updateClipListener()
        }
        row("Learned words delete karo", "CLEAR") {
            prefs.deleteLearned()
            syncLearningSettings()
        }
        row("Clipboard delete karo", "CLEAR") { clips.clear() }
    }

    private fun panel(parent: LinearLayout, height: Int): LinearLayout {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this)
        scroll.addView(list)
        parent.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, height))
        return list
    }

    private fun note(parent: LinearLayout, message: String) {
        val view = text(message, 13f, theme.muted)
        view.isSingleLine = false
        view.setPadding(dp(18), dp(14), dp(18), dp(14))
        parent.addView(view)
    }

    private fun settingRow(
        parent: LinearLayout, title: String, value: String, action: () -> Unit
    ) {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(theme.key)
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener {
                feedback(it)
                action()
            }
        }
        val name = text(title, 14f, theme.text)
        name.gravity = Gravity.CENTER_VERTICAL
        row.addView(name, LinearLayout.LayoutParams(0, dp(46), 1f))
        val state = text(value, 12f, theme.accent)
        state.typeface = Typeface.DEFAULT_BOLD
        row.addView(state)
        parent.addView(row, spaced(dp(46)))
    }

    private fun spaced(height: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, height
    ).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }

    // --------------------------------------------------
    // Utilities
    // --------------------------------------------------

    private fun text(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        isSingleLine = true
    }

    private fun feedback(view: View) {
        if (prefs.haptics) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
        if (prefs.sound) {
            (getSystemService(Context.AUDIO_SERVICE) as AudioManager)
                .playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, 0.5f)
        }
    }

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(10).toFloat()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}