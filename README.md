# Aether Forge

[العربية](#العربية) · [English](#english)

---

<div dir="rtl" align="right">

## العربية

مشغّل ومجموعة أدوات ومدير تطبيقات لنظارات Meta Quest، متوفر باللغتين العربية والإنجليزية.

**التنزيل:** حمّل أحدث إصدار من [صفحة الإصدارات](../../releases/latest).

### المميزات

**المشغّل**
- تنظيم تطبيقاتك تلقائيًا ضمن ألعاب وتطبيقات وأدوات، مع إمكانية إنشاء تبويبات مخصصة.
- إعادة ترتيب التطبيقات بالسحب والإفلات، وإنشاء المجلدات، وإعادة تسمية التطبيقات أو إخفائها.
- العودة بسرعة إلى آخر لعبة لعبتها، مع إمكانية الاطلاع على وقت اللعب.
- دعم عدة لاعبين، مع ملفات حفظ وترتيب مستقل للمشغّل لكل شخص يستخدم النظارة.

**إدارة ملفات الحفظ**
- ثلاث خانات لحفظ التقدم في كل لعبة، مع إمكانية التبديل بينها بلمسة واحدة.
- إنشاء نسخ احتياطية تلقائية قبل تحديث اللعبة أو إزالتها.
- استيراد ملفات الحفظ من مصادر خارجية وتصديرها إلى مجلد يمكنك مشاركته أو نسخه.
- **الرف:** إزالة اللعبة لتوفير مساحة تخزين مع الاحتفاظ بملف الحفظ، وإمكانية استعادتها لاحقًا.

**الأدوات**
- مدير ملفات يتيح الوصول إلى جميع ملفات النظارة.
- الإرسال عبر Wi-Fi: نقل الملفات والنصوص من متصفح الهاتف أو الكمبيوتر دون الحاجة إلى كابل، باستخدام رمز QR.
- عرض مساحة التخزين من خلال شريط واحد ملوّن، مع إمكانية إزالة عدة تطبيقات دفعة واحدة.
- إنشاء نسخ احتياطية للتطبيقات، وتنظيف الملفات المتبقية، وتشغيل ADB اللاسلكي للاتصال من الكمبيوتر.

**الوضع المتقدم** (اختياري، ويتطلب إعدادًا لمرة واحدة)
- تنفيذ أوامر ADB مباشرة من داخل النظارة، مع توفير مجموعة من الأوامر الجاهزة للاستخدام.
- التحكم في إعدادات الأداء ومعدل تحديث الشاشة، مع إمكانية تخصيص ملفات أداء لكل لعبة.
- تثبيت التطبيقات دون الحاجة إلى تأكيد كل عملية تثبيت.
- حماية إضافية تمنع النظارة من الدخول في وضع السكون أثناء عمليات النقل والتنزيل الطويلة.

**التنزيلات**
- أداة لتنزيل الملفات وتثبيتها من خادمك الخاص، مع قائمة انتظار وإمكانية الإيقاف المؤقت والاستئناف، بالإضافة إلى تقدير الوقت المتبقي.

**الأخبار**
- عرض الإعلانات والتنبيهات باللغتين العربية والإنجليزية، مع رسائل مثبّتة وأخرى مهمة.

### التثبيت

بغض النظر عن طريقة التثبيت التي تختارها، يجب أولًا تفعيل **وضع المطوّر** في النظارة (تطبيق Meta Horizon على الهاتف ← الأجهزة ← إعدادات النظارة ← وضع المطوّر). لن تتمكن النظارة من تثبيت التطبيقات من خارج المتجر دون تفعيل هذا الوضع.

#### الطريقة الأولى: التثبيت من النظارة مباشرة (دون الحاجة إلى كمبيوتر)

1. افتح **المتصفح** (Browser) في النظارة وانتقل إلى صفحة هذا المستودع.
2. افتح قسم **الإصدارات** (Releases)، ثم اختر أحدث إصدار واضغط على ملف `AetherForge-….apk` لتنزيله.
3. افتح تطبيق **الملفات** (Files) في النظارة ← **التنزيلات** (Downloads).
4. اضغط على ملف APK، ثم اختر **Install**. إذا طلبت منك النظارة السماح بتثبيت التطبيقات من هذا المصدر، فاختر **Allow**.
5. ستجد تطبيق Aether Forge في مكتبة التطبيقات ضمن قسم **مصادر غير معروفة** (Unknown Sources).

هذه الخطوات كافية لاستخدام التطبيق، لكن الوضع المتقدم سيظل معطّلًا لأنه يتطلب استخدام الكمبيوتر مرة واحدة (الطريقة الثانية أو الثالثة).

#### لماذا يُنصح باستخدام أداة الإعداد على الكمبيوتر؟

التثبيت مباشرة من النظارة لا يمنح التطبيق صلاحيات ADB اللازمة. أما أداة الإعداد، فتمنح التطبيق هذه الصلاحيات مرة واحدة، مما يتيح تفعيل الوضع المتقدم والاستفادة من المميزات التالية:
- **التثبيت دون نافذة تأكيد:** تثبيت الألعاب التي يكتمل تنزيلها تلقائيًا، دون الحاجة إلى الضغط على زر التثبيت لكل لعبة على حدة.
- **إدارة ملفات حفظ الألعاب:** تتطلب خانات الحفظ والنسخ الاحتياطية التلقائية إمكانية الوصول إلى ملفات الألعاب.
- **الأداء:** التحكم في إعدادات الأداء ومعدل تحديث الشاشة، وإنشاء ملفات أداء مخصصة لكل لعبة.
- **منع وضع السكون:** إبقاء النظارة نشطة أثناء عمليات التنزيل الطويلة.
- **إعادة التفعيل تلقائيًا بعد إعادة التشغيل:** يعيد التطبيق تفعيل الوضع المتقدم تلقائيًا، لذلك لن تحتاج إلى استخدام الكمبيوتر مرة أخرى.

إذا سبق لك تثبيت التطبيق مباشرة من النظارة، فلا يزال بإمكانك تشغيل أداة الإعداد لاحقًا. ستقوم الأداة بتحديث التطبيق دون الحاجة إلى إزالته، مع الاحتفاظ بجميع إعداداتك.

#### الطريقة الثانية: التثبيت التلقائي باستخدام أداة الإعداد (موصى بها)

1. من [أحدث إصدار](../../releases/latest)، حمّل ملف `AetherForge-X.Y-with-setup.zip` وفك ضغطه على الكمبيوتر.
2. صِل النظارة بالكمبيوتر باستخدام كابل USB يدعم نقل البيانات.
3. شغّل أداة الإعداد المناسبة لنظام التشغيل لديك:
   - **Windows:** انقر نقرًا مزدوجًا على `Setup-Windows.bat`.
   - **Mac:** انقر بزر الفأرة الأيمن على `Setup-Mac.command` واختر Open.
   - **Linux:** نفّذ الأمر `bash Setup-Mac-Linux.sh` في الطرفية.
4. اتبع التعليمات التي تظهر أمامك. ستقوم الأداة بتثبيت التطبيق ومنحه الصلاحيات المطلوبة وفتح منفذ التصحيح، ثم إرشادك إلى الخطوات التي يجب تنفيذها داخل النظارة.

يمكن استخدام أداة الإعداد مع ملف APK أو بدونه. وفي نظام Windows، يمكنك أيضًا سحب ملف APK وإفلاته فوق `Setup-Windows.bat`.
ستقوم الأداة بتثبيت التطبيق إذا لم يكن موجودًا، أو تحديثه فقط إذا كان ملف APK أحدث من الإصدار المثبّت، وستفعّل الوضع المتقدم في جميع الأحوال. وإذا لم تكن النظارة متصلة بالكمبيوتر بعد، فستنتظر الأداة حتى تقوم بتوصيلها، ثم تتابع العملية تلقائيًا.

لا تقوم أداة الإعداد بتنزيل أدوات ADB إلا عند عدم توفرها على الكمبيوتر، وتستخدم لهذا الغرض الأدوات الرسمية من Google فقط (من dl.google.com).

#### الطريقة الثالثة: التثبيت اليدوي باستخدام أوامر ADB

إذا كانت أدوات ADB مثبتة لديك بالفعل، فصِل النظارة بالكمبيوتر ونفّذ الأوامر التالية واحدًا تلو الآخر من المجلد الذي يحتوي على ملف APK (استبدل `X.Y` برقم إصدار التطبيق الذي قمت بتنزيله):

```
adb install -r AetherForge-X.Y.apk
adb shell pm grant com.aetherforge.app android.permission.WRITE_SECURE_SETTINGS
adb tcpip 5555
```

بعد ذلك، ومن داخل النظارة: افتح Aether Forge ← اضغط على زر **المفتاح** (🔧) الموجود في الأعلى ← حدّد خيار «Always allow» ثم اضغط على **Allow**. يجب أن تظهر لك حالة الاتصال «متصل».

### التحديث

يتحقق التطبيق تلقائيًا من توفر إصدارات جديدة، ويعرض عليك تثبيتها عند توفرها. ستظل جميع إعداداتك وملفات حفظ ألعابك محفوظة بعد التحديث.

### ملاحظات

- بعد إعادة تشغيل النظارة، وافق على طلب السماح بالتصحيح اللاسلكي (Wireless debugging) عند ظهوره، وسيعود الوضع المتقدم للعمل تلقائيًا.
- يمكنك التحقق من سلامة كل ملف باستخدام `SHA256SUMS.txt`.
- هذا التطبيق غير تابع لشركة Meta ولا يحظى برعايتها.
- يُقدَّم التطبيق كما هو، دون أي ضمانات.
- الشيفرة المصدرية متاحة بموجب ترخيص GPL-3.0 (راجع ملف `LICENSE`)، ويمكنك الاطلاع على تعليمات البناء في `BUILDING.md`.

</div>

---

## English

A launcher, toolbox and app manager for Meta Quest, in Arabic and English.

**Download:** get the latest version from the [Releases page](../../releases/latest).

### What it does

**Launcher**
- Your apps sorted into Games, Apps and Tools automatically, plus your own tabs.
- Arrange tiles by dragging, make folders, rename and hide apps.
- Jump back in to what you played last, and see your play time.
- Players: separate saves and launcher layouts for each person sharing the headset.

**Save manager**
- Three save slots per game, switch between them in a tap.
- Automatic backups before a game is updated or removed.
- Import external saves, and export saves to a folder you can send or copy.
- The Shelf: remove a game to free space, keep its save, bring it back later.

**Tools**
- File manager for the whole headset.
- Wi-Fi drop: send files and text from a phone or PC browser, no cable. Scan the QR code to connect.
- Storage view with one colour-coded bar, and removal of several apps at once.
- App backup, leftover clean-up, and wireless ADB for a PC.

**Advanced mode** (optional, one-time setup)
- Run ADB commands from inside the headset, with common commands ready to pick.
- Performance and refresh-rate settings, per-game profiles.
- Installs with no confirmation window, and extra keep-awake protection during long transfers.

**Downloads**
- A downloader and installer for your own server, with a queue, pause and resume, and a time-left estimate.

**News**
- Announcements in Arabic or English, with pinned and important messages.

### Install

Whichever way you choose, first turn on **developer mode** for the headset (Meta Horizon phone app → Devices → Headset settings → Developer mode). The headset does not accept apps from outside the Store without it.

#### Option 1: on the headset only (no computer)

1. Open the **Browser** in the headset and go to this repository's page.
2. Open **Releases**, then the latest release, and tap the `AetherForge-….apk` file to download it.
3. Open the headset's **Files** app → **Downloads**.
4. Tap the APK, then **Install**. If the headset asks whether to allow installs from this source, allow it.
5. Aether Forge is now in your app library under **Unknown Sources**.

That is enough to use the app. Advanced mode stays off, though, because it needs a computer once (option 2 or 3).

#### Why use the setup helper instead?

Installing from the headset alone cannot give the app ADB access. The setup helper does that once, which turns on advanced mode:
- **Installs with no confirmation window:** finished downloads install by themselves instead of you pressing Install for each one.
- **Game saves:** save slots and automatic backups need access to the games' files.
- **Performance:** performance and refresh-rate settings, per-game profiles.
- **Keep-awake protection** during long downloads.
- **Comes back by itself after a restart:** the app switches advanced mode back on, so you never need the computer again.

If you installed from the headset first, you can still run the setup helper later: it updates the app in place and keeps your settings.

#### Option 2: automatic, with the setup helper (recommended)

1. From the [latest release](../../releases/latest), download `AetherForge-X.Y-with-setup.zip` and unzip it on your computer.
2. Plug the headset into the computer with a USB cable that carries data.
3. Run the setup helper for your computer:
   - **Windows:** double-click `Setup-Windows.bat`.
   - **Mac:** right-click `Setup-Mac.command` and choose Open.
   - **Linux:** run `bash Setup-Mac-Linux.sh` in a terminal.
4. Follow what it says. It installs the app, grants its permission, opens the debugging port, and tells you what to press inside the headset.

The helper works with or without the APK. On Windows you can also drag the APK onto `Setup-Windows.bat`. It installs the app if it is missing, updates it only when the APK is newer, and turns on advanced mode either way. If the headset is not plugged in yet, it waits and carries on by itself.

The helper only downloads Google's official ADB tools (from dl.google.com) when the computer does not have them.

#### Option 3: manually, with ADB

If you already have ADB, plug in the headset and run these one at a time, from the folder that holds the APK (replace `X.Y` with the version you downloaded):

```
adb install -r AetherForge-X.Y.apk
adb shell pm grant com.aetherforge.app android.permission.WRITE_SECURE_SETTINGS
adb tcpip 5555
```

Then, inside the headset: open Aether Forge → the **wrench** button (🔧) at the top → tick "Always allow", then press **Allow**. It should say Connected.

### Updating

The app checks for new versions by itself and offers to install them. Your settings and saves are kept.

### Notes

- After a headset restart, allow wireless debugging once when asked, and advanced mode comes back by itself.
- You can check every file against `SHA256SUMS.txt`.
- Not affiliated with Meta.
- Provided as is, with no warranty.
- The source code is here under the GPL-3.0 license (see `LICENSE`). How to build it: `BUILDING.md`.
