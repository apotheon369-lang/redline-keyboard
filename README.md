<p align="center">
  <img src="docs/banner.svg" alt="Redline Keyboard" width="100%">
</p>

<h1 align="center">Redline Keyboard</h1>
<p align="center"><b>The keyboard that costs nothing and takes nothing.</b></p>

<p align="center">
  <img alt="Price" src="https://img.shields.io/badge/price-%240%20forever-FF3855?style=for-the-badge">
  <img alt="Version" src="https://img.shields.io/badge/version-6.0.0-C8102E?style=for-the-badge">
  <img alt="Android" src="https://img.shields.io/badge/android-8.0%2B-00E676?style=for-the-badge&logo=android&logoColor=white">
  <img alt="Internet permission" src="https://img.shields.io/badge/internet%20permission-none-00F5FF?style=for-the-badge">
  <img alt="License" src="https://img.shields.io/badge/license-MIT-FFB830?style=for-the-badge">
</p>

<p align="center">
  <a href="docs/index.html"><b>Pitch page</b></a> ·
  <a href="#features">Features</a> ·
  <a href="#privacy">Privacy</a> ·
  <a href="#install">Install</a> ·
  <a href="#build">Build</a>
</p>

---

## The 30-second pitch

> Your keyboard sees every password, message and search you type. Most of them want an account, an internet connection or a subscription.
>
> **Redline wants none of those.** It's a complete Android keyboard with offline autocorrect from an 18,000-word dictionary, real swipe typing, voice dictation, a clipboard that wipes secrets after 90 seconds, twelve hand-tuned themes and a studio for designing your own keys. There's even an arcade shooter with 18 bosses hidden in the spacebar.
>
> **It costs nothing, it shows no ads and it never goes online.** It's the best keyboard you'll ever pay zero for.

## What it costs you

| 💸 Price | 📺 Ads and trackers | 🌐 Network permissions | 👤 Accounts |
|:---:|:---:|:---:|:---:|
| **$0** | **0** | **0** | **0** |

## Features

| | Feature | What it does |
|:---:|---|---|
| ⚡ | **Offline autocorrect** | An 18,167-word frequency-ranked dictionary with typo correction that takes under 0.3 ms, next-word prediction and a fix for missed spaces |
| 〰️ | **Glide typing** | A SHARK2 and dynamic-programming swipe decoder with corner detection, drawn as a neon trail at 120 Hz |
| 🎙️ | **Voice dictation** | Android's built-in speech recogniser, with a session watchdog and a speech gate |
| 🔒 | **Clipboard vault** | Clipboard history stays on the phone, with pinning and search. One-time codes, card numbers, JWTs and API tokens expire in 90 seconds |
| 🎨 | **12 themes** | Redline Neon, Sith Plasma, Cyber Pulse, Amber CRT, Matrix Neon, Stealth Ops, Apex Titanium, Solar Eclipse, Arctic Daylight (WCAG AAA), Sakura Carbon, Ghost Mono and Material You |
| 🔑 | **Key Studio** | Keycap shape, texture, shadow, depth, gap, border and press effects, with a live WYSIWYG preview |
| 🔤 | **Font Studio** | 14 bundled typefaces, plus import for any `.ttf` or `.otf` up to 12 MB |
| 💻 | **Dev and Termux deck** | Esc, Tab, Ctrl and arrow keys, the symbols developers use, and `;key` snippet expansion |
| ∑ | **Math and writing keys** | Unicode math panels filtered so a missing glyph never shows up as an empty box |
| ᚱ | **Script keyboards** | An Enochian and R'lyehian script mode, switched from the spacebar |
| 🚀 | **Arcade in the spacebar** | *Redline // Alien Overdrive*: wave formations, 18 bosses, upgrades and hangar progression |
| 🔊 | **Synth key sounds** | Key clicks synthesised at 48 kHz with a click-free envelope, played with no added latency |

## Privacy

You can check the privacy claim yourself in [`AndroidManifest.xml`](AndroidManifest.xml). It asks for two permissions:

```diff
+ android.permission.VIBRATE        # haptic key feedback
+ android.permission.RECORD_AUDIO   # voice typing, only when you tap the mic
- android.permission.INTERNET       # not requested
```

Learned words, clipboard history and settings stay on the device. **Incognito mode** stops learning across autocorrect, bigrams, clipboard and voice.

## Spec sheet

| | |
|---|---|
| **Version** | 6.0.0 |
| **Platform** | Android 8.0+ (API 26), targets API 34 |
| **APK size** | About 2 MB |
| **Source** | 23 Java classes, 28,479 lines, no Gradle and no third-party libraries |
| **Licence** | MIT (code) · SIL OFL / DejaVu (bundled fonts) |

## Install

1. Download the APK from [Releases](https://github.com/apotheon369-lang/redline-keyboard/releases), or build it with the steps below.
2. Open **Redline Keyboard**. The Quick Setup Wizard takes you to Android's keyboard settings.
3. Turn on Redline, then choose it as your input method. The status badge changes to **● ACTIVE**.
4. Pick a theme, shape your keys and import a font. Every change shows in the live preview.

## Build

There's no Gradle. You need the Android SDK build tools (`aapt2`, `d8`, `zipalign`, `apksigner`), a JDK, and `android.jar` for API 34.

```bash
./build.sh            # output: dist/RedlineKeyboard.apk
```

---

<p align="center">MIT © 2026 apotheon369-lang · Free forever</p>
