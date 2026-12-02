# Installing NotifyBridge

NotifyBridge connects an Android phone to a Mac. You get your phone's
notifications (with reply), incoming calls (answer and decline), the clipboard
and file transfer on the Mac. Everything stays on your own Wi-Fi or your
phone's hotspot. Nothing goes through the internet or a cloud service.

**You need**
- An Android phone running Android 10 or newer
- A Mac running macOS 14 (Sonoma) or newer
- Both on the **same Wi-Fi**, or the Mac joined to the **phone's hotspot**

You should have two files:
- `NotifyBridge-1.0-macOS.zip` for the Mac
- `NotifyBridge-1.0-Android.apk` for the phone

---

## 1. Install on the Mac

1. Double-click `NotifyBridge-1.0-macOS.zip`. You get **NotifyBridge.app**.
2. Drag **NotifyBridge.app** into your **Applications** folder.
3. Open it. macOS says it *"can't verify"* the app. That's because it isn't
   distributed through Apple. Click **Done** (not "Move to Trash").
4. Open **System Settings → Privacy & Security**, scroll down, and click
   **Open Anyway** next to the NotifyBridge message. Confirm with your
   password. You only do this once.
5. When NotifyBridge asks:
   - **Notifications**: click **Allow**, so phone notifications show as banners.
   - **Local network** (if asked): click **Allow**.
   - **Clipboard / paste access** (the first time you copy something): choose
     **Allow**. To stop being asked, set NotifyBridge to *Always Allow* in
     System Settings → Privacy & Security.

Optional: in NotifyBridge → **Settings**, turn on **Open NotifyBridge at login**.
A small phone icon in the menu bar shows the connection status.

## 2. Install on the phone

1. Copy `NotifyBridge-1.0-Android.apk` to the phone (send it to yourself on
   WhatsApp or Telegram, use Google Drive, or use NotifyBridge's own file
   transfer later), then tap it.
2. Android asks you to allow installing from this source (for example
   "Allow from Chrome"). Turn it on and tap **Install**.
   Google Play Protect may warn that the app is unknown. Tap
   **More details → Install anyway**.
3. Open **NotifyBridge**. At the top you'll see **Finish setting up**. Tap
   **Allow** on each line:
   - **Nearby devices**: lets it find your Mac on the Wi-Fi
   - **Notifications**: for its status notification
   - **Notification access**: turn NotifyBridge on in the screen that opens
   - **Phone, call log and contacts**: for CallBridge
   - **Unrestricted battery use**: so Android doesn't stop it in the background

   **Samsung phones**: also open Settings → Battery → Background usage limits
   and make sure NotifyBridge is **not** in "Sleeping apps" or "Deep sleeping apps".

## 3. Pair the phone with the Mac

1. Connect both to the same Wi-Fi, or turn on the phone's hotspot and join it
   from the Mac.
2. On the Mac: NotifyBridge → **Devices** → **Pair Phone**. A QR code appears.
3. On the phone: NotifyBridge → **Scan QR code**, and point it at the Mac screen.

Both show **Connected**. From now on they reconnect automatically whenever
they're on the same network. The connection is encrypted with a key that only
your two devices have.

---

## Using it

| | How |
|---|---|
| **Notifications** | Appear as Mac banners. Reply or dismiss from the banner or the Notifications screen. |
| **Calls** | A panel appears on the Mac: **Answer** or **Decline**. The audio stays on the phone (use its speaker or earbuds). |
| **Clipboard** | Copy on the Mac, paste on the phone. Automatic. From the phone: select text → **Send to Mac** (or Share → Send to Mac). |
| **Files** | Mac → phone: drag files onto **File Transfer**. Phone → Mac: Share → **Send file to Mac**. Files arrive in *Downloads/NotifyBridge* on both. |

## If something doesn't work

- **"Mac not found"**: both devices must be on the same network. Some public
  or office Wi-Fi blocks devices from talking to each other; use the phone's
  hotspot instead. Check NotifyBridge is open on the Mac (menu-bar icon).
- **Notifications stop after a while**: check the battery step above
  (especially on Samsung, Xiaomi, OnePlus).
- **Start over**: on the Mac, Devices → Remove…; on the phone, **Forget this
  Mac**; then pair again.

## Limits (Android and macOS rules, not bugs)

- Call **audio** can't be moved to the Mac. Android doesn't allow it for
  ordinary apps.
- For outgoing calls, the Mac shows "Calling…" without a timer. Android
  doesn't tell apps when the other person picks up. The real talk time
  appears in the call history afterwards.
- Copying on the phone needs one tap (**Send to Mac**), because Android only
  lets the open app read the clipboard. *Advanced:* with a computer and USB
  debugging, `adb shell pm grant com.notifybridge.android android.permission.READ_LOGS`
  makes it automatic (then allow **Display over other apps** in the app's setup card).
