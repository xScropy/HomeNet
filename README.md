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

### See where it went
- **By network and SIM.** Each Wi-Fi network and each SIM is counted separately, not lumped into "Wi-Fi" and "mobile".
- **Top apps**, on each network or all of them.
- **Any period.** Day, week, month, or dates you pick, with a chart of the busiest hours or days.
- **History on day one.** About 60 days on Windows and 90 on Android, from before you installed it.

### The whole home
- Link phones and PCs with a QR code or a text code, and see your home Wi-Fi's total across all of them.
- Top devices and top apps in the home. Every device keeps a copy, so the total shows even when one is off.
- **Hotspots are counted once.** Mark a network as a phone's hotspot and it is not added twice.

### Make it fit
- Start the month on the day your **package renews**, and choose the first day of the week.
- Rename networks, merge two names into one, and hide a device from the total.
- **Widgets**: small, medium and large on Android, and a floating one on the Windows desktop.
- **Light, dark or follow the system**, in English and Arabic.

### Private
- Devices talk directly over your local network, encrypted. No account and no server.
- You choose whether your linked devices see your app names.

## Screenshots

**Windows**

<table>
  <tr>
    <td width="50%"><img src="docs/screenshots/windows.png" alt="This device, light"><br><sub>This device, light</sub></td>
    <td width="50%"><img src="docs/screenshots/windows-dark.png" alt="This device, dark"><br><sub>This device, dark</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/screenshots/windows-home.png" alt="The whole home, light"><br><sub>The whole home, light</sub></td>
    <td width="50%"><img src="docs/screenshots/windows-home-dark.png" alt="The whole home, dark"><br><sub>The whole home, dark</sub></td>
  </tr>
</table>

**The desktop widget**

<p align="center">
  <img src="docs/screenshots/widget-windows.png" alt="Desktop widget, light" width="300">
  <img src="docs/screenshots/widget-windows-dark.png" alt="Desktop widget, dark" width="300">
</p>

**Android, light**

<p align="center">
  <img src="docs/screenshots/android-device.png" alt="This device" width="250">
  <img src="docs/screenshots/android-home.png" alt="The whole home" width="250">
  <img src="docs/screenshots/android-data.png" alt="Mobile data by SIM" width="250">
</p>

**Android, dark**

<p align="center">
  <img src="docs/screenshots/android-device-dark.png" alt="This device, dark" width="250">
  <img src="docs/screenshots/android-home-dark.png" alt="The whole home, dark" width="250">
  <img src="docs/screenshots/android-data-dark.png" alt="Mobile data by SIM, dark" width="250">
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
