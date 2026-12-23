# Installing Tellora

Tellora connects an Android phone to a Mac. You get your phone's
notifications (with reply), incoming calls (answer and decline), the clipboard
and file transfer on the Mac. Everything stays on your own Wi-Fi or your
phone's hotspot. Nothing goes through the internet or a cloud service.

**You need**
- An Android phone running Android 10 or newer
- A Mac running **macOS 14 (Sonoma) or newer**. Check under  → About This Mac.
  Tellora does **not** run on macOS 13 (Ventura) or 12 (Monterey).
  If your Mac is older, see if it can update (System Settings → General →
  Software Update). These Macs can run Sonoma or newer:
  - MacBook Air 2018 or later
  - MacBook Pro 2018 or later
  - Mac mini 2018 or later
  - iMac 2019 or later, iMac Pro (2017)
  - Mac Pro 2019 or later, Mac Studio (all)
- Both on the **same Wi-Fi**, or the Mac joined to the **phone's hotspot**

You should have two files:
- `Tellora-2.0.0-macOS.zip` for the Mac
- `Tellora-2.0.0-Android.apk` for the phone

---

## Upgrading from NotifyBridge

Tellora is the new name of NotifyBridge. It's a new app as far as macOS and
Android are concerned, so it doesn't take over the old one's settings or
pairing. Do this once:

1. **On the Mac**: quit NotifyBridge (menu-bar icon → **Quit NotifyBridge**)
   and drag **NotifyBridge.app** from Applications to the Trash. If it was
   set to open at login, remove it under System Settings → General → Login
   Items.
2. **On the phone**: uninstall **NotifyBridge** (long-press its icon →
   **Uninstall**).
3. Install Tellora on the Mac and the phone as described below, and **pair
   again**.
4. If you had set up the
   [automatic phone → Mac clipboard](#optional-automatic-phone--mac-clipboard),
   redo the `adb` step once with the new package name:
   `adb shell pm grant com.tellora.android android.permission.READ_LOGS`

Files you received before stay in *Downloads/NotifyBridge*; new ones go to
*Downloads/Tellora*.

---

## 1. Install on the Mac

1. Double-click `Tellora-2.0.0-macOS.zip`. You get **Tellora.app**.
2. Drag **Tellora.app** into your **Applications** folder.
3. Open it. macOS says it *"can't verify"* the app. That's because it isn't
   distributed through Apple. Click **Done** (not "Move to Trash").
4. Open **System Settings → Privacy & Security**, scroll down, and click
   **Open Anyway** next to the Tellora message. Confirm with your
   password. You only do this once.
5. When Tellora asks:
   - **Notifications**: click **Allow**, so phone notifications show as banners.
   - **Local network** (if asked): click **Allow**.
   - **Clipboard / paste access** (the first time you copy something): choose
     **Allow**. To stop being asked, set Tellora to **Always Allow** in
     System Settings → Privacy & Security. Copying on the Mac then reaches
     the phone automatically.

Optional: in Tellora → **Settings**, turn on **Open Tellora at login**.
A small phone icon in the menu bar shows the connection status.

## 2. Install on the phone

1. Copy `Tellora-2.0.0-Android.apk` to the phone (send it to yourself on
   WhatsApp or Telegram, use Google Drive, or use Tellora's own file
   transfer later), then tap it.
2. Android asks you to allow installing from this source (for example
   "Allow from Chrome"). Turn it on and tap **Install**.
   Google Play Protect may warn that the app is unknown. Tap
   **More details → Install anyway**.
3. Open **Tellora**. At the top you'll see **Finish setting up**. Tap
   **Allow** on each line:
   - **Nearby devices**: lets it find your Mac on the Wi-Fi
   - **Notifications**: for its status notification
   - **Notification access**: turn Tellora on in the screen that opens
   - **Phone, call log and contacts**: for CallBridge
   - **Unrestricted battery use**: so Android doesn't stop it in the background

   **Samsung phones**: also open Settings → Battery → Background usage limits
   and make sure Tellora is **not** in "Sleeping apps" or "Deep sleeping apps".

## 3. Pair the phone with the Mac

1. Connect both to the same Wi-Fi, or turn on the phone's hotspot and join it
   from the Mac.
2. On the Mac: Tellora → **Devices** → **Pair Phone**. A QR code appears.
3. On the phone: Tellora → **Pair with PC or Mac**, and point it at the Mac
   screen.

Both show **Connected**. From now on they reconnect automatically whenever
they're on the same network. The connection is encrypted with a key that only
your two devices have.

---

## Using it

| | How |
|---|---|
| **Notifications** | Appear as Mac banners. Reply or dismiss from the banner or the Notifications screen. |
| **Login codes (OTP)** | When a notification has a one-time code, its banner and card get **Copy Code**: click it, then paste (⌘V) on the website. |
| **Calls** | A panel appears on the Mac: **Answer** or **Decline**. The audio stays on the phone (use its speaker or earbuds). |
| **Clipboard** | Copy on the Mac, paste on the phone. Automatic. From the phone: select text → **Send to computer** (or Share → Send to computer). |
| **Files** | Mac → phone: drag files onto **File Transfer**, or in Finder right-click → **Services → Send to Phone** (or Open With → Tellora, or drop on the Dock icon). Phone → Mac: Share → **Send file to computer**. Files arrive in *Downloads/Tellora* on both. |
| **Too many notifications?** | Right-click a notification → **Mute … on the Mac**, or Notifications → filter button to pick apps. They still show on the phone. |
| **Find my phone** | **Ring Phone** on the Overview or in the menu bar. It rings loudly even on silent; tap **Stop** on the phone or open Tellora. |
| **Battery** | The phone's battery and 4G/5G show on the Overview and in the menu bar. You get a banner at 15% and when fully charged. |
| **Updating the phone app** | The Mac app includes the latest phone app. When the phone's is older, the Overview says so: click **Update Phone App**, then tap **Update** on the phone if it asks. The first time, Android may ask to allow Tellora to install apps. Phone apps before 2.1.11 can't install it themselves: they save it to *Download/Tellora*, where you open it with the Files app (My Files) once. |

## Optional: automatic phone → Mac clipboard

Out of the box, the clipboard works like this:

- **Mac → phone: automatic.** Copy on the Mac, paste on the phone.
- **Phone → Mac: one tap.** Select text → **Send to computer** (or Share → Send to computer).

Phone → Mac can be automatic too, but Android only allows it after a
one-time step **from a computer**. Android 10+ stops background apps from
reading the clipboard, and the permission Tellora uses to get around
that (`READ_LOGS`) can only be granted over USB. It takes about 5 minutes:

1. **Turn on USB debugging on the phone**
   - Settings → About phone → Software information → tap **Build number**
     7 times (enter your PIN if asked). "Developer options" appears.
   - Settings → Developer options → turn on **USB debugging**.
2. **Install Google's `adb` tool on the Mac.** Either:
   - download **SDK Platform-Tools for Mac** from
     <https://developer.android.com/tools/releases/platform-tools>, unzip it,
     and open Terminal in that `platform-tools` folder, or
   - with Homebrew: `brew install --cask android-platform-tools`
3. **Plug the phone into the Mac** with a USB cable. On the phone, tap
   **Allow** on "Allow USB debugging?".
4. **Run this in Terminal** (use `./adb` instead of `adb` if you downloaded
   the zip):
   ```
   adb shell pm grant com.tellora.android android.permission.READ_LOGS
   ```
   No output means it worked.
5. **On the phone, open Tellora.** In the setup card, tap **Allow** next
   to **Display over other apps** and turn it on. If Android asks
   **"Allow Tellora to access all device logs?"**, tap **Allow**.

Copies on the phone now reach the Mac on their own. You can unplug the
cable and turn USB debugging back off.

Good to know:
- The permission survives restarts and app updates. It's only lost if you
  **uninstall** Tellora; then repeat step 4.
- After a phone restart or an app update, Android may ask about **device
  logs** again. Tap **Allow**.
- On each copy the screen may **flicker briefly**: Tellora has to come
  to the front for a split second to read the clipboard. An open keyboard
  may close.

## If something doesn't work

- **"Send to Phone" isn't in the right-click menu**: System Settings → Keyboard
  → Keyboard Shortcuts → Services → Files and Folders → tick **Send to Phone**.

- **"Computer not found"** on the phone: both devices must be on the same network. Some public
  or office Wi-Fi blocks devices from talking to each other; use the phone's
  hotspot instead. Check Tellora is open on the Mac (menu-bar icon).
- **Notifications stop after a while**: check the battery step above
  (especially on Samsung, Xiaomi, OnePlus).
- **Start over**: on the Mac, Devices → Remove…; on the phone, **Forget this
  computer**; then pair again.

## Limits (Android and macOS rules, not bugs)

- Call **audio** can't be moved to the Mac. Android doesn't allow it for
  ordinary apps.
- For outgoing calls, the Mac shows "Calling…" without a timer. Android
  doesn't tell apps when the other person picks up. The real talk time
  appears in the call history afterwards.
- Copying on the phone needs one tap (**Send to computer**), because Android only
  lets the open app read the clipboard, unless you do the
  [one-time computer step](#optional-automatic-phone--mac-clipboard) above.
