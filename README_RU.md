<div align="center">

<a id="top"></a>

<img src="images/new-design/icon_rounded.svg" width="112" height="112" alt="BiBi Keyboard Logo">

# BiBi Keyboard

**Умная клавиатура с голосовым вводом на основе ИИ для Android**
<br/>
<sub>Облачные движки ASR · Локальные офлайн-модели · ИИ-коррекция и ИИ-редактирование · Плавающий шар для любых клавиатур</sub>

<p>
  <a href="https://bibi.brycewg.com"><strong>🌐 Сайт</strong></a> ·
  <a href="https://bibi.brycewg.com/docs/en/"><strong>📖 Документация</strong></a> ·
  <a href="https://github.com/BryceWG/BiBi-Keyboard/releases"><strong>📦 Релизы</strong></a> ·
  <a href="https://play.google.com/store/apps/details?id=com.brycewg.asrkb.pro"><strong>▶️ Google Play (Pro)</strong></a> ·
  <a href="https://t.me/+UGFobXqi2bYzMDFl"><strong>💬 Telegram</strong></a>
</p>

<p>
  <a href="README.md">简体中文</a> | <a href="README_EN.md">English</a> | <a href="README_JA.md">日本語</a> | <a href="README_KO.md">한국어</a> | <a href="README_AR.md">العربية</a> | Русский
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
  <a href="#-обзор-интерфейса">Интерфейс</a> ·
  <a href="#-ключевые-возможности">Возможности</a> ·
  <a href="#-движки-и-экосистема">Движки и экосистема</a> ·
  <a href="#-быстрый-старт">Быстрый старт</a> ·
  <a href="#-oss-и-pro-версии">OSS и Pro</a> ·
  <a href="#-стек-технологий">Технологии</a>
</p>

</div>

---

## 📱 Обзор интерфейса

<div align="center">
<img src="images/readme-showcase-en.png" width="100%" alt="Экраны знакомства, голосовой клавиатуры и умных настроек BiBi Keyboard">
<br/><br/>
<sub>
  <b>Готово к работе</b> (пошаговая настройка разрешений) &nbsp;·&nbsp;
  <b>Говорите — и текст готов</b> (удерживайте микрофон и говорите) &nbsp;·&nbsp;
  <b>Умные улучшения</b> (распознавание, ИИ-коррекция и история)
</sub>
</div>

## ✨ Ключевые возможности

<table>
<tr>
<td width="50%" valign="top">

### 🎙️ Мультидвижковое распознавание речи

- **Гибкие триггеры записи**: несколько способов запуска записи с умной автоостановкой по тишине **VAD** и потоковым выводом в реальном времени.
- **Облако + офлайн**: **14+ облачных ASR-сервисов** и **7+ локальных офлайн-моделей** для баланса точности, скорости и приватности.
- **Резервирование**: автоматическое переключение на запасной движок или резидентную локальную модель при нестабильной сети.
- **Кэш аудио и повторный запуск**: локальное кэширование записей в истории позволяет в любой момент заново запустить распознавание или ИИ-коррекцию.

</td>
<td width="50%" valign="top">

### 🤖 ИИ-постобработка и перевод

- **ИИ-коррекция через LLM**: исправление опечаток, расстановка знаков препинания и улучшение стиля с поддержкой пользовательских промптов.
- **ИИ-редактирование голосом**: плавающий шар и отдельная панель редактирования позволяют переписывать, корректировать или упорядочивать текст голосовыми командами.
- **Перевод результатов распознавания**: перевод готового текста на выбранный язык перед вставкой через **офлайн-движок Foxlet** или онлайн-сервисы.
- **Удобство для мессенджеров**: опциональная автоотправка клавишей Enter и умная очистка завершающей пунктуации.

</td>
</tr>
<tr>
<td width="50%" valign="top">

### 🫧 Плавающий шар и интеграция

- **Плавающий шар поверх любых клавиатур**: голосовой ввод и автовставка результата в любом приложении, с совместимостью с различными специальными приложениями.
- **[Модуль IME Bridge](https://bibi.brycewg.com/docs/en/advanced/ime-bridge)**: расширение LSPosed / LSPatch для прямой записи, вставки текста и синхронизации буфера внутри любой сторонней клавиатуры.
- **Связка со сторонними IME**: поддержка модифицированных **[Fcitx5-Android (小企鹅)](https://github.com/BryceWG/fcitx5-android-bibi-keyboard)**, **[Trime (同文)](https://github.com/BryceWG/trime-bibi-keyboard)** и **[CyIME](https://github.com/BryceWG/CyIME-BiBi-Keyboard)**, а также стандартных интерфейсов `SpeechRecognizer` / AIDL ([тестовый инструмент SpeechRecognizer](https://github.com/BryceWG/SpeechRecognizer-Tester)).

</td>
<td width="50%" valign="top">

### 🎨 Современный интерфейс и глубокая кастомизация

- **Стили Material 3 и Miuix**: интерфейс на Jetpack Compose с поддержкой динамических цветов Monet и элементов Miuix.
- **Гибкая раскладка и буфер обмена**: визуальный редактор набора клавиш, встроенная история буфера и двусторонняя синхронизация **SyncClipboard**.
- **Мультиязычность и перенос настроек**: интерфейс на английском, упрощённом/традиционном китайском, японском и арабском; экспорт и импорт настроек в один клик.

</td>
</tr>
</table>

## 🧩 Движки и экосистема

BiBi Keyboard объединяет облачные API, локальный инференс на устройстве и конвейер постобработки в одном приложении:

- **Бесплатный старт без настройки**: встроенный бесплатный сервис **SiliconFlow (ASR и LLM)** работает сразу после установки без собственного API-ключа.
- **Широкая облачная и офлайн-матрица**: потоковые движки с низкой задержкой, многоязычная транскрипция через LLM и полностью автономный инференс на устройстве.

<details>
<summary><strong>Полный список ASR-движков, локальных моделей и интеграций (14 облачных + 7 локальных)</strong></summary>

| Категория | Поддерживаемые движки / сервисы | Потоковый режим | Оптимально для |
| --- | --- | :---: | --- |
| **Облачный ASR (Китай)** | SiliconFlow (встроенный бесплатный) / Volcengine / Alibaba Qianwen / Tencent Cloud / Zhipu GLM / StepAudio / Xiaomi MiMo / DeepSeek | Частично | Быстрой диктовки, низкой задержки и потокового распознавания |
| **Облачный ASR (глобальный)** | OpenAI (и совместимые эндпоинты) / OpenRouter / ElevenLabs / Gemini / Soniox / Cohere | Частично | Мультиязычного ввода, глобальной маршрутизации и Realtime-потока |
| **Локальные офлайн-модели** | SenseVoice / FunASR Nano / Qwen3-ASR / Parakeet / GigaAM / FireRedASR V2 / X-ASR | Частично | Работы без интернета, приватности и локального псевдопотока |
| **Детектор речи (VAD)** | VAD | — | Умной автоостановки по тишине и сокращения лишних загрузок |
| **Сервисы перевода** | Foxlet (офлайн) / Microsoft / Tencent / Volcengine / Bilibili / Google | — | Мультиязычного ввода с автопереводом после распознавания |
| **Синхронизация буфера** | SyncClipboard (требуется свой или совместимый сервер) | — | Обмена буфером между устройствами и локальной истории |

> Подробные инструкции по настройке см. в [Руководстве по настройке ASR](https://bibi.brycewg.com/docs/en/getting-started/asr-providers.html).

</details>

## 🚀 Быстрый старт

### 1. Скачивание и установка

- **OSS-версия**: скачайте APK для вашей архитектуры со страницы [GitHub Releases](https://github.com/BryceWG/BiBi-Keyboard/releases): `arm64-v8a` для современных устройств, `armeabi-v7a` для старых 32-битных устройств (в 32-битных сборках офлайн-распознавание не поддерживается).
- **Pro-версия**: найдите **«BiBi Keyboard Pro»** в [Google Play](https://play.google.com/store/apps/details?id=com.brycewg.asrkb.pro) для покупки и установки.

### 2. Включение клавиатуры

Перейдите в `Настройки → Система → Язык и ввод → Экранная клавиатура → Управление клавиатурами`, включите **BiBi Keyboard** и выберите её.

### 3. Выбор режима распознавания

При первом запуске мастер настройки предлагает три готовых сценария:

| Сценарий | Рекомендуемый движок | Преимущества |
| --- | --- | --- |
| ⭐ **Старт без настройки** | **SiliconFlow (встроенный бесплатный)** | Работает сразу после установки без регистрации и API-ключа |
| ⚡ **Потоковый ввод в реальном времени** | **Volcengine / Qianwen / Soniox** | Текст появляется по мере речи с минимальной задержкой |
| 🔒 **Офлайн и приватность** | **SenseVoice / FunASR Nano / X-ASR** | Модели работают локально без передачи аудио в сеть |

### 4. Выдача разрешений

Используйте встроенный гид **«Настройка в один клик»** на главном экране для выдачи нужных разрешений:

<details>
<summary><strong>Системные требования и описание разрешений</strong></summary>

- **Требования**: Android 8.0 (API 26) и выше; ~20 МБ для базовой установки плюс 100 МБ – 1 ГБ при загрузке локальных моделей.

| Разрешение / модуль | Назначение | Необходимость |
| --- | --- | :---: |
| Микрофон (`RECORD_AUDIO`) | Запись речи для распознавания | Обязательно |
| Поверх других окон (`SYSTEM_ALERT_WINDOW`) | Отображение плавающего шара поверх других клавиатур | Для плавающего шара |
| Служба специальных возможностей (`Accessibility`) | Автовставка распознанного текста из плавающего шара | Опционально для шара (можно заменить IME Bridge) |
| Исключение из оптимизации батареи | Стабильная работа плавающего шара и фоновых служб | Рекомендуется |
| LSPosed / LSPatch (опционально) | Загрузка модуля IME Bridge для глубокой интеграции со сторонними клавиатурами | Опционально |

</details>

## 💎 OSS и Pro версии

**BiBi Keyboard OSS** полностью открыта под лицензией Apache 2.0 и уже включает ключевые возможности: распознавание речи, локальные модели, ИИ-коррекцию, плавающий шар и перевод.
**BiBi Keyboard Pro** (разовая покупка в Google Play за **$5.49 / ¥36**, пакет `com.brycewg.asrkb.pro`, устанавливается параллельно с OSS) добавляет функции эффективности для активных пользователей голосового ввода, а часть Pro-возможностей со временем переносится в OSS ([см. пояснение о планах](https://github.com/BryceWG/BiBi-Keyboard/issues/132#issuecomment-6263138716)).

| Возможность | OSS | Pro |
| --- | :---: | :---: |
| Распознавание речи, 20+ облачных/локальных моделей, ИИ-коррекция и перевод | ✅ | ✅ |
| Плавающий шар, IME Bridge, интеграция с AIDL / Fcitx5 / Trime | ✅ | ✅ |
| Режим непрерывной речи (непрерывная диктовка) | — | ✅ |
| Горячие слова, замена созвучных слов и автообучение | — | ✅ |
| Отдельные промпты для приложений, голосовые команды ИИ-ассистента и учёт контекста ввода | — | ✅ |
| Конвертация в традиционный китайский и регулярные выражения с порядком | — | ✅ |
| Всенаправленное управление курсором, темы AMOLED/клавиш и автобэкап WebDAV | — | ✅ |

📖 Подробнее: [Возможности Pro](https://bibi.brycewg.com/docs/en/pro/features.html) и [Сравнение OSS и Pro](https://bibi.brycewg.com/docs/en/pro/comparison.html).

## 🛠️ Стек технологий

| Уровень | Технологии |
| --- | --- |
| **Язык и асинхронность** | Kotlin 2.4 · Kotlin Coroutines · kotlinx.serialization |
| **Платформа Android** | Compile SDK 37 · Target SDK 36 · Min SDK 26 (Android 8.0+) |
| **UI и темы** | Jetpack Compose · Material Design 3 (Monet) · Miuix |
| **Сеть и синхронизация** | OkHttp 5.5 · SyncClipboard · WebDAV |
| **Локальный инференс** | sherpa-onnx · TEN-VAD · Foxlet Translate |

## 📈 Star History

<a href="https://www.star-history.com/?type=date&legend=top-left&repos=BryceWG%2FBiBi-Keyboard">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&theme=dark&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
    <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
  </picture>
</a>

## ☕ Поддержка и благодарности

Если BiBi Keyboard упрощает вашу повседневную работу, поставьте **Star ⭐️**, присоединяйтесь к [группе в Telegram](https://t.me/+UGFobXqi2bYzMDFl), купите Pro-версию или поддержите разработку донатом:

<details>
<summary><strong>QR-код для поддержки через WeChat</strong></summary>

<div align="center">
<br/>
<img src="images/wechat.jpg" alt="QR-код для поддержки через WeChat" width="240"/>
<br/>
<sub>Отсканируйте в WeChat, чтобы поддержать проект</sub>
</div>

</details>

Благодарим следующие открытые проекты и авторов:

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) — движок локального инференса ASR для офлайн-распознавания речи
- [TEN-VAD](https://github.com/TEN-framework/ten-vad) — высокоточная модель определения голосовой активности (VAD)
- [SyncClipboard](https://github.com/Jeric-X/SyncClipboard) — протокол синхронизации буфера обмена (требуется сервер)
- [Phosphor](https://github.com/phosphor-icons/homepage) — большинство иконок в интерфейсе приложения
- [miuix](https://github.com/compose-miuix-ui/miuix) — Compose-компоненты и настройки в стиле Miuix
- [WaveLineView](https://github.com/Jay-Goo/WaveLineView) — вдохновение для плавной анимации звуковой волны
- [foxlet-translate](https://github.com/yinvoke/foxlet-translate) — локальный офлайн-перевод на устройстве
- Благодарим **NURKE (南㲺)**, автора набора иконок *Completion Project*, за дизайн новой иконки приложения

## 📄 Лицензия

Проект распространяется под **[лицензией Apache 2.0](LICENSE)** — свободно используйте, изменяйте и распространяйте с сохранением уведомлений об авторских правах и лицензии.

<div align="center">

<sub>Made with ❤️ by BryceWG · <a href="#top">Наверх ↑</a></sub>

</div>
