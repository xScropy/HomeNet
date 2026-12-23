# HomeNet

بيعرض استهلاك الإنترنت لكل شبكة واي فاي وكل شريحة وكل تطبيق، من سجل النظام نفسه، ويجمع أجهزة البيت مع بعض.

*HomeNet shows internet usage per Wi-Fi network, SIM and app on Android and Windows, read from the system's own record, and adds up the devices in your home over the local network. Arabic and English.*

## التنزيل

من صفحة [Releases](../../releases/latest):

- **أندرويد 10 وأحدث:** `HomeNet.apk`
- **ويندوز 10 و11 ‏(64-bit):** `HomeNet-Windows.zip`، فك الضغط وافتح `HomeNet.exe` من غير تثبيت

النسخ مش موقعة تجاريًا، فويندوز أو Play Protect ممكن يظهروا تحذير.

## المميزات

- تاب للجهاز (واي فاي أو داتا، شبكة أو شريحة معينة) وتاب للبيت كله.
- أكتر التطبيقات استهلاكًا، باليوم والأسبوع والشهر وأي فترة.
- أول تشغيل بيقرا اللي النظام مسجله من قبل التثبيت: حوالي 60 يوم على ويندوز و90 يوم على أندرويد.
- ويدجيتس على الموبايل وعلى سطح مكتب ويندوز.
- الربط بكود QR على شبكة البيت بس، والبيانات متشفرة، من غير حساب ولا سيرفر.

على أندرويد، تقسيم الاستهلاك القديم على كل شبكة وشريحة محتاج [Shizuku](https://shizuku.rikka.app/) (اختياري، من غير روت).

## الكود

| الفولدر | المحتوى |
|---|---|
| `windows/` | تطبيق ويندوز (C# / WPF): `Core` القراءة والحسابات والمزامنة، `App` الواجهة، `Tests` |
| `android/` | تطبيق أندرويد (Kotlin / Compose): `core` من غير أندرويد، `app` القراءة والتتبع والواجهة والويدجيتس |
| `shared/` | وصف بروتوكول المزامنة وملفات اختبار مشتركة بين اللغتين |

## البناء

```powershell
.\build.ps1
```

بيطلع `dist\HomeNet.exe` و`dist\HomeNet.apk`. محتاج ‎.NET 10 SDK وJDK 21 وAndroid SDK 36 في `~\devtools`، أو مرر `-Tools`.

**مهم:** `android/homenet.jks` و`android/keystore.properties` مش في Git. من غيرهم مش هتقدر تحدّث التطبيق على الموبايل إلا بعد مسحه، فاحتفظ بنسخة منهم.

## استيراد تقسيم آخر 90 يوم بالكابل

بديل لـ Shizuku، مرة واحدة: وصّل الموبايل مع تفعيل USB debugging، وبعدها افتح التطبيق.

```powershell
adb shell "dumpsys netstats --full --uid > /sdcard/Android/data/net.homenet/files/netstats.txt"
```

## الاختبارات

```powershell
dotnet test windows\Tests
```

```powershell
android\gradlew.bat -p android :core:test :app:testDebugUnitTest
```

اختبار `LiveTests` بيقارن قراءة التطبيق بإجمالي ويندوز على الجهاز نفسه، وبياخد حوالي نص دقيقة.
