<p align="center"><img src="docs/banner.png" alt="HomeNet: see where your internet goes, by network, SIM, app and device"></p>

<p align="center">
  <a href="https://github.com/xScropy/HomeNet/releases/latest"><img src="https://img.shields.io/github/v/release/xScropy/HomeNet?style=flat-square&label=release" alt="Latest release"></a>
  <a href="https://github.com/xScropy/HomeNet/releases"><img src="https://img.shields.io/github/downloads/xScropy/HomeNet/total?style=flat-square" alt="Downloads"></a>
  <img src="https://img.shields.io/badge/platform-Android%2010+%20%7C%20Windows%2010/11-444?style=flat-square" alt="Platform: Android 10+, Windows 10/11">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-444?style=flat-square" alt="License: MIT"></a>
  <a href="https://github.com/xScropy/HomeNet"><img src="https://img.shields.io/github/stars/xScropy/HomeNet?style=flat-square" alt="Stars"></a>
</p>

<p align="center">
  <a href="#install">Download</a> ·
  <a href="#features">Features</a> ·
  <a href="#screenshots">Screenshots</a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="#build-from-source">Build</a> ·
  <a href="README.ar.md">العربية</a>
</p>

# HomeNet

HomeNet answers one question: **what used up the internet?** It shows usage for every Wi-Fi network, every SIM and every app, then adds up the phones and PCs in your home.

The numbers come from the record Android and Windows already keep, so you see the past weeks **from before you installed it**.

## Features

- **By network and SIM.** Each Wi-Fi network and each SIM is counted separately, not lumped into "Wi-Fi" and "mobile".
- **Top apps.** What each app used in a day, a week, a month or any dates you pick.
- **The whole home.** Link devices with a QR code and see your home Wi-Fi's total across all of them.
- **History on day one.** About 60 days on Windows and 90 on Android.
- **Private by design.** Devices talk directly over your local network, encrypted. No account and no server.
- **Widgets** for the Android home screen and the Windows desktop.
- **Fits your plan.** Start the month on the day your package renews.
- **English and Arabic**, light and dark.

## Screenshots

<table>
  <tr>
    <td width="50%"><img src="docs/screenshots/windows.png" alt="Windows: this device"><br><sub>Windows: this device</sub></td>
    <td width="50%"><img src="docs/screenshots/windows-home.png" alt="Windows: the whole home"><br><sub>Windows: the whole home</sub></td>
  </tr>
</table>

<p align="center">
  <img src="docs/screenshots/android-device.png" alt="Android: this device" width="250">
  <img src="docs/screenshots/android-home.png" alt="Android: the whole home" width="250">
  <img src="docs/screenshots/android-data.png" alt="Android: mobile data by SIM" width="250">
</p>

<p align="center"><sub>Screens show sample data.</sub></p>

## Install

| | Download | Then |
|---|---|---|
| **Android 10+** | [HomeNet.apk](https://github.com/xScropy/HomeNet/releases/latest/download/HomeNet.apk) | Open the file, then allow the permissions the first screen explains |
| **Windows 10/11, 64-bit** | [HomeNet-Windows.zip](https://github.com/xScropy/HomeNet/releases/latest/download/HomeNet-Windows.zip) | Unzip and open `HomeNet.exe`. There is no installer |

The files are not commercially signed, so Windows SmartScreen or Play Protect may ask you to confirm.

**Link your devices:** open *Link devices* on both, then scan the QR code. They must be on the same Wi-Fi.

## How it works

| | Where the numbers come from | What to know |
|---|---|---|
| **Windows** | The usage Windows records per network and app | No admin rights. Traffic Windows cannot attribute shows as "Unidentified" |
| **Android** | The system's own usage record | Splitting *past* usage by network and SIM needs [Shizuku](https://shizuku.rikka.app/) (optional, no root). Without it, the split starts the day you install |
| **Linking** | Direct connection on your LAN, AES-256-GCM | See the [protocol](shared/protocol.md) |

HomeNet counts what the system counts. That includes transfers between devices at home, so the figure can differ from your provider's. Only devices that run HomeNet are counted.

Linked devices can see each other's app names. Anyone can turn that off for their own device in Settings.

## Build from source

You need the .NET 10 SDK, JDK 21 and Android SDK 36, in `~\devtools` or wherever `-Tools` points.

```powershell
.\build.ps1
```

This writes `dist\HomeNet.exe` and `dist\HomeNet.apk`. The first Android build makes its own signing key, which Git ignores. Keep it: updates must be signed with the same key.

| Folder | What is in it |
|---|---|
| `windows/` | C# and WPF: `Core` reads, stores and syncs; `App` is the interface |
| `android/` | Kotlin and Compose: `core` has no Android code; `app` has the readers, screens and widgets |
| `shared/` | The sync protocol and test vectors both apps must pass |

```powershell
dotnet test windows\Tests
android\gradlew.bat -p android :core:test :app:testDebugUnitTest
```

<details>
<summary>Import the past 90 days on Android without Shizuku</summary>

Connect the phone with USB debugging on, run this once, then open the app:

```powershell
adb shell "dumpsys netstats --full --uid > /sdcard/Android/data/net.homenet/files/netstats.txt"
```

</details>

## Contributing

Bug reports and ideas are welcome in [Issues](https://github.com/xScropy/HomeNet/issues). For code, open a pull request that does one thing and says how you tested it.

If this is useful to you, a star helps other people find it.

## License

[MIT](LICENSE) © xScropy
