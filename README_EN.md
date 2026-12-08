<div align="center">

<a id="top"></a>

<img src="images/new-design/icon_rounded.svg" width="112" height="112" alt="BiBi Keyboard Logo">

# BiBi Keyboard

**AI-Powered Smart Voice Input Method for Android**
<br/>
<sub>Multi-Engine Cloud ASR · On-Device Offline Models · AI Polish & AI Editing · Cross-IME Floating Ball</sub>

<p>
  <a href="https://bibi.brycewg.com"><strong>🌐 Website</strong></a> ·
  <a href="https://bibi.brycewg.com/docs/en/"><strong>📖 Documentation</strong></a> ·
  <a href="https://github.com/BryceWG/BiBi-Keyboard/releases"><strong>📦 Releases</strong></a> ·
  <a href="https://play.google.com/store/apps/details?id=com.brycewg.asrkb.pro"><strong>▶️ Google Play (Pro)</strong></a> ·
  <a href="https://t.me/+UGFobXqi2bYzMDFl"><strong>💬 Telegram</strong></a>
</p>

<p>
  English | <a href="README.md">简体中文</a> | <a href="README_JA.md">日本語</a> | <a href="README_KO.md">한국어</a> | <a href="README_AR.md">العربية</a> | <a href="README_RU.md">Русский</a>
</p>

<p>
  <a href="https://github.com/BryceWG/BiBi-Keyboard/releases"><img src="https://img.shields.io/github/v/release/BryceWG/BiBi-Keyboard?sort=semver&style=flat&label=Release&color=2563EB" alt="Release"></a>
  <a href="https://github.com/BryceWG/BiBi-Keyboard/releases"><img src="https://img.shields.io/github/downloads/BryceWG/BiBi-Keyboard/total?style=flat&logo=github&label=Downloads&color=0EA5E9" alt="Downloads"></a>
  <a href="https://github.com/BryceWG/BiBi-Keyboard/stargazers"><img src="https://img.shields.io/github/stars/BryceWG/BiBi-Keyboard?style=flat&logo=github&label=Stars&color=F59E0B" alt="Stars"></a>
  <a href="https://www.android.com/"><img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat&logo=android&logoColor=white" alt="Android 8.0+"></a>
  <a href="https://kotlinlang.org/"><img src="https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=flat&logo=kotlin&logoColor=white" alt="Kotlin 2.4"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-10B981?style=flat" alt="Apache 2.0 License"></a>
  <a href="https://t.me/+UGFobXqi2bYzMDFl"><img src="https://img.shields.io/badge/Telegram-Community-26A5E4?style=flat&logo=telegram&logoColor=white" alt="Telegram Community"></a>
</p>

<p>
  <a href="#-ui-showcase">UI Showcase</a> ·
  <a href="#-core-capabilities">Core Capabilities</a> ·
  <a href="#-engines--ecosystem">Engines &amp; Ecosystem</a> ·
  <a href="#-quick-start">Quick Start</a> ·
  <a href="#-oss-vs-pro">OSS vs Pro</a> ·
  <a href="#-tech-stack">Tech Stack</a>
</p>

</div>

---

## 📱 UI Showcase

<div align="center">
<img src="images/readme-showcase-en.png" width="100%" alt="BiBi Keyboard onboarding, voice keyboard, and smart settings">
<br/><br/>
<sub>
  <b>Easy Setup</b> (guided permissions) &nbsp;·&nbsp;
  <b>Voice-first Typing</b> (hold the microphone and speak) &nbsp;·&nbsp;
  <b>Smart Enhancements</b> (recognition, AI polish &amp; history)
</sub>
</div>

## ✨ Core Capabilities

<table>
<tr>
<td width="50%" valign="top">

### 🎙️ Multi-Engine Speech Recognition

- **Flexible Recording Triggers**: Multiple trigger styles with **VAD** smart silence auto-stop and real-time streaming output.
- **Cloud + Offline Dual Track**: **14+ cloud ASR services** and **7+ local offline models** balance accuracy, latency, and privacy.
- **Primary + Backup Fallback**: Automatic failover to backup engines or a resident local model when the network is unstable.
- **Audio History & Re-run**: Cache recorded audio locally in history to re-run transcription or AI polish anytime.

</td>
<td width="50%" valign="top">

### 🤖 AI Post-Processing & Translation

- **LLM Text Polish**: Automatically fixes typos, restores punctuation, and refines tone with custom prompts.
- **AI Voice Editing**: The floating ball and dedicated editing panel let you rewrite, adjust, or organize existing text by voice commands.
- **Translation of Recognition Results**: Translate the finished transcript into the target language before insertion using **Foxlet offline translation** or online services.
- **Chat-Friendly Controls**: Optional auto-Enter after recognition and smart trailing punctuation cleanup.

</td>
</tr>
<tr>
<td width="50%" valign="top">

### 🫧 Floating Ball & Ecosystem Integration

- **Cross-IME Floating Ball**: Use voice input over any keyboard and auto-insert results, with compatibility for various special apps.
- **[IME Bridge Module](https://bibi.brycewg.com/docs/en/advanced/ime-bridge)**: LSPosed / LSPatch extension for direct recording, text commitment, and clipboard sync inside any third-party IME.
- **External IME Integration**: Supports modified **[Fcitx5-Android (Little Penguin)](https://github.com/BryceWG/fcitx5-android-bibi-keyboard)**, **[Trime](https://github.com/BryceWG/trime-bibi-keyboard)**, and **[CyIME](https://github.com/BryceWG/CyIME-BiBi-Keyboard)**, plus Android standard `SpeechRecognizer` / AIDL interfaces ([SpeechRecognizer test tool](https://github.com/BryceWG/SpeechRecognizer-Tester)).

</td>
<td width="50%" valign="top">

### 🎨 Modern UI & Deep Customization

- **Material 3 / Miuix Styles**: Built with Jetpack Compose featuring Monet dynamic colors and Miuix-styled components.
- **Flexible Layout & Clipboard**: Visual keyboard key-pool editor, in-app clipboard history, and **SyncClipboard** two-way sync.
- **Multilingual & Easy Migration**: UI in Simplified Chinese, Traditional Chinese, English, Japanese, and Arabic, with one-tap settings export/import.

</td>
</tr>
</table>

## 🧩 Engines & Ecosystem

BiBi Keyboard unifies cloud APIs, on-device inference models, and post-processing pipelines in a single app:

- **Zero-Config Free Tier**: Built-in **SiliconFlow free ASR & LLM service** works out of the box without requiring your own API key.
- **Broad Cloud & Offline Matrix**: Covers low-latency streaming engines, multilingual LLM transcription, and fully offline on-device inference.

<details>
<summary><strong>View Full ASR Engines, Local Models & Service Integrations (14 Cloud + 7 Local)</strong></summary>

| Category | Supported Providers / Engines | Streaming | Best For |
| --- | --- | :---: | --- |
| **Cloud ASR (China)** | SiliconFlow (built-in free) / Volcengine / Alibaba Qianwen / Tencent Cloud / Zhipu GLM / StepAudio / Xiaomi MiMo / DeepSeek | Partial | Fast Chinese dictation, ultra-low latency, real-time streaming |
| **Cloud ASR (Global / Compatible)** | OpenAI (and compatible endpoints) / OpenRouter / ElevenLabs / Gemini / Soniox / Cohere | Partial | Mixed-language input, global routing, Realtime streaming |
| **Local Offline Models** | SenseVoice / FunASR Nano / Qwen3-ASR / Parakeet / GigaAM / FireRedASR V2 / X-ASR | Partial | Zero-network use, privacy-first workflows, local pseudo-streaming |
| **Voice Activity Detection (VAD)** | VAD | — | Smart silence auto-stop and fewer wasted uploads |
| **Translation Services** | Foxlet (offline) / Microsoft / Tencent / Volcengine / Bilibili / Google | — | Cross-language input with post-ASR translation |
| **Clipboard Sync** | SyncClipboard (requires self-hosted or compatible server) | — | Cross-device clipboard upload/pull and in-app history |

> For full setup steps, see the [ASR Provider Setup Guide](https://bibi.brycewg.com/docs/en/getting-started/asr-providers.html).

</details>

## 🚀 Quick Start

### 1. Download & Install

- **OSS Edition**: Download the APK matching your device ABI from [GitHub Releases](https://github.com/BryceWG/BiBi-Keyboard/releases): `arm64-v8a` for modern devices, `armeabi-v7a` for older 32-bit devices (offline recognition is not supported on 32-bit builds).
- **Pro Edition**: Search **"BiBi Keyboard Pro"** on the [Google Play Store](https://play.google.com/store/apps/details?id=com.brycewg.asrkb.pro) to purchase and install.

### 2. Enable the Input Method

Open `Settings → System → Languages & input → Virtual keyboard → Manage keyboards`, enable **BiBi Keyboard**, and switch to it.

### 3. Pick a Starting Speech Service

The first-launch onboarding offers three ready-to-use paths:

| Path | Recommended Engine | Highlights |
| --- | --- | --- |
| ⭐ **Zero-Config Start** | **SiliconFlow (Built-in Free)** | No registration or API key required; works immediately after install |
| ⚡ **Real-Time Streaming** | **Volcengine / Qianwen / Soniox** | Live word-by-word transcription with minimal latency |
| 🔒 **Offline & Private** | **SenseVoice / FunASR Nano / X-ASR** | Models run locally without uploading audio |

### 4. Grant Permissions

Use the in-app **One-Tap Setup** checklist on the home screen to grant permissions as needed:

<details>
<summary><strong>View System Requirements & Permission Details</strong></summary>

- **Requirements**: Android 8.0 (API 26) or higher; ~20 MB base install plus 100 MB – 1 GB extra storage for local ASR models.

| Permission / Module | Purpose | Required |
| --- | --- | :---: |
| Microphone (`RECORD_AUDIO`) | Capture audio for speech recognition | Yes |
| Display over other apps (`SYSTEM_ALERT_WINDOW`) | Show the floating ball over other keyboards | Floating ball only |
| Accessibility Service | Automatically insert floating-ball results into input fields | Optional for floating ball (IME Bridge can replace it) |
| Ignore Battery Optimizations | Keep the floating ball and background services reliable | Recommended |
| LSPosed / LSPatch (optional) | Load IME Bridge for deeper third-party IME integration | Optional |

</details>

## 💎 OSS vs Pro

**BiBi Keyboard OSS** is fully open-source under Apache 2.0 and already includes core capabilities such as speech recognition, local models, AI polish, floating ball, and translation.
**BiBi Keyboard Pro** (one-time purchase on Google Play at **$5.49 / ¥36**, package `com.brycewg.asrkb.pro`, coexists with OSS) adds efficiency enhancements for heavy voice users, and selected Pro features will gradually be released to OSS over time ([see roadmap note](https://github.com/BryceWG/BiBi-Keyboard/issues/132#issuecomment-6263138716)).

| Capability | OSS | Pro |
| --- | :---: | :---: |
| Speech recognition, 20+ cloud/local models, AI polish & translation | ✅ | ✅ |
| Floating ball, IME Bridge, AIDL / Fcitx5 / Trime integration | ✅ | ✅ |
| Continuous speaking mode (continuous speech) | — | ✅ |
| Hotword management, similar-word replacement & auto-learning | — | ✅ |
| App-specific prompts, AI assistant voice commands & input context awareness | — | ✅ |
| Simplified/Traditional Chinese conversion & ordered regex post-processing | — | ✅ |
| Omni-directional cursor swipe, AMOLED/key colors & WebDAV auto-backup | — | ✅ |

📖 Learn more in [Pro Features](https://bibi.brycewg.com/docs/en/pro/features.html) and [OSS vs Pro Comparison](https://bibi.brycewg.com/docs/en/pro/comparison.html).

## 🛠️ Tech Stack

| Layer | Technologies |
| --- | --- |
| **Language & Concurrency** | Kotlin 2.4 · Kotlin Coroutines · kotlinx.serialization |
| **Android Platform** | Compile SDK 37 · Target SDK 36 · Min SDK 26 (Android 8.0+) |
| **UI & Theming** | Jetpack Compose · Material Design 3 (Monet) · Miuix |
| **Networking & Sync** | OkHttp 5.5 · SyncClipboard · WebDAV |
| **On-Device Inference** | sherpa-onnx · TEN-VAD · Foxlet Translate |

## 📈 Star History

<a href="https://www.star-history.com/?type=date&legend=top-left&repos=BryceWG%2FBiBi-Keyboard">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&theme=dark&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
    <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
  </picture>
</a>

## ☕ Support & Acknowledgments

If BiBi Keyboard helps your daily workflow, consider giving it a **Star ⭐️**, joining our [Telegram Group](https://t.me/+UGFobXqi2bYzMDFl), buying me a coffee, or supporting development via the Pro edition:

<details>
<summary><strong>WeChat Appreciation QR Code</strong></summary>

<div align="center">
<br/>
<img src="images/wechat.jpg" alt="WeChat Appreciation QR Code" width="240"/>
<br/>
<sub>Scan with WeChat to appreciate</sub>
</div>

</details>

Special thanks to the following open-source projects and contributors:

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) — Powers local ASR inference for offline speech recognition
- [TEN-VAD](https://github.com/TEN-framework/ten-vad) — Provides high-accuracy Voice Activity Detection (VAD)
- [SyncClipboard](https://github.com/Jeric-X/SyncClipboard) — Powers clipboard synchronization backend protocol (requires a server)
- [Phosphor](https://github.com/phosphor-icons/homepage) — Provides almost all icons used throughout the app
- [miuix](https://github.com/compose-miuix-ui/miuix) — Provides Miuix-styled Compose UI and preference components
- [WaveLineView](https://github.com/Jay-Goo/WaveLineView) — Inspires smooth waveform animations for audio visualization
- [foxlet-translate](https://github.com/yinvoke/foxlet-translate) — Enables on-device offline translation
- Thanks to **NURKE (南㲺)**, author of the *Completion Project* icon pack, for designing the new application icon

## 📄 License

This project is open-sourced under the **[Apache 2.0 License](LICENSE)** — free to use, modify, and distribute with copyright and license notices retained.

<div align="center">

<sub>Made with ❤️ by BryceWG · <a href="#top">Back to top ↑</a></sub>

</div>
