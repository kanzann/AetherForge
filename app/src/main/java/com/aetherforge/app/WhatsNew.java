package com.aetherforge.app;

/**
 * The "What's new" list shown on the first open after an update, written into the app for
 * each version so it works offline. For a version with no text here, the release notes
 * saved while the update downloaded are shown instead.
 *
 * Format: one line per item starting with "• "; an empty string means nothing to show.
 */
final class WhatsNew {
    private WhatsNew() { }

    static String forVersion(String version, boolean arabic) {
        if ("1.3.3".equals(version)) return arabic ? AR_1_3_3 + AR_1_3_2 : EN_1_3_3 + EN_1_3_2;
        if ("1.3.2".equals(version)) return arabic ? AR_1_3_2 + AR_1_3 : EN_1_3_2 + EN_1_3;
        if ("1.3".equals(version)) return arabic ? AR_1_3 : EN_1_3;
        if ("1.2".equals(version)) return arabic ? AR_1_2 : EN_1_2;
        return "";
    }

    private static final String EN_1_3_3 =
            "• Servers imported from a file now use only their own key and password.\n"
            + "• Advanced mode: clearer setup steps, starting with the easy setup helper.\n"
            + "• Advanced mode: the app now notices when it stops working, explains why, and helps you fix it.\n"
            + "• Advanced mode no longer gets forgotten by the headset after a week without use.\n"
            + "• Updates always use the newest download link.\n";

    private static final String AR_1_3_3 =
            "• الخوادم المستوردة من ملف تستخدم الآن مفتاحها وكلمة مرورها فقط.\n"
            + "• الوضع المتقدم: خطوات إعداد أوضح، تبدأ بأداة الإعداد السهلة.\n"
            + "• الوضع المتقدم: أصبح التطبيق يكتشف عندما يتوقف عن العمل، ويوضح السبب ويساعدك على إصلاحه.\n"
            + "• لم تعد النظارة تنسى الوضع المتقدم بعد أسبوع من عدم استخدامه.\n"
            + "• تستخدم التحديثات دائمًا أحدث رابط للتنزيل.\n";

    private static final String EN_1_3_2 =
            "• Fixed: games downloading or installing twice.\n"
            + "• Fixed: big games not getting all their data when the headset was nearly full.\n";

    private static final String AR_1_3_2 =
            "• إصلاح: تنزيل الألعاب أو تثبيتها مرتين.\n"
            + "• إصلاح: عدم اكتمال بيانات الألعاب الكبيرة عندما تكون مساحة النظارة شبه ممتلئة.\n";

    private static final String EN_1_3 =
            "• Fixes for some games that did not start after downloading.\n"
            + "• Settings, Permissions: see what the app is allowed to do.\n"
            + "• Files: Compress to .zip, and a better Extract here.\n"
            + "• Wi-Fi drop: download whole folders.\n"
            + "• Smaller fixes and improvements.";

    private static final String AR_1_3 =
            "• إصلاحات لبعض الألعاب التي لم تكن تعمل بعد تنزيلها.\n"
            + "• الإعدادات ← الأذونات: اعرف ما يُسمح للتطبيق بفعله.\n"
            + "• الملفات: ضغط إلى ‎.zip، واستخراج أفضل.\n"
            + "• الإرسال عبر الواي فاي: تنزيل مجلدات كاملة.\n"
            + "• إصلاحات وتحسينات أخرى.";

    private static final String EN_1_2 =
            "• Downloads install by themselves when \"Install without asking\" is on.\n"
            + "• A new update window with download progress. Aether Forge now opens again by itself after updating.\n"
            + "• This What's new screen after every update.\n"
            + "• News is now a button in the top bar, next to Launcher.\n"
            + "• Fixed: most games missing from Installed and the launcher.\n"
            + "• Fixed: the time-left estimate while preparing the library.";

    private static final String AR_1_2 =
            "• تُثبَّت التنزيلات تلقائيًا عند تفعيل «التثبيت دون سؤال».\n"
            + "• نافذة تحديث جديدة تعرض تقدّم التنزيل، ويُفتح Aether Forge من جديد تلقائيًا بعد التحديث.\n"
            + "• شاشة «ما الجديد» هذه بعد كل تحديث.\n"
            + "• أصبحت الأخبار زرًا في الشريط العلوي بجانب المشغّل.\n"
            + "• إصلاح: اختفاء معظم الألعاب من «مثبّت» ومن المشغّل.\n"
            + "• إصلاح: تقدير الوقت المتبقي أثناء تجهيز المكتبة.";
}
