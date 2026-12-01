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

[![Latest Release](https://img.shields.io/github/v/tag/ultroi/NEXTKEY-KEYBOARD?include_prereleases)](https://github.com/ultroi/NEXTKEY-KEYBOARD/releases/latest)

[![Download APK](https://img.shields.io/badge/Download-Latest%20APK-purple?style=for-the-badge&logo=android)](https://github.com/ultroi/NEXTKEY-KEYBOARD/releases/download/v1.0.0-beta/app-release.apk)

### All Versions

<!-- RELEASES:START -->

_Releases will automatically appear here._

<!-- RELEASES:END -->

## Credits and license

### English frequency data

- **Source:** [FrequencyWords](https://github.com/hermitdave/FrequencyWords) by Hermit Dave
- **Dataset:** `content/2018/en/en_50k.txt`
- **Based on:** OpenSubtitles 2018
- **Content license:** [Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0)](https://creativecommons.org/licenses/by-sa/4.0/)

