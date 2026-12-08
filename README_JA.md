<div align="center">

<img src="images/new-design/icon_rounded.svg" width="128" height="128" alt="Logo">

# BiBi Keyboard（ビビキーボード）

**AI を活用したスマート音声入力メソッド | 音声入力をもっと自然に、もっと効率的に**

### 🌐 [公式サイト](https://bibi.brycewg.com) • 📖 [ドキュメント](https://bibi.brycewg.com/docs/en/)

[简体中文](README.md) | [English](README_EN.md) | 日本語 | [한국어](README_KO.md) | [العربية](README_AR.md) | [Русский](README_RU.md)

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![Latest Release](https://img.shields.io/github/v/release/BryceWG/BiBi-Keyboard?sort=semver&label=release)](https://github.com/BryceWG/BiBi-Keyboard/releases)
[![Downloads](https://img.shields.io/github/downloads/BryceWG/BiBi-Keyboard/total?label=downloads&logo=github)](https://github.com/BryceWG/BiBi-Keyboard/releases)
[![Stars](https://img.shields.io/github/stars/BryceWG/BiBi-Keyboard?style=flat&logo=github&label=stars)](https://github.com/BryceWG/BiBi-Keyboard/stargazers)
[![Platform](https://img.shields.io/badge/Platform-Android-green.svg)](https://www.android.com/)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://www.android.com/)
[![Language](https://img.shields.io/badge/Language-Kotlin-blue.svg)](https://kotlinlang.org/)
[![Telegram](https://img.shields.io/badge/Telegram-Join%20Chat-blue?logo=telegram)](https://t.me/+UGFobXqi2bYzMDFl)

[機能](#-機能) • [画面イメージ](#-画面イメージ) • [クイックスタート](#-クイックスタート)

</div>

## 📱 画面イメージ

<div align="center">
<img src="images/readme-showcase-en.png" width="100%" alt="BiBi Keyboard のオンボーディング、音声キーボード、スマート設定画面">
</div>

<table>
<tr>
<td width="33%" align="center"><b>すぐに使える</b><br/><sub>入力メソッドと権限の設定をステップごとに案内</sub></td>
<td width="34%" align="center"><b>話すだけ入力</b><br/><sub>キーボードを開き、マイクを長押しして話すだけ</sub></td>
<td width="33%" align="center"><b>スマート強化</b><br/><sub>認識・AI 校正・履歴をまとめて管理</sub></td>
</tr>
</table>

## ✨ 機能

<table>
<tr>
<td width="50%">

### 🎤 音声認識

- **長押しで録音** - シンプルで直感的な録音操作
- **スマート自動停止** - 無音を検出すると自動で録音を停止、手動操作は不要
- **高速認識** - 離すと同時にアップロードし、すばやく結果を返す
- **マルチエンジン対応** - 18 の ASR プロバイダー（クラウド 12 + ローカル 6）
- **ローカル ASR モデル** - SenseVoice / FunASR Nano / Qwen3-ASR / Parakeet / FireRedASR / X-ASR をオフラインで利用可能
- **メイン + バックアップ** - 予備エンジンとローカルバックアップの常駐に対応し、不安定なネットワークでも安心
- **AI テキスト校正** - LLM が認識結果を校正。履歴の音声をキャッシュして再認識や再校正も可能

</td>
<td width="50%">

### 🟣 フローティングボール入力 ⭐

- **入力メソッドを問わず使用** - どの入力メソッドでも音声入力
- **長押し録音** - 押している間録音し、離すと停止
- **シームレスな統合** - いつもの入力習慣をそのまま維持
- **自動挿入** - 認識結果を自動で入力欄に挿入
- **互換モード** - Telegram、TikTok などの特殊なアプリに対応
- **視覚フィードバック** - 録音/処理状態をひと目で確認

</td>
</tr>
<tr>
<td width="50%">

### 📝 スマート入力

- **AI 編集パネル** - 音声コマンドでテキストを編集できる専用編集画面
- **カスタムキーボードレイアウト** - キープールとパネル配置を自由に調整
- **クリップボード同期と履歴** - SyncClipboard と連携し、アップロード/取得とアプリ内履歴に対応
- **IME Bridge** - LSPosed/LSPatch モジュールにより、サードパーティ入力メソッドで録音・文字入力・クリップボード同期
- **Fcitx5/Trime 連携** - 改造版 Fcitx5-Android/Trime から BiBi の認識機能を呼び出し
- **外部音声入力インターフェース** - サードパーティアプリが SpeechRecognizer / AIDL 経由で利用可能（[オープンソースのテストツール](https://github.com/BryceWG/SpeechRecognizer-Tester)）

</td>
<td width="50%">

### 🎨 ユーザー体験

- **Material3 / Miuix** - モダンな設定画面、Monet と Miuix のスタイルに対応
- **多言語対応** - 簡体字中国語、繁体字中国語、英語、日本語、アラビア語
- **キーボードの高さ調整** - 3 段階の高さから選択可能
- **認識後の自動 Enter** - チャットで自動送信
- **バックアップと復元** - 設定をワンタップでエクスポート/インポート
- **振動フィードバック** - マイクとキーの振動フィードバック
- **自動アップデート確認** - 毎日アプリ起動時に新しいバージョンを確認

</td>
</tr>
</table>

## 🌟 Pro 版が登場

> 💎 **「BiBi Keyboard Pro」** が Play ストアで正式に販売開始。買い切り価格はわずか $5.49！

Pro 版はより多くの高度な機能と、より快適な体験を提供します（ホットワード、簡体字/繁体字変換、連続音声入力、WebDAV 自動バックアップなど）。
アプリ内の **About → Learn about Pro** または [Pro の機能に関するドキュメント](https://bibi.brycewg.com/docs/en/pro/features.html) で詳細をご覧ください。ぜひ感想をお寄せください。より良い製品に仕上げていきます！

[Pro 版の機能を順次提供していく方針についての説明](https://github.com/BryceWG/BiBi-Keyboard/issues/132#issuecomment-6263138716)

「BiBi Keyboard」にご興味があれば、[Telegram グループ](https://t.me/+UGFobXqi2bYzMDFl)にもご参加ください。

## 🚀 クイックスタート

[プロバイダー設定ガイド](https://bibi.brycewg.com/docs/en/getting-started/asr-providers.html)

### 📋 システム要件

- Android 8.0 (API 26) 以降
- マイク権限（音声認識）
- オーバーレイ権限（任意、フローティングボール機能）
- ユーザー補助権限（任意、テキストの自動挿入）
- LSPosed / LSPatch（任意、サードパーティ入力メソッドとの連携）

### 📥 インストール手順

1. **ダウンロードとインストール**
   - [Releases](../../releases) ページから最新の APK をダウンロード
   - Android 端末にインストール

2. **入力メソッドを有効化**

   ```
   設定 → システム → 言語と入力 → 画面キーボード → キーボードを管理 → 「BiBi Keyboard」を有効化
   ```

3. **ASR サービスを設定**
   - BiBi Keyboard の設定を開く
   - ASR プロバイダーを選択（推奨：Volcengine）
   - API キーを入力

4. **使い始める**
   - 任意の入力欄で BiBi Keyboard に切り替え
   - マイクボタンを長押しして音声入力を開始

> 💡 **ヒント**: 初めての方はまず Volcengine を設定すると、20 時間の無料枠が利用できます！

### 🎨 技術スタック

```
Kotlin 2.3.21
Android SDK (Compile SDK 37, Target SDK 35, Min SDK 26)
Jetpack Compose + Material Design 3 / Miuix
Coroutines（非同期処理）
OkHttp 5.3.2（ネットワーク通信）
SharedPreferences（データ保存）
sherpa-onnx（ローカル ASR モデル）
```

## 📄 ライセンス

本プロジェクトは **Apache 2.0 ライセンス** の下で公開されています。詳細は [LICENSE](LICENSE) ファイルをご覧ください。

```
Apache 2.0 License - 自由に使用・改変・配布可能。著作権表示の保持が必要
```

## Star History

<a href="https://www.star-history.com/?type=date&legend=top-left&repos=BryceWG%2FBiBi-Keyboard">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&theme=dark&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
 </picture>
</a>

## ☕ 支援のお願い

このプロジェクトが役に立ったら、ぜひ Star ⭐️ をお願いします。コーヒーをごちそういただくか、Pro 版を購入していただけると嬉しいです ☕️

<div align="center">
<img src="images/wechat.jpg" alt="WeChat 投げ銭 QR コード" width="300"/>
<br/>
<sub>WeChat でスキャンして支援</sub>
</div>

---

## 🙏 謝辞

以下のオープンソースプロジェクトの技術サポートに感謝します：

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) - ローカル ASR モデルの技術的な基盤を提供し、オフライン音声認識を実現
- [TEN-VAD](https://github.com/TEN-framework/ten-vad) - 現行の VAD モデルサポートを提供
- [SyncClipboard](https://github.com/Jeric-X/SyncClipboard) - クリップボード同期のバックエンドサービスを提供（ローカル実行ではなく、サーバーが必要）
- [Phosphor](https://github.com/phosphor-icons/homepage) - アプリ内のほぼすべてのアイコンを提供
- [miuix](https://github.com/compose-miuix-ui/miuix) - Miuix スタイルの Compose UI コンポーネント、アイコン、設定コンポーネントを提供
- [WaveLineView](https://github.com/Jay-Goo/WaveLineView) - 録音波形アニメーションの実装を提供し、音声の可視化をより滑らかで美しく
- [foxlet-translate](https://github.com/yinvoke/foxlet-translate) - オフライン翻訳機能の技術サポートを提供し、オフライン翻訳を実現
- 「補全計画」アイコンパックの作者 南㲺 氏に、新しいアプリアイコンをデザインしていただいたことに感謝

<div align="center">

**Made with ❤️ by BryceWG**

</div>
