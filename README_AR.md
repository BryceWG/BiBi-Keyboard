<div align="center">

<a id="top"></a>

<img src="images/new-design/icon_rounded.svg" width="112" height="112" alt="BiBi Keyboard Logo">

# BiBi Keyboard

**لوحة مفاتيح صوتية ذكية مدعومة بالذكاء الاصطناعي لنظام Android**
<br/>
<sub>تعرّف سحابي متعدد المحركات · نماذج محلية دون اتصال · تحسين وتحرير بالذكاء الاصطناعي · كرة عائمة عبر لوحات المفاتيح</sub>

<p>
  <a href="https://bibi.brycewg.com"><strong>🌐 الموقع الرسمي</strong></a> ·
  <a href="https://bibi.brycewg.com/docs/en/"><strong>📖 التوثيق</strong></a> ·
  <a href="https://github.com/BryceWG/BiBi-Keyboard/releases"><strong>📦 الإصدارات</strong></a> ·
  <a href="https://play.google.com/store/apps/details?id=com.brycewg.asrkb.pro"><strong>▶️ Google Play (Pro)</strong></a> ·
  <a href="https://t.me/+UGFobXqi2bYzMDFl"><strong>💬 Telegram</strong></a>
</p>

<p>
  <a href="README.md">简体中文</a> | <a href="README_EN.md">English</a> | <a href="README_JA.md">日本語</a> | <a href="README_KO.md">한국어</a> | العربية | <a href="README_RU.md">Русский</a>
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
  <a href="#-معاينة-الواجهة">معاينة الواجهة</a> ·
  <a href="#-القدرات-الأساسية">القدرات الأساسية</a> ·
  <a href="#-المحركات-والتكامل">المحركات والتكامل</a> ·
  <a href="#-البدء-السريع">البدء السريع</a> ·
  <a href="#-إصدار-oss-مقابل-pro">OSS مقابل Pro</a> ·
  <a href="#-البنية-التقنية">البنية التقنية</a>
</p>

</div>

---

<div dir="rtl">

## 📱 معاينة الواجهة

<div align="center">
<img src="images/readme-showcase-en.png" width="100%" alt="شاشات الترحيب ولوحة المفاتيح الصوتية والإعدادات الذكية في BiBi Keyboard">
<br/><br/>
<sub>
  <b>جاهز للاستخدام</b> (إعداد الأذونات خطوة بخطوة) &nbsp;·&nbsp;
  <b>تحدّث فقط</b> (اضغط مطوّلًا على الميكروفون وتحدّث) &nbsp;·&nbsp;
  <b>تعزيز ذكي</b> (التعرّف والتحسين والسجل)
</sub>
</div>

## ✨ القدرات الأساسية

<table>
<tr>
<td width="50%" valign="top">

### 🎙️ التعرّف على الصوت متعدد المحركات

- **مشغّلات تسجيل مرنة**: تدعم عدة طرق للتسجيل مع إيقاف تلقائي ذكي عند الصمت عبر **VAD** وبث نصي فوري.
- **مسار مزدوج (سحابي + محلي)**: يدمج **أكثر من 14 خدمة ASR سحابية** و**أكثر من 7 نماذج محلية دون اتصال** للموازنة بين الدقة والسرعة والخصوصية.
- **محرك أساسي واحتياطي**: انتقال تلقائي إلى محرك احتياطي أو نموذج محلي مقيم عند ضعف الشبكة.
- **تخزين الصوت وإعادة التشغيل**: حفظ الصوت محليًا في السجل لإعادة التعرّف أو إعادة التحسين بالذكاء الاصطناعي في أي وقت.

</td>
<td width="50%" valign="top">

### 🤖 المعالجة بالذكاء الاصطناعي والترجمة

- **تحسين النص عبر LLM**: تصحيح الأخطاء واستعادة علامات الترقيم وتنقيح الأسلوب مع دعم قوالب الأوامر المخصصة.
- **تحرير صوتي بالذكاء الاصطناعي**: تتيح الكرة العائمة ولوحة التحرير المخصصة إعادة صياغة النص أو تعديله أو تنظيمه بالأوامر الصوتية.
- **ترجمة نتائج التعرّف**: ترجمة النص الناتج إلى اللغة المستهدفة قبل إدراجه عبر **Foxlet دون اتصال** أو خدمات الترجمة السحابية.
- **ملاءمة لتطبيقات الدردشة**: إرسال تلقائي بزر Enter بعد التعرّف وتنظيف ذكي لعلامات الترقيم في نهاية الجملة.

</td>
</tr>
<tr>
<td width="50%" valign="top">

### 🫧 الكرة العائمة والتكامل الخارجي

- **كرة عائمة عبر لوحات المفاتيح**: إدخال صوتي فوق أي لوحة مفاتيح مع إدراج تلقائي، ومتوافقة مع مختلف التطبيقات الخاصة.
- **[وحدة IME Bridge](https://bibi.brycewg.com/docs/en/advanced/ime-bridge)**: إضافة عبر LSPosed / LSPatch للتسجيل المباشر وإدخال النص ومزامنة الحافظة داخل أي لوحة مفاتيح خارجية.
- **الربط مع لوحات مفاتيح خارجية**: دعم إصدارات **[Fcitx5-Android (小企鹅)](https://github.com/BryceWG/fcitx5-android-bibi-keyboard)** و**[Trime (同文)](https://github.com/BryceWG/trime-bibi-keyboard)** و**[CyIME](https://github.com/BryceWG/CyIME-BiBi-Keyboard)** المعدّلة، بالإضافة إلى واجهات `SpeechRecognizer` / AIDL القياسية ([أداة اختبار SpeechRecognizer](https://github.com/BryceWG/SpeechRecognizer-Tester)).

</td>
<td width="50%" valign="top">

### 🎨 واجهة حديثة وتخصيص عميق

- **تصميم Material 3 وMiuix**: مبني بـ Jetpack Compose مع دعم ألوان Monet الديناميكية وأسلوب Miuix.
- **تخطيط مرن وحافظة**: محرر مرئي لمجموعة المفاتيح، وسجل حافظة داخل التطبيق، ومزامنة ثنائية الاتجاه مع **SyncClipboard**.
- **متعدد اللغات وسهل النقل**: واجهة بالعربية والإنجليزية والصينية المبسطة والتقليدية واليابانية، مع تصدير واستيراد الإعدادات بنقرة واحدة.

</td>
</tr>
</table>

## 🧩 المحركات والتكامل

يوحّد BiBi Keyboard واجهات السحابة ونماذج الاستدلال المحلية ومسارات المعالجة اللاحقة في تطبيق واحد:

- **بداية مجانية بلا إعداد**: خدمة **SiliconFlow المجانية المدمجة (ASR / LLM)** تعمل فورًا دون الحاجة إلى مفتاح API خاص.
- **مصفوفة واسعة للسحابة والأوفلاين**: تغطي محركات البث منخفضة الكمون والنسخ متعدد اللغات عبر LLM والاستدلال المحلي الكامل دون اتصال.

<details>
<summary><strong>عرض القائمة الكاملة لمحركات ASR والنماذج المحلية والتكاملات (14 سحابيًا + 7 محليًا)</strong></summary>

| الفئة | المزوّدون / المحركات المدعومة | البث الفوري | الأنسب لـ |
| --- | --- | :---: | --- |
| **ASR سحابي (الصين)** | SiliconFlow (مجاني مدمج) / Volcengine / Alibaba Qianwen / Tencent Cloud / Zhipu GLM / StepAudio / Xiaomi MiMo / DeepSeek | جزئي | الإملاء السريع والبث الفوري منخفض الكمون |
| **ASR سحابي (عالمي / متوافق)** | OpenAI (ونقاط متوافقة) / OpenRouter / ElevenLabs / Gemini / Soniox / Cohere | جزئي | الإدخال متعدد اللغات والتوجيه العالمي وبث Realtime |
| **نماذج محلية دون اتصال** | SenseVoice / FunASR Nano / Qwen3-ASR / Parakeet / GigaAM / FireRedASR V2 / X-ASR | جزئي | العمل دون إنترنت والخصوصية الكاملة |
| **كشف النشاط الصوتي (VAD)** | VAD | — | الإيقاف التلقائي عند الصمت وتقليل عمليات الرفع غير الضرورية |
| **خدمات الترجمة** | Foxlet (دون اتصال) / Microsoft / Tencent / Volcengine / Bilibili / Google | — | الإدخال متعدد اللغات مع ترجمة تلقائية بعد التعرّف |
| **مزامنة الحافظة** | SyncClipboard (يتطلب خادمًا ذاتيًا أو متوافقًا) | — | رفع وسحب الحافظة عبر الأجهزة وسجل داخل التطبيق |

> للحصول على خطوات الإعداد الكاملة، راجع [دليل إعداد مزوّدي ASR](https://bibi.brycewg.com/docs/en/getting-started/asr-providers.html).

</details>

## 🚀 البدء السريع

### 1. التنزيل والتثبيت

- **إصدار OSS**: نزّل ملف APK المطابق لمعمارية جهازك من [GitHub Releases](https://github.com/BryceWG/BiBi-Keyboard/releases): `arm64-v8a` للأجهزة الحديثة، و`armeabi-v7a` للأجهزة القديمة 32-بت (التعرّف دون اتصال غير مدعوم في إصدارات 32-بت).
- **إصدار Pro**: ابحث عن **"BiBi Keyboard Pro"** على [Google Play](https://play.google.com/store/apps/details?id=com.brycewg.asrkb.pro) للشراء والتثبيت.

### 2. تفعيل لوحة المفاتيح

افتح `الإعدادات ← النظام ← اللغة والإدخال ← لوحة المفاتيح الافتراضية ← إدارة لوحات المفاتيح`، ثم فعّل **BiBi Keyboard** وبدّل إليها.

### 3. اختيار خدمة التعرّف المناسبة

تقدّم شاشة الإعداد الأولى ثلاثة مسارات جاهزة:

| المسار | المحرك الموصى به | المزايا |
| --- | --- | --- |
| ⭐ **ابدأ فورًا بلا إعداد** | **SiliconFlow (مجاني مدمج)** | يعمل مباشرة دون تسجيل حساب أو إدخال مفتاح API |
| ⚡ **بث فوري منخفض الكمون** | **Volcengine / Qianwen / Soniox** | يظهر النص لحظة بلحظة أثناء التحدث |
| 🔒 **دون اتصال وخصوصية تامة** | **SenseVoice / FunASR Nano / X-ASR** | يعمل محليًا على الجهاز دون رفع أي صوت |

### 4. منح الأذونات

اتبع دليل **الإعداد بنقرة واحدة** في الصفحة الرئيسية لمنح الأذونات المطلوبة:

<details>
<summary><strong>عرض متطلبات النظام وتفاصيل الأذونات</strong></summary>

- **المتطلبات**: Android 8.0 (API 26) أو أحدث؛ مساحة ~20 ميجابايت للتثبيت الأساسي مع 100 ميجابايت – 1 جيجابايت إضافية عند تنزيل النماذج المحلية.

| الإذن / المكوّن | الغرض | الحالة |
| --- | --- | :---: |
| الميكروفون (`RECORD_AUDIO`) | تسجيل الصوت للتعرّف على الكلام | مطلوب |
| الظهور فوق التطبيقات (`SYSTEM_ALERT_WINDOW`) | عرض الكرة العائمة فوق لوحات المفاتيح الأخرى | مطلوب للكرة العائمة |
| خدمة إمكانية الوصول (`Accessibility`) | إدراج نتائج الكرة العائمة تلقائيًا في حقول الإدخال | اختياري للكرة العائمة (يمكن استخدام IME Bridge بدلًا منه) |
| استثناء تحسين البطارية | الحفاظ على استقرار الكرة العائمة والخدمات الخلفية | موصى به |
| LSPosed / LSPatch (اختياري) | تحميل وحدة IME Bridge لتكامل أعمق مع لوحات المفاتيح الخارجية | اختياري |

</details>

## 💎 إصدار OSS مقابل Pro

**BiBi Keyboard OSS** مفتوح المصدر بالكامل بموجب ترخيص Apache 2.0 ويتضمن جميع القدرات الأساسية مثل التعرّف الصوتي والنماذج المحلية والتحسين بالذكاء الاصطناعي والكرة العائمة والترجمة.
**BiBi Keyboard Pro** (شراء لمرة واحدة على Google Play بسعر **$5.49 / ¥36**، المعرّف `com.brycewg.asrkb.pro`، ويمكن تثبيته بجانب إصدار OSS) يضيف تحسينات إنتاجية للمستخدمين المكثفين، وستُتاح بعض ميزات Pro تدريجيًا لإصدار OSS ([اقرأ توضيح خطة الإتاحة](https://github.com/BryceWG/BiBi-Keyboard/issues/132#issuecomment-6263138716)).

| الميزة | OSS | Pro |
| --- | :---: | :---: |
| التعرّف الصوتي، أكثر من 20 نموذجًا سحابيًا ومحليًا، التحسين والترجمة | ✅ | ✅ |
| الكرة العائمة، IME Bridge، والتكامل عبر AIDL / Fcitx5 / Trime | ✅ | ✅ |
| وضع التحدث المستمر (الكلام المتواصل) | — | ✅ |
| إدارة الكلمات المفتاحية واستبدال الكلمات المتقاربة صوتيًا والتعلّم التلقائي | — | ✅ |
| أوامر Prompt مخصصة للتطبيقات وأوامر المساعد الصوتي وإدراك سياق الإدخال | — | ✅ |
| التحويل إلى الصينية التقليدية ومعالجة التعبيرات النمطية المرتبة | — | ✅ |
| تحريك المؤشر بكل الاتجاهات وألوان AMOLED / المفاتيح والنسخ التلقائي عبر WebDAV | — | ✅ |

📖 اعرف المزيد في [ميزات Pro](https://bibi.brycewg.com/docs/en/pro/features.html) و[مقارنة OSS مقابل Pro](https://bibi.brycewg.com/docs/en/pro/comparison.html).

## 🛠️ البنية التقنية

| الطبقة | التقنيات المستخدمة |
| --- | --- |
| **اللغة والتزامن** | Kotlin 2.4 · Kotlin Coroutines · kotlinx.serialization |
| **منصة Android** | Compile SDK 37 · Target SDK 36 · Min SDK 26 (Android 8.0+) |
| **الواجهة والسمات** | Jetpack Compose · Material Design 3 (Monet) · Miuix |
| **الشبكة والمزامنة** | OkHttp 5.5 · SyncClipboard · WebDAV |
| **الاستدلال على الجهاز** | sherpa-onnx · TEN-VAD · Foxlet Translate |

## 📈 Star History

<a href="https://www.star-history.com/?type=date&legend=top-left&repos=BryceWG%2FBiBi-Keyboard">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&theme=dark&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
    <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
  </picture>
</a>

## ☕ الدعم والشكر والتقدير

إذا ساعدك BiBi Keyboard في عملك اليومي، يمكنك دعم المشروع عبر نجمة **Star ⭐️** أو الانضمام إلى [مجموعة Telegram](https://t.me/+UGFobXqi2bYzMDFl) أو شراء إصدار Pro أو تقديم الدعم عبر WeChat:

<details>
<summary><strong>رمز QR للدعم عبر WeChat</strong></summary>

<div align="center">
<br/>
<img src="images/wechat.jpg" alt="رمز QR للدعم عبر WeChat" width="240"/>
<br/>
<sub>امسح الرمز ضوئيًا باستخدام WeChat للدعم</sub>
</div>

</details>

شكر خاص للمشاريع مفتوحة المصدر والمساهمين التاليين:

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) — تشغيل نماذج ASR المحلية للتعرّف الصوتي دون اتصال
- [TEN-VAD](https://github.com/TEN-framework/ten-vad) — توفير كشف دقيق للنشاط الصوتي (VAD)
- [SyncClipboard](https://github.com/Jeric-X/SyncClipboard) — بروتوكول مزامنة الحافظة (يتطلب خادمًا)
- [Phosphor](https://github.com/phosphor-icons/homepage) — توفير معظم الأيقونات المستخدمة في التطبيق
- [miuix](https://github.com/compose-miuix-ui/miuix) — توفير مكوّنات واجهة Compose وإعدادات بنمط Miuix
- [WaveLineView](https://github.com/Jay-Goo/WaveLineView) — إلهام تنفيذ أنيميشن الموجات الصوتية السلسة
- [foxlet-translate](https://github.com/yinvoke/foxlet-translate) — توفير محرك الترجمة المحلية دون اتصال
- شكر خاص لمؤلف حزمة أيقونات *Completion Project* **NURKE (南㲺)** على تصميم أيقونة التطبيق الجديدة

## 📄 الترخيص

هذا المشروع مفتوح المصدر بموجب **[ترخيص Apache 2.0](LICENSE)** — حرية الاستخدام والتعديل والتوزيع مع الإبقاء على إشعارات حقوق النشر والترخيص.

<div align="center">

<sub>Made with ❤️ by BryceWG · <a href="#top">العودة للأعلى ↑</a></sub>

</div>

</div>
