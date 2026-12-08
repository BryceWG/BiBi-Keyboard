<div align="center">

<img src="images/new-design/icon_rounded.svg" width="128" height="128" alt="Logo">

# BiBi Keyboard

**Умная клавиатура с голосовым вводом на основе ИИ | Голосовой ввод стал естественнее и эффективнее**

### 🌐 [Официальный сайт](https://bibi.brycewg.com) • 📖 [Документация](https://bibi.brycewg.com/docs/en/)

[简体中文](README.md) | [English](README_EN.md) | [日本語](README_JA.md) | [한국어](README_KO.md) | [العربية](README_AR.md) | Русский

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![Latest Release](https://img.shields.io/github/v/release/BryceWG/BiBi-Keyboard?sort=semver&label=release)](https://github.com/BryceWG/BiBi-Keyboard/releases)
[![Downloads](https://img.shields.io/github/downloads/BryceWG/BiBi-Keyboard/total?label=downloads&logo=github)](https://github.com/BryceWG/BiBi-Keyboard/releases)
[![Stars](https://img.shields.io/github/stars/BryceWG/BiBi-Keyboard?style=flat&logo=github&label=stars)](https://github.com/BryceWG/BiBi-Keyboard/stargazers)
[![Platform](https://img.shields.io/badge/Platform-Android-green.svg)](https://www.android.com/)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://www.android.com/)
[![Language](https://img.shields.io/badge/Language-Kotlin-blue.svg)](https://kotlinlang.org/)
[![Telegram](https://img.shields.io/badge/Telegram-Join%20Chat-blue?logo=telegram)](https://t.me/+UGFobXqi2bYzMDFl)

[Возможности](#-возможности) • [Интерфейс](#-интерфейс) • [Быстрый старт](#-быстрый-старт)

</div>

## 📱 Интерфейс

<div align="center">
<img src="images/readme-showcase-en.png" width="100%" alt="Экраны знакомства, голосовой клавиатуры и умных настроек BiBi Keyboard">
</div>

<table>
<tr>
<td width="33%" align="center"><b>Готово к работе</b><br/><sub>Пошаговая настройка клавиатуры и разрешений</sub></td>
<td width="34%" align="center"><b>Говорите — и текст готов</b><br/><sub>Откройте клавиатуру и удерживайте микрофон, чтобы говорить</sub></td>
<td width="33%" align="center"><b>Умные улучшения</b><br/><sub>Распознавание, ИИ-коррекция и история в одном месте</sub></td>
</tr>
</table>

## ✨ Возможности

<table>
<tr>
<td width="50%">

### 🎤 Распознавание речи

- **Запись по удержанию** - простое и интуитивное управление записью
- **Умная автоостановка** - запись автоматически прекращается при тишине, без ручных действий
- **Быстрое распознавание** - отпустите кнопку, и аудио сразу отправляется на сервер
- **Поддержка нескольких движков** - 18 поставщиков ASR (12 облачных + 6 локальных)
- **Локальные модели ASR** - SenseVoice / FunASR Nano / Qwen3-ASR / Parakeet / FireRedASR / X-ASR работают офлайн
- **Основной и резервный движки** - резервные движки и резидентная локальная копия для нестабильных сетей
- **ИИ-коррекция текста** - LLM исправляет результат распознавания; в истории можно кэшировать аудио и повторно запускать распознавание или коррекцию

</td>
<td width="50%">

### 🟣 Ввод через плавающий шар ⭐

- **Работает с любой клавиатурой** - голосовой ввод в любом приложении
- **Запись по удержанию** - удерживайте, чтобы записывать, отпустите, чтобы остановить
- **Бесшовная интеграция** - сохраняйте привычный способ ввода
- **Автоматическая вставка** - результат распознавания вставляется автоматически
- **Режим совместимости** - поддержка Telegram, TikTok и других особых приложений
- **Визуальная обратная связь** - состояние записи и обработки видно сразу

</td>
</tr>
<tr>
<td width="50%">

### 📝 Умный ввод

- **Панель ИИ-редактирования** - отдельный интерфейс для редактирования текста голосовыми командами
- **Пользовательская раскладка клавиатуры** - свободно настраивайте набор клавиш и расположение панелей
- **Синхронизация и история буфера обмена** - интеграция с SyncClipboard: выгрузка, загрузка и история внутри приложения
- **IME Bridge** - запись, ввод текста и синхронизация буфера обмена в сторонних клавиатурах через модуль LSPosed/LSPatch
- **Интеграция с Fcitx5/Trime** - вызов распознавания BiBi из модифицированных Fcitx5-Android/Trime
- **Внешний интерфейс голосового ввода** - сторонние приложения могут использовать SpeechRecognizer / AIDL ([открытый тестовый инструмент](https://github.com/BryceWG/SpeechRecognizer-Tester))

</td>
<td width="50%">

### 🎨 Пользовательский опыт

- **Material3 / Miuix** - современный интерфейс настроек со стилями Monet и Miuix
- **Многоязычность** - упрощённый и традиционный китайский, английский, японский, арабский
- **Регулировка высоты клавиатуры** - три варианта высоты
- **Автоматический Enter после распознавания** - автоматическая отправка в чатах
- **Резервное копирование и восстановление** - экспорт и импорт настроек в один клик
- **Вибрационная обратная связь** - вибрация микрофона и клавиш
- **Автопроверка обновлений** - ежедневная проверка новой версии при запуске

</td>
</tr>
</table>

## 🌟 Pro-версия уже доступна

> 💎 **«BiBi Keyboard Pro»** официально доступна в Play Store по разовой цене всего $5.49!

Pro-версия предлагает больше продвинутых функций и лучший опыт (горячие слова, преобразование упрощённого/традиционного китайского, режим непрерывной диктовки, автоматическое резервное копирование WebDAV и другое).
Узнать больше можно в разделе **About → Learn about Pro** или в [документации по Pro-функциям](https://bibi.brycewg.com/docs/en/pro/features.html). Будем рады вашим отзывам — вместе мы сделаем продукт лучше!

[Пояснение о плане постепенного открытия функций Pro-версии](https://github.com/BryceWG/BiBi-Keyboard/issues/132#issuecomment-6263138716)

Если вам интересен BiBi Keyboard, присоединяйтесь к нашей [группе в Telegram](https://t.me/+UGFobXqi2bYzMDFl).

## 🚀 Быстрый старт

[Руководство по настройке поставщика](https://bibi.brycewg.com/docs/en/getting-started/asr-providers.html)

### 📋 Системные требования

- Android 8.0 (API 26) или новее
- Разрешение на микрофон (для распознавания речи)
- Разрешение на наложение поверх других окон (опционально, для плавающего шара)
- Разрешение на доступность (опционально, для автоматической вставки текста)
- LSPosed / LSPatch (опционально, для интеграции с любыми сторонними клавиатурами)

### 📥 Установка

1. **Скачайте и установите**
   - Скачайте последнюю версию APK со страницы [Releases](../../releases)
   - Установите на устройство Android

2. **Включите клавиатуру**

   ```
   Настройки → Система → Язык и ввод → Экранная клавиатура → Управление клавиатурами → Включить «BiBi Keyboard»
   ```

3. **Настройте сервис ASR**
   - Откройте настройки BiBi Keyboard
   - Выберите поставщика ASR (рекомендуется: Volcengine)
   - Введите API-ключ

4. **Начните использовать**
   - Переключитесь на BiBi Keyboard в любом поле ввода
   - Нажмите и удерживайте кнопку микрофона, чтобы начать голосовой ввод

> 💡 **Совет**: новым пользователям рекомендуется сначала настроить Volcengine — доступно 20 часов бесплатного лимита!

### 🎨 Технологии

```
Kotlin 2.3.21
Android SDK (Compile SDK 37, Target SDK 35, Min SDK 26)
Jetpack Compose + Material Design 3 / Miuix
Coroutines (асинхронная обработка)
OkHttp 5.3.2 (сетевые запросы)
SharedPreferences (хранение данных)
sherpa-onnx (локальные модели ASR)
```

## 📄 Лицензия

Проект распространяется по **лицензии Apache 2.0**, подробности в файле [LICENSE](LICENSE).

```
Apache 2.0 License - свободное использование, изменение и распространение при сохранении уведомления об авторских правах
```

## Star History

<a href="https://www.star-history.com/?type=date&legend=top-left&repos=BryceWG%2FBiBi-Keyboard">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&theme=dark&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
 </picture>
</a>

## ☕ Поддержка проекта

Если проект оказался полезен, поставьте Star ⭐️ и угостите меня кофе или купите Pro-версию ☕️

<div align="center">
<img src="images/wechat.jpg" alt="QR-код для поддержки через WeChat" width="300"/>
<br/>
<sub>Отсканируйте в WeChat, чтобы поддержать проект</sub>
</div>

---

## 🙏 Благодарности

Благодарим следующие открытые проекты за техническую поддержку:

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) - техническая основа локальных моделей ASR, благодаря которой стал возможен офлайн-голосовой ввод
- [TEN-VAD](https://github.com/TEN-framework/ten-vad) - поддержка актуальной модели VAD
- [SyncClipboard](https://github.com/Jeric-X/SyncClipboard) - серверная часть синхронизации буфера обмена (работает не локально, требуется сервер)
- [Phosphor](https://github.com/phosphor-icons/homepage) - практически все иконки в приложении
- [miuix](https://github.com/compose-miuix-ui/miuix) - Compose-компоненты, иконки и элементы настроек в стиле Miuix
- [WaveLineView](https://github.com/Jay-Goo/WaveLineView) - реализация анимации звуковой волны, делающая визуализацию записи плавнее и красивее
- [foxlet-translate](https://github.com/yinvoke/foxlet-translate) - техническая поддержка офлайн-перевода
- Благодарим автора набора иконок «Completion Project» NURKE (南㲺) за дизайн новой иконки приложения

<div align="center">

**Made with ❤️ by BryceWG**

</div>
