# Installing NotifyBridge on Windows

NotifyBridge connects an Android phone to a Windows PC. You get your phone's
notifications (with reply), incoming calls (answer and decline), the clipboard
and file transfer on the PC. Everything stays on your own Wi-Fi or your
phone's hotspot. Nothing goes through the internet or a cloud service.

**You need**
- An Android phone running Android 10 or newer
- A PC running **Windows 10 or 11** (64-bit). Nothing else to install: Java is
  included.
- Both on the **same Wi-Fi**, or the PC joined to the **phone's hotspot**

You should have two files:
- `NotifyBridge-1.0.10-Windows.zip` for the PC
- `NotifyBridge-1.0.10-Android.apk` for the phone

> **"Mac" on the phone means your PC.** The phone app was written for a Mac
> first, so it says things like *Pair with Mac* and *Send to Mac*. They all
> work with the PC; just read "Mac" as "PC".

---

## 1. Install on the PC

1. Right-click `NotifyBridge-1.0.10-Windows.zip` → **Extract All…**, and
   extract it somewhere it can stay, for example your **Documents** folder.
   You get a **NotifyBridge** folder. (Don't run it from inside the zip.)
2. Open the folder and double-click **NotifyBridge.cmd**.
3. Windows may show a blue **"Windows protected your PC"** box (SmartScreen).
   That's because the app isn't from the Microsoft Store or a known publisher.
   Click **More info**, then **Run anyway**. You only do this once.
4. **Windows Security asks about the firewall.** This one matters:
   tick **both** boxes, **Private networks** *and* **Public networks**, then
   click **Allow**.

   Why both? Your phone finds the PC by connecting to it. When the PC joins
   the phone's hotspot, Windows usually calls that network **Public**, and if
   NotifyBridge is only allowed on Private networks, the phone can't reach it.
   (The firewall box may say "Java(TM) Platform SE binary" or "OpenJDK
   Platform binary" instead of NotifyBridge. That's NotifyBridge.)

NotifyBridge's icon appears in the notification area (bottom right, next to
the clock; click the **^** arrow if you don't see it). Closing the window
keeps it running there. Right-click the icon for **Ring Phone** and **Quit**.

You only need **NotifyBridge.cmd** this once. The first time it runs,
NotifyBridge:

- adds a **NotifyBridge** shortcut to the **Desktop** and the **Start menu**
  (open it from either from now on),
- adds itself to Explorer's **Send to** menu,
- turns on **opening when you sign in to Windows**, quietly in the tray, so
  it's always ready. You can turn that off in NotifyBridge → **Settings**.

## 2. Install on the phone

1. Copy `NotifyBridge-1.0.10-Android.apk` to the phone (send it to yourself on
   WhatsApp or Telegram, use Google Drive, or plug in a USB cable), then tap it.
2. Android asks you to allow installing from this source (for example
   "Allow from Chrome"). Turn it on and tap **Install**.
   Google Play Protect may warn that the app is unknown. Tap
   **More details → Install anyway**.
3. Open **NotifyBridge**. At the top you'll see **Finish setting up**. Tap
   **Allow** on each line:
   - **Nearby devices**: lets it find your PC on the Wi-Fi
   - **Notifications**: for its status notification
   - **Notification access**: turn NotifyBridge on in the screen that opens
   - **Phone, call log and contacts**: for CallBridge
   - **Unrestricted battery use**: so Android doesn't stop it in the background

   **Samsung phones**: also open Settings → Battery → Background usage limits
   and make sure NotifyBridge is **not** in "Sleeping apps" or "Deep sleeping apps".

## 3. Pair the phone with the PC

1. Connect both to the same Wi-Fi, or turn on the phone's hotspot and join it
   from the PC (Wi-Fi icon on the taskbar).
2. On the PC: NotifyBridge → **Devices** → **Pair Phone**. A QR code appears.
3. On the phone: NotifyBridge → **Scan QR code** (it may say *Pair with
   Mac*), and point it at the PC screen.

Both show **Connected**. From now on they reconnect automatically whenever
they're on the same network. The connection is encrypted with a key that only
your two devices have.

**The phone can't connect after scanning?** The QR code contains the PC's
address. If the PC has several network adapters (VPN, Hyper-V, WSL…),
NotifyBridge may have picked the wrong one. In **Devices → This PC's
address**, choose the one for your Wi-Fi or the phone's hotspot, then
**Pair Phone** again.

---

## Using it

| | How |
|---|---|
| **Notifications** | Appear as Windows notifications. Reply or dismiss on the **Notifications** screen. |
| **Calls** | A panel appears at the bottom right of the screen: **Answer** or **Decline**. The audio stays on the phone (use its speaker or earbuds). |
| **Clipboard** | Copy on the PC, paste on the phone. Automatic. From the phone: select text → **Send to Mac** (or Share → Send to Mac). |
| **Files** | PC → phone: drag files onto the NotifyBridge window, click **Send Files…** on **File Transfer**, or in Explorer right-click files → **Send to → NotifyBridge** (on Windows 11: **Show more options** first). Phone → PC: Share → **Send file to Mac**. Files arrive in *Downloads\NotifyBridge* on the PC and *Download/NotifyBridge* on the phone. |
| **Too many notifications?** | Right-click a notification → **Mute … on the PC**, or Notifications → **Apps** to pick apps. They still show on the phone. |
| **Find my phone** | **Ring Phone** on the Overview, or right-click the tray icon. It rings loudly even on silent; tap **Stop** on the phone or open NotifyBridge. |
| **Battery** | The phone's battery and 4G/5G show on the Overview. You get a notification at 15% and when fully charged. |

Phone → PC clipboard can also be made automatic with a one-time step over
USB; see "Optional: automatic phone → Mac clipboard" in
[INSTALL.md](INSTALL.md). It works the same with a PC: install Google's
**SDK Platform-Tools for Windows**, and run the `adb` command in Command
Prompt from that folder.

## If something doesn't work

- **"Mac not found" on the phone**: both devices must be on the same network,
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
  - Check NotifyBridge is running on the PC (icon next to the clock).
- **No notifications pop up on the PC**: check **Settings → System →
  Notifications** in Windows: notifications must be on, and **Do not disturb**
  / **Focus** off. They may appear under the name "Java" or "OpenJDK".
- **"Send to → NotifyBridge" is missing**: NotifyBridge → **Settings → Add to
  Send To menu again**.
- **Notifications stop after a while**: check the battery step above
  (especially on Samsung, Xiaomi, OnePlus).
- **"Port 8765 is in use"**: NotifyBridge is already running (look for the
  tray icon), or another program uses that port.
- **Moved the NotifyBridge folder?** Run **NotifyBridge.cmd** once from the new
  place, then **Settings → Add to Send To menu again**, and turn **Open
  NotifyBridge when you sign in** off and on.
- **Start over**: on the PC, Devices → **Remove…**; on the phone, **Forget this
  Mac**; then pair again.
- **Logs**: Settings → **Open Log Folder** (`%APPDATA%\NotifyBridge`).

To uninstall: quit NotifyBridge (right-click the tray icon → Quit), turn off
"Open when you sign in" in Settings first, then delete the NotifyBridge
folder, `%APPDATA%\NotifyBridge`, and the NotifyBridge shortcuts on the
Desktop, in the Start menu and in `%APPDATA%\Microsoft\Windows\SendTo`.

## Limits (Android and Windows rules, not bugs)

- Call **audio** can't be moved to the PC. Android doesn't allow it for
  ordinary apps.
- For outgoing calls, the PC shows "Calling…" without a timer. Android
  doesn't tell apps when the other person picks up. The real talk time
  appears in the call history afterwards.
- Replying from the Windows notification itself isn't supported; use the
  **Notifications** screen. Clicking a notification opens NotifyBridge.
- Screen mirroring is Mac-only for now.
- Copying on the phone needs one tap (**Send to Mac**), because Android only
  lets the open app read the clipboard, unless you do the one-time USB step.
