# NEXKEY

**Private. Offline. Yours.**

NEXKEY is an Android keyboard (IME) written in Kotlin. It is designed to work offline, with no account or login.

> Status: **Beta.** Under active development.

## Features

### Typing
- QWERTY, number and symbol layouts
- Optional number row
- Shift, caps lock (double tap) and auto-capitalization
- Long press a letter for its number or symbol
- Hold backspace to delete characters, then whole words
- Slide on the spacebar to move the cursor
- Double space inserts a full stop
- Context-aware Enter key (search, send, go, done)

### Typing assistance
- Word suggestions and next-word prediction
- Auto-correction; press backspace right after to undo it
- Basic glide (swipe) typing
- Optional on-device learning of your words

### Look and feel
- Five themes: Purple, AMOLED, Light, Ocean, Sunset
- Three key sizes, plus resizing from 70% to 140%
- Optional vibration and key sound
- Emoji categories and recent emojis

### Clipboard
- Off by default
- Encrypted history with pin, delete and clear all
- Expiry: 1 hour, 1 day or 7 days (pinned clips do not expire)
- Limit: 10, 20 or 40 clips

## Privacy

- Password fields and fields that request no personalized learning switch to private mode: no suggestions, learning, glide typing or clipboard history.
- Incognito mode (ðŸ•¶) turns on the same protection manually.
- Learned words and clipboard history are encrypted with AES-GCM using an Android Keystore key. This needs Android 6.0 or later.
- Recent emojis and settings are stored in the app's private preferences without extra encryption.
- Apps can report their fields incorrectly, so not every sensitive field can be detected. Use incognito mode when in doubt.
- The keyboard code makes no network requests.

## ðŸ“¥ Download NEXKEY

[![Latest Release](https://img.shields.io/github/v/release/ultroi/NEXTKEY-KEYBOARD?include_prereleases)](https://github.com/ultroi/NEXTKEY-KEYBOARD/releases/latest)

[![Download APK](https://img.shields.io/badge/Download-Latest%20APK-purple?style=for-the-badge&logo=android)](https://github.com/ultroi/NEXTKEY-KEYBOARD/releases/download/v1.0.0-beta/app-release.apk)

### All Versions

<!-- RELEASES:START -->

_Releases will automatically appear here._

<!-- RELEASES:END -->

## Build and install

You need Android Studio (or the Android SDK with a compatible JDK), and a phone with USB debugging enabled.

```powershell
cd "D:\Projects and etc\nextkey"
.\gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## Setup on your phone

1. Open the NEXKEY app.
2. Tap **Keyboard enable karo** and turn on NEXKEY. Android shows a standard warning for any third-party keyboard.
3. Go back and tap **NEXKEY ko select karo**.
4. Type in the test box.

## Using the toolbar

| Button | Action |
|---|---|
| âš™ | Quick settings |
| ðŸ•¶ | Incognito on or off |
| ðŸ“‹ | Clipboard |
| â†• | Resize: drag the handle or use âˆ’ and +, then tap **Done** |

## Project structure

```text
app/src/main/
â”œâ”€â”€ AndroidManifest.xml
â”œâ”€â”€ assets/
â”‚   â”œâ”€â”€ dictionary_en.txt
â”‚   â””â”€â”€ NOTICE_FREQUENCYWORDS.txt
â””â”€â”€ kotlin/com/nexkey/app/
    â”œâ”€â”€ MainActivity.kt
    â”œâ”€â”€ Navigation.kt
    â”œâ”€â”€ NavigationKeys.kt
    â”œâ”€â”€ keyboard/
    â”‚   â”œâ”€â”€ NextkeyIme.kt       Keyboard service, layouts, touch (class NexkeyIme)
    â”‚   â”œâ”€â”€ KeyView.kt          Key drawing
    â”‚   â”œâ”€â”€ KeyboardPrefs.kt    Themes and settings
    â”‚   â”œâ”€â”€ PrivacyManager.kt   Private field and incognito rules
    â”‚   â”œâ”€â”€ SecureStore.kt      Encryption
    â”‚   â”œâ”€â”€ ClipboardStore.kt   Clipboard history
    â”‚   â””â”€â”€ TypingEngine.kt     Suggestions, correction, glide
    â””â”€â”€ ui/
        â”œâ”€â”€ main/               App screen
        â””â”€â”€ theme/              Compose theme
```

## Dictionary format

`dictionary_en.txt` holds one word and its frequency per line:

```text
hello 123456
```

## Known limitations

- Suggestions and correction are mainly for English; there is only a small built-in Hinglish word list.
- No Hindi (Devanagari) layout, transliteration or language switching.
- Glide typing matches the keys your finger crosses; it is much simpler than Gboard's.
- No voice typing, emoji search, GIFs or custom dictionary screen.
- No dedicated tablet layout.
- Performance has not been measured.

## Testing checklist

- [ ] Debug build succeeds
- [ ] Keyboard can be enabled and selected
- [ ] Fast two-thumb typing drops no letters
- [ ] Glide, long press, backspace hold and spacebar slide work
- [ ] Password field shows private mode
- [ ] Clipboard copy, pin and delete work
- [ ] Themes and resizing persist after reopening
- [ ] Portrait and landscape both work

## Roadmap

- [ ] Hindi and Hinglish support
- [ ] Better glide decoder
- [ ] Emoji search
- [ ] Unit tests and performance measurements
- [ ] Release preparation

## Credits and license

### English frequency data

- **Source:** [FrequencyWords](https://github.com/hermitdave/FrequencyWords) by Hermit Dave
- **Dataset:** `content/2018/en/en_50k.txt`
- **Based on:** OpenSubtitles 2018
- **Content license:** [Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0)](https://creativecommons.org/licenses/by-sa/4.0/)

