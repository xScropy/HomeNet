using System.Globalization;
using HomeNet.Core;

namespace HomeNet.App;

/// <summary>Arabic and English strings, plus number and date formatting.</summary>
public sealed class Text(string lang, bool decimalUnits)
{
    public bool Rtl => lang == "ar";
    public bool Decimal => decimalUnits;
    // Latin digits in both languages; Gregorian month names.
    public CultureInfo Culture { get; } = lang == "ar" ? new CultureInfo("ar-EG") { NumberFormat = CultureInfo.InvariantCulture.NumberFormat } : new CultureInfo("en-GB");
    public string this[string key] => Strings.TryGetValue(key, out var s) ? (Rtl ? s.Ar : s.En) : key;

    static readonly string[] UnitsEn = ["B", "KB", "MB", "GB", "TB"], UnitsAr = ["بايت", "ك.ب", "م.ب", "ج.ب", "ت.ب"];
    public (string Number, string Unit) Split(long bytes)
    {
        double v = bytes, k = decimalUnits ? 1000 : 1024;
        var i = 0;
        while (v >= k && i < 4) { v /= k; i++; }
        // 1023.6 MB must read as 1 GB, not "1024 MB"
        if (i is > 0 and < 4 && Math.Round(v) >= k) { v /= k; i++; }
        return (v.ToString(i == 0 || v >= 100 ? "0" : v >= 10 ? "0.#" : "0.##", CultureInfo.InvariantCulture), (Rtl ? UnitsAr : UnitsEn)[i]);
    }
    public string Size(long bytes) { var (n, u) = Split(bytes); return $"{n} {u}"; }

    public string Name(Share s) => s.Name != "" ? s.Name : s.Id.StartsWith("wifi?") ? this["unknownWifi"] : s.Id.StartsWith("sim?") ? this["unknownSim"] : this["unknown"];
    public string App(AppShare a) => a.Id switch { "" => this["restApps"], "android:system" => this["appSystem"], "android:removed" => this["appRemoved"], "android:tethering" => this["appTether"], "win:system" => this["appWinSystem"], _ => a.Name };
    public string Date(DateOnly d) => d.ToString("d MMMM", Culture);
    public string RangeLabel(DayRange r, PeriodKind kind, DateOnly today)
    {
        var last = r.End.AddDays(-1);
        if (kind == PeriodKind.Day && r.Start == today) return this["today"];
        if (kind == PeriodKind.Day && r.End == today) return this["yesterday"];
        var year = last.Year == today.Year && r.Start.Year == today.Year ? "" : " " + last.Year;
        return r.Days == 1 ? r.Start.ToString("dddd d MMMM", Culture) + year : $"{Date(r.Start)} – {Date(last)}{year}";
    }
    public string Ago(DateTimeOffset t)
    {
        var d = DateTimeOffset.Now - t;
        if (d.TotalMinutes < 2) return this["justNow"];
        if (d.TotalMinutes < 60) return string.Format(this["minAgo"], (int)d.TotalMinutes);
        return t.LocalDateTime.ToString(d.TotalHours < 20 ? "t" : "d MMM, t", Culture);
    }

    static readonly Dictionary<string, (string Ar, string En)> Strings = new()
    {
        ["app"] = ("HomeNet", "HomeNet"),
        ["day"] = ("يوم", "Day"), ["week"] = ("أسبوع", "Week"), ["month"] = ("شهر", "Month"), ["custom"] = ("فترة", "Custom"),
        ["tabDevice"] = ("جهازك", "This device"), ["tabHome"] = ("البيت", "Home"), ["all"] = ("الكل", "All"), ["wifi"] = ("واي فاي", "Wi-Fi"), ["ethernet"] = ("كابل", "Cable"), ["mobile"] = ("داتا", "Mobile data"),
        ["allNets"] = ("كل الشبكات", "All networks"), ["everything"] = ("كل النت (مع الداتا)", "Everything, with mobile"), ["homeWifi"] = ("واي فاي البيت", "Home Wi-Fi"), ["changeHome"] = ("تغيير", "Change"),
        ["noHome"] = ("لسه مفيش واي فاي متسجل.", "No Wi-Fi recorded yet."), ["onlyLinked"] = ("بيعد الأجهزة المربوطة بالتطبيق بس.", "Counts linked devices only."),
        ["topApps"] = ("أكتر التطبيقات استهلاكًا", "Top apps"), ["allApps"] = ("عرض كل التطبيقات ({0})", "Show all apps ({0})"), ["lessApps"] = ("عرض أقل", "Show fewer"),
        ["restApps"] = ("غير محدد", "Unidentified"), ["appSystem"] = ("نظام أندرويد", "Android system"), ["appRemoved"] = ("تطبيقات اتمسحت", "Removed apps"), ["appTether"] = ("هوت سبوت", "Hotspot"), ["appWinSystem"] = ("نظام ويندوز", "Windows system"),
        ["readingApps"] = ("بنقرا استهلاك التطبيقات…", "Reading app usage…"),
        ["shareApps"] = ("إظهار تطبيقاتي لأجهزة البيت المربوطة", "Show my apps to the linked devices"), ["shareAppsHelp"] = ("لو قفلتها، الأجهزة التانية هتشوف إجمالي الجهاز ده من غير أسماء تطبيقات جديدة.", "When off, the other devices see this PC's total, without any new app usage."),
        ["today"] = ("النهارده", "Today"), ["yesterday"] = ("امبارح", "Yesterday"), ["thisWeek"] = ("الأسبوع ده", "This week"), ["thisMonth"] = ("الشهر ده", "This month"),
        ["from"] = ("من", "From"), ["to"] = ("إلى", "To"),
        ["householdTotal"] = ("إجمالي البيت", "Household total"), ["deviceTotal"] = ("إجمالي الجهاز ده", "This device"),
        ["total"] = ("الإجمالي", "Total"), ["download"] = ("تنزيل", "Download"), ["upload"] = ("رفع", "Upload"),
        ["networks"] = ("الشبكات والشرايح", "Networks and SIMs"), ["devices"] = ("الأجهزة", "Devices"),
        ["empty"] = ("مفيش استهلاك متسجل في الفترة دي", "No usage recorded in this period"),
        ["unknownWifi"] = ("واي فاي غير محدد", "Unidentified Wi-Fi"), ["unknownSim"] = ("شريحة غير محددة", "Unidentified SIM"), ["unknown"] = ("غير محدد", "Unidentified"),
        ["showing"] = ("عرض:", "Showing:"), ["showAll"] = ("عرض الكل", "Show all"), ["edit"] = ("تعديل", "Edit"),
        ["link"] = ("ربط الأجهزة", "Link devices"), ["settings"] = ("الإعدادات", "Settings"), ["refresh"] = ("تحديث", "Refresh"),
        ["table"] = ("جدول", "Table"), ["chart"] = ("رسم", "Chart"), ["updated"] = ("آخر تحديث:", "Updated"),
        ["justNow"] = ("دلوقتي", "just now"), ["minAgo"] = ("من {0} دقيقة", "{0} min ago"),
        ["hotspotSkipped"] = ("{0} عن طريق هوت سبوت، محسوبة مرة واحدة على الموبايل", "{0} went through a hotspot and is counted once, on the phone"),
        ["reading"] = ("بنقرا سجل ويندوز، أول مرة بتاخد حوالي نص دقيقة…", "Reading the Windows record. The first time takes about half a minute…"),
        ["refreshing"] = ("بيتحدّث…", "Updating…"),
        ["readError"] = ("تعذرت قراءة سجل ويندوز:", "Could not read the Windows record:"),
        ["prev"] = ("الفترة السابقة", "Previous period"), ["next"] = ("الفترة التالية", "Next period"),
        ["open"] = ("فتح", "Open"), ["widget"] = ("الويدجيت على سطح المكتب", "Desktop widget"), ["exit"] = ("خروج", "Exit"),
        ["save"] = ("حفظ", "Save"), ["cancel"] = ("إلغاء", "Cancel"), ["close"] = ("قفل", "Close"),
        ["name"] = ("الاسم", "Name"), ["mergeInto"] = ("تتضم على شبكة", "Merge into"), ["noMerge"] = ("لا تتضم", "Do not merge"),
        ["hotspotOf"] = ("هوت سبوت من", "Hotspot of"), ["noHotspot"] = ("مش هوت سبوت", "Not a hotspot"),
        ["hotspotHelp"] = ("لو الشبكة دي نت موبايل مربوط، اختاره علشان الاستهلاك يتحسب مرة واحدة في إجمالي البيت.", "If this network is a linked phone's connection, pick the phone so the household total counts it once."),
        ["hideDevice"] = ("إخفاء الجهاز من الإجمالي", "Hide this device from the total"),
        ["language"] = ("اللغة / Language", "Language / اللغة"), ["theme"] = ("المظهر", "Theme"), ["system"] = ("حسب النظام", "System"), ["light"] = ("فاتح", "Light"), ["dark"] = ("غامق", "Dark"),
        ["monthStart"] = ("يوم بداية الشهر (تجديد الباقة)", "Month starts on day (package renewal)"), ["weekStart"] = ("بداية الأسبوع", "Week starts on"),
        ["units"] = ("حساب الجيجا", "Gigabyte size"), ["binary"] = ("1024 ميجا (زي ويندوز)", "1024 MB (like Windows)"), ["decimal"] = ("1000 ميجا (زي أندرويد)", "1000 MB (like Android)"),
        ["autostart"] = ("يشتغل مع ويندوز", "Start with Windows"), ["hiddenDevices"] = ("أجهزة مخفية", "Hidden devices"), ["show"] = ("إظهار", "Show"),
        ["thisPc"] = ("اسم الجهاز ده", "This PC's name"),
        ["linkHelp"] = ("افتح التطبيق على الموبايل، اختار «ربط الأجهزة»، وصوّر الكود. الجهازين لازم يكونوا على نفس الواي فاي.", "Open the app on the phone, choose “Link devices” and scan this code. Both must be on the same Wi-Fi."),
        ["codeHelp"] = ("لربط كمبيوتر تاني، اكتب الكود ده عليه:", "To link another PC, enter this code on it:"),
        ["copy"] = ("نسخ", "Copy"), ["copied"] = ("اتنسخ", "Copied"),
        ["haveCode"] = ("معاك كود من جهاز تاني؟", "Have a code from another device?"), ["join"] = ("ربط", "Link"),
        ["badCode"] = ("الكود مش صحيح. راجعه وجرب تاني.", "That code is not valid. Check it and try again."),
        ["joined"] = ("اتحفظ الكود. أول مزامنة هتحصل لما الأجهزة تلاقي بعضها على الشبكة.", "Code saved. The first sync runs when the devices find each other on the network."),
        ["codePrivate"] = ("أي حد معاه الكود يقدر يشوف استهلاك البيت وأسماء التطبيقات، فما تشاركهوش بره.", "Anyone with this code can see the household's usage and app names, so keep it private."),
        ["linked"] = ("الأجهزة المربوطة", "Linked devices"), ["noneLinked"] = ("لسه مفيش أجهزة مربوطة", "No linked devices yet"),
        ["never"] = ("لسه ما اتزامنش", "Not synced yet"), ["leave"] = ("فك الربط", "Unlink this PC"),
        ["leaveConfirm"] = ("هيتمسح استهلاك الأجهزة التانية من الكمبيوتر ده، واستهلاكه هو هيفضل. نكمل؟", "This removes the other devices' usage from this PC and keeps its own. Continue?"),
        ["running"] = ("التطبيق شغال جنب الساعة", "HomeNet keeps running next to the clock"),
    };
}
