<p align="center">
  <img src="docs/banner.svg" alt="Redline Keyboard" width="100%">
</p>

<h1 align="center">Redline Keyboard</h1>
<p align="center"><b>The keyboard that costs nothing and takes nothing.</b></p>

<p align="center">
  <img alt="Price" src="https://img.shields.io/badge/price-%240%20forever-FF3855?style=for-the-badge">
  <img alt="Version" src="https://img.shields.io/badge/version-6.1.2-C8102E?style=for-the-badge">
  <img alt="Android" src="https://img.shields.io/badge/android-8.0%2B-00E676?style=for-the-badge&logo=android&logoColor=white">
  <img alt="Internet permission" src="https://img.shields.io/badge/internet%20permission-none-00F5FF?style=for-the-badge">
  <img alt="License" src="https://img.shields.io/badge/license-MIT-FFB830?style=for-the-badge">
</p>

<p align="center">
  <a href="https://github.com/apotheon369-lang/redline-keyboard/releases/download/v6.1.2/RedlineKeyboard-v6.1.2.apk"><b>Download APK (v6.1.2)</b></a> ·
  <a href="https://apotheon369-lang.github.io/redline-keyboard/"><b>Live demo &amp; install page</b></a> ·
  <a href="#features">Features</a> ·
  <a href="#privacy">Privacy</a> ·
  <a href="#install">Install</a> ·
  <a href="#build">Build</a>
</p>

---

## The 30-second pitch

> Your keyboard sees every password, message and search you type. Most of them want an account, an internet connection or a subscription.
>
> **Redline wants none of those.** It's a complete Android keyboard with offline autocorrect from a 75,000-word dictionary and a memory that learns how you write, without what you type ever leaving the phone. It also has swipe and voice typing, a calculator and unit converter built into the keys, a clipboard that wipes secrets after 90 seconds, 23 themes, and a studio where you can reshape and move every key.
>
> **It costs nothing, it shows no ads and the app has no internet access.** It's the best keyboard you'll ever pay zero for.

## What it costs you

| 💸 Price | 📺 Ads and trackers | 🌐 Network permissions | 👤 Accounts |
|:---:|:---:|:---:|:---:|
| **$0** | **0** | **0** | **0** |

## What's new in 6.1

- ↩️ **6.1.2: "scratch that" works in terminals**, at the end of a sentence, and several times in a row
- 💻 **6.1.1: voice typing works in terminals** that label their text box as a password, such as Termux. Real password fields still block it
- 🎙️ **Voice that recovers:** if one speech engine can't run, Redline tries the next one, and says when an offline request had to go online
- 📦 **Offline voice pack:** request Google's pack from Redline's settings
- 🗣️ **Hands-free dictation** (off by default) and a "scratch that" voice command
- 🔋 **Far less battery work:** the key light beam no longer redraws the whole keyboard nonstop, and it rests after 20 seconds
- ✍️ **Better autocorrect** for swapped letters and run-together words

## What was new in 6.0.0

- 🧠 **Super Memory:** a personal language model that runs on the phone
- ∑ **AXIOM:** 12 offline text commands built into the keyboard
- 📐 **Key Studio layout:** move and resize any single key
- ✨ **Deck FX and motion:** 11 animated backdrops and keys that react when you hit them
- 🎨 **11 new themes**, bringing the total to 23
- 📚 **Dictionary up from 18,000 to 75,000 words**, with proper casing and a phrase table
- The arcade modes have been removed, so the keyboard sticks to typing

## Features

| | Feature | What it does |
|:---:|---|---|
| ⚡ | **Offline autocorrect** | A 75,000-word frequency-ranked dictionary that keeps proper casing (London, iPhone), corrects typos in under 0.3 ms and fixes missed spaces |
| 🧠 | **Super Memory** | Learns your words, names and phrases with a 30-day recency decay and predicts the next word. It won't repeat a correction you undid. You can browse it, export it or wipe it |
| ∑ | **AXIOM commands** | Calculator, unit converter, 7 case styles, JSON formatter, Base64, URL encode, hash, sort, word count, stats, time and prompt Forge |
| 〰️ | **Glide typing** | A SHARK2 and dynamic-programming swipe decoder with corner detection, drawn as a neon trail at 120 Hz |
| 🎙️ | **Voice dictation** | Your phone's speech service, with a live equaliser display. Works offline once the voice pack is installed; otherwise audio may go online |
| 🔒 | **Clipboard vault** | Clipboard history stays on the phone, with pinning and search. One-time codes, card numbers, JWTs and API tokens expire in 90 seconds |
| 🎨 | **23 themes** | Redline Neon, Omega Sovereign, Axiom Void, Toxic Sigil, Abyss Teal, Bloodmoon, Gold Relic, Rose Grimoire, Pure OLED, Arctic Daylight (WCAG AAA), Material You and 12 more |
| 🔑 | **Key Studio** | Keycap shape, texture, shadow, depth and press effects, plus position and size for each key |
| ✨ | **Deck FX** | Pure OLED, Neural Mesh, Aurora, Starfield, Circuit, Chroma, Embers, Sigil, Scanlines, Breath and Slime backdrops |
| 🔤 | **Font Studio** | 14 bundled typefaces, plus import for any `.ttf` or `.otf` up to 12 MB |
| 💻 | **Dev and Termux deck** | Esc, Tab, Ctrl and arrow keys, the symbols developers use, and `;key` snippet expansion |
| ᚱ | **Writing, math and script keys** | Unicode math panels with no empty-box glyphs, writing palettes, and Enochian and R'lyehian script modes |

## Privacy

You can check the privacy claim yourself in [`AndroidManifest.xml`](AndroidManifest.xml). It asks for two permissions:

```diff
+ android.permission.VIBRATE        # haptic key feedback
+ android.permission.RECORD_AUDIO   # voice typing, only when you tap the mic
- android.permission.INTERNET       # not requested
```

- **Voice is the exception.** Voice typing uses your phone's speech service, which may send audio online (usually to Google) unless the offline voice pack is installed. The audio goes through that service, not through Redline.
- Learned words, clipboard history and settings stay on the device.
- Super Memory doesn't learn from password, URL or email fields, or from anything that looks like an email, a link, a card or phone number, or a one-time code.
- Super Memory is kept out of Android backups and device transfers. Export only writes to a file you pick.
- **Incognito mode** stops all learning.

## Spec sheet

| | |
|---|---|
| **Version** | 6.1.2 |
| **Platform** | Android 8.0+ (API 26), targets API 34 |
| **APK size** | 2.2 MB |
| **Dictionary** | 75,000 words + a 1,221-entry phrase table |
| **Source** | 28 Java classes, 33,040 lines, no Gradle and no third-party libraries |
| **Licence** | MIT (code) · SIL OFL / DejaVu (bundled fonts) |

## Install

**Direct APK Download:** [RedlineKeyboard-v6.1.2.apk (2.3 MB)](https://github.com/apotheon369-lang/redline-keyboard/releases/download/v6.1.2/RedlineKeyboard-v6.1.2.apk) · [All Releases](https://github.com/apotheon369-lang/redline-keyboard/releases)

`SHA-256: 7735b6ae68add68738eec5e4595dba1cb764e42ab5981dfac48b2f75fccc7838`

### 1. Allow "Install Unknown Apps" (by Phone Brand)

- **Motorola (Moto — Android 11–15)**
  1. Download `RedlineKeyboard-v6.1.2.apk` (tap **Download anyway** if Chrome warns you).
  2. Open **Settings → Apps → Special app access → Install unknown apps**.
  3. Select **Chrome** (or **Files by Google**) → toggle **Allow from this source** **ON**.
  4. Open **Files → Downloads**, tap `RedlineKeyboard-v6.1.2.apk`, and tap **Install**.

- **Samsung Galaxy (One UI 5 / 6 / 7)**
  1. *(One UI 6+ only)* Open **Settings → Security and privacy → Auto Blocker** and turn **Auto Blocker** **OFF** temporarily.
  2. Open **Settings → Apps → `⋮` (top right) → Special access → Install unknown apps**.
  3. Toggle **ON** for **Chrome**, **Samsung Internet**, or **My Files**.
  4. Open **My Files → Downloads**, tap `RedlineKeyboard-v6.1.2.apk`, and tap **Install**.
  5. *(Optional)* Turn **Auto Blocker** back **ON** afterward.

- **Google Pixel (Stock Android 11–16)**
  1. Download `RedlineKeyboard-v6.1.2.apk` (tap **Download anyway** if prompted).
  2. Open **Settings → Apps → Special app access → Install unknown apps**.
  3. Select **Chrome** (or **Files**) → toggle **Allow from this source** **ON**.
  4. Tap the finished download notification (or **Files → Downloads**) → tap **Install**.

### 2. If Google Play Protect Prompts You
Tap **More details → Install anyway** (verify with PIN/fingerprint). You do **not** need to disable Play Protect globally.

### 3. Activate Redline Keyboard
1. Open **Redline Keyboard** and follow the Quick Setup Wizard (or go to **Settings → System → Keyboard → On-screen keyboard** on Moto/Pixel, or **Settings → General management → Keyboard list and default** on Samsung).
2. Turn **Redline Keyboard** **ON**, then choose it as your active input method until the badge reads **● ACTIVE**.
3. Pick a theme and backdrop, shape and move keys in Key Studio, or import any custom font.

## Build

There's no Gradle. You need the Android SDK build tools (`aapt2`, `d8`, `zipalign`, `apksigner`), a JDK, and `android.jar` for API 34.

```bash
./build.sh            # output: dist/RedlineKeyboard.apk
```

---

<p align="center">MIT © 2026 apotheon369-lang · Free forever</p>
