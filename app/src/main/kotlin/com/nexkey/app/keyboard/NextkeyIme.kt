package com.nexkey.app.keyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Paint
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
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot
import com.nexkey.app.MainActivity

/** ClipDescription.EXTRA_IS_SENSITIVE ki value; API 33 se pehle bhi kai apps yahi key set karti hain. */
private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

/** Ek glide ka max path (x,y ke values), bahut lamba hone par aage record nahi hota. */
private const val MAX_GLIDE_VALUES = 4000
private const val CLIPBOARD_PREVIEW_DURATION_MS = 4_500L

class NexkeyIme : InputMethodService() {

    private enum class Layout { LETTERS, SYMBOLS, SYMBOLS_ALT, NUMERIC, EMOJI, SETTINGS, THEME_EDITOR, CLIPBOARD }

    private enum class KeyType {
        CHARACTER, SHIFT, DELETE, MODE, SYMBOL_PAGE, EMOJI, SPACE, ENTER
    }

    private data class KeySpec(
        val label: String,
        val weight: Float = 1f,
        val type: KeyType = KeyType.CHARACTER,
        val alternate: String? = null
    )

    /** [suffix] = correction ke baad jo character gaya (space, punctuation ya newline). */
    private data class Correction(
        val original: String, val replaced: String, val suffix: String = " ")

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

    private var emojiCategories: List<Pair<String, List<String>>> = fallbackEmojiCategories()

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
    /** User ne correction undo ki: same spelling ko agle space par dobara force-correct na karo. */
    private var autocorrectOptOutWord: String? = null
    private var pending: Press? = null
    private var emojiCategory = 0
    private var themeEditorScrollY = 0
    private var resizing = false

    private var root: LinearLayout? = null
    private val suggestionViews = mutableListOf<TextView>()
    private var statusView: TextView? = null
    private val letterKeys = mutableListOf<Pair<KeyView, String>>()
    private var shiftKey: KeyView? = null
    private val hitBoxes = mutableListOf<HitBox>()
    /** Glide ka asli path: x0,y0,x1,y1,... (screen pixels), key dabte hi se. */
    private val glidePoints = mutableListOf<Float>()
    private var trailView: GlideTrailView? = null
    private var clipListening = false
    /** Selection state only; never read selected text in private/password fields. */
    private var selectionActive = false

    // A copied clip briefly replaces the NEXKEY title in the centre toolbar slot.
    // The clip itself is still persisted by ClipboardStore when history is enabled.
    private var clipboardPreviewText: String? = null
    private val clearClipboardPreview = Runnable {
        clipboardPreviewText = null
        updateSuggestions()
    }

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
            when {
                key == "theme" || key == "keySize" || key == "numberRow" ||
                    key?.startsWith("customTheme_") == true ||
                    key?.startsWith("importedTheme_") == true ||
                    key == "imported_theme_packs" -> {
                    handler.post { render() }
                }
                key == "clipboardHistoryEnabled" -> {
                    handler.post {
                        if (prefs.clipboardHistory && !isPrivate()) {
                            clips.load()
                            updateClipListener()
                        } else {
                            clips.forget()
                            stopClipListener()
                            clearClipboardPreviewNow()
                        }
                        if (currentLayout == Layout.CLIPBOARD) render()
                    }
                }
                key == "clipExpiryHours" || key == "clipLimit" -> {
                    handler.post {
                        clips.prune()
                        if (currentLayout == Layout.CLIPBOARD) render()
                    }
                }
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
        loadEmojis()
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

        // Keyboard ke upar glide trail ka overlay.
        val trail = GlideTrailView(this)
        trail.color = theme.accent
        trailView = trail

        return object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                measureChildWithMargins(view, widthMeasureSpec, 0, heightMeasureSpec, 0)
                val width = MeasureSpec.getSize(widthMeasureSpec)
                val height = view.measuredHeight
                setMeasuredDimension(width, height)
                trail.measure(
                    MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
                )
            }
        }.apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(view, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            ))
            addView(trail, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            ))
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        syncLearningSettings()

        if (privacy.isPrivate(info)) clearClipboardPreviewNow()

        if (prefs.clipboardHistory && !privacy.isPrivate(info)) {
            // Pehle se clipboard mein pada clip yahan capture nahi hota: wo kisi
            // password manager se aaya ho sakta hai. Sirf keyboard khula ho tab
            // hone wali copy listener se pakadi jaati hai.
            clips.load()
        } else {
            clips.forget()
        }
        updateClipListener()
        selectionActive = false

        val inputType = info?.inputType ?: 0
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val isNumericPassword =
            inputClass == InputType.TYPE_CLASS_NUMBER &&
                (inputType and InputType.TYPE_MASK_VARIATION) ==
                    InputType.TYPE_NUMBER_VARIATION_PASSWORD

        currentLayout = when {
            isNumericPassword -> Layout.NUMERIC
            inputClass == InputType.TYPE_CLASS_NUMBER ||
                inputClass == InputType.TYPE_CLASS_PHONE ||
                inputClass == InputType.TYPE_CLASS_DATETIME -> Layout.SYMBOLS
            else -> Layout.LETTERS
        }

        resizing = false
        themeEditorScrollY = 0
        shiftMode = 0
        lastShiftTap = 0L
        lastSpaceTap = 0L
        lastCorrection = null
        autocorrectOptOutWord = null
        updateAutoCap()
        render()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        handler.removeCallbacksAndMessages(null)
        clipboardPreviewText = null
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
        selectionActive = newSelStart >= 0 && newSelEnd >= 0 && newSelStart != newSelEnd
        // Abhi-abhi haath se dabaya shift na hate.
        if (SystemClock.uptimeMillis() - lastShiftTap > 300 && !hasSelection()) updateAutoCap()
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
        statusView = null
        suggestionViews.clear()
        view.setBackgroundColor(theme.background)
        trailView?.color = theme.accent
        trailView?.clear()

        when {
            resizing -> addResizeBar(view)
            currentLayout != Layout.NUMERIC -> addToolbar(view)
        }
        when (currentLayout) {
            Layout.LETTERS -> renderLetters(view)
            Layout.SYMBOLS -> renderSymbols(view, false)
            Layout.SYMBOLS_ALT -> renderSymbols(view, true)
            Layout.NUMERIC -> renderNumeric(view)
            Layout.EMOJI -> renderEmoji(view)
            Layout.SETTINGS -> renderSettings(view)
            Layout.THEME_EDITOR -> renderThemeEditor(view)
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
                clearClipboardPreviewNow()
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

    /**
     * Numeric password fields get an isolated PIN pad:
     * no suggestions, clipboard, emoji, symbols, or letter-layout switch.
     */
    private fun renderNumeric(parent: LinearLayout) {
        addKeyRow(parent, keys("1 2 3"))
        addKeyRow(parent, keys("4 5 6"))
        addKeyRow(parent, keys("7 8 9"))
        addNumericBottomRow(parent)
    }

    private fun addNumericBottomRow(parent: LinearLayout) {
        addKeyRow(parent, listOf(
            KeySpec("⌫", type = KeyType.DELETE),
            KeySpec("0"),
            KeySpec(numericActionLabel(), 1.2f, KeyType.ENTER)
        ))
    }

    private fun numericActionLabel(): String = when (enterAction()) {
        EditorInfo.IME_ACTION_NEXT -> "Next"
        EditorInfo.IME_ACTION_GO -> "Go"
        EditorInfo.IME_ACTION_SEARCH -> "Search"
        EditorInfo.IME_ACTION_SEND -> "Send"
        else -> "OK"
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
                    if (isLetter) {
                        measureLetters()
                        glidePoints.clear()
                        glidePoints.add(event.rawX)
                        glidePoints.add(event.rawY)
                    }

                    if (spec.type == KeyType.CHARACTER) {
                        press = Press { handleKey(spec) }
                        pending = press
                        if (spec.alternate != null) handler.postDelayed(longPress, 350L)
                    } else if (spec.type == KeyType.SHIFT) {
                        toggleShift()
                    }
                }

                MotionEvent.ACTION_MOVE -> if (isLetter) {
                    // Path shuru se record hota hai (glide shuru hone se pehle ka hissa bhi).
                    val dx = event.rawX - event.x
                    val dy = event.rawY - event.y
                    val before = glidePoints.size
                    if (glidePoints.size < MAX_GLIDE_VALUES) {
                        for (i in 0 until event.historySize) {
                            glidePoints.add(event.getHistoricalX(0, i) + dx)
                            glidePoints.add(event.getHistoricalY(0, i) + dy)
                        }
                        glidePoints.add(event.rawX)
                        glidePoints.add(event.rawY)
                    }

                    val farEnough = hypot(
                        (event.rawX - downX).toDouble(),
                        (event.rawY - downY).toDouble()) > dp(24)
                    if (!gliding && farEnough && prefs.glideTyping && canGlide() &&
                        pending === press && nearestLetter(event.rawX, event.rawY) != spec.label
                    ) {
                        gliding = true
                        pending = null
                        handler.removeCallbacks(longPress)
                        // Ab tak ka poora path trail mein.
                        var i = 0
                        while (i + 1 < glidePoints.size) {
                            trailView?.add(glidePoints[i], glidePoints[i + 1])
                            i += 2
                        }
                    } else if (gliding) {
                        var i = before
                        while (i + 1 < glidePoints.size) {
                            trailView?.add(glidePoints[i], glidePoints[i + 1])
                            i += 2
                        }
                    }
                }

                MotionEvent.ACTION_UP -> {
                    key.isPressed = false
                    handler.removeCallbacks(longPress)
                    when {
                        gliding -> {
                            trailView?.clear()
                            commitGlide()
                        }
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
                    glidePoints.clear()
                    trailView?.clear()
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

    /** Finger ke asli path se word decode karke likhta hai. */
    private fun commitGlide() {
        val points = glidePoints.toFloatArray()
        glidePoints.clear()
        if (!canGlide()) return
        val connection = currentInputConnection ?: return

        // Selected text aur word ke beech cursor hone par swipe ko commit na karo.
        // Isse WhatsApp/Telegram/Instagram jaise editors mein existing text corrupt nahi hota.
        if (hasSelection()) return
        val text = textBefore()
        val after = textAfter()
        val cursorInsideWord = text.lastOrNull()?.let(::isWordChar) == true &&
            after.firstOrNull()?.let(::isWordChar) == true
        if (cursorInsideWord) return

        // Agar cursor kisi word ke end par hai to naye swiped word se pehle space lagao.
        val needsSpace = text.lastOrNull()?.let(::isWordChar) == true
        val tokenPrefix = text.dropLastWhile(::isWordChar).lastOrNull()
        if (tokenPrefix == '@' || tokenPrefix == '#') return
        val (previous, older) = if (canAssist()) {
            context(if (needsSpace) "$text " else text)
        } else {
            null to null
        }

        val keys = hitBoxes.map {
            TypingEngine.GlideKey(it.value[0], it.x, it.y)
        }
        val keyWidth = if (hitBoxes.isEmpty()) {
            0f
        } else {
            hitBoxes.map { it.halfWidth * 2f }.average().toFloat()
        }
        val word = engine.suggestSwipe(points, keys, keyWidth, previous, older)
            .firstOrNull() ?: return
        val output = when (shiftMode) {
            2 -> word.uppercase()
            1 -> word.replaceFirstChar { it.uppercase() }
            else -> word
        }
        runCatching { connection.beginBatchEdit() }
        // Pehle se likha word delete nahi hota, bas space lagta hai.
        if (needsSpace && !commitToEditor(connection, " ")) {
            runCatching { connection.endBatchEdit() }
            return
        }
        val before = textBefore()
        if (!commitToEditor(connection, "$output ")) {
            runCatching { connection.endBatchEdit() }
            return
        }
        runCatching { connection.endBatchEdit() }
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
                        autocorrectOptOutWord = null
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
        if (layout != Layout.THEME_EDITOR) themeEditorScrollY = 0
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
        lastSpaceTap = 0L
        runCatching { connection.beginBatchEdit() }
        val selectionPresent = hasSelection()
        val correction = if (!selectionPresent && value in listOf(".", ",", "!", "?", ";", ":")) {
            finishWord()
        } else {
            null
        }
        val committed = commitToEditor(connection, value)
        runCatching { connection.endBatchEdit() }
        if (!committed) return
        // Punctuation se hui correction par bhi backspace original word wapas laye.
        lastCorrection = correction?.copy(suffix = value)
        if (shiftMode == 1) shiftMode = 0
        afterTyping()
    }

    /** Current word ko correct aur learn karta hai. */
    private fun finishWord(): Correction? {
        if (!canAssist()) return null
        val connection = currentInputConnection ?: return null
        if (hasSelection()) return null
        val before = textBefore()
        val word = currentWord(before)
        if (word.isEmpty()) return null
        // Cursor word ke beech mein hai ("he|llo"): aadha word correct/learn nahi karte.
        if (wordAfterCursor().isNotEmpty()) return null

        // If the user undid the previous correction, preserve this exact spelling once.
        val keepOriginal = autocorrectOptOutWord?.equals(word, ignoreCase = true) == true
        if (autocorrectOptOutWord != null) {
            autocorrectOptOutWord = null
        }

        val tokenPrefix = before.dropLast(word.length).lastOrNull()
        val isMentionOrHashtag = tokenPrefix == '@' || tokenPrefix == '#'
        val fixed = if (prefs.autocorrect && canAutoCorrect() && !keepOriginal &&
            !isMentionOrHashtag
        ) {
            engine.correction(word)
        } else {
            null
        }
        if (fixed != null) {
            val deleted = runCatching {
                connection.deleteSurroundingText(word.length, 0)
            }.getOrDefault(false)
            if (!deleted || !commitToEditor(connection, fixed)) return null
        }
        if (!isMentionOrHashtag) learn(fixed ?: word, before.dropLast(word.length))
        return fixed?.let { Correction(word, it) }
    }

    private fun commitSpace() {
        val connection = currentInputConnection ?: return
        val now = SystemClock.uptimeMillis()
        val doubleTap = now - lastSpaceTap < 500 && canAssist()
        val before = if (doubleTap) readTextBefore(connection, 2) else ""

        runCatching { connection.beginBatchEdit() }
        if (before.length == 2 && before[1] == ' ' && before[0].isLetterOrDigit() &&
            runCatching { connection.deleteSurroundingText(1, 0) }.getOrDefault(false) &&
            commitToEditor(connection, ". ")
        ) {
            lastSpaceTap = 0L
            lastCorrection = null
        } else {
            val correction = finishWord()
            if (commitToEditor(connection, " ")) {
                lastCorrection = correction
                lastSpaceTap = now
            }
        }
        runCatching { connection.endBatchEdit() }
        afterTyping()
    }

    private fun deleteOne() {
        val connection = currentInputConnection ?: return
        lastSpaceTap = 0L
        val correction = lastCorrection
        lastCorrection = null

        // Selected text ko pehle delete karo; warna cursor ke pehle ka text mat chhedo.
        if (hasSelection()) {
            if (!commitToEditor(connection, "")) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }
            autocorrectOptOutWord = null
            afterTyping()
            return
        }

        // Autocorrect ke turant baad backspace original word wapas laata hai.
        if (correction != null && !isPrivate()) {
            val expected = correction.replaced + correction.suffix
            if (readTextBefore(connection, expected.length) == expected) {
                val restored = runCatching {
                    connection.deleteSurroundingText(expected.length, 0)
                }.getOrDefault(false) && commitToEditor(connection, correction.original)
                if (restored) {
                    autocorrectOptOutWord = correction.original
                    afterTyping()
                    return
                }
            }
        }

        if (!isPrivate() && autocorrectOptOutWord != null) {
            val beforeDelete = textBefore()
            if (beforeDelete.lastOrNull()?.let(::isWordChar) == true) {
                autocorrectOptOutWord = null
            }
        }

        // Private/password fields never expose text to NEXKEY; use the editor's key path.
        if (isPrivate()) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            afterTyping()
            return
        }

        // Android 7+ code-point delete se surrogate pairs safe rehte hain.
        // Multi-code-point emoji (skin tone, family, flags, keycaps) ko ek hi baar hatao.
        val before = readTextBefore(connection, 64)
        if (before.isNotEmpty()) {
            val (codePoints, utf16Units) = previousGraphemeDeleteLength(before)
            val deleted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching {
                    connection.deleteSurroundingTextInCodePoints(codePoints, 0)
                }.getOrDefault(false)
            } else {
                false
            }
            if (!deleted) {
                val fallback = runCatching {
                    connection.deleteSurroundingText(utf16Units, 0)
                }.getOrDefault(false)
                if (!fallback) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }
        } else {
            // Kuch custom social-app editors text query expose nahi karte.
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
        afterTyping()
    }

    /** Returns (code-point count, UTF-16 unit count) for the previous grapheme cluster. */
    private fun previousGraphemeDeleteLength(text: String): Pair<Int, Int> {
        if (text.isEmpty()) return 1 to 1
        var index = text.length
        var current = Character.codePointBefore(text, index)
        index -= Character.charCount(current)
        var count = 1
        var regionalCount = if (isRegionalIndicator(current)) 1 else 0

        while (index > 0) {
            val previous = Character.codePointBefore(text, index)
            val includePrevious = when {
                isGraphemeExtender(current) -> true
                current == 0x200D -> true // ZWJ ke pehle wala emoji
                previous == 0x200D -> true // ZWJ aur usse juda agla emoji
                isRegionalIndicator(current) && isRegionalIndicator(previous) &&
                    regionalCount % 2 == 1 -> true
                else -> false
            }
            if (!includePrevious) break
            index -= Character.charCount(previous)
            count++
            if (isRegionalIndicator(previous)) regionalCount++ else if (previous != 0x200D) regionalCount = 0
            current = previous
        }
        return count to (text.length - index)
    }

    private fun isRegionalIndicator(codePoint: Int): Boolean =
        codePoint in 0x1F1E6..0x1F1FF

    private fun isGraphemeExtender(codePoint: Int): Boolean {
        val kind = Character.getType(codePoint)
        return kind == Character.NON_SPACING_MARK.toInt() ||
            kind == Character.COMBINING_SPACING_MARK.toInt() ||
            kind == Character.ENCLOSING_MARK.toInt() ||
            codePoint == 0xFE0E || codePoint == 0xFE0F ||
            codePoint in 0x1F3FB..0x1F3FF ||
            codePoint in 0xE0020..0xE007F
    }

    private fun deleteWord() {
        if (isPrivate()) {
            deleteOne()
            return
        }
        val connection = currentInputConnection ?: return
        lastCorrection = null
        autocorrectOptOutWord = null
        if (hasSelection()) {
            if (!commitToEditor(connection, "")) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }
            afterTyping()
            return
        }
        val before = readTextBefore(connection, 200)
        if (before.isEmpty()) {
            // Custom editors may not expose surrounding text; keep backspace usable.
            deleteOne()
            return
        }
        val boundary = before.trimEnd().indexOfLast { it.isWhitespace() }
        val count = before.length - boundary - 1
        if (count > 0) {
            val deleted = runCatching { connection.deleteSurroundingText(count, 0) }
                .getOrDefault(false)
            if (!deleted) repeat(count.coerceAtMost(200)) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }
        }
        afterTyping()
    }

    private fun handleEnter() {
        val connection = currentInputConnection ?: return
        lastCorrection = null
        val correction = finishWord()
        val info = currentInputEditorInfo
        val noEnterAction = currentLayout != Layout.NUMERIC && info?.let {
            (it.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        } == true
        val action = enterAction()

        val actionSent = if (noEnterAction) {
            false
        } else {
            runCatching {
                when {
                    info != null && info.actionLabel != null && info.actionId != 0 ->
                        connection.performEditorAction(info.actionId)
                    action != EditorInfo.IME_ACTION_NONE ->
                        connection.performEditorAction(action)
                    else -> sendDefaultEditorAction(true)
                }
            }.getOrDefault(false)
        }

        // Newline sirf multiline editor ko bhejo. Single-line social fields mein
        // unsupported action ko newline se replace karna aksar no-op/galat behavior deta hai.
        if (!actionSent && isMultiLineTextField(info)) {
            if (commitToEditor(connection, "\n")) {
                lastCorrection = correction?.copy(suffix = "\n")
            }
        }
        afterTyping()
    }

    private fun isMultiLineTextField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val type = info.inputType
        return type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
            type and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
    }

    private fun enterAction(): Int {
        val numericFallback = currentLayout == Layout.NUMERIC
        val options = currentInputEditorInfo?.imeOptions
            ?: return if (numericFallback) EditorInfo.IME_ACTION_DONE
                else EditorInfo.IME_ACTION_NONE

        if (options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) {
            return if (numericFallback) EditorInfo.IME_ACTION_DONE
                else EditorInfo.IME_ACTION_NONE
        }

        val action = options and EditorInfo.IME_MASK_ACTION
        return when (action) {
            EditorInfo.IME_ACTION_UNSPECIFIED, EditorInfo.IME_ACTION_NONE ->
                if (numericFallback) EditorInfo.IME_ACTION_DONE
                else EditorInfo.IME_ACTION_NONE
            else -> action
        }
    }

    private fun enterLabel(): String {
        val info = currentInputEditorInfo
        if (info?.imeOptions?.and(EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0) {
            val custom = info?.actionLabel?.toString()?.trim().orEmpty()
            if (custom.isNotEmpty() && info != null && info.actionId != 0) return custom.take(7)
        }
        return when (enterAction()) {
            EditorInfo.IME_ACTION_SEARCH -> "🔍"
            EditorInfo.IME_ACTION_SEND -> "➤"
            EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> "→"
            EditorInfo.IME_ACTION_PREVIOUS -> "←"
            EditorInfo.IME_ACTION_DONE -> "✓"
            else -> "↵"
        }
    }

    // --------------------------------------------------
    // Suggestions and text context
    // --------------------------------------------------

    private fun isPrivate() = privacy.isPrivate(currentInputEditorInfo)

    private fun canAssist() = privacy.allowsAssistance(currentInputEditorInfo)

    private fun canAutoCorrect() = privacy.allowsAutoCorrect(currentInputEditorInfo)

    private fun canGlide() = privacy.allowsGlide(currentInputEditorInfo)

    private fun readTextBefore(connection: InputConnection?, length: Int): String =
        runCatching { connection?.getTextBeforeCursor(length, 0)?.toString() }
            .getOrNull().orEmpty()

    private fun readTextAfter(connection: InputConnection?, length: Int): String =
        runCatching { connection?.getTextAfterCursor(length, 0)?.toString() }
            .getOrNull().orEmpty()

    private fun hasSelection(): Boolean {
        if (selectionActive) return true
        // PrivacyManager blocks this query in password/incognito/no-learning fields.
        return !isPrivate() && runCatching {
            currentInputConnection?.getSelectedText(0)?.isNotEmpty() == true
        }.getOrDefault(false)
    }

    private fun textBefore(): String = readTextBefore(currentInputConnection, 100)

    private fun textAfter(): String = readTextAfter(currentInputConnection, 40)

    /** InputConnection implementations vary between apps; fall back to key events for ASCII. */
    private fun commitToEditor(
        connection: InputConnection,
        value: String,
        newCursorPosition: Int = 1
    ): Boolean {
        val committed = runCatching {
            connection.commitText(value, newCursorPosition)
        }.getOrDefault(false)
        if (committed) {
            selectionActive = false
            return true
        }
        if (value.isNotEmpty() && value.all {
                it.code in 0x20..0x7E || it == '\n' || it == '\t'
            }) {
            value.forEach { sendKeyChar(it) }
            selectionActive = false
            return true
        }
        return false
    }

    private fun isWordChar(c: Char) = c.isLetter() || c == '\''

    /** Cursor ke baad usi word ka bacha hissa ("he|llo" mein "llo"). */
    private fun wordAfterCursor() = textAfter().takeWhile { isWordChar(it) }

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

        // Privacy takes precedence over a previously copied preview.
        if (private) {
            clipboardPreviewText = null
            handler.removeCallbacks(clearClipboardPreview)
        } else {
            val preview = clipboardPreviewText
            if (!preview.isNullOrBlank()) {
                val oneLine = preview.replace(Regex("\\s+"), " ").trim()
                status.text = "📋 $oneLine"
                status.contentDescription = "Copied to clipboard: $preview"
                status.visibility = View.VISIBLE
                suggestionViews.forEach { it.visibility = View.GONE }
                return
            }
        }

        val before = if (!private) textBefore() else ""
        val word = currentWord(before)
        val tokenPrefix = before.dropLast(word.length).lastOrNull()
        val isMentionOrHashtag = tokenPrefix == '@' || tokenPrefix == '#'
        val hasSelection = !private && hasSelection()
        val words = if (private || hasSelection || isMentionOrHashtag ||
            !prefs.suggestions || !canAssist()
        ) {
            emptyList()
        } else {
            val (previous, older) = context(before)
            engine.suggest(word, previous, older)
        }

        status.text = when {
            privacy.incognito -> "🔒 INCOGNITO"
            private -> "🔒 PRIVATE"
            else -> "NEXKEY"
        }
        status.contentDescription = status.text
        status.visibility = if (words.isEmpty()) View.VISIBLE else View.GONE
        suggestionViews.forEachIndexed { index, view ->
            view.text = words.getOrNull(index).orEmpty()
            view.visibility = if (words.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun showClipboardPreview(value: String) {
        if (value.isBlank() || isPrivate() || privacy.incognito) return
        clipboardPreviewText = value.take(400)
        handler.removeCallbacks(clearClipboardPreview)
        updateSuggestions()
        handler.postDelayed(clearClipboardPreview, CLIPBOARD_PREVIEW_DURATION_MS)
    }

    private fun clearClipboardPreviewNow() {
        handler.removeCallbacks(clearClipboardPreview)
        clipboardPreviewText = null
        updateSuggestions()
    }

    private fun scheduleSuggestions() {
        handler.removeCallbacks(refresh)
        handler.postDelayed(refresh, 90L)
    }

    private fun applySuggestion(candidate: String) {
        if (candidate.isEmpty() || !canAssist()) return
        val connection = currentInputConnection ?: return
        if (hasSelection()) {
            if (commitToEditor(connection, candidate)) {
                lastCorrection = null
                autocorrectOptOutWord = null
                afterTyping()
            }
            return
        }
        val before = textBefore()
        val word = currentWord(before)
        // Cursor word ke beech ho to poora word badalna hai, sirf aadha nahi.
        val after = textAfter()
        val tail = after.takeWhile { isWordChar(it) }
        val next = after.getOrNull(tail.length)
        val needsSpace = next == null || next.isLetterOrDigit()
        runCatching { connection.beginBatchEdit() }
        val deleted = if (word.isNotEmpty() || tail.isNotEmpty()) {
            runCatching { connection.deleteSurroundingText(word.length, tail.length) }
                .getOrDefault(false)
        } else true
        val committed = deleted && commitToEditor(connection,
            if (needsSpace) "$candidate " else candidate)
        runCatching { connection.endBatchEdit() }
        if (!committed) return
        learn(candidate, before.dropLast(word.length))
        lastCorrection = null
        autocorrectOptOutWord = null
        afterTyping()
    }

    private fun updateAutoCap() {
        // Private field mein text nahi padhte.
        if (shiftMode == 2 || isPrivate()) return
        val info = currentInputEditorInfo ?: return
        val caps = runCatching {
            currentInputConnection?.getCursorCapsMode(info.inputType) ?: 0
        }.getOrDefault(0)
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

    private fun fallbackEmojiCategories(): List<Pair<String, List<String>>> = listOf(
        "😀" to "😀 😃 😄 😁 😆 😅 🤣 😂 🙂 🙃 😉 😊 😇 🥰 😍 🤩 😘 😗 😚 😙 🥲 😋 😛 😜 🤪 😝 🤑 🤗 🤭 🤫 🤔 🤐 🤨 😐 😑 😶 😏 😒 🙄 😬 😮‍💨 🤥 😌 😔 😪 🤤 😴 😷 🤒 🤕 🤢 🤮 🤧 🥵 🥶 🥴 😵 🤯 🤠 🥳 🥸 😎 🤓 🧐 😕 😟 🙁 😮 😯 😲 😳 🥺 😦 😧 😨 😰 😥 😢 😭 😱 😖 😣 😞 😓 😩 😫 🥱 😤 😡 😠 🤬 💀 💩 🤡 ❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❤️‍🔥 💕 💞 💓 💗 💖 💘 💝".split(" "),
        "👋" to "👋 🤚 🖐️ ✋ 🖖 👌 🤌 🤏 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 🖕 👇 ☝️ 👍 👎 ✊ 👊 🤛 🤜 👏 🙌 👐 🤲 🤝 🙏 ✍️ 💅 🤳 💪 🦾 🧠 👀 👁️ 👅 👄 👑".split(" "),
        "🐻" to "🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐻‍❄️ 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🙈 🙉 🙊 🐒 🐔 🐧 🐦 🐤 🦆 🦅 🦉 🦇 🐺 🐗 🐴 🦄 🐝 🐛 🦋 🐌 🐞 🐜 🐢 🐍 🦎 🐙 🦑 🦐 🦀 🐡 🐠 🐟 🐬 🐳 🦈 🌸 🌹 🌺 🌻 🌼 🌷 🌱 🌲 🌳 🌴 🌵 🍀 🍁 🍂 🍃".split(" "),
        "🍔" to "🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🫐 🍈 🍒 🍑 🥭 🍍 🥥 🥝 🍅 🥑 🥦 🥬 🥒 🌶️ 🌽 🥕 🧄 🧅 🥔 🍞 🥐 🥖 🧀 🥚 🍳 🥞 🧇 🥓 🥩 🍗 🍖 🌭 🍔 🍟 🍕 🥪 🌮 🌯 🥗 🍿 🧂 🥫 🍱 🍘 🍙 🍚 🍛 🍜 🍝 🍠 🍢 🍣 🍤 🍡 🥟 🍦 🍧 🍨 🍩 🍪 🎂 🍰 🧁 🥧 🍫 🍬 🍭 ☕ 🍵 🧃 🥤 🧋".split(" "),
        "⚽" to "⚽ 🏀 🏈 ⚾ 🥎 🎾 🏐 🏉 🥏 🎱 🪀 🏓 🏸 🏒 🏏 ⛳ 🏹 🎣 🤿 🥊 🥋 🎽 🛹 🛼 🛷 ⛸️ 🎯 🎮 🕹️ 🎲 🧩 ♟️ 🎭 🎨 🎬 🎤 🎧 🎼 🎹 🥁 🎷 🎺 🎸 🎻 🏆 🥇 🥈 🥉 🏅 🎖️".split(" "),
        "💡" to "⌚ 📱 💻 ⌨️ 🖥️ 🖨️ 🖱️ 💾 💿 📀 📷 📸 📹 🎥 📞 ☎️ 📟 📠 📺 📻 🧭 ⏰ ⏱️ ⏲️ ⏳ 🔋 🔌 💡 🔦 🕯️ 💸 💵 💴 💶 💷 💰 💳 💎 ⚖️ 🔧 🔨 ⚒️ 🛠️ ⛏️ ⚙️ 🔗 ⛓️ 🧲 🔫 💣 🔪 🛡️ 🚬 ⚰️ 🔮 🧿 💈 ⚗️ 🔭 🔬 🕳️ 🩹 🩺 💊 💉 🧬 🦠 🧫 🧪 🌡️ 🧹 🧺 🧻 🚽 🚿 🛁 🧼 🧽 🧴 🛎️ 🔑 🗝️ 🚪 🪑 🛋️ 🛏️ 🖼️ 🛍️ 🎁 🎈 🎏 🎀 🎊 🎉 ✉️ 📩 📨 📧 💌 📥 📤 📦 🏷️ 📪 📫 📬 📭 📮 📜 📄 📃 📑 📊 📈 📉 🗒️ 🗓️ 📆 📅 📇 🗃️ 🗳️ 🗄️ 📋 📁 📂 🗂️ 🗞️ 📰 📓 📔 📒 📕 📗 📘 📙 📚 📖 🔖 🧷 📎 🖇️ 📐 📏 📌 📍 ✂️ 🖊️ 🖋️ ✒️ 🖌️ 🖍️ 📝 ✏️ 🔍 🔎 🔏 🔐 🔒 🔓".split(" ")
    )

    private fun loadEmojis() {
        Thread({
            val groups = linkedMapOf<String, LinkedHashSet<String>>()
            var currentGroup: String? = null
            val glyphPaint = Paint()

            try {
                assets.open("emoji-test.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { line ->
                        when {
                            line.startsWith("# group: ") -> {
                                val groupName = line.substringAfter("# group: ").trim()
                                currentGroup = if (groupName == "Component") null else groupName
                                if (currentGroup != null) {
                                    groups.getOrPut(groupName) { linkedSetOf() }
                                }
                            }
                            line.isBlank() || line.startsWith("#") -> Unit
                            else -> {
                                val group = currentGroup ?: return@forEach
                                val parts = line.split("#", limit = 2)
                                if (parts.size != 2) return@forEach

                                val status = parts[0].substringAfter(";", "")
                                    .trim()
                                    .substringBefore(' ')
                                if (status == "fully-qualified") {
                                    val emoji = parts[1].trim().substringBefore(' ')
                                    if (emoji.isNotEmpty() && glyphPaint.hasGlyph(emoji)) {
                                        groups.getOrPut(group) { linkedSetOf() }.add(emoji)
                                    }
                                }
                            }
                        }
                    }
                }

                val icons = mapOf(
                    "Smileys & Emotion" to "😀",
                    "People & Body" to "👋",
                    "Animals & Nature" to "🐻",
                    "Food & Drink" to "🍔",
                    "Travel & Places" to "🚗",
                    "Activities" to "⚽",
                    "Objects" to "💡",
                    "Symbols" to "🔣",
                    "Flags" to "🎌"
                )

                val parsed = groups.mapNotNull { (group, values) ->
                    if (values.isEmpty()) null else (icons[group] ?: "😀") to values.toList()
                }
                if (parsed.isNotEmpty()) {
                    dictionaryHandler.post {
                        emojiCategories = parsed
                        if (currentLayout == Layout.EMOJI) render()
                    }
                }
            } catch (error: Exception) {
                Log.w("NEXKEY", "Using built-in emoji fallback (emoji-test.txt unavailable)", error)
            }
        }, "NEXKEY-Emojis").apply {
            isDaemon = true
            start()
        }
    }

    private fun recentEmojis(): List<String> =
        prefs.raw.getString("recent_emojis", "").orEmpty()
            .split(" ").filter { it.isNotEmpty() }

    private fun commitEmoji(emoji: String) {
        val connection = currentInputConnection ?: return
        if (!commitToEditor(connection, emoji)) return
        lastCorrection = null
        if (!isPrivate()) {
            val recent = (listOf(emoji) + recentEmojis()).distinct().take(24)
            prefs.raw.edit().putString("recent_emojis", recent.joinToString(" ")).apply()
        }
        afterTyping()
    }

    private fun renderEmoji(parent: LinearLayout) {
        val recent = if (isPrivate()) emptyList() else recentEmojis()
        val pages = listOf("🕘" to recent) + emojiCategories
        if (emojiCategory >= pages.size) emojiCategory = 0
        if (emojiCategory == 0 && recent.isEmpty() && pages.size > 1) emojiCategory = 1

        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pages.forEachIndexed { index, page ->
            val tab = text(page.first, 18f, theme.text).apply {
                if (index == emojiCategory) background = rounded(theme.key)
                setOnClickListener {
                    feedback(it)
                    emojiCategory = index
                    render()
                }
            }
            tabsRow.addView(tab, LinearLayout.LayoutParams(dp(42), dp(38)).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        val tabScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabsRow, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }
        parent.addView(tabScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(38)
        ))

        val emojis = pages[emojiCategory].second
        if (emojis.isEmpty()) {
            val emptyBox = panel(parent, keysHeight() - rowHeight() - dp(38))
            note(emptyBox, "No recent emojis yet. Pick a category tab above.")
        } else {
            val grid = GridView(this).apply {
                numColumns = 8
                horizontalSpacing = 0
                verticalSpacing = 0
                stretchMode = GridView.STRETCH_COLUMN_WIDTH
                isVerticalScrollBarEnabled = true
                isHorizontalScrollBarEnabled = false
                adapter = object : BaseAdapter() {
                    override fun getCount(): Int = emojis.size
                    override fun getItem(position: Int): String = emojis[position]
                    override fun getItemId(position: Int): Long = position.toLong()

                    override fun getView(
                        position: Int,
                        convertView: View?,
                        parentView: ViewGroup
                    ): View {
                        val cell = (convertView as? TextView) ?: text("", 24f, theme.text).apply {
                            minHeight = dp(46)
                            layoutParams = AbsListView.LayoutParams(
                                AbsListView.LayoutParams.MATCH_PARENT,
                                dp(46)
                            )
                        }
                        val emoji = getItem(position)
                        cell.text = emoji
                        cell.contentDescription = emoji
                        cell.setOnClickListener {
                            feedback(it)
                            commitEmoji(emoji)
                        }
                        return cell
                    }
                }
            }
            parent.addView(grid, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                keysHeight() - rowHeight() - dp(38)
            ))
        }

        addKeyRow(parent, listOf(
            KeySpec("ABC", 2f, KeyType.MODE),
            KeySpec("space", 4f, KeyType.SPACE),
            KeySpec("⌫", 2f, KeyType.DELETE)
        ))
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
            if (isMarkedSensitive(clip)) return
            // Poora text jaisa hai waisa (trim nahi), saare items ke saath.
            val value = (0 until clip.itemCount)
                .mapNotNull { clip.getItemAt(it).coerceToText(this)?.toString() }
                .filter { it.isNotBlank() }
                .joinToString("\n")
            if (value.isNotBlank()) {
                clips.add(value)
                showClipboardPreview(value)
            }
        } catch (error: Exception) {
            Log.e("NEXKEY", "Clipboard read failed", error)
        }
    }

    private fun isMarkedSensitive(clip: ClipData): Boolean =
        clip.description.extras?.getBoolean(EXTRA_IS_SENSITIVE, false) == true

    private fun renderClipboard(parent: LinearLayout) {
        val list = panel(parent, keysHeight() - rowHeight())
        when {
            isPrivate() -> note(list, "Clipboard is Disabled in Private Mode")
            !prefs.clipboardHistory -> {
                note(list, "Clipboard History Currently off " +
                    "encrypted save hota hai.")
                settingRow(list, "To on clipboard history", "ON") {
                    prefs.clipboardHistory = true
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

    /**
     * Creates a bounded, vertically scrollable content area and returns its inner
     * column. The ScrollView is attached to [parent] here; callers add rows to
     * the returned column.
     */
    private fun panel(parent: LinearLayout, height: Int): LinearLayout {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(content, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        parent.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            height.coerceAtLeast(dp(1))
        ))
        return content
    }

    private fun note(parent: LinearLayout, message: String) {
        val view = text(message, 13f, theme.muted).apply {
            isSingleLine = false
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = rounded(theme.key)
        }
        parent.addView(view, spaced(dp(46)))
    }

    private fun settingRow(
        parent: LinearLayout,
        title: String,
        value: String,
        action: () -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(theme.key)
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener {
                feedback(it)
                action()
            }
        }
        val label = text(title, 13f, theme.text).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            isSingleLine = false
        }
        val button = text(value, 12f, theme.accent).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), 0, dp(10), 0)
        }
        row.addView(label, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.MATCH_PARENT, 1f
        ))
        row.addView(button, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        ))
        parent.addView(row, spaced(dp(46)))
    }

    private fun spaced(height: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            height
        ).apply {
            setMargins(0, dp(2), 0, dp(2))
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
                val connection = currentInputConnection
                if (connection != null && commitToEditor(connection, entry.text)) {
                    lastCorrection = null
                    switchTo(Layout.LETTERS)
                    afterTyping()
                }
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
        fun refresh() {
            render()
        }

        // Top action strip: Back on left, destructive clear actions on right
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backBtn = text("← Back", 13f, theme.text).apply {
            background = rounded(theme.special)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener {
                feedback(it)
                currentLayout = Layout.LETTERS
                refresh()
            }
        }
        val clearLearnedBtn = text("Clear Words", 11f, theme.accent).apply {
            background = rounded(theme.key)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener {
                feedback(it)
                prefs.deleteLearned()
                syncLearningSettings()
                refresh()
            }
        }
        val clearClipsBtn = text("Clear Clips", 11f, theme.accent).apply {
            background = rounded(theme.key)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener {
                feedback(it)
                clips.clear()
                refresh()
            }
        }
        header.addView(backBtn, LinearLayout.LayoutParams(0, dp(38), 1.3f).apply {
            setMargins(dp(3), dp(3), dp(3), dp(3))
        })
        header.addView(clearLearnedBtn, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
            setMargins(dp(3), dp(3), dp(3), dp(3))
        })
        header.addView(clearClipsBtn, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
            setMargins(dp(3), dp(3), dp(3), dp(3))
        })
        list.addView(header)

        data class SettingItem(val title: String, val value: String, val action: () -> Unit)

        val items = listOf(
            SettingItem("Theme", theme.name) {
                prefs.themeIndex = if (prefs.themeIndex >= KeyboardPrefs.IMPORTED_THEME_BASE) {
                    0
                } else {
                    (prefs.themeIndex + 1) % KeyboardThemes.all.size
                }
            },
            SettingItem("Theme packs", "OPEN APP") {
                openThemePacks()
            },
            SettingItem("Key size", listOf("Small", "Medium", "Large")[prefs.keySize]) {
                prefs.keySize = (prefs.keySize + 1) % 3
            },
            SettingItem("Resize", "${prefs.keyScale}%") {
                resizing = true
                currentLayout = Layout.LETTERS
            },
            SettingItem("Number row", onOff(prefs.numberRow)) {
                prefs.numberRow = !prefs.numberRow
            },
            SettingItem("Suggestions", onOff(prefs.suggestions)) {
                prefs.suggestions = !prefs.suggestions
            },
            SettingItem("Autocorrect", onOff(prefs.autocorrect)) {
                prefs.autocorrect = !prefs.autocorrect
            },
            SettingItem("Glide typing", onOff(prefs.glideTyping)) {
                prefs.glideTyping = !prefs.glideTyping
            },
            SettingItem("Vibration", onOff(prefs.haptics)) {
                prefs.haptics = !prefs.haptics
            },
            SettingItem("Key sound", onOff(prefs.sound)) {
                prefs.sound = !prefs.sound
            },
            SettingItem("Learning", onOff(prefs.personalization)) {
                prefs.personalization = !prefs.personalization
                syncLearningSettings()
            },
            SettingItem("Clipboard", onOff(prefs.clipboardHistory)) {
                prefs.clipboardHistory = !prefs.clipboardHistory
                if (!prefs.clipboardHistory) {
                    clips.forget()
                    clearClipboardPreviewNow()
                }
                updateClipListener()
            }
        )

        items.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            pair.forEach { item ->
                row.addView(
                    settingGridCard(item.title, item.value) {
                        item.action()
                        refresh()
                    },
                    LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                        setMargins(dp(3), dp(3), dp(3), dp(3))
                    }
                )
            }
            if (pair.size == 1) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                })
            }
            list.addView(row)
        }
    }

    // --------------------------------------------------
    // Custom keyboard theme editor
    // --------------------------------------------------

    private data class ThemeColorPart(val key: String, val title: String)

    private val themeColorParts = listOf(
        ThemeColorPart("background", "Keyboard background"),
        ThemeColorPart("key", "Normal keys"),
        ThemeColorPart("special", "Special keys"),
        ThemeColorPart("text", "Key text"),
        ThemeColorPart("muted", "Muted text"),
        ThemeColorPart("accent", "Accent / enter key"),
        ThemeColorPart("onAccent", "Text on accent key")
    )

    private val themePalette = intArrayOf(
        0xFF0F0E17.toInt(), 0xFF25232F.toInt(), 0xFF000000.toInt(),
        0xFF263238.toInt(), 0xFF08151F.toInt(), 0xFF1C1014.toInt(),
        0xFFFFFFFF.toInt(), 0xFFF5F3FF.toInt(), 0xFFE9EBF1.toInt(),
        0xFF9B7BFF.toInt(), 0xFF5B4BD6.toInt(), 0xFF4CC9F0.toInt(),
        0xFF7CF2C6.toInt(), 0xFFFF8A65.toInt(), 0xFFFFD166.toInt(),
        0xFFEF476F.toInt(), 0xFF06D6A0.toInt(), 0xFF86A8BD.toInt()
    )

    private fun renderThemeEditor(parent: LinearLayout) {
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(list, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ))
            viewTreeObserver.addOnScrollChangedListener {
                themeEditorScrollY = scrollY
            }
        }
        parent.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            keysHeight().coerceAtLeast(dp(1))
        ))
        val savedY = themeEditorScrollY
        scroll.post { scroll.scrollTo(0, savedY) }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = text("← Settings", 13f, theme.text).apply {
            background = rounded(theme.special)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener {
                feedback(it)
                themeEditorScrollY = 0
                currentLayout = Layout.SETTINGS
                render()
            }
        }
        val reset = text("Reset colors", 12f, theme.accent).apply {
            background = rounded(theme.key)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener {
                feedback(it)
                prefs.resetCustomThemeColors()
                prefs.themeIndex = KeyboardThemes.customIndex
                render()
            }
        }
        header.addView(back, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
            setMargins(dp(3), dp(3), dp(3), dp(3))
        })
        header.addView(reset, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
            setMargins(dp(3), dp(3), dp(3), dp(3))
        })
        list.addView(header)

        note(list, "Choose a color for each keyboard part. Changes apply immediately.")

        themeColorParts.forEach { part ->
            val current = prefs.customThemeColor(part.key)
            val heading = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val label = text(part.title, 12f, theme.text).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
            }
            val hex = "#" + Integer.toHexString(current).uppercase().padStart(8, '0')
            val value = text(hex, 10.5f, theme.accent).apply {
                typeface = Typeface.DEFAULT_BOLD
            }
            heading.addView(label, LinearLayout.LayoutParams(0, dp(30), 1f))
            heading.addView(value, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)
            ))
            list.addView(heading)

            val swatches = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            themePalette.forEach { color ->
                val selected = color == current
                val swatch = View(this).apply {
                    background = GradientDrawable().apply {
                        setColor(color)
                        setStroke(
                            dp(if (selected) 3 else 1),
                            if (selected) theme.accent else theme.muted
                        )
                        cornerRadius = dp(8).toFloat()
                    }
                    contentDescription = "Choose ${part.title} color"
                    setOnClickListener {
                        feedback(it)
                        prefs.setCustomThemeColor(part.key, color)
                        render()
                    }
                }
                swatches.addView(swatch, LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                })
            }

            val horizontal = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(swatches, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                ))
            }
            list.addView(horizontal, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36)
            ))
        }
    }

    private fun openThemePacks() {
        try {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (error: Exception) {
            Log.e("NEXKEY", "Could not open theme packs", error)
        }
    }

    private fun settingGridCard(
        title: String, value: String, action: () -> Unit
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(theme.key)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener {
                feedback(it)
                action()
            }
        }
        val name = text(title, 12.5f, theme.text).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            ellipsize = TextUtils.TruncateAt.END
        }
        val state = text(value, 11.5f, theme.accent).apply {
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        card.addView(name, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        card.addView(state, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT
        ).apply { leftMargin = dp(6) })
        return card
    }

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