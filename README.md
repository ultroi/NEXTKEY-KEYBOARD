<div align="center">

<img src="assets/nexkey_logo.png" alt="NEXKEY Logo" width="110" />

<h1>NEXKEY</h1>

<p><strong>Private. Offline. Yours.</strong></p>

<p>
  An offline Android keyboard (IME) built with Kotlin — no accounts, no cloud sync, no network calls.
</p>

<p>
  <a href="https://github.com/ultroi/NEXTKEY-KEYBOARD/releases/download/v1.0.0-beta/app-release.apk">
    <img src="https://img.shields.io/badge/Download-Latest%20APK-0B2545?style=for-the-badge&logo=android&logoColor=white" alt="Download Latest APK" />
  </a>
  <a href="https://github.com/ultroi/NEXTKEY-KEYBOARD/releases/latest">
    <img src="https://img.shields.io/github/v/tag/ultroi/NEXTKEY-KEYBOARD?include_prereleases&label=Release&style=for-the-badge&color=1E293B" alt="Latest Release" />
  </a>
</p>

<p>
  <img src="https://img.shields.io/badge/Kotlin-Android%20IME-1E293B?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Android-6.0%2B-1E293B?style=flat-square" alt="Android 6.0+" />
  <img src="https://img.shields.io/badge/Network-Offline%20Only-1E293B?style=flat-square" alt="Offline Only" />
  <img src="https://img.shields.io/badge/Status-Beta-0B2545?style=flat-square" alt="Beta" />
</p>

<p>
  <a href="#features">Features</a> &middot;
  <a href="#privacy--security">Privacy & Security</a> &middot;
  <a href="#download">Download</a> &middot;
  <a href="#credits--license">Credits</a>
</p>

</div>

---

> **Beta Notice:** NEXKEY is under active development. Features and layouts may change between releases.

## Features

<table>
  <tr>
    <td width="50%" valign="top">
      <h3>Typing & Controls</h3>
      <ul>
        <li><strong>Layouts:</strong> QWERTY, numbers, symbols, and an optional number row</li>
        <li><strong>Smart Shift:</strong> Auto-cap, one-shot shift, and double-tap caps lock</li>
        <li><strong>Quick Gestures:</strong> Spacebar cursor slide, double-space period, and long-press alternates</li>
        <li><strong>Smart Editing:</strong> Hold backspace to delete by word; context-aware Enter key</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Typing Assistance</h3>
      <ul>
        <li><strong>Predictions:</strong> Real-time word suggestions and next-word prediction</li>
        <li><strong>Auto-Correct:</strong> Fixes typos with instant backspace undo</li>
        <li><strong>Glide Typing:</strong> Built-in swipe-to-type support</li>
        <li><strong>On-Device Learning:</strong> Optionally learns your vocabulary locally</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>Customization</h3>
      <ul>
        <li><strong>5 Themes:</strong> Purple, AMOLED, Light, Ocean, and Sunset</li>
        <li><strong>Flexible Sizing:</strong> 3 key size presets plus live scaling (<code>70%–140%</code>)</li>
        <li><strong>Feedback:</strong> Optional haptic vibration and keypress sound</li>
        <li><strong>Emoji Picker:</strong> Categorized emojis with a recent history tab</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Encrypted Clipboard</h3>
      <ul>
        <li><strong>Opt-In:</strong> Disabled by default for privacy</li>
        <li><strong>Management:</strong> Pin important clips, delete individually, or clear all</li>
        <li><strong>Auto-Expiry:</strong> Expire clips after <code>1h</code>, <code>1d</code>, or <code>7d</code> (pinned clips stay)</li>
        <li><strong>History Cap:</strong> Choose a limit of <code>10</code>, <code>20</code>, or <code>40</code> clips</li>
      </ul>
    </td>
  </tr>
</table>

### Typing Assistance
- Word suggestions and next-word prediction
- Auto-correction with instant backspace undo
- Basic glide (swipe) typing
- Optional on-device learning for your personal vocabulary

### Customization
- **5 Themes:** Purple, AMOLED, Light, Ocean, Sunset
- **Flexible Sizing:** 3 preset key sizes plus live height scaling from `70%` to `140%`
- Optional haptic feedback (vibration) and keypress sound
- Categorized emoji picker with recent emojis

### Clipboard
- **Disabled by default** — opt in only if you need it
- Encrypted history with pin, delete, and clear-all controls
- Configurable auto-expiry: `1 hour`, `1 day`, or `7 days` (pinned clips do not expire)
- Configurable history cap: `10`, `20`, or `40` clips

---

## Privacy & Security

NEXKEY makes **zero network requests**. All processing and storage stay strictly on your device.

| Data / Behavior | How It Is Handled |
| :--- | :--- |
| **Learned words & clipboard** | Encrypted with **AES-GCM** using an Android Keystore key (requires Android 6.0+) |
| **Settings & recent emojis** | Stored in private app preferences (not additionally encrypted) |
| **Password & sensitive fields** | Automatically switches to private mode — disables suggestions, learning, glide typing, and clipboard capture |
| **Incognito mode** | Manually enables full private-mode protection from the toolbar |

*Note: Some apps do not flag sensitive input fields accurately. Enable Incognito mode manually whenever you want guaranteed protection.*

---

## Download

Get the latest build directly from GitHub Releases:

[![Download APK](https://img.shields.io/badge/Download-Latest%20APK-0B2545?style=for-the-badge&logo=android&logoColor=white)](https://github.com/ultroi/NEXTKEY-KEYBOARD/releases/download/v1.0.0-beta/app-release.apk)
[![All Releases](https://img.shields.io/badge/View-All%20Releases-1E293B?style=for-the-badge&logo=github&logoColor=white)](https://github.com/ultroi/NEXTKEY-KEYBOARD/releases)

### All Versions

<!-- RELEASES:START -->

_Releases will automatically appear here._

<!-- RELEASES:END -->

---

## Credits & License

**English Frequency Data**
- **Source:** [FrequencyWords](https://github.com/hermitdave/FrequencyWords) by Hermit Dave
- **Dataset:** `content/2018/en/en_50k.txt` (based on OpenSubtitles 2018)
- **License:** [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)
