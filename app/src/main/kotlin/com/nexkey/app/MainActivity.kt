package com.nexkey.app

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.net.Uri
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import com.nexkey.app.keyboard.ClipboardStore
import com.nexkey.app.keyboard.KeyboardPrefs
import com.nexkey.app.keyboard.KeyboardThemes
import com.nexkey.app.keyboard.NexkeyIme

class MainActivity : Activity() {

    private companion object {
        const val REQUEST_IMPORT_THEME = 4107
        const val MAX_THEME_FILE_BYTES = 64 * 1024
    }

    private enum class Tab(val label: String) {
        APPEARANCE("Appearance"),
        TYPING("Typing"),
        PRIVACY("Privacy")
    }

    // Unified Obsidian & Violet Design Tokens
    private object Palette {
        val bg = Color.parseColor("#090B10")
        val surface = Color.parseColor("#131722")
        val surfaceElevated = Color.parseColor("#1B2130")
        val border = Color.parseColor("#252D40")
        val accent = Color.parseColor("#8B5CF6")
        val accentSoft = Color.parseColor("#231D3B")
        val accentText = Color.parseColor("#EDE9FE")
        val success = Color.parseColor("#10B981")
        val successSoft = Color.parseColor("#102924")
        val danger = Color.parseColor("#F87171")
        val dangerSoft = Color.parseColor("#2A161C")
        val textPrimary = Color.parseColor("#F8FAFC")
        val textSecondary = Color.parseColor("#94A3B8")
        val textMuted = Color.parseColor("#64748B")
    }

    private lateinit var prefs: KeyboardPrefs
    private lateinit var clips: ClipboardStore

    private var activeTab = Tab.APPEARANCE
    private var confirmClearWords = false
    private var confirmClearClips = false

    private lateinit var rootContainer: LinearLayout
    private lateinit var statusBadge: TextView
    private lateinit var enableBtn: TextView
    private lateinit var selectBtn: TextView
    private lateinit var tabContentHost: FrameLayout
    private val tabButtons = mutableMapOf<Tab, TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = KeyboardPrefs(this)
        clips = ClipboardStore(prefs)

        window.statusBarColor = Palette.bg
        window.navigationBarColor = Palette.bg
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                window.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        }

        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.bg)
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }

        rootContainer.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(
                dp(16),
                insets.systemWindowInsetTop + dp(12),
                dp(16),
                insets.systemWindowInsetBottom + dp(10)
            )
            insets
        }

        buildScreen()
        setContentView(rootContainer)
    }

    override fun onResume() {
        super.onResume()
        confirmClearWords = false
        confirmClearClips = false
        refreshSetupState()
        renderTabContent()
    }

    private fun buildScreen() {
        rootContainer.removeAllViews()

        // 1. Compact Header
        rootContainer.addView(buildHeader(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        // 2. Compact Setup & Quick Test Card
        rootContainer.addView(buildSetupCard(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        // 3. Segmented Category Tabs
        rootContainer.addView(buildTabBar(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(42)
        ).apply { topMargin = dp(12) })

        // 4. Tab Content Viewport (fills remaining screen cleanly)
        tabContentHost = FrameLayout(this)
        rootContainer.addView(tabContentHost, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ).apply { topMargin = dp(10) })

        // 5. Minimal Footer
        val footer = TextView(this).apply {
            text = "NEXKEY 1.0  •  Zero Network Requests"
            textSize = 11f
            setTextColor(Palette.textMuted)
            gravity = Gravity.CENTER
        }
        rootContainer.addView(footer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        refreshSetupState()
        selectTab(activeTab)
    }

    // --------------------------------------------------
    // Header & Setup
    // --------------------------------------------------

    private fun buildHeader(): View {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val title = TextView(this).apply {
            text = "NEXKEY"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setTextColor(Palette.textPrimary)
        }
        val subtitle = TextView(this).apply {
            text = "Private. Offline. Yours."
            textSize = 12.5f
            setTextColor(Palette.textSecondary)
        }
        titleCol.addView(title)
        titleCol.addView(subtitle)

        statusBadge = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }

        header.addView(titleCol, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ))
        header.addView(statusBadge, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return header
    }

    private fun buildSetupCard(): View {
        val card = cardContainer()

        val stepRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        enableBtn = TextView(this).apply {
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setOnClickListener {
                tap(it)
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        }

        selectBtn = TextView(this).apply {
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setOnClickListener {
                tap(it)
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            }
        }

        stepRow.addView(enableBtn, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
            rightMargin = dp(6)
        })
        stepRow.addView(selectBtn, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
            leftMargin = dp(6)
        })

        val testInput = EditText(this).apply {
            hint = "Try typing here to test NEXKEY..."
            textSize = 13.5f
            setTextColor(Palette.textPrimary)
            setHintTextColor(Palette.textMuted)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = pillDrawable(Palette.surfaceElevated, Palette.border, dp(10))
            setPadding(dp(12), 0, dp(12), 0)
            isSingleLine = true
        }

        card.addView(stepRow)
        card.addView(testInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(40)
        ).apply { topMargin = dp(10) })

        return card
    }

    private fun refreshSetupState() {
        val enabled = isImeEnabled()
        val selected = isImeSelected()

        if (enabled) {
            enableBtn.text = "✓ 1. Enabled"
            enableBtn.setTextColor(Palette.success)
            enableBtn.background = pillDrawable(Palette.successSoft, Palette.success, dp(10))
        } else {
            enableBtn.text = "1. Enable Keyboard"
            enableBtn.setTextColor(Palette.textPrimary)
            enableBtn.background = pillDrawable(Palette.surfaceElevated, Palette.border, dp(10))
        }

        if (selected) {
            selectBtn.text = "✓ 2. Selected"
            selectBtn.setTextColor(Palette.success)
            selectBtn.background = pillDrawable(Palette.successSoft, Palette.success, dp(10))
        } else {
            selectBtn.text = "2. Select NEXKEY"
            selectBtn.setTextColor(Palette.textPrimary)
            selectBtn.background = pillDrawable(
                if (enabled) Palette.accent else Palette.surfaceElevated,
                if (enabled) Palette.accent else Palette.border,
                dp(10)
            )
        }

        if (enabled && selected) {
            statusBadge.text = "● ACTIVE"
            statusBadge.setTextColor(Palette.success)
            statusBadge.background = pillDrawable(Palette.successSoft, null, dp(20))
        } else {
            statusBadge.text = "SETUP NEEDED"
            statusBadge.setTextColor(Palette.accentText)
            statusBadge.background = pillDrawable(Palette.accentSoft, Palette.accent, dp(20))
        }
    }

    private fun isImeEnabled(): Boolean {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        return imm.enabledInputMethodList.any { it.packageName == packageName }
    }

    private fun isImeSelected(): Boolean {
        val current = Settings.Secure.getString(
            contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD
        ).orEmpty()
        val expected = ComponentName(this, NexkeyIme::class.java).flattenToShortString()
        return current == expected || current.startsWith("$packageName/")
    }

    // --------------------------------------------------
    // Segmented Tab Bar
    // --------------------------------------------------

    private fun buildTabBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pillDrawable(Palette.surface, Palette.border, dp(12))
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        tabButtons.clear()
        Tab.values().forEach { tab ->
            val btn = TextView(this).apply {
                text = tab.label
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setOnClickListener {
                    tap(it)
                    selectTab(tab)
                }
            }
            tabButtons[tab] = btn
            bar.addView(btn, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
            ))
        }
        return bar
    }

    private fun selectTab(tab: Tab) {
        activeTab = tab
        confirmClearWords = false
        confirmClearClips = false
        tabButtons.forEach { (t, btn) ->
            val active = t == tab
            btn.setTextColor(if (active) Palette.textPrimary else Palette.textSecondary)
            btn.background = if (active) pillDrawable(Palette.accent, null, dp(9)) else null
        }
        renderTabContent()
    }

    private fun renderTabContent() {
        if (!::tabContentHost.isInitialized) return
        tabContentHost.removeAllViews()

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        val content = when (activeTab) {
            Tab.APPEARANCE -> buildAppearanceTab()
            Tab.TYPING -> buildTypingTab()
            Tab.PRIVACY -> buildPrivacyTab()
        }
        scroll.addView(content, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        tabContentHost.addView(scroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    // --------------------------------------------------
    // Tab 1: Appearance
    // --------------------------------------------------

    private fun openThemePackPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                "application/json", "text/plain", "application/octet-stream"
            ))
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_IMPORT_THEME)
        } catch (error: Exception) {
            Toast.makeText(this, "No file picker is available.", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Uses the platform document picker result for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_IMPORT_THEME || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                var total = 0
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_THEME_FILE_BYTES) { "Theme file is too large (64 KB max)." }
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            } ?: throw IllegalArgumentException("Could not read the selected theme file.")

            val themePack = parseThemePack(String(bytes, Charsets.UTF_8))
            prefs.importThemePack(themePack)
            Toast.makeText(this, "Theme '${themePack.name}' imported and applied.", Toast.LENGTH_LONG).show()
            renderTabContent()
        } catch (error: Exception) {
            Toast.makeText(
                this,
                "Theme import failed: ${error.message ?: "Invalid theme pack"}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun parseThemePack(source: String): com.nexkey.app.keyboard.KeyboardTheme {
        val json = JSONObject(source)
        val name = json.optString("name").trim()
        require(name.isNotEmpty()) { "The pack must include a name." }

        fun color(key: String, fallback: Int): Int {
            val rawColor = json.optString(key, "").trim()
            if (rawColor.isEmpty()) return fallback
            val hex = rawColor.removePrefix("#")
            require(hex.length == 6 || hex.length == 8) {
                "Invalid '$key' colour. Use #RRGGBB or #AARRGGBB."
            }
            require(hex.all { it.digitToIntOrNull(16) != null }) {
                "Invalid hex digits in '$key'."
            }
            val argb = if (hex.length == 6) "FF$hex" else hex
            return argb.toLong(16).toInt()
        }

        val fallback = KeyboardThemes.custom
        require(json.has("background") && json.has("key") && json.has("accent")) {
            "The pack needs background, key and accent colours."
        }
        return com.nexkey.app.keyboard.KeyboardTheme(
            name = name.take(40),
            background = color("background", fallback.background),
            key = color("key", fallback.key),
            special = color("special", fallback.special),
            text = color("text", fallback.text),
            muted = color("muted", fallback.muted),
            accent = color("accent", fallback.accent),
            onAccent = color("onAccent", fallback.onAccent)
        )
    }

    private fun buildAppearanceTab(): View {
        val card = cardContainer()

        card.addView(sectionLabel("THEME"))

        val stripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        data class ThemeOption(val index: Int, val theme: com.nexkey.app.keyboard.KeyboardTheme)

        val themeOptions = KeyboardThemes.all.mapIndexed { index, item ->
            ThemeOption(index, if (index == KeyboardThemes.customIndex) prefs.theme else item)
        }.toMutableList()
        prefs.importedThemes.forEachIndexed { packIndex, pack ->
            themeOptions.add(ThemeOption(KeyboardPrefs.IMPORTED_THEME_BASE + packIndex, pack))
        }

        themeOptions.forEach { option ->
            val selected = prefs.themeIndex == option.index
            val displayTheme = option.theme
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = pillDrawable(
                    if (selected) Palette.accentSoft else Palette.surfaceElevated,
                    if (selected) Palette.accent else Palette.border,
                    dp(12)
                )
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener {
                    tap(it)
                    prefs.themeIndex = option.index
                    renderTabContent()
                }
            }

            val preview = MiniKeyboardPreview(
                this, displayTheme.background, displayTheme.key, displayTheme.accent
            )
            val label = TextView(this).apply {
                val title = if (displayTheme.name == "Custom") "Classic" else displayTheme.name
                text = if (selected) "✓ $title" else title
                textSize = 11.5f
                typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (selected) Palette.textPrimary else Palette.textSecondary)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            tile.addView(preview, LinearLayout.LayoutParams(dp(74), dp(48)))
            tile.addView(label, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) })

            strip.addView(tile, LinearLayout.LayoutParams(
                dp(90), ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(8) })
        }

        stripScroll.addView(strip)
        card.addView(stripScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        card.addView(divider(), dividerParams(vertical = 10))
        card.addView(sectionLabel("IMPORT THEME PACK"))

        val importDescription = TextView(this).apply {
            text = "Choose a Nexkey theme pack (.json). The complete keyboard look is imported at once—no manual colour picking."
            textSize = 12f
            setTextColor(Palette.textSecondary)
        }
        card.addView(importDescription, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })

        val importRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val importButton = TextView(this).apply {
            text = "＋  Import theme file"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Palette.textPrimary)
            background = pillDrawable(Palette.accent, Palette.accent, dp(10))
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener {
                tap(it)
                openThemePackPicker()
            }
        }
        importRow.addView(importButton, LinearLayout.LayoutParams(
            0, dp(40), 1f
        ))
        if (prefs.themeIndex >= KeyboardPrefs.IMPORTED_THEME_BASE) {
            val removeButton = TextView(this).apply {
                text = "Remove selected"
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Palette.danger)
                setPadding(dp(12), 0, dp(8), 0)
                setOnClickListener {
                    tap(it)
                    prefs.removeImportedTheme(prefs.themeIndex - KeyboardPrefs.IMPORTED_THEME_BASE)
                    renderTabContent()
                }
            }
            importRow.addView(removeButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)
            ))
        }
        card.addView(importRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        if (prefs.hasImportedTheme) {
            val importedInfo = TextView(this).apply {
                val activePack = if (prefs.themeIndex >= KeyboardPrefs.IMPORTED_THEME_BASE) {
                    "  •  Active: ${prefs.theme.name}"
                } else {
                    ""
                }
                text = "Imported packs: ${prefs.importedThemes.size}$activePack"
                textSize = 11f
                setTextColor(Palette.success)
            }
            card.addView(importedInfo, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) })
        }

        val formatHint = TextView(this).apply {
            text = "Pack format: name, background, key, special, text, muted, accent, onAccent. Hex colours use #RRGGBB or #AARRGGBB."
            textSize = 10.5f
            setTextColor(Palette.textMuted)
        }
        card.addView(formatHint, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })

        card.addView(divider(), dividerParams())
        card.addView(sectionLabel("KEY SIZE"))

        val sizes = listOf("Small", "Medium", "Large")
        card.addView(
            segmentedSelector(sizes, prefs.keySize) { chosen ->
                prefs.keySize = chosen
                renderTabContent()
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)
            ).apply { topMargin = dp(8) }
        )

        val tip = TextView(this).apply {
            text = "Tip: Use the ↕ button on the keyboard toolbar for fine height scaling (70%–140%)."
            textSize = 12f
            setTextColor(Palette.textMuted)
        }
        card.addView(tip, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        return card
    }

    // --------------------------------------------------
    // Tab 2: Typing
    // --------------------------------------------------

    private fun buildTypingTab(): View {
        val card = cardContainer()

        data class ToggleSpec(
            val title: String,
            val subtitle: String,
            val checked: Boolean,
            val onToggle: (Boolean) -> Unit
        )

        val toggles = listOf(
            ToggleSpec("Number row", "Show digits 1–0 above letters", prefs.numberRow) {
                prefs.numberRow = it
            },
            ToggleSpec("Suggestions", "Word and next-word predictions", prefs.suggestions) {
                prefs.suggestions = it
            },
            ToggleSpec("Auto-correction", "Fix common typos on space", prefs.autocorrect) {
                prefs.autocorrect = it
            },
            ToggleSpec("Glide typing", "Swipe across keys to form words", prefs.glideTyping) {
                prefs.glideTyping = it
            },
            ToggleSpec("Vibration", "Haptic feedback on keypress", prefs.haptics) {
                prefs.haptics = it
            },
            ToggleSpec("Key sound", "Subtle click sound when typing", prefs.sound) {
                prefs.sound = it
            }
        )

        toggles.forEachIndexed { index, spec ->
            if (index > 0) card.addView(divider(), dividerParams(vertical = 4))
            card.addView(toggleRow(spec.title, spec.subtitle, spec.checked) { newState ->
                spec.onToggle(newState)
                renderTabContent()
            })
        }

        return card
    }

    // --------------------------------------------------
    // Tab 3: Privacy & Clipboard
    // --------------------------------------------------

    private fun buildPrivacyTab(): View {
        val card = cardContainer()

        val notice = TextView(this).apply {
            text = "Password fields automatically disable learning and clipboard capture. " +
                "Use the toolbar Incognito mode in sensitive apps."
            textSize = 11.5f
            setTextColor(Palette.textSecondary)
            background = pillDrawable(Palette.surfaceElevated, Palette.border, dp(10))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        card.addView(notice)

        card.addView(
            toggleRow(
                "Personalized learning",
                "Encrypted on-device vocabulary",
                prefs.personalization
            ) {
                prefs.personalization = it
                renderTabContent()
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        card.addView(divider(), dividerParams(vertical = 4))

        card.addView(
            toggleRow(
                "Clipboard history",
                "Off by default; saved clips are AES-GCM encrypted",
                prefs.clipboardHistory
            ) {
                prefs.clipboardHistory = it
                if (!it) clips.forget()
                renderTabContent()
            }
        )

        card.addView(divider(), dividerParams(vertical = 6))

        // Side-by-side retention selectors synced directly with KeyboardPrefs
        val retentionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val expiryCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        expiryCol.addView(sectionLabel("KEEP CLIPS FOR"))
        val expiryHours = listOf(1, 24, 168)
        val expiryLabels = listOf("1h", "1d", "7d")
        val currentExpiryIdx = expiryHours.indexOf(prefs.clipExpiryHours).coerceAtLeast(0)
        expiryCol.addView(
            segmentedSelector(expiryLabels, currentExpiryIdx) { idx ->
                prefs.clipExpiryHours = expiryHours[idx]
                renderTabContent()
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34)
            ).apply { topMargin = dp(6) }
        )

        val limitCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        limitCol.addView(sectionLabel("MAX CLIPS"))
        val limitValues = listOf(10, 20, 40)
        val limitLabels = listOf("10", "20", "40")
        val currentLimitIdx = limitValues.indexOf(prefs.clipLimit).let { if (it < 0) 1 else it }
        limitCol.addView(
            segmentedSelector(limitLabels, currentLimitIdx) { idx ->
                prefs.clipLimit = limitValues[idx]
                renderTabContent()
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34)
            ).apply { topMargin = dp(6) }
        )

        retentionRow.addView(expiryCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(6)
        })
        retentionRow.addView(limitCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(6)
        })
        card.addView(retentionRow)

        // Safe 2-tap destructive actions
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val clearWordsBtn = TextView(this).apply {
            text = if (confirmClearWords) "Confirm Clear Words?" else "Clear Learned Words"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(if (confirmClearWords) Palette.danger else Palette.textPrimary)
            background = pillDrawable(
                if (confirmClearWords) Palette.dangerSoft else Palette.surfaceElevated,
                if (confirmClearWords) Palette.danger else Palette.border,
                dp(10)
            )
            setOnClickListener {
                tap(it)
                if (confirmClearWords) {
                    prefs.deleteLearned()
                    confirmClearWords = false
                } else {
                    confirmClearWords = true
                    confirmClearClips = false
                }
                renderTabContent()
            }
        }

        val clearClipsBtn = TextView(this).apply {
            text = if (confirmClearClips) "Confirm Clear Clips?" else "Clear Clipboard"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(if (confirmClearClips) Palette.danger else Palette.textPrimary)
            background = pillDrawable(
                if (confirmClearClips) Palette.dangerSoft else Palette.surfaceElevated,
                if (confirmClearClips) Palette.danger else Palette.border,
                dp(10)
            )
            setOnClickListener {
                tap(it)
                if (confirmClearClips) {
                    clips.clear()
                    confirmClearClips = false
                } else {
                    confirmClearClips = true
                    confirmClearWords = false
                }
                renderTabContent()
            }
        }

        actionsRow.addView(clearWordsBtn, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
            rightMargin = dp(6)
        })
        actionsRow.addView(clearClipsBtn, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
            leftMargin = dp(6)
        })

        card.addView(actionsRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        return card
    }

    // --------------------------------------------------
    // Reusable UI Components
    // --------------------------------------------------

    private fun cardContainer() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = pillDrawable(Palette.surface, Palette.border, dp(16))
        setPadding(dp(14), dp(14), dp(14), dp(14))
    }

    private fun sectionLabel(label: String) = TextView(this).apply {
        text = label
        textSize = 11f
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.08f
        setTextColor(Palette.accentText)
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(Palette.border)
    }

    private fun dividerParams(vertical: Int = 10) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, 1
    ).apply { setMargins(0, dp(vertical), 0, dp(vertical)) }

    private fun toggleRow(
        title: String,
        subtitle: String,
        checked: Boolean,
        onChanged: (Boolean) -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
            setOnClickListener {
                tap(it)
                onChanged(!checked)
            }
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val titleView = TextView(this).apply {
            text = title
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Palette.textPrimary)
        }
        val subView = TextView(this).apply {
            text = subtitle
            textSize = 11.5f
            setTextColor(Palette.textSecondary)
        }
        textCol.addView(titleView)
        textCol.addView(subView)

        val switchView = VioletSwitch(this, checked)

        row.addView(textCol, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ).apply { rightMargin = dp(12) })
        row.addView(switchView, LinearLayout.LayoutParams(dp(46), dp(26)))
        return row
    }

    private fun segmentedSelector(
        options: List<String>,
        selectedIndex: Int,
        onSelect: (Int) -> Unit
    ): View {
        val group = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pillDrawable(Palette.surfaceElevated, Palette.border, dp(10))
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        options.forEachIndexed { index, textLabel ->
            val selected = index == selectedIndex
            val item = TextView(this).apply {
                text = textLabel
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                maxLines = 1
                setTextColor(if (selected) Palette.textPrimary else Palette.textSecondary)
                background = if (selected) pillDrawable(Palette.accent, null, dp(8)) else null
                setOnClickListener {
                    tap(it)
                    onSelect(index)
                }
            }
            group.addView(item, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
            ))
        }
        return group
    }

    private fun pillDrawable(fill: Int, stroke: Int?, radiusPx: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radiusPx.toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun tap(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    // --------------------------------------------------
    // Custom Views: Violet Switch & Mini Theme Preview
    // --------------------------------------------------

    private class VioletSwitch(context: Context, private val checked: Boolean) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            val h = height.toFloat()
            val w = width.toFloat()
            val radius = h / 2f

            rect.set(0f, 0f, w, h)
            paint.style = Paint.Style.FILL
            paint.color = if (checked) Palette.accent else Palette.surfaceElevated
            canvas.drawRoundRect(rect, radius, radius, paint)

            if (!checked) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = resources.displayMetrics.density
                paint.color = Palette.border
                canvas.drawRoundRect(rect, radius, radius, paint)
            }

            val pad = h * 0.16f
            val thumbR = (h - pad * 2f) / 2f
            val cx = if (checked) w - pad - thumbR else pad + thumbR
            paint.style = Paint.Style.FILL
            paint.color = if (checked) Palette.textPrimary else Palette.textSecondary
            canvas.drawCircle(cx, h / 2f, thumbR, paint)
        }
    }

    private class MiniKeyboardPreview(
        context: Context,
        private val bgColor: Int,
        private val keyColor: Int,
        private val accentColor: Int
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = 6f * resources.displayMetrics.density

            rect.set(0f, 0f, w, h)
            paint.color = bgColor
            canvas.drawRoundRect(rect, r, r, paint)

            val pad = w * 0.1f
            val gap = w * 0.035f
            val rowH = (h - pad * 2f - gap * 3f) / 4f

            // 3 rows of mini keys
            for (row in 0 until 3) {
                val cols = if (row == 1) 5 else 6
                val inset = if (row == 1) w * 0.05f else 0f
                val usableW = w - (pad + inset) * 2f
                val keyW = (usableW - gap * (cols - 1)) / cols
                val top = pad + row * (rowH + gap)
                paint.color = keyColor
                for (c in 0 until cols) {
                    val left = pad + inset + c * (keyW + gap)
                    rect.set(left, top, left + keyW, top + rowH)
                    canvas.drawRoundRect(rect, 2f, 2f, paint)
                }
            }

            // Bottom row with accent spacebar
            val bottomTop = pad + 3 * (rowH + gap)
            val sideW = (w - pad * 2f) * 0.2f
            paint.color = keyColor
            rect.set(pad, bottomTop, pad + sideW, bottomTop + rowH)
            canvas.drawRoundRect(rect, 2f, 2f, paint)

            paint.color = accentColor
            rect.set(pad + sideW + gap, bottomTop, w - pad - sideW - gap, bottomTop + rowH)
            canvas.drawRoundRect(rect, 2f, 2f, paint)

            rect.set(w - pad - sideW, bottomTop, w - pad, bottomTop + rowH)
            canvas.drawRoundRect(rect, 2f, 2f, paint)
        }
    }
}