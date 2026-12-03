# Installing Tellora on Windows

Tellora connects an Android phone to a Windows PC. You get your phone's
notifications (with reply), incoming calls (answer and decline), the clipboard
and file transfer on the PC. Everything stays on your own Wi-Fi or your
phone's hotspot. Nothing goes through the internet or a cloud service.

**You need**
- An Android phone running Android 10 or newer
- A PC running **Windows 10 or 11** (64-bit). Nothing else to install: Java is
  included.
- Both on the **same Wi-Fi**, or the PC joined to the **phone's hotspot**

You should have two files:
- `Tellora-2.0.0-Windows.zip` for the PC
- `Tellora-2.0.0-Android.apk` for the phone

---

## Upgrading from NotifyBridge

Tellora is the new name of NotifyBridge. It's a new app as far as Windows and
Android are concerned, so it doesn't take over the old one's settings or
pairing. Do this once:

1. **On the PC**: quit NotifyBridge (right-click its tray icon → **Quit**).
   Turn off "Open NotifyBridge when you sign in" in its Settings first if
   it's on. Then delete the old **NotifyBridge** folder, the NotifyBridge
   shortcuts on the Desktop, in the Start menu and in
   `%APPDATA%\Microsoft\Windows\SendTo`, and (optional) the old
   `%APPDATA%\NotifyBridge` folder.
2. **On the phone**: uninstall **NotifyBridge** (long-press its icon →
   **Uninstall**).
3. Install Tellora on the PC and the phone as described below, and **pair
   again**.
4. If you had set up the automatic phone → PC clipboard, redo the `adb`
   step once with the new package name:
   `adb shell pm grant com.tellora.android android.permission.READ_LOGS`

Files you received before stay in *Downloads\NotifyBridge*; new ones go to
*Downloads\Tellora*.

---

## 1. Install on the PC

1. **Unblock the zip first.** Right-click `Tellora-2.0.0-Windows.zip` →
   **Properties**. At the bottom of the **General** tab, tick **Unblock**, then
   click **OK**. (If there's no Unblock box, it's already fine.)

   Why? Windows marks files that came from the internet. Without this step,
   every file in the folder keeps that mark and Windows checks Tellora again
   each time it starts. Tellora also clears the mark itself on its first
   start, but unblocking the zip first saves you the warnings.
2. Right-click the zip → **Extract All…**, and extract it somewhere it can
   stay, for example your **Documents** folder. You get a **Tellora** folder.
   (Don't run it from inside the zip.)
3. Open the folder and double-click **Tellora.cmd**.

   Windows may show a blue **"Windows protected your PC"** box (SmartScreen).
   That's because the app isn't from the Microsoft Store or a known publisher.
   Click **More info**, then **Run anyway**. You only do this once.

   **Windows 11 "Smart App Control" blocked it?** That box says the app was
   blocked and has no **Run anyway**. Smart App Control only allows apps that
   are code-signed, and Tellora isn't, so unblocking doesn't help. The only
   fix is to turn it off: **Windows Security → App & browser control → Smart
   App Control → Off**. (On some Windows versions it can only be turned
   back on by resetting Windows, so decide whether that's OK for you.)
4. **Windows Security asks about the firewall.** This one matters:
   tick **both** boxes, **Private networks** *and* **Public networks**, then
   click **Allow**.

   Why both? Your phone finds the PC by connecting to it. When the PC joins
   the phone's hotspot, Windows usually calls that network **Public**, and if
   Tellora is only allowed on Private networks, the phone can't reach it.
   (The firewall box may say "Java(TM) Platform SE binary" or "OpenJDK
   Platform binary" instead of Tellora. That's Tellora.)

Tellora's icon appears in the notification area (bottom right, next to
the clock; click the **^** arrow if you don't see it). Closing the window
keeps it running there. Right-click the icon for **Ring Phone** and **Quit**.

You only need **Tellora.cmd** this once. The first time it runs,
Tellora:

- adds a **Tellora** shortcut to the **Desktop** and the **Start menu**
  (open it from either from now on),
- adds itself to Explorer's **Send to** menu,
- turns on **opening when you sign in to Windows**, quietly in the tray, so
  it's always ready. You can turn that off in Tellora → **Settings**.

## 2. Install on the phone

1. Copy `Tellora-2.0.0-Android.apk` to the phone (send it to yourself on
   WhatsApp or Telegram, use Google Drive, or plug in a USB cable), then tap it.
2. Android asks you to allow installing from this source (for example
   "Allow from Chrome"). Turn it on and tap **Install**.
   Google Play Protect may warn that the app is unknown. Tap
   **More details → Install anyway**.
3. Open **Tellora**. At the top you'll see **Finish setting up**. Tap
   **Allow** on each line:
   - **Nearby devices**: lets it find your PC on the Wi-Fi
   - **Notifications**: for its status notification
   - **Notification access**: turn Tellora on in the screen that opens
   - **Phone, call log and contacts**: for CallBridge
   - **Unrestricted battery use**: so Android doesn't stop it in the background

   **Samsung phones**: also open Settings → Battery → Background usage limits
   and make sure Tellora is **not** in "Sleeping apps" or "Deep sleeping apps".

## 3. Pair the phone with the PC

1. Connect both to the same Wi-Fi, or turn on the phone's hotspot and join it
   from the PC (Wi-Fi icon on the taskbar).
2. On the PC: Tellora → **Devices** → **Pair Phone**. A QR code appears.
3. On the phone: Tellora → **Pair with PC or Mac**, and point it at the PC
   screen.

Both show **Connected**. From now on they reconnect automatically whenever
they're on the same network. The connection is encrypted with a key that only
your two devices have.

**The phone can't connect after scanning?** The QR code contains the PC's
address. If the PC has several network adapters (VPN, Hyper-V, WSL…),
Tellora may have picked the wrong one. In **Devices → This PC's
address**, choose the one for your Wi-Fi or the phone's hotspot, then
**Pair Phone** again.

---

## Using it

| | How |
|---|---|
| **Notifications** | Appear as Windows notifications. Reply or dismiss on the **Notifications** screen. |
| **Calls** | A panel appears at the bottom right of the screen: **Answer** or **Decline**. The audio stays on the phone (use its speaker or earbuds). |
| **Clipboard** | Copy on the PC, paste on the phone. Automatic. From the phone: select text → **Send to computer** (or Share → Send to computer). |
| **Files** | PC → phone: drag files onto the Tellora window, click **Send Files…** on **File Transfer**, or in Explorer right-click files → **Send to → Tellora** (on Windows 11: **Show more options** first). Phone → PC: Share → **Send file to computer**. Files arrive in *Downloads\Tellora* on the PC and *Download/Tellora* on the phone. |
| **Too many notifications?** | Right-click a notification → **Mute … on the PC**, or Notifications → **Apps** to pick apps. They still show on the phone. |
| **Find my phone** | **Ring Phone** on the Overview, or right-click the tray icon. It rings loudly even on silent; tap **Stop** on the phone or open Tellora. |
| **Battery** | The phone's battery and 4G/5G show on the Overview. You get a notification at 15% and when fully charged. |

Phone → PC clipboard can also be made automatic with a one-time step over
USB; see "Optional: automatic phone → Mac clipboard" in
[INSTALL.md](INSTALL.md). It works the same with a PC: install Google's
**SDK Platform-Tools for Windows**, and run the `adb` command in Command
Prompt from that folder.

## If something doesn't work

- **"Computer not found" on the phone**: both devices must be on the same network,
  and the firewall must let the phone in:
  - Open **Windows Security → Firewall & network protection → Allow an app
    through firewall**. Click **Change settings**, find **Java(TM) Platform SE
    binary** / **OpenJDK Platform binary** (there may be several; tick all of
    them), and tick both **Private** and **Public**. Click **OK**.
  - Or make the hotspot network Private: click the Wi-Fi icon on the taskbar →
    the **(i)** / **Properties** of the phone's hotspot → **Network profile
    type: Private network**.
  - Some public or office Wi-Fi blocks devices from talking to each other;
    use the phone's hotspot instead.
  - Check Tellora is running on the PC (icon next to the clock).
- **No notifications pop up on the PC**: first try Tellora → **Settings →
  Notifications → Send test banner**. If nothing appears:
  - Open Windows **Settings → System → Notifications**: notifications must be
    **On**, and **Tellora** in the list below must be **On** too.
  - **Do not disturb** (Windows 11) / **Focus assist** (Windows 10) must be off.
    While it's on, banners only go to the notification center.
  - In Tellora → Settings, **Show banners for phone notifications** must be on, and the app must not
    be muted under Notifications → **Apps**.
  - Banners for a notification the phone already showed silently (no sound or
    pop-up on the phone) don't pop up on the PC either.
- **"Send to → Tellora" is missing**: Tellora → **Settings → Add to
  Send To menu again**.
- **Notifications stop after a while**: check the battery step above
  (especially on Samsung, Xiaomi, OnePlus).
- **"Port 8765 is in use"**: Tellora is already running (look for the
  tray icon), or another program uses that port.
- **Moved the Tellora folder?** Run **Tellora.cmd** once from the new
  place, then **Settings → Add to Send To menu again**, and turn **Open
  Tellora when you sign in** off and on.
- **Start over**: on the PC, Devices → **Remove…**; on the phone, **Forget this
  computer**; then pair again.
- **Windows warns or blocks Tellora every time it starts**: the files still
  carry Windows' "downloaded from the internet" mark. Tellora clears it on its
  first start; if that didn't work, delete the folder, unblock the zip
  (right-click → **Properties → Unblock → OK**) and extract it again. If the
  message says **Smart App Control** blocked it, see step 3 of the install.
- **Logs**: Settings → **Open Log Folder** (`%APPDATA%\Tellora`).

To uninstall: quit Tellora (right-click the tray icon → Quit), turn off
"Open when you sign in" in Settings first, then delete the Tellora
folder, `%APPDATA%\Tellora`, and the Tellora shortcuts on the
Desktop, in the Start menu and in `%APPDATA%\Microsoft\Windows\SendTo`.

## Limits (Android and Windows rules, not bugs)

- Call **audio** can't be moved to the PC. Android doesn't allow it for
  ordinary apps.
- For outgoing calls, the PC shows "Calling…" without a timer. Android
  doesn't tell apps when the other person picks up. The real talk time
  appears in the call history afterwards.
- Replying from the Windows notification itself isn't supported; use the
  **Notifications** screen. Clicking a banner opens Tellora.
- Screen mirroring is Mac-only for now.
- Copying on the phone needs one tap (**Send to computer**), because Android only
  lets the open app read the clipboard, unless you do the one-time USB step.
