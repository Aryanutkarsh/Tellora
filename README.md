<p align="center">
  <img src="web/public/icon.png" width="112" alt="Tellora icon">
</p>

<h1 align="center">Tellora</h1>

<p align="center">Your Android phone, on your Mac. No cloud. No internet needed.</p>

<p align="center">
  <a href="https://tellora.shashankchaurasia.com"><b>Website</b></a> ·
  <a href="https://github.com/shashankchaurasia136/Tellora/releases/latest"><b>Download</b></a>
</p>

Tellora connects an Android phone to a Mac over your own Wi-Fi, the phone's
hotspot or a USB cable. Notifications, calls, the clipboard, files and the
phone's screen come to the Mac. There's no server, no account and no cloud in
between, and everything between the two devices is encrypted.

| App | Version | Built with |
|---|---|---|
| Mac | 2.1.10 | Swift, SwiftUI |
| Android | 2.1.12 | Kotlin, Jetpack Compose |
| Windows | 2.0.2 (fewer features, see [Limits](#limits)) | Kotlin, Compose for Desktop |

## Features

- **Notifications.** Every phone notification shows on the Mac, as a banner
  and in a list. Reply, use the notification's own buttons, or dismiss it on
  the phone. Mute noisy apps on the Mac only.
- **Copy Code.** When a notification holds a one-time code (OTP), its banner
  and card get **Copy Code**. Paste it with ⌘V.
- **CallBridge.** Incoming and outgoing calls appear on the Mac with the
  caller's name and photo. Answer, decline or hang up from the Mac; a missed
  call leaves a banner. The call audio stays on the phone.
- **Clipboard.** Copy on the Mac, paste on the phone: text and images. From the
  phone, use **Send to computer** in the text menu or the Share sheet, or turn
  on automatic sending with a one-time setup step.
- **Files.** Send files both ways: drag them onto Tellora, use **Send to
  Phone** in Finder's Services menu, or **Send file to computer** in the
  phone's Share sheet. Transfers resume after a dropped connection and are
  checked with SHA-256. Files arrive in *Downloads/Tellora*.
- **Screen mirroring.** The phone's screen in a Mac window, Smooth or Sharp.
- **Remote control and desktop mode.** Start it once over USB, then unplug:
  use the phone with the Mac's mouse and keyboard, or open a separate,
  resizable desktop (on Galaxy phones, with DeX's launcher). It keeps working
  until the phone restarts.
- **Find my phone.** Rings the phone loudly, even in silent mode.
- **Phone status.** Battery, charging and mobile network on the Mac and in the
  menu bar, with a banner at 15% and when fully charged.
- **USB mode.** With USB debugging on, a plugged-in phone connects over the
  cable, and goes back to Wi-Fi when you unplug it.
- **Phone app updates.** The Mac app carries the latest phone app. When the
  phone's is older, the Overview offers **Update Phone App**.

## How it works

- The Mac app runs a small server on your local network (WebSocket, port
  8765), and the phone connects to it. The phone finds the Mac through its
  Bonjour announcement, the addresses it remembers, or a scan of the local
  network. With a cable, it connects through `adb reverse` instead.
- **Pairing** happens once, by scanning a QR code on the Mac. The code carries
  a random 32-byte key that only the two devices know. On every connection,
  each side proves it holds the key (HMAC-SHA256), and everything after that
  is encrypted with AES-256-GCM, with a separate key for each direction.
- **No internet.** Tellora works on a Wi-Fi network without internet and on
  the phone's hotspot. Traffic between the Mac and the phone stays on that
  network, so file transfers don't use mobile data.
- The pairing stays on the phone: it's kept out of Android backups and
  phone-to-phone transfers.

The wire protocol is documented in [protocol/PROTOCOL.md](protocol/PROTOCOL.md).
[docs/HOW-FILE-TRANSFER-WORKS.md](docs/HOW-FILE-TRANSFER-WORKS.md) explains file
transfer from first principles.

## Requirements

- An Android phone with **Android 10** or newer.
- A Mac with **Apple silicon** (M1 or later) and **macOS 14 Sonoma** or newer. Intel Macs aren't supported.
- Both on the same Wi-Fi, the Mac on the phone's hotspot, or a USB cable with
  USB debugging on.
- Remote control and desktop mode need USB debugging (Settings → Developer
  options) to start.

## Install

Download the apps from [tellora.shashankchaurasia.com](https://tellora.shashankchaurasia.com)
or the [latest release](https://github.com/shashankchaurasia136/Tellora/releases/latest).
Tellora isn't in the App Store or Google Play, so both systems ask you to
confirm once.

1. **Mac:** unzip `Tellora-<version>-macOS.zip`, move **Tellora.app** to
   Applications and open it. When macOS says it can't verify the app, open
   **System Settings → Privacy & Security** and click **Open Anyway**.
2. **Phone:** install `Tellora-<version>-Android.apk`, allowing installs from
   that source when Android asks. Open Tellora and tap **Allow** on each line
   of **Finish setting up**.
3. **Pair:** on the Mac, **Devices → Pair Phone**; on the phone, **Pair with
   PC or Mac**, and scan the code.

The full guide, with the optional automatic phone clipboard and Samsung
battery settings, is [docs/INSTALL.md](docs/INSTALL.md). For Windows, see
[docs/INSTALL-Windows.md](docs/INSTALL-Windows.md).

## Build from source

You need Xcode 27, Android Studio (for its JDK), and the Android SDK with
Platform-Tools and Build-Tools. The Mac build copies `adb` into the app, and
the newest release-signed phone app with it.

```sh
# Phone app (debug build) and its unit tests
cd android && ./gradlew :app:assembleDebug :app:testDebugUnitTest

# Everything to share:
#   dist/Tellora-<Mac version>-macOS.zip and dist/Tellora-<phone version>-Android.apk
./scripts/build-release.sh

# Windows app, cross-built on a Mac: dist/Tellora-<version>-Windows.zip
./scripts/build-windows.sh
```

Release builds of the phone app are signed with your own key. Keep the
keystore out of the repository, and put its location and passwords in
`~/.gradle/gradle.properties`:

```properties
TELLORA_KEYSTORE=/path/to/tellora-release.jks
TELLORA_STORE_PASSWORD=…
TELLORA_KEY_ALIAS=…
TELLORA_KEY_PASSWORD=…
```

Every update must be signed with the same key, or Android won't install it
over the old app. Back the keystore up.

## Repository layout

| Folder | What's in it |
|---|---|
| `android/` | Phone app (Kotlin, Jetpack Compose) |
| `macos/` | Mac app (SwiftUI) |
| `windows/` | Windows app (Kotlin, Compose for Desktop) |
| `protocol/` | Wire protocol and example messages |
| `docs/` | Install guides, how file transfer works, test report |
| `scripts/` | Release builds, and bundling `adb` and the phone app into the Mac app |
| `web/` | Website: React, Vite and shadcn/ui ([web/README.md](web/README.md)) |

## Version history

| Date (2026) | Versions | What changed |
|---|---|---|
| 23 Dec | Phone 2.1.11 – 2.1.12, Mac 2.1.10 | Update the phone app from the Mac; Copy Code for one-time codes; the pairing kept out of backups |
| 12 Dec | Phone 2.1.10 | Only SIM calls on the Mac, not WhatsApp and other app calls |
| 6 Dec | Phone 2.1.8 – 2.1.9 | Steadier reconnects over Wi-Fi and the cable; showcase website |
| 5 Dec | Phone 2.1.4 – 2.1.7, Mac 2.1.5 – 2.1.9 | Finds the Mac by Bonjour; says when the phone isn't on the Mac's network; USB mode |
| 4 Dec | Phone 2.0.2 – 2.1.3, Mac 2.0.2 – 2.1.4 | Resumable transfers, faster reconnects, image clipboard, remote control, desktop mode, lower-latency mirroring |
| 3 Dec | 1.0.1 – 2.0.1 | File transfer, automatic phone clipboard, menu bar, phone status, mute apps, find my phone, Send to Phone, screen mirroring, Windows app; NotifyBridge renamed to Tellora |
| 2 Dec | 1.0 | Connection over the phone's hotspot, QR pairing and encryption, notifications, CallBridge, clipboard |

Every change is in the commit history.

## Limits

- Call audio stays on the phone: Android doesn't let ordinary apps move it.
- Copying on the phone takes one tap (**Send to computer**), unless you do the
  one-time setup in [docs/INSTALL.md](docs/INSTALL.md): Android only lets the
  app on screen read the clipboard.
- The Windows app (2.0.2) has notifications, calls, clipboard text, file
  transfer, find my phone and battery status. It has no screen mirroring,
  remote control or the features added since.

## Credits

Remote control uses Android's adb (Android SDK Platform-Tools, © The Android
Open Source Project, Apache License 2.0), bundled in the Mac app, and a
phone-side technique from [scrcpy](https://github.com/Genymobile/scrcpy)
(© Genymobile and Romain Vimont, Apache License 2.0). See
[android/NOTICE](android/NOTICE) and [macos/NOTICE](macos/NOTICE).

## License

Tellora is released under the [MIT License](LICENSE). The third-party parts
above keep their own licenses.
