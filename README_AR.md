<div align="center">

<img src="images/new-design/icon_rounded.svg" width="128" height="128" alt="Logo">

# BiBi Keyboard

**طريقة إدخال صوتية ذكية مدعومة بالذكاء الاصطناعي | اجعل الإدخال الصوتي أكثر طبيعية وكفاءة**

### 🌐 [الموقع الرسمي](https://bibi.brycewg.com) • 📖 [التوثيق](https://bibi.brycewg.com/docs/en/)

[简体中文](README.md) | [English](README_EN.md) | [日本語](README_JA.md) | [한국어](README_KO.md) | العربية | [Русский](README_RU.md)

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![Latest Release](https://img.shields.io/github/v/release/BryceWG/BiBi-Keyboard?sort=semver&label=release)](https://github.com/BryceWG/BiBi-Keyboard/releases)
[![Downloads](https://img.shields.io/github/downloads/BryceWG/BiBi-Keyboard/total?label=downloads&logo=github)](https://github.com/BryceWG/BiBi-Keyboard/releases)
[![Stars](https://img.shields.io/github/stars/BryceWG/BiBi-Keyboard?style=flat&logo=github&label=stars)](https://github.com/BryceWG/BiBi-Keyboard/stargazers)
[![Platform](https://img.shields.io/badge/Platform-Android-green.svg)](https://www.android.com/)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://www.android.com/)
[![Language](https://img.shields.io/badge/Language-Kotlin-blue.svg)](https://kotlinlang.org/)
[![Telegram](https://img.shields.io/badge/Telegram-Join%20Chat-blue?logo=telegram)](https://t.me/+UGFobXqi2bYzMDFl)

[الميزات](#-الميزات) • [معاينة الواجهة](#-معاينة-الواجهة) • [البدء السريع](#-البدء-السريع)

</div>

<div dir="rtl">

## 📱 معاينة الواجهة

<div align="center">
<img src="images/readme-showcase-en.png" width="100%" alt="شاشات الترحيب ولوحة المفاتيح الصوتية والإعدادات الذكية في BiBi Keyboard">
</div>

<table>
<tr>
<td width="33%" align="center"><b>جاهز للاستخدام</b><br/><sub>إعداد خطوة بخطوة للوحة المفاتيح والأذونات</sub></td>
<td width="34%" align="center"><b>تحدّث فقط</b><br/><sub>افتح لوحة المفاتيح واضغط مطوّلًا على الميكروفون وتحدّث</sub></td>
<td width="33%" align="center"><b>تعزيز ذكي</b><br/><sub>إدارة التعرّف والتحسين بالذكاء الاصطناعي والسجل في مكان واحد</sub></td>
</tr>
</table>

## ✨ الميزات

<table>
<tr>
<td width="50%">

### 🎤 التعرّف على الصوت

- **التسجيل بالضغط المطوّل** - عملية تسجيل بسيطة وبديهية
- **إيقاف تلقائي ذكي** - يتوقف التسجيل تلقائيًا عند الصمت، دون الحاجة إلى أي إجراء يدوي
- **تعرّف فائق السرعة** - أفلت الزر ليُرفع الصوت فورًا وتعود النتيجة بسرعة
- **دعم محركات متعددة** - 18 مزوّد ASR (12 سحابيًا + 6 محليًا)
- **نماذج ASR محلية** - SenseVoice / FunASR Nano / Qwen3-ASR / Parakeet / FireRedASR / X-ASR تعمل دون اتصال
- **المحرك الأساسي والاحتياطي** - محركات احتياطية وإقامة نسخة محلية احتياطية لمزيد من الموثوقية عند ضعف الشبكة
- **تحسين النص بالذكاء الاصطناعي** - يصحّح LLM نتيجة التعرّف، ويمكن تخزين الصوت في السجل وإعادة التعرّف أو التحسين

</td>
<td width="50%">

### 🟣 الإدخال بالكرة العائمة ⭐

- **يعمل مع أي لوحة مفاتيح** - إدخال صوتي مع أي لوحة مفاتيح
- **التسجيل بالضغط المطوّل** - استمر بالضغط للتسجيل وأفلت للتوقف
- **تكامل سلس** - حافظ على عادات الكتابة المعتادة
- **إدراج تلقائي** - تُدرج نتيجة التعرّف تلقائيًا
- **وضع التوافق** - دعم Telegram وTikTok وغيرها من التطبيقات الخاصة
- **تغذية بصرية راجعة** - حالة التسجيل والمعالجة واضحة بنظرة واحدة

</td>
</tr>
<tr>
<td width="50%">

### 📝 الإدخال الذكي

- **لوحة التحرير بالذكاء الاصطناعي** - واجهة تحرير مخصصة لتعديل النص بالأوامر الصوتية
- **تخطيط لوحة مفاتيح مخصص** - عدّل مجموعة المفاتيح وتخطيط اللوحات بحرية
- **مزامنة الحافظة وسجلها** - تكامل مع SyncClipboard: رفع وسحب وسجل داخل التطبيق
- **IME Bridge** - التسجيل وإدخال النص ومزامنة الحافظة في لوحات المفاتيح الخارجية عبر وحدة LSPosed/LSPatch
- **التكامل مع Fcitx5/Trime** - استدعاء قدرات التعرّف في BiBi من إصدارات Fcitx5-Android/Trime المعدّلة
- **واجهة إدخال صوتي خارجية** - يمكن للتطبيقات الخارجية الاستدعاء عبر SpeechRecognizer / AIDL ([أداة اختبار مفتوحة المصدر](https://github.com/BryceWG/SpeechRecognizer-Tester))

</td>
<td width="50%">

### 🎨 تجربة المستخدم

- **Material3 / Miuix** - واجهة إعدادات حديثة تدعم نمطي Monet وMiuix
- **دعم لغات متعددة** - الصينية المبسطة والتقليدية والإنجليزية واليابانية والعربية
- **ضبط ارتفاع لوحة المفاتيح** - ثلاثة مستويات للارتفاع
- **Enter تلقائي بعد التعرّف** - إرسال تلقائي في تطبيقات الدردشة
- **النسخ الاحتياطي والاستعادة** - تصدير واستيراد الإعدادات بنقرة واحدة
- **تغذية اهتزازية** - اهتزاز الميكروفون وأزرار لوحة المفاتيح
- **فحص التحديثات تلقائيًا** - فحص يومي للإصدار الجديد عند فتح التطبيق

</td>
</tr>
</table>

## 🌟 إصدار Pro متاح الآن

> 💎 أصبح **«BiBi Keyboard Pro»** متاحًا رسميًا على متجر Play مقابل دفعة واحدة قدرها $5.49 فقط!

يقدّم إصدار Pro مزيدًا من الميزات المتقدمة وتجربة أفضل (الكلمات الساخنة، التحويل بين الصينية المبسطة والتقليدية، وضع الإملاء المستمر، النسخ الاحتياطي التلقائي عبر WebDAV، وغير ذلك).
اعرف المزيد من خلال **About → Learn about Pro** في التطبيق أو من وثائق [ميزات Pro](https://bibi.brycewg.com/docs/en/pro/features.html). نرحّب بملاحظاتكم لمساعدتنا في تقديم منتج أفضل!

[توضيح بشأن خطة إتاحة ميزات Pro تدريجيًا](https://github.com/BryceWG/BiBi-Keyboard/issues/132#issuecomment-6263138716)

إذا كنت مهتمًا بـ «BiBi Keyboard»، انضم أيضًا إلى [مجموعة Telegram](https://t.me/+UGFobXqi2bYzMDFl) للمزيد من المعلومات.

## 🚀 البدء السريع

[دليل إعداد المزوّد](https://bibi.brycewg.com/docs/en/getting-started/asr-providers.html)

### 📋 متطلبات النظام

- Android 8.0 (API 26) أو أحدث
- إذن الميكروفون (للتعرّف على الصوت)
- إذن النافذة العائمة (اختياري، لميزة الكرة العائمة)
- إذن إمكانية الوصول (اختياري، للإدراج التلقائي للنص)
- LSPosed / LSPatch (اختياري، للتكامل مع أي لوحة مفاتيح خارجية)

### 📥 خطوات التثبيت

1. **التنزيل والتثبيت**
   - نزّل أحدث إصدار APK من صفحة [Releases](../../releases)
   - ثبّته على جهاز Android

2. **تفعيل لوحة المفاتيح**

   ```
   الإعدادات → النظام → اللغة والإدخال → لوحة المفاتيح الظاهرة على الشاشة → إدارة لوحات المفاتيح → تفعيل «BiBi Keyboard»
   ```

3. **إعداد خدمة ASR**
   - افتح إعدادات BiBi Keyboard
   - اختر مزوّد ASR (الموصى به: Volcengine)
   - أدخل مفتاح API

4. **ابدأ الاستخدام**
   - بدّل إلى BiBi Keyboard في أي حقل إدخال
   - اضغط مطوّلًا على زر الميكروفون لبدء الإدخال الصوتي

> 💡 **نصيحة**: يُنصح المستخدمون الجدد بإعداد Volcengine أولًا للحصول على 20 ساعة مجانًا!

### 🎨 التقنيات المستخدمة

<div dir="ltr">

```
Kotlin 2.3.21
Android SDK (Compile SDK 37, Target SDK 35, Min SDK 26)
Jetpack Compose + Material Design 3 / Miuix
Coroutines (معالجة غير متزامنة)
OkHttp 5.3.2 (طلبات الشبكة)
SharedPreferences (تخزين البيانات)
sherpa-onnx (نماذج ASR المحلية)
```

</div>

## 📄 الترخيص

هذا المشروع مرخّص بموجب **ترخيص Apache 2.0**، راجع ملف [LICENSE](LICENSE) للتفاصيل.

```
Apache 2.0 License - استخدام وتعديل وتوزيع بحرية مع الحفاظ على إشعار حقوق النشر
```

## Star History

<a href="https://www.star-history.com/?type=date&legend=top-left&repos=BryceWG%2FBiBi-Keyboard">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&theme=dark&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
 </picture>
</a>

## ☕ الدعم والتقدير

إذا كان هذا المشروع مفيدًا لك، فشاركنا نجمة ⭐️ ولا تتردد في دعوتي إلى فنجان قهوة أو شراء إصدار Pro ☕️

<div align="center">
<img src="images/wechat.jpg" alt="رمز QR للدعم عبر WeChat" width="300"/>
<br/>
<sub>امسح الرمز ضوئيًا باستخدام WeChat للدعم</sub>
</div>

---

## 🙏 شكر وتقدير

نشكر المشاريع مفتوحة المصدر التالية على دعمها التقني:

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) - يوفّر الأساس التقني لنماذج ASR المحلية، مما يجعل التعرّف الصوتي دون اتصال ممكنًا
- [TEN-VAD](https://github.com/TEN-framework/ten-vad) - يوفّر دعم نموذج VAD الحالي
- [SyncClipboard](https://github.com/Jeric-X/SyncClipboard) - يوفّر خدمة خلفية لمزامنة الحافظة (لا تعمل محليًا وتحتاج إلى خادم)
- [Phosphor](https://github.com/phosphor-icons/homepage) - يوفّر جميع الأيقونات تقريبًا في التطبيق
- [miuix](https://github.com/compose-miuix-ui/miuix) - يوفّر مكوّنات واجهة Compose وأيقونات ومكوّنات إعدادات بنمط Miuix
- [WaveLineView](https://github.com/Jay-Goo/WaveLineView) - يوفّر تنفيذ أنيميشن موجة التسجيل، مما يجعل المرئية الصوتية أكثر سلاسة وجمالًا
- [foxlet-translate](https://github.com/yinvoke/foxlet-translate) - يوفّر الدعم التقني للترجمة دون اتصال، مما يجعل الترجمة دون اتصال ممكنة
- شكر خاص لمؤلف حزمة أيقونات «Completion Project» NURKE (南㲺) على تصميم أيقونة التطبيق الجديدة

<div align="center">

**Made with ❤️ by BryceWG**

</div>

</div>
