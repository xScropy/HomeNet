package net.homenet

import net.homenet.core.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

/** Arabic and English strings, plus number and date formatting. Latin digits in both. */
class Text(val rtl: Boolean, val decimal: Boolean) {
    val locale: Locale = if (rtl) Locale.forLanguageTag("ar-EG-u-nu-latn") else Locale.UK
    operator fun get(k: String): String = S[k]?.let { if (rtl) it.first else it.second } ?: k
    fun f(k: String, vararg a: Any) = String.format(Locale.ROOT, get(k), *a)

    fun split(bytes: Long): Pair<String, String> {
        val k = if (decimal) 1000.0 else 1024.0
        var v = bytes.toDouble(); var i = 0
        while (v >= k && i < 4) { v /= k; i++ }
        if (i in 1..3 && v.roundToLong() >= k) { v /= k; i++ } // 1023.6 MB reads as 1 GB
        val digits = if (i == 0 || v >= 100) 0 else if (v >= 10) 1 else 2
        var s = String.format(Locale.ROOT, "%.${digits}f", v)
        if (digits > 0) s = s.trimEnd('0').trimEnd('.')
        return s to (if (rtl) UNITS_AR else UNITS_EN)[i]
    }
    fun size(bytes: Long) = split(bytes).let { "${it.first} ${it.second}" }

    fun name(s: Share) = s.name.ifEmpty { get(if (s.id.startsWith("wifi?")) "unknownWifi" else if (s.id.startsWith("sim?")) "unknownSim" else "unknown") }
    fun app(a: AppShare) = when (a.id) { "" -> get("restApps"); "android:system" -> get("appSystem"); "android:removed" -> get("appRemoved"); "android:tethering" -> get("appTether"); "win:system" -> get("appWinSystem"); else -> a.name }
    fun date(d: LocalDate, pattern: String = "d MMMM"): String = d.format(DateTimeFormatter.ofPattern(pattern, locale))
    fun range(r: DayRange, kind: PeriodKind, today: LocalDate = LocalDate.now()): String {
        if (kind == PeriodKind.DAY && r.start == today) return get("today")
        if (kind == PeriodKind.DAY && r.end == today) return get("yesterday")
        val last = r.end.minusDays(1); val year = if (last.year == today.year && r.start.year == today.year) "" else " ${last.year}"
        return if (r.days == 1) date(r.start, "EEEE d MMMM") + year else "${date(r.start)} – ${date(last)}$year"
    }
    fun point(d: LocalDateTime, s: Step): String = when (s) { Step.HOUR -> "%02d:00".format(Locale.ROOT, d.hour); Step.DAY -> date(d.toLocalDate(), "EEEE d MMMM"); Step.MONTH -> date(d.toLocalDate(), "MMMM yyyy") }
    fun ago(ms: Long): String {
        val min = (System.currentTimeMillis() - ms) / 60_000
        return if (min < 2) get("justNow") else if (min < 60) f("minAgo", min) else Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(if (min < 1200) "h:mm a" else if (rtl) "d MMM، h:mm a" else "d MMM, h:mm a", locale))
    }

    companion object {
        private val UNITS_EN = listOf("B", "KB", "MB", "GB", "TB"); private val UNITS_AR = listOf("بايت", "ك.ب", "م.ب", "ج.ب", "ت.ب")
        private val S = mapOf(
            "app" to ("HomeNet" to "HomeNet"), "channel" to ("استهلاك النهارده" to "Today's usage"),
            "day" to ("يوم" to "Day"), "week" to ("أسبوع" to "Week"), "month" to ("شهر" to "Month"), "custom" to ("فترة" to "Custom"),
            "today" to ("النهارده" to "Today"), "yesterday" to ("امبارح" to "Yesterday"), "thisWeek" to ("الأسبوع ده" to "This week"), "thisMonth" to ("الشهر ده" to "This month"),
            "household" to ("إجمالي البيت" to "Household total"), "thisDevice" to ("إجمالي الجهاز ده" to "This device"),
            "total" to ("الإجمالي" to "Total"), "download" to ("تنزيل" to "Download"), "upload" to ("رفع" to "Upload"),
            "networks" to ("الشبكات والشرايح" to "Networks and SIMs"), "devices" to ("الأجهزة" to "Devices"), "empty" to ("مفيش استهلاك متسجل في الفترة دي" to "No usage recorded in this period"),
            "unknownWifi" to ("واي فاي غير محدد" to "Unidentified Wi-Fi"), "unknownSim" to ("شريحة غير محددة" to "Unidentified SIM"), "unknown" to ("غير محدد" to "Unidentified"),
            "showing" to ("عرض: %s" to "Showing: %s"), "showAll" to ("عرض الكل" to "Show all"), "edit" to ("تعديل" to "Edit"), "back" to ("رجوع" to "Back"),
            "link" to ("ربط الأجهزة" to "Link devices"), "settings" to ("الإعدادات" to "Settings"), "refresh" to ("تحديث" to "Refresh"), "table" to ("جدول" to "Table"), "chart" to ("رسم" to "Chart"),
            "prev" to ("الفترة السابقة" to "Previous period"), "next" to ("الفترة التالية" to "Next period"), "updated" to ("آخر تحديث: %s" to "Updated %s"),
            "justNow" to ("دلوقتي" to "just now"), "minAgo" to ("من %d دقيقة" to "%d min ago"), "importing" to ("بنقرا سجل آخر 90 يوم من أندرويد…" to "Reading the last 90 days from Android…"),
            "hotspotSkipped" to ("%s عن طريق هوت سبوت، محسوبة مرة واحدة على الموبايل" to "%s went through a hotspot and is counted once, on the phone"),
            "readError" to ("تعذرت قراءة سجل أندرويد: %s" to "Could not read the Android record: %s"),
            "save" to ("حفظ" to "Save"), "cancel" to ("إلغاء" to "Cancel"), "name" to ("الاسم" to "Name"), "mergeInto" to ("تتضم على شبكة" to "Merge into"), "noMerge" to ("لا تتضم" to "Do not merge"),
            "hotspotOf" to ("هوت سبوت من" to "Hotspot of"), "noHotspot" to ("مش هوت سبوت" to "Not a hotspot"),
            "hotspotHelp" to ("لو الشبكة دي نت موبايل مربوط، اختاره علشان الاستهلاك يتحسب مرة واحدة في إجمالي البيت." to "If this network is a linked phone's connection, pick the phone so the household total counts it once."),
            "hideDevice" to ("إخفاء الجهاز من الإجمالي" to "Hide this device from the total"), "hiddenDevices" to ("أجهزة مخفية" to "Hidden devices"), "show" to ("إظهار" to "Show"),
            "language" to ("اللغة / Language" to "Language / اللغة"), "theme" to ("المظهر" to "Theme"), "system" to ("حسب النظام" to "System"), "light" to ("فاتح" to "Light"), "dark" to ("غامق" to "Dark"),
            "monthStart" to ("يوم بداية الشهر (تجديد الباقة)" to "Month starts on day (package renewal)"), "weekStart" to ("بداية الأسبوع" to "Week starts on"),
            "units" to ("حساب الجيجا" to "Gigabyte size"), "binary" to ("1024 ميجا (زي ويندوز)" to "1024 MB (like Windows)"), "decimal" to ("1000 ميجا (زي أندرويد)" to "1000 MB (like Android)"),
            "myName" to ("اسم الموبايل ده" to "This phone's name"), "permissions" to ("الصلاحيات والدقة" to "Permissions and accuracy"),
            "scan" to ("تصوير كود من جهاز تاني" to "Scan another device's code"), "scanPrompt" to ("وجّه الكاميرا على كود QR" to "Point the camera at the QR code"),
            "linkHelp" to ("لربط جهاز، افتح «ربط الأجهزة» عليه وصوّر الكود بتاعه من هنا، أو صوّر الكود ده من الموبايل التاني. لازم يكونوا على نفس الواي فاي." to "Open “Link devices” on the other device and scan its code here, or scan this code from another phone. Both must be on the same Wi-Fi."),
            "codeHelp" to ("أو اكتب الكود ده على الجهاز التاني:" to "Or type this code on the other device:"), "haveCode" to ("كود من جهاز تاني" to "Code from another device"), "join" to ("ربط" to "Link"),
            "badCode" to ("الكود مش صحيح. راجعه وجرب تاني." to "That code is not valid. Check it and try again."),
            "joinedNow" to ("اتربط، والاستهلاك اتزامن." to "Linked and synced."), "joined" to ("اتحفظ الكود. أول مزامنة هتحصل لما الأجهزة تلاقي بعضها على الشبكة." to "Code saved. The first sync runs when the devices find each other on the network."),
            "codePrivate" to ("أي حد معاه الكود يقدر يشوف استهلاك البيت وأسماء التطبيقات، فما تشاركهوش بره." to "Anyone with this code can see the household's usage and app names, so keep it private."),
            "linked" to ("الأجهزة المربوطة" to "Linked devices"), "noneLinked" to ("لسه مفيش أجهزة مربوطة" to "No linked devices yet"), "never" to ("لسه ما اتزامنش" to "Not synced yet"),
            "leave" to ("فك الربط" to "Unlink this phone"), "leaveConfirm" to ("هيتمسح استهلاك الأجهزة التانية من الموبايل ده، واستهلاكه هو هيفضل." to "This removes the other devices' usage from this phone and keeps its own."),
            "setupTitle" to ("كام خطوة وتبدأ" to "A few steps to start"), "allow" to ("سماح" to "Allow"), "granted" to ("تم" to "Done"), "optional" to ("اختياري" to "Optional"), "start" to ("ابدأ" to "Start"), "fix" to ("إكمال" to "Finish setup"),
            "pUsage" to ("سجل استهلاك البيانات" to "Data usage record"), "pUsageWhy" to ("من غيرها مفيش أرقام. اختار HomeNet من القايمة وفعّلها." to "Nothing can be shown without it. Pick HomeNet in the list and turn it on."),
            "pPhone" to ("معرفة الشريحة" to "SIM names"), "pPhoneWhy" to ("علشان يفرّق بين الشريحتين ويكتب اسم كل واحدة. مش بيقرا مكالمات ولا أرقام." to "To tell the SIMs apart and name them. No calls or numbers are read."),
            "pWifi" to ("معرفة اسم الواي فاي" to "Wi-Fi names"), "pWifiWhy" to ("أندرويد بيشترط صلاحية الموقع علشان يقول اسم الشبكة. التطبيق مش بيقرا مكانك." to "Android only reveals the network name to apps with location access. HomeNet never reads your position."),
            "pWifiAll" to ("اسم الواي فاي طول الوقت" to "Wi-Fi names all the time"), "pWifiAllWhy" to ("اختار «السماح طول الوقت» علشان يعرف الشبكة والتطبيق مقفول." to "Choose “Allow all the time” so it knows the network while closed."),
            "pLocationOff" to ("الموقع مقفول في الموبايل، فاسم الواي فاي مش هيبان لحد ما يتفتح." to "Location is off on this phone, so Wi-Fi names stay hidden until it is on."),
            "pNotify" to ("الإشعار الثابت" to "Ongoing notification"), "pNotifyWhy" to ("بيعرض استهلاك النهارده." to "Shows today's usage."),
            "pBattery" to ("استثناء من توفير البطارية" to "Unrestricted battery"), "pBatteryWhy" to ("علشان الموبايل ما يقفلش متابعة تغيير الشبكة في الخلفية." to "So the phone does not stop noticing network changes in the background."),
            "pShizuku" to ("Shizuku: تقسيم الـ90 يوم اللي فاتوا" to "Shizuku: split the past 90 days"),
            "sMISSING" to ("ثبّت تطبيق Shizuku وشغّله، وبعدها نقرا تقسيم كل شبكة وشريحة من سجل أندرويد نفسه." to "Install and start the Shizuku app, then the split per network and SIM comes from Android's own record."),
            "sSTOPPED" to ("Shizuku مثبت بس مش شغال. افتحه وشغّله (بيقف بعد كل إعادة تشغيل)." to "Shizuku is installed but not running. Open it and start it (it stops after a restart)."),
            "sNEEDS_PERMISSION" to ("اسمح للتطبيق يستخدم Shizuku." to "Allow HomeNet to use Shizuku."), "sREADY" to ("شغال: التقسيم جاي من سجل النظام مباشرة." to "On: the split comes straight from the system's record."), "openApp" to ("فتح" to "Open"),
            "addWidget" to ("إضافة ويدجيت للشاشة الرئيسية" to "Add a home screen widget"), "wSmall" to ("صغير: النهارده" to "Small: today"), "wMedium" to ("وسط: النهارده والأسبوع والشهر" to "Medium: today, week and month"), "wLarge" to ("كبير: مع الشبكات والأجهزة" to "Large: with networks and devices"),
            "wRefused" to ("الشاشة الرئيسية عندك مش بتسمح بالإضافة من هنا. اضغط مطولًا على الشاشة واختار الويدجيتس." to "Your launcher does not allow adding from here. Long-press the home screen and choose widgets."),
            "tabDevice" to ("جهازك" to "This device"), "tabHome" to ("البيت" to "Home"), "all" to ("الكل" to "All"), "wifi" to ("واي فاي" to "Wi-Fi"), "mobile" to ("داتا" to "Mobile data"),
            "allSims" to ("كل الشرايح" to "All SIMs"), "allWifi" to ("كل الشبكات" to "All networks"), "everything" to ("كل النت (مع الداتا)" to "Everything, with mobile"),
            "topApps" to ("أكتر التطبيقات استهلاكًا" to "Top apps"), "allApps" to ("عرض كل التطبيقات (%d)" to "Show all apps (%d)"), "lessApps" to ("عرض أقل" to "Show fewer"),
            "restApps" to ("غير محدد" to "Unidentified"), "appSystem" to ("نظام أندرويد" to "Android system"), "appRemoved" to ("تطبيقات اتمسحت" to "Removed apps"), "appTether" to ("هوت سبوت" to "Hotspot"), "appWinSystem" to ("نظام ويندوز" to "Windows system"),
            "homeWifi" to ("واي فاي البيت" to "Home Wi-Fi"), "changeHome" to ("تغيير" to "Change"), "noHome" to ("لسه مفيش واي فاي متسجل. وصّل الجهاز بواي فاي البيت أو اختاره من «تغيير»." to "No Wi-Fi recorded yet. Connect to your home Wi-Fi, or pick it with “Change”."),
            "shareApps" to ("إظهار تطبيقاتي لأجهزة البيت المربوطة" to "Show my apps to the linked devices"), "shareAppsHelp" to ("لو قفلتها، الأجهزة التانية هتشوف إجمالي الجهاز ده من غير أسماء تطبيقات جديدة." to "When off, the other devices see this device's total, without any new app usage."),
            "onlyLinked" to ("بيعد الأجهزة المربوطة بالتطبيق بس. لإضافة جهاز اضغط هنا." to "Counts linked devices only. Tap to add one."),
            "needShizuku" to ("Shizuku شغال بس لسه ما سمحتش للتطبيق يستخدمه." to "Shizuku is running, but HomeNet is not allowed to use it yet."), "shizukuFailed" to ("تعذرت القراءة من Shizuku، فالتقسيم جاي من متابعة التطبيق بس." to "Could not read through Shizuku, so the split only covers what HomeNet noticed itself."),
            "needUsage" to ("فعّل صلاحية سجل البيانات علشان الأرقام تظهر." to "Allow access to the usage record to see figures."), "needMore" to ("فيه صلاحيات ناقصة، فبعض الاستهلاك هيبان «غير محدد»." to "Some permissions are missing, so part of the usage shows as unidentified."),
        )
    }
}
