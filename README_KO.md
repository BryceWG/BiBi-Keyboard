<div align="center">

<img src="images/new-design/icon_rounded.svg" width="128" height="128" alt="Logo">

# BiBi Keyboard (비비 키보드)

**AI 기반 스마트 음성 입력 방식 | 음성 입력을 더 자연스럽고 효율적으로**

### 🌐 [공식 웹사이트](https://bibi.brycewg.com) • 📖 [문서](https://bibi.brycewg.com/docs/en/)

[简体中文](README.md) | [English](README_EN.md) | [日本語](README_JA.md) | 한국어 | [العربية](README_AR.md) | [Русский](README_RU.md)

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![Latest Release](https://img.shields.io/github/v/release/BryceWG/BiBi-Keyboard?sort=semver&label=release)](https://github.com/BryceWG/BiBi-Keyboard/releases)
[![Downloads](https://img.shields.io/github/downloads/BryceWG/BiBi-Keyboard/total?label=downloads&logo=github)](https://github.com/BryceWG/BiBi-Keyboard/releases)
[![Stars](https://img.shields.io/github/stars/BryceWG/BiBi-Keyboard?style=flat&logo=github&label=stars)](https://github.com/BryceWG/BiBi-Keyboard/stargazers)
[![Platform](https://img.shields.io/badge/Platform-Android-green.svg)](https://www.android.com/)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://www.android.com/)
[![Language](https://img.shields.io/badge/Language-Kotlin-blue.svg)](https://kotlinlang.org/)
[![Telegram](https://img.shields.io/badge/Telegram-Join%20Chat-blue?logo=telegram)](https://t.me/+UGFobXqi2bYzMDFl)

[주요 기능](#-주요-기능) • [화면 미리보기](#-화면-미리보기) • [빠른 시작](#-빠른-시작)

</div>

## 📱 화면 미리보기

<div align="center">
<img src="images/readme-showcase-en.png" width="100%" alt="BiBi Keyboard의 온보딩, 음성 키보드, 스마트 설정 화면">
</div>

<table>
<tr>
<td width="33%" align="center"><b>바로 사용 가능</b><br/><sub>입력기와 권한 설정을 단계별로 안내</sub></td>
<td width="34%" align="center"><b>말하면 입력</b><br/><sub>키보드를 열고 마이크를 길게 눌러 말하세요</sub></td>
<td width="33%" align="center"><b>스마트 강화</b><br/><sub>인식, AI 다듬기, 기록을 한곳에서 관리</sub></td>
</tr>
</table>

## ✨ 주요 기능

<table>
<tr>
<td width="50%">

### 🎤 음성 인식

- **길게 눌러 녹음** - 간단하고 직관적인 녹음
- **스마트 자동 정지** - 무음을 감지하면 자동으로 녹음 중지, 수동 조작 불필요
- **빠른 인식** - 손을 떼면 바로 업로드하고 빠르게 결과 반환
- **멀티 엔진 지원** - 18개 ASR 공급자 (클라우드 12개 + 로컬 6개)
- **로컬 ASR 모델** - SenseVoice / FunASR Nano / Qwen3-ASR / Parakeet / FireRedASR / X-ASR, 오프라인 사용 가능
- **기본 + 백업** - 백업 엔진과 로컬 백업 상주를 지원해 네트워크가 불안정해도 안정적
- **AI 텍스트 다듬기** - LLM이 인식 결과를 교정하며, 기록에서 오디오를 캐시해 재인식/재다듬기 가능

</td>
<td width="50%">

### 🟣 플로팅 볼 입력 ⭐

- **모든 입력기에서 사용** - 어떤 입력기에서든 음성 입력
- **길게 눌러 녹음** - 누르고 있는 동안 녹음하고 놓으면 중지
- **매끄러운 통합** - 기존 입력 습관을 그대로 유지
- **자동 삽입** - 인식 결과를 자동으로 입력
- **호환 모드** - Telegram, TikTok 등 특수 앱 지원
- **시각적 피드백** - 녹음/처리 상태를 한눈에 확인

</td>
</tr>
<tr>
<td width="50%">

### 📝 스마트 입력

- **AI 편집 패널** - 음성 명령으로 텍스트를 편집하는 전용 편집 화면
- **사용자 지정 키보드 레이아웃** - 키 풀과 패널 배치를 자유롭게 조정
- **클립보드 동기화 및 기록** - SyncClipboard 연동, 업로드/가져오기와 앱 내 기록 지원
- **IME Bridge** - LSPosed/LSPatch 모듈로 서드파티 입력기에서 녹음, 텍스트 입력, 클립보드 동기화
- **Fcitx5/Trime 연동** - 수정된 Fcitx5-Android/Trime에서 BiBi 인식 기능 호출
- **외부 음성 입력 인터페이스** - 서드파티 앱이 SpeechRecognizer / AIDL로 호출 가능 ([오픈소스 테스트 도구](https://github.com/BryceWG/SpeechRecognizer-Tester))

</td>
<td width="50%">

### 🎨 사용자 경험

- **Material3 / Miuix** - 모던한 설정 화면, Monet 및 Miuix 스타일 지원
- **다국어 지원** - 중국어 간체, 중국어 번체, 영어, 일본어, 아랍어
- **키보드 높이 조절** - 3단계 높이 선택
- **인식 후 자동 Enter** - 채팅에서 자동 전송
- **백업 및 복원** - 설정을 원터치로 내보내기/가져오기
- **진동 피드백** - 마이크와 키 진동 피드백
- **자동 업데이트 확인** - 매일 앱 실행 시 새 버전 확인

</td>
</tr>
</table>

## 🌟 Pro 버전 출시

> 💎 **「BiBi Keyboard Pro」**가 Play 스토어에 정식 출시되었습니다. 1회 구매 가격은 단 $5.49!

Pro 버전은 더 많은 고급 기능과 더 나은 경험을 제공합니다(핫워드, 간체/번체 변환, 연속 받아쓰기, WebDAV 자동 백업 등).
앱의 **About → Learn about Pro** 또는 [Pro 기능](https://bibi.brycewg.com/docs/en/pro/features.html) 문서에서 자세히 알아보세요. 여러분의 피드백을 환영합니다. 더 나은 제품으로 다듬어 가겠습니다!

[Pro 버전 기능을 순차적으로 공개할 계획에 대한 안내](https://github.com/BryceWG/BiBi-Keyboard/issues/132#issuecomment-6263138716)

「BiBi Keyboard」에 관심이 있다면 [Telegram 그룹](https://t.me/+UGFobXqi2bYzMDFl)에도 참여해 주세요.

## 🚀 빠른 시작

[공급자 구성 가이드](https://bibi.brycewg.com/docs/en/getting-started/asr-providers.html)

### 📋 시스템 요구 사항

- Android 8.0 (API 26) 이상
- 마이크 권한(음성 인식)
- 오버레이 권한(선택, 플로팅 볼 기능)
- 접근성 권한(선택, 텍스트 자동 삽입)
- LSPosed / LSPatch(선택, 모든 서드파티 입력기와 연동)

### 📥 설치 단계

1. **다운로드 및 설치**
   - [Releases](../../releases) 페이지에서 최신 APK 다운로드
   - Android 기기에 설치

2. **입력기 활성화**

   ```
   설정 → 시스템 → 언어 및 입력 → 가상 키보드 → 키보드 관리 → "BiBi Keyboard" 활성화
   ```

3. **ASR 서비스 구성**
   - BiBi Keyboard 설정 열기
   - ASR 공급자 선택(권장: Volcengine)
   - API 키 입력

4. **사용 시작**
   - 아무 입력란에서나 BiBi Keyboard로 전환
   - 마이크 버튼을 길게 눌러 음성 입력 시작

> 💡 **팁**: 처음 사용하는 분은 먼저 Volcengine을 구성하면 20시간 무료 한도를 받을 수 있습니다!

### 🎨 기술 스택

```
Kotlin 2.3.21
Android SDK (Compile SDK 37, Target SDK 35, Min SDK 26)
Jetpack Compose + Material Design 3 / Miuix
Coroutines (비동기 처리)
OkHttp 5.3.2 (네트워크 요청)
SharedPreferences (데이터 저장)
sherpa-onnx (로컬 ASR 모델)
```

## 📄 라이선스

이 프로젝트는 **Apache 2.0 라이선스**를 따릅니다. 자세한 내용은 [LICENSE](LICENSE) 파일을 참조하세요.

```
Apache 2.0 License - 자유로운 사용, 수정, 배포 가능, 저작권 고지 유지 필요
```

## Star History

<a href="https://www.star-history.com/?type=date&legend=top-left&repos=BryceWG%2FBiBi-Keyboard">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&theme=dark&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
 </picture>
</a>

## ☕ 지원 및 후원

이 프로젝트가 도움이 되었다면 Star ⭐️를 눌러 주세요. 커피 한 잔 사 주시거나 Pro 버전을 구매해 주셔도 좋습니다 ☕️

<div align="center">
<img src="images/wechat.jpg" alt="WeChat 후원 QR 코드" width="300"/>
<br/>
<sub>WeChat으로 스캔하여 후원</sub>
</div>

---

## 🙏 감사의 말

다음 오픈소스 프로젝트의 기술 지원에 감사드립니다:

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) - 로컬 ASR 모델의 기술적 기반을 제공하여 오프라인 음성 인식을 가능하게 함
- [TEN-VAD](https://github.com/TEN-framework/ten-vad) - 현재 VAD 모델 지원 제공
- [SyncClipboard](https://github.com/Jeric-X/SyncClipboard) - 클립보드 동기화 백엔드 서비스 제공(로컬 실행이 아니며 서버 필요)
- [Phosphor](https://github.com/phosphor-icons/homepage) - 앱 내 거의 모든 아이콘 제공
- [miuix](https://github.com/compose-miuix-ui/miuix) - Miuix 스타일 Compose UI 컴포넌트, 아이콘, 설정 컴포넌트 제공
- [WaveLineView](https://github.com/Jay-Goo/WaveLineView) - 녹음 파형 애니메이션 구현을 제공하여 오디오 시각화를 더 유려하고 아름답게
- [foxlet-translate](https://github.com/yinvoke/foxlet-translate) - 오프라인 번역 기능의 기술 지원을 제공하여 오프라인 번역을 가능하게 함
- 「Completion Project」 아이콘 팩 제작자 NURKE(南㲺) 님께서 새 앱 아이콘을 디자인해 주신 데 감사드립니다

<div align="center">

**Made with ❤️ by BryceWG**

</div>
