package com.nexkey.app.ui.main

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation3.runtime.NavKey
import com.nexkey.app.keyboard.KeyboardPrefs
import com.nexkey.app.keyboard.KeyboardTheme
import com.nexkey.app.keyboard.KeyboardThemes
import kotlinx.coroutines.delay

private val Background = Color(0xFF09090F)
private val CardColor = Color(0xFF15151F)
private val Accent = Color(0xFF9B7BFF)
private val Muted = Color(0xFF9D9DB0)
private val White = Color(0xFFF5F3FF)

@Suppress("UNUSED_PARAMETER")
@Composable
fun MainScreen(
    onItemClick: (NavKey) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val prefs = remember { KeyboardPrefs(context) }
    // Setting badalne par screen dobara padhne ke liye.
    var version by remember { mutableIntStateOf(0) }
    var enabled by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(false) }
    var testText by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<String?>(null) }

    // Settings ya keyboard picker se wapas aane par status update.
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) {
        enabled = isKeyboardEnabled(context)
        selected = isKeyboardSelected(context)
        // Picker band hone ke baad system thoda der se update karta hai.
        delay(600)
        enabled = isKeyboardEnabled(context)
        selected = isKeyboardSelected(context)
        version++
    }

    fun change(action: () -> Unit) {
        action()
        version++
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Background)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Column {
            Text("NEXKEY", color = White, fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
            Text("Private. Offline. Yours.", color = Muted, fontSize = 14.sp)
        }

        Section("Setup") {
            Step("1. Enable keyboard", enabled) {
                context.startActivity(
                    Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Step("2. Select NEXKEY", selected) {
                (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .showInputMethodPicker()
            }
            OutlinedTextField(
                value = testText,
                onValueChange = { testText = it },
                label = { Text("Try typing here") },
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Read the version so this section refreshes whenever settings change.
        val tick = version

        Section("Theme") {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                KeyboardThemes.all.forEachIndexed { index, theme ->
                    ThemePreview(theme, index == prefs.themeIndex && tick >= 0) {
                        change { prefs.themeIndex = index }
                    }
                }
            }
            Text("Key size", color = White, fontSize = 14.sp)
            Choices(listOf("Small", "Medium", "Large"), prefs.keySize, tick) {
                change { prefs.keySize = it }
            }
        }

        Section("Typing") {
            Toggle("Number row", "Digits above letters", prefs.numberRow, tick) {
                change { prefs.numberRow = it }
            }
            Toggle("Suggestions", "Show word suggestions", prefs.suggestions, tick) {
                change { prefs.suggestions = it }
            }
            Toggle("Auto-correction", "Fix common typos", prefs.autocorrect, tick) {
                change { prefs.autocorrect = it }
            }
            Toggle("Glide typing", "Swipe across letters to type", prefs.glideTyping, tick) {
                change { prefs.glideTyping = it }
            }
            Toggle("Vibration", "Vibrate when a key is pressed", prefs.haptics, tick) {
                change { prefs.haptics = it }
            }
            Toggle("Key sound", "Play a sound when a key is pressed", prefs.sound, tick) {
                change { prefs.sound = it }
            }
        }

        Section("Privacy") {
            Text(
                "Password fields disable suggestions, learning, and clipboard access. " +
                    "Some apps do not identify sensitive fields correctly, so use the keyboard's 🕶 " +
                    "Incognito button.",
                color = Muted, fontSize = 12.sp, lineHeight = 18.sp
            )
            Toggle("Personalized learning", "Your words are encrypted on this phone",
                prefs.personalization, tick) {
                if (it) change { prefs.personalization = true } else confirm = "learningOff"
            }
            Toggle("Clipboard history", "Off by default; copied text is encrypted",
                prefs.clipboardHistory, tick) {
                change { prefs.clipboardHistory = it }
            }
            if (prefs.clipboardHistory) {
                Text("Keep clips for", color = White, fontSize = 14.sp)
                val hours = listOf(1, 24, 168)
                Choices(listOf("1 hour", "1 day", "7 days"),
                    hours.indexOf(prefs.clipExpiryHours), tick) {
                    change { prefs.clipExpiryHours = hours[it] }
                }
                Text("Maximum clips", color = White, fontSize = 14.sp)
                val limits = listOf(10, 20, 40)
                Choices(limits.map { it.toString() },
                    limits.indexOf(prefs.clipLimit), tick) {
                    change { prefs.clipLimit = limits[it] }
                }
            }
            OutlinedButton(onClick = { confirm = "learned" },
                modifier = Modifier.fillMaxWidth()) {
                Text("Delete learned words")
            }
            OutlinedButton(onClick = { confirm = "clips" },
                modifier = Modifier.fillMaxWidth()) {
                Text("Delete clipboard history")
            }
        }

        Text("NEXKEY 1.0", color = Muted, fontSize = 11.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally))
    }

    confirm?.let { action ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete this data?") },
            text = { Text("This action cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    change {
                        when (action) {
                            "learned" -> prefs.deleteLearned()
                            "learningOff" -> prefs.personalization = false
                            else -> prefs.deleteClips()
                        }
                    }
                    confirm = null
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }) { Text("Cancel") }
            }
        )
    }
}

private fun isKeyboardEnabled(context: Context): Boolean {
    val manager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    return manager.enabledInputMethodList.any { it.packageName == context.packageName }
}

private fun isKeyboardSelected(context: Context): Boolean =
    Settings.Secure.getString(
        context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD
    )?.startsWith(context.packageName + "/") == true

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CardColor, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(title, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun Step(title: String, done: Boolean, onClick: () -> Unit) {
    if (done) {
        OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
            Text("✓ $title")
        }
    } else {
        Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
            Text(title)
        }
    }
}

@Composable
private fun Toggle(
    title: String,
    description: String,
    checked: Boolean,
    tick: Int,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = White, fontSize = 15.sp)
            Text(description, color = Muted, fontSize = 12.sp)
        }
        Switch(checked = checked && tick >= 0, onCheckedChange = onChange)
    }
}

@Composable
private fun Choices(options: List<String>, selected: Int, tick: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { index, option ->
            val active = index == selected && tick >= 0
            Text(
                option,
                color = if (active) Background else White,
                fontSize = 13.sp,
                modifier = Modifier
                    .background(
                        if (active) Accent else Color(0xFF242433),
                        RoundedCornerShape(50))
                    .clickable { onSelect(index) }
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            )
        }
    }
}

@Composable
private fun ThemePreview(theme: KeyboardTheme, selected: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(120.dp)
            .background(Color(theme.background), RoundedCornerShape(14.dp))
            .border(
                BorderStroke(2.dp, if (selected) Accent else Color.Transparent),
                RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        listOf(5, 4, 3).forEach { count ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(count) {
                    Box(Modifier.width(15.dp).height(18.dp)
                        .background(Color(theme.key), RoundedCornerShape(4.dp)))
                }
            }
        }
        Box(Modifier.width(52.dp).height(10.dp)
            .background(Color(theme.accent), RoundedCornerShape(4.dp)))
        Text(
            if (selected) "✓ ${theme.name}" else theme.name,
            color = Color(theme.text), fontSize = 12.sp
        )
    }
}
