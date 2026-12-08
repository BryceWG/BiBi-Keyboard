<div align="center">

<a id="top"></a>

<img src="images/new-design/icon_rounded.svg" width="112" height="112" alt="BiBi Keyboard Logo">

# BiBi Keyboard（ビビキーボード）

**Android 向け AI スマート音声入力メソッド**
<br/>
<sub>マルチエンジン対応クラウド認識 · ローカルオフラインモデル · AI 校正＆AI 編集 · クロス IME フローティングボール</sub>

<p>
  <a href="https://bibi.brycewg.com"><strong>🌐 公式サイト</strong></a> ·
  <a href="https://bibi.brycewg.com/docs/en/"><strong>📖 ドキュメント</strong></a> ·
  <a href="https://github.com/BryceWG/BiBi-Keyboard/releases"><strong>📦 ダウンロード</strong></a> ·
  <a href="https://play.google.com/store/apps/details?id=com.brycewg.asrkb.pro"><strong>▶️ Google Play (Pro)</strong></a> ·
  <a href="https://t.me/+UGFobXqi2bYzMDFl"><strong>💬 Telegram</strong></a>
</p>

<p>
  <a href="README.md">简体中文</a> | <a href="README_EN.md">English</a> | 日本語 | <a href="README_KO.md">한국어</a> | <a href="README_AR.md">العربية</a> | <a href="README_RU.md">Русский</a>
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
  <a href="#-画面イメージ">画面イメージ</a> ·
  <a href="#-主な機能">主な機能</a> ·
  <a href="#-エンジンとエコシステム">エンジンとエコシステム</a> ·
  <a href="#-クイックスタート">クイックスタート</a> ·
  <a href="#-oss-版と-pro-版">OSS 版と Pro 版</a> ·
  <a href="#-技術スタック">技術スタック</a>
</p>

</div>

---

## 📱 画面イメージ

<div align="center">
<img src="images/readme-showcase-en.png" width="100%" alt="BiBi Keyboard のオンボーディング、音声キーボード、スマート設定画面">
<br/><br/>
<sub>
  <b>すぐに使える</b>（権限設定をステップガイド） &nbsp;·&nbsp;
  <b>話すだけ入力</b>（マイクを長押しして話す） &nbsp;·&nbsp;
  <b>スマート強化</b>（認識・AI 校正・履歴管理）
</sub>
</div>

## ✨ 主な機能

<table>
<tr>
<td width="50%" valign="top">

### 🎙️ マルチエンジン音声認識

- **柔軟な録音トリガー**：複数の録音操作方法に対応し、**VAD** による無音自動停止とリアルタイムストリーミング出力を備えています。
- **クラウド + オフラインの二本立て**：**14+ のクラウド ASR サービス**と **7+ のローカルオフラインモデル**で、精度・遅延・プライバシーを両立します。
- **メイン + バックアップ**：不安定なネットワーク環境でも、予備エンジンへの自動切替や常駐ローカルモデルで安定動作します。
- **音声キャッシュと再実行**：履歴に音声をローカル保存し、いつでも再認識や AI 再校正を実行できます。

</td>
<td width="50%" valign="top">

### 🤖 AI 後処理と多言語翻訳

- **LLM テキスト校正**：誤変換の修正、句読点の補完、トーン調整を自動化。カスタムプロンプトにも対応します。
- **AI 音声編集**：フローティングボールと専用編集画面から、音声コマンドで既存テキストの書き換え・調整・整理ができます。
- **認識結果の翻訳**：認識・校正後のテキストを **Foxlet オフライン翻訳**やオンラインサービスで目標言語に翻訳して直接入力できます。
- **チャット向け最適化**：認識完了後の自動 Enter 送信や、末尾の句読点・絵文字の自動整理に対応します。

</td>
</tr>
<tr>
<td width="50%" valign="top">

### 🫧 フローティングボールと外部連携

- **クロス IME フローティングボール**：他のキーボードを使いながら音声入力して自動挿入可能。各種特殊アプリにも対応します。
- **[IME Bridge モジュール](https://bibi.brycewg.com/docs/en/advanced/ime-bridge)**：LSPosed / LSPatch 拡張により、任意のサードパーティ IME 上での直接録音・テキスト入力・クリップボード同期を実現します。
- **外部 IME 連携**：改造版 **[Fcitx5-Android（小企鹅）](https://github.com/BryceWG/fcitx5-android-bibi-keyboard)**、**[Trime（同文）](https://github.com/BryceWG/trime-bibi-keyboard)**、**[CyIME](https://github.com/BryceWG/CyIME-BiBi-Keyboard)** に対応し、Android 標準の `SpeechRecognizer` / AIDL インターフェースも提供します（[SpeechRecognizer テストツール](https://github.com/BryceWG/SpeechRecognizer-Tester)）。

</td>
<td width="50%" valign="top">

### 🎨 モダンな UI と高度なカスタマイズ

- **Material 3 / Miuix デザイン**：Jetpack Compose 製。Monet ダイナミックカラーと Miuix スタイルの両方に対応します。
- **自由なレイアウトとクリップボード**：キープールのビジュアル編集、アプリ内クリップボード履歴、**SyncClipboard** 双方向同期に対応します。
- **多言語と設定移行**：簡体字中国語、繁体字中国語、English、日本語、العربية に対応し、設定のワンタップエクスポート/インポートが可能です。

</td>
</tr>
</table>

## 🧩 エンジンとエコシステム

BiBi Keyboard は、クラウド API・オンデバイス推論モデル・テキスト後処理パイプラインを 1 つのアプリで統合管理します。

- **設定不要の無料枠**：内蔵の **SiliconFlow 無料 ASR / LLM サービス**により、API キーなしですぐに試せます。
- **幅広いクラウド＆オフライン構成**：低遅延ストリーミングエンジン、多言語 LLM 文字起こし、完全オフラインの端末内推論に対応します。

<details>
<summary><strong>対応 ASR エンジン・ローカルモデル・連携サービス一覧（クラウド 14 + ローカル 7）</strong></summary>

| カテゴリ | 対応エンジン / サービス | ストリーミング | 主な用途 |
| --- | --- | :---: | --- |
| **クラウド ASR（中国系）** | SiliconFlow（内蔵無料）/ Volcengine / Alibaba Qianwen / Tencent Cloud / Zhipu GLM / StepAudio / Xiaomi MiMo / DeepSeek | 一部対応 | 中国語の高頻度入力、低遅延、リアルタイム認識 |
| **クラウド ASR（グローバル）** | OpenAI（互換エンドポイント含む）/ OpenRouter / ElevenLabs / Gemini / Soniox / Cohere | 一部対応 | 多言語入力、海外リージョン、Realtime ストリーミング |
| **ローカルオフラインモデル** | SenseVoice / FunASR Nano / Qwen3-ASR / Parakeet / GigaAM / FireRedASR V2 / X-ASR | 一部対応 | オフライン環境、プライバシー重視、ローカル擬似ストリーミング |
| **音声区間検出 (VAD)** | VAD | — | 無音自動停止と無駄なアップロード削減 |
| **翻訳サービス** | Foxlet（オフライン）/ Microsoft / Tencent / Volcengine / Bilibili / Google | — | 多言語入力、認識後の自動翻訳入力 |
| **クリップボード同期** | SyncClipboard（自前または互換サーバーが必要） | — | 端末間のクリップボード送受信とアプリ内履歴 |

> 設定手順の詳細は [ASR プロバイダー設定ガイド](https://bibi.brycewg.com/docs/en/getting-started/asr-providers.html) をご覧ください。

</details>

## 🚀 クイックスタート

### 1. ダウンロードとインストール

- **OSS 版**：[GitHub Releases](https://github.com/BryceWG/BiBi-Keyboard/releases) から端末の ABI に合う APK をダウンロードします。`arm64-v8a` は一般的な端末向け、`armeabi-v7a` は旧型 32bit 端末向けです（32bit ビルドではオフライン認識を利用できません）。
- **Pro 版**：[Google Play ストア](https://play.google.com/store/apps/details?id=com.brycewg.asrkb.pro) で **「BiBi Keyboard Pro」** を検索して購入・インストールできます。

### 2. 入力メソッドの有効化

`設定 → システム → 言語と入力 → 画面キーボード → キーボードを管理` を開き、**BiBi Keyboard** を有効にして切り替えます。

### 3. 音声認識プランの選択

初回オンボーディングでは、目的に合わせた 3 つの開始方法が用意されています：

| プラン | 推奨エンジン | 特徴 |
| --- | --- | --- |
| ⭐ **設定不要ですぐ体験** | **SiliconFlow（内蔵無料）** | 登録や API キー入力なしで、インストール後すぐに利用可能 |
| ⚡ **リアルタイムストリーミング** | **Volcengine / Qianwen / Soniox** | 話しながら低遅延でリアルタイムに文字起こし |
| 🔒 **オフライン・プライバシー重視** | **SenseVoice / FunASR Nano / X-ASR** | モデルが端末内で動作し、音声を外部送信しない |

### 4. 権限の設定

ホーム画面の **「ワンタップ設定」進捗ガイド** に沿って、必要な権限を付与してください：

<details>
<summary><strong>システム要件と権限の詳細を見る</strong></summary>

- **システム要件**：Android 8.0 (API 26) 以上。基本インストール約 20 MB、ローカルモデル利用時は追加で 100 MB – 1 GB の空き容量が必要です。

| 権限 / モジュール | 用途 | 必須度 |
| --- | --- | :---: |
| マイク (`RECORD_AUDIO`) | 音声認識のための録音 | 必須 |
| 他のアプリの上に重ねて表示 (`SYSTEM_ALERT_WINDOW`) | 他のキーボード上にフローティングボールを表示 | フローティングボール使用時必須 |
| ユーザー補助サービス (`Accessibility`) | フローティングボールの認識結果を入力欄に自動挿入 | フローティングボールでは任意（IME Bridge で代替可） |
| バッテリー最適化の除外 | フローティングボールとバックグラウンド動作の安定化 | 推奨 |
| LSPosed / LSPatch（任意） | IME Bridge を有効化し、サードパーティ IME と深く連携 | 任意 |

</details>

## 💎 OSS 版と Pro 版

**BiBi Keyboard OSS** は Apache 2.0 ライセンスの下で完全オープンソース公開されており、音声認識・ローカルモデル・AI 校正・フローティングボール・翻訳などの主要機能をすべて利用できます。
**BiBi Keyboard Pro**（Google Play 買い切り **$5.49 / ¥36**、パッケージ名 `com.brycewg.asrkb.pro`、OSS 版と共存可能）はヘビーユーザー向けの効率化機能を提供し、一部の Pro 機能は将来的に OSS 版へも順次開放される予定です（[ロードマップの説明を見る](https://github.com/BryceWG/BiBi-Keyboard/issues/132#issuecomment-6263138716)）。

| 機能 | OSS 版 | Pro 版 |
| --- | :---: | :---: |
| 音声認識、20+ クラウド/ローカルモデル、AI 校正＆翻訳 | ✅ | ✅ |
| フローティングボール、IME Bridge、AIDL / Fcitx5 / Trime 連携 | ✅ | ✅ |
| 連続発話モード（連続して話す） | — | ✅ |
| ホットワード管理・類音語置換・自動学習 | — | ✅ |
| アプリ別プロンプト・AI アシスタント音声コマンド・入力コンテキスト認識 | — | ✅ |
| 簡体字/繁体字変換・実行順指定可能な正規表現後処理 | — | ✅ |
| 全方向カーソル移動・AMOLED/キー配色・WebDAV 自動バックアップ | — | ✅ |

📖 詳細は [Pro の機能](https://bibi.brycewg.com/docs/en/pro/features.html) と [OSS vs Pro 比較](https://bibi.brycewg.com/docs/en/pro/comparison.html) をご覧ください。

## 🛠️ 技術スタック

| レイヤー | 採用技術 |
| --- | --- |
| **言語・非同期処理** | Kotlin 2.4 · Kotlin Coroutines · kotlinx.serialization |
| **Android プラットフォーム** | Compile SDK 37 · Target SDK 36 · Min SDK 26 (Android 8.0+) |
| **UI・テーマ** | Jetpack Compose · Material Design 3 (Monet) · Miuix |
| **通信・同期** | OkHttp 5.5 · SyncClipboard · WebDAV |
| **オンデバイス推論** | sherpa-onnx · TEN-VAD · Foxlet Translate |

## 📈 Star History

<a href="https://www.star-history.com/?type=date&legend=top-left&repos=BryceWG%2FBiBi-Keyboard">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&theme=dark&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
    <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
  </picture>
</a>

## ☕ 支援と謝辞

このプロジェクトが役に立ったら、**Star ⭐️** を押したり、[Telegram グループ](https://t.me/+UGFobXqi2bYzMDFl) に参加したり、コーヒー代や Pro 版の購入で開発を支援していただけると嬉しいです：

<details>
<summary><strong>WeChat 投げ銭 QR コード</strong></summary>

<div align="center">
<br/>
<img src="images/wechat.jpg" alt="WeChat 投げ銭 QR コード" width="240"/>
<br/>
<sub>WeChat でスキャンして支援</sub>
</div>

</details>

以下のオープンソースプロジェクトと制作者の皆様に感謝します：

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) — オフライン音声認識を可能にするローカル ASR 推論基盤を提供
- [TEN-VAD](https://github.com/TEN-framework/ten-vad) — 高精度な音声区間検出（VAD）モデルを提供
- [SyncClipboard](https://github.com/Jeric-X/SyncClipboard) — クリップボード同期のバックエンドプロトコルを提供（別途サーバーが必要）
- [Phosphor](https://github.com/phosphor-icons/homepage) — アプリ内のほぼすべてのアイコンを提供
- [miuix](https://github.com/compose-miuix-ui/miuix) — Miuix スタイルの Compose UI および設定コンポーネントを提供
- [WaveLineView](https://github.com/Jay-Goo/WaveLineView) — 滑らかで美しい録音波形アニメーションの実装参考
- [foxlet-translate](https://github.com/yinvoke/foxlet-translate) — オンデバイスでのオフライン翻訳を提供
- *Completion Project* アイコンパック作者の **NURKE（南㲺）** 氏に新しいアプリアイコンをデザインいただきました

## 📄 ライセンス

本プロジェクトは **[Apache 2.0 ライセンス](LICENSE)** の下で公開されています。著作権表示とライセンス条項を保持すれば、自由に使用・改変・配布できます。

<div align="center">

<sub>Made with ❤️ by BryceWG · <a href="#top">トップへ戻る ↑</a></sub>

</div>
