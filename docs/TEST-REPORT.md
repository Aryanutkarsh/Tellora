# Tellora aggressive test campaign — 2026-12-04

Devices: Galaxy S24 (SM-S921E, Android 17, `com.tellora.android` 2.0.2 release, versionCode 14) over USB,
and the Mac app from `/Applications/Tellora.app` (2.0.2). Both were on the same Wi-Fi (a shared /21 network:
phone 10.104.218.183, Mac 10.104.218.184). **Another computer on that network (10.104.219.115) also listens
on port 8765.**

How things were observed:
- Phone: `adb logcat -s Tellora` and system logcat.
- Mac: `log stream --predicate 'subsystem == "com.tellora.mac"'`. This shows the Mac app's own log lines
  (connections, files, clipboard, notifications). **I did not look at the Mac UI.**

## Results

| Test | Result | Key numbers |
|---|---|---|
| 1a Wi-Fi off/on ×20 (gaps 3/8/15/30 s) | **Partial** | 20/20 reconnected. Time from Wi-Fi on to "Connected": min 4.5 s, avg 7.5 s, median 6.5 s, max 17.0 s. 2 runs over 10 s (15.5 s, 17.0 s), both because a different computer answered first (Bug 4). Time from Wi-Fi off: 8.6–47 s, which includes the off gap. |
| 1b Wi-Fi off/on during a 300 MB Mac → phone transfer | **Fail** | 2 of 2 tries failed (8 s outage and 45 s outage). The connection came back, but the Mac marked the transfer failed (`NWError 89`) and never re-offered it. Nothing resumed and nothing restarted (Bug 1). |
| 1c Airplane mode on/off during the same transfer | **Fail** (transfer) / Pass (link) | Reconnected 7.5 s after airplane mode went off; Wi-Fi came back on by itself. The transfer failed the same way as 1b. |
| 1d 10 min idle, screen off | **Partial** | 2 × 10 min: no disconnects on either side, and no Tellora log lines at all. But both times the screen came back on about 3 s after `KEYCODE_SLEEP` (system log: `wakeUp ... (tap) ... sec_touchscreen`), so this was not a true screen-off test. |
| 2a Notification flood | **Pass** (phone side) | Burst: 300 posts in 56 s. Android only keeps 50 per app (`Package has already posted or enqueued 50 notifications`), so 251 were rejected by Android. The Mac logged 49 `Posted` (all of them; the 50th was the system's group summary, which Tellora doesn't forward by design). Rolling run: 300 posts and 300 removals; the Mac logged 300 `Posted` and 301 `Removed`, ending with "0 left". No crash, no ANR, listener stayed connected. Phone Java heap PSS 3.1 → 20.2 MB right after, then 5.5 MB after GC. Mac RSS 35.8 → 53.6 MB. |
| 2b 1 GB file | **Pass** | SHA-256 matches. 94.6 s from "Receiving" to "Saved", so **10.8 MiB/s** end to end, including the phone's hash check and its copy into MediaStore. A 300 MiB file with no disruption took 24.4 s (**12.3 MiB/s**), SHA matches. |
| 2b 50 small files (1–200 KB) back to back | **Pass** | 50 separate sends queued in 1 s, all 50 saved within 7 s, all 50 SHA-256 match. |
| 2b 0-byte file | **Pass** | Saved, SHA matches (empty hash). |
| 2b Names: emoji, Hindi, spaces and `#&()` | **Pass** | `tt-emoji-😀🚀.txt`, `tt-हिंदी-फ़ाइल.txt` and `tt-with spaces and #&().txt` were saved with exact names, and the SHAs match. |
| 2b Same name twice | **Pass** | Saved as `tt-dup.txt` and `tt-dup (1).txt`, with the right content in each (SHAs match). |
| 2c Clipboard 200,000 chars | **Pass** | Phone: `Clipboard set from Mac (200000 chars)`, about 0.6 s after `pbcopy`. |
| 2c Clipboard 200,001 chars | **Pass** | The Mac refused it (`Clipboard text too long to sync`), and nothing was sent. |
| 2c 30 copies 0.3 s apart | **Pass** | 20 of 30 sent, because the Mac polls every 0.5 s and merges copies in between. The last value (309 chars) arrived. No crash. |
| 2c Extra: 150,003 emoji characters | **Fail** | The Mac sent it, and the phone silently refused it (Bug 5). |
| 2d Ring Phone spam | Skipped | Can't be triggered without the Mac UI. |
| 3a Doze (force-idle, unplugged), 5 min | **Pass** | 5 notifications reached the Mac about 0.6 s after posting. 5 clipboard copies reached the phone in 0.25–0.5 s. No disconnects. |
| 3a Restricted standby bucket | **Skipped (n/a)** | `set-standby-bucket restricted` had no effect. The bucket stayed 5 (EXEMPTED), because Tellora is on the user's battery-optimization allowlist (`user,com.tellora.android`). |
| 3b Force-stop | **Pass** | It came back by itself in about 0.1 s: Android rebinds the notification listener (`Start proc ... for bound-service ... NotifyListener`), and that starts the bridge. Reconnected 0.38 s after force-stop. With `am start MainActivity`, it reconnected in 0.3 s. |
| 3c Kill (low memory) | **Pass** (with a substitute) | `am kill` does nothing to a foreground-service process, and `kill -9` is not permitted. I used `am crash` instead. Service restart was scheduled after 1 s, the process started after 4.3 s, and it reconnected **4.45 s** after the crash. |
| 3d `adb install -r` mid-session | **Pass** | Install took 2 s. The process restarted 0.76 s after it was killed, and reconnected **1.1 s** after the kill. Pairing was kept. |
| 3e Reboot | **Pass** | Reboot sent at 03:04:47, `boot_completed` by 03:05:25, connected at 03:05:50: **63 s after the reboot command, about 25 s after boot completed**. The Mac noticed the phone was gone 29 s after the reboot. |

Memory, from start to end: phone TOTAL PSS was 43 MB at start, 56 MB before the flood, 42 MB after the flood
and transfers, and 12.6 MB after the reboot. Mac RSS was **19.7 MB → 35.8 → 53.6 (after the flood) → 37 → 57 MB at the
end**. The Mac app grew about 3× over the session and didn't go back down. It's worth watching, but I can't call it a leak from these numbers alone.

## Bugs found (most severe first)

### 1. High — A Mac → phone transfer is lost when the Wi-Fi drops; it never resumes
**What happened:** In 3 of 3 tries (Wi-Fi off 8 s, Wi-Fi off 45 s, airplane mode 20 s) during a 300 MB send,
the phone reconnected fine. But at the moment it reconnected, the Mac marked the transfer **failed** instead of
"waiting", and never offered it again. The phone keeps its transfer as "Waiting for the computer" forever, and
its partial file stays in the app cache.

Mac log (all three tries look the same):
```
02:17:25.482 [files] Sending tt-big.bin from 0
02:17:45.503 [connection] Authenticated ...'s S24 (samsung SM-S921E)
02:17:45.516 [files] Send failed: The operation couldn't be completed. (Network.NWError error 89 - Operation canceled)
02:17:45.526 [connection] Connection from 10.104.218.183 closed before authenticating: A message failed to decrypt. ...
```
Phone log: `Receiving tt-big.bin from 0` → `WebSocket closed ... CLOSED_ABNORMALLY` → `Connected to ...`. There is
no second `Receiving` line and no `Saved`.

**Steps to reproduce:** Send a 300 MB file from the Mac. About 6 s in, run `adb shell svc wifi disable`, wait 8–45 s,
then run `svc wifi enable`.

**Likely cause** (from reading the code):
- `macos/Tellora/Networking/ConnectionManager.swift:398-400` (`becomeCurrent`): the new connection closes the
  old one. The file send still waiting on the old connection then fails with `NWError 89`.
- `macos/Tellora/Services/FileTransferService.swift:261-263`: that error isn't `TransferError.disconnected` or
  `CancellationError`, so it goes to the catch-all branch and becomes `.failed`.
- `ConnectionManager.swift:256-260`: a session that was *replaced* returns early, so
  `files.phoneDisconnected()` is never called for it. The transfer never gets marked `.waiting`.
- `FileTransferService.swift:175`: `phoneConnected()` → `runQueue()` sees the old `queueTask` still set and
  does nothing.

  Bug 2 makes this happen every time, because the Mac never notices the old connection is dead before the
  phone comes back.

### 2. Medium — The Mac can't notice a dead phone while a file is being sent
**What happened:** When the phone was idle, the Mac noticed it was gone in about 30 s (`Session ... ended: The phone
stopped responding`, 29 s after the reboot). During a transfer, the Wi-Fi was off for 45 s and the phone took
68 s to come back. In all that time the Mac logged **no** "Session ended". The old session was still current
when the phone reconnected.

**Likely cause:** `ConnectionManager.swift:438-450` (`heartbeatLoop`) checks the pong timeout only *after*
`try await sendSealed(.ping, ...)` returns. That send waits for `NWConnection`'s `.contentProcessed`
(`PhoneConnection.swift:55-58`). With the TCP send buffer full of file data going to a peer that has vanished, it
never completes, so the heartbeat stalls. This also means the Mac UI likely shows "Connected" with a
frozen progress bar during an outage (I didn't check the UI).

### 3. Medium — "Open With → Tellora" opens the Mac's Phone Screen window and starts screen mirroring
**What happened:** In 3 of 3 `open -a /Applications/Tellora.app <file>` calls, the phone started
`MirrorConsentActivity` (Android's screen-capture consent) right away. A few seconds later
`Mirroring the screen at 736x1600` was logged. The Mac's "Phone Screen" window (396×860) was open
afterwards. Sending through the **Services menu** ("Send to Phone", `NSPerformService`) did **not** do this.
```
02:23:28.326 ActivityTaskManager: START u0 {...cmp=com.tellora.android/.mirror.MirrorConsentActivity} ...
02:23:28.328 Tellora: Receiving tt-हिंदी-फ़ाइल.txt from 0
02:23:31.965 Tellora: Mirroring the screen at 736x1600
```
Someone accepted the consent on the phone each time; I didn't tap anything. After this I used the Services path
for sends, so the user wouldn't keep getting prompts.

**Likely cause:** `macos/Tellora/App/TelloraApp.swift:16` puts `.handlesExternalEvents(matching: [])` only on the
main `WindowGroup`. The `Window("Phone Screen", id: "mirror")` scene (line 19) has no such modifier, so SwiftUI
probably opens it for the file-open event. Then `Views/Mirror/MirrorWindow.swift:22-23` calls `mirror.start()`
in `onAppear`. This is my best guess and I haven't confirmed it in a debugger.

### 4. Medium/Low — Reconnect can hit another Tellora computer on the same network: a 15 s delay, and the phone's identity is sent to it
**What happened:** In 3 of the 20+ reconnects (plus once in the log from before testing), the quick check of the
last address failed while Wi-Fi was still settling. The subnet scan then found **10.104.219.115** first, which is a
different computer with port 8765 open. The session failed, and the phone backed off 15 s:
```
01:57:18.968 Connecting to ws://10.104.219.115:8765/tellora (reconnect)
01:57:19.156 Session with 10.104.219.115 failed: java.lang.IllegalStateException: A different computer answered at 10.104.219.115.
01:57:19.156 A different computer answered at 10.104.219.115. Retrying in 15s
```
This caused both runs in 1a that took more than 10 s (15.5 s and 17.0 s after Wi-Fi came on).

**Likely cause:** `android/.../networking/MacLocator.kt:31-37,49` returns the *first* host with port 8765 open, and
the Mac id is only checked after connecting (`BridgeClient.kt:426-428`). That throws an ordinary exception, so
it goes through normal backoff (`BridgeClient.kt:326-333`) instead of trying the next scan result. Also, the phone sends its
`hello` (phone UUID, device name such as "…'s S24", model) **before** it checks the Mac's id
(`BridgeClient.kt:371-377`). So any host on a shared Wi-Fi that answers on 8765 receives those details.

### 5. Low — The clipboard limit is counted differently on each side, so emoji-heavy text is silently dropped
**What happened:** I copied 150,003 characters, mostly emoji. The Mac logged `Sent clipboard to phone (150003 chars)`, but the phone
never logged `Clipboard set from Mac`.

**Cause:** The Mac checks `text.count` (graphemes) in `macos/Tellora/Services/ClipboardService.swift:126`. The phone
checks `text.length` (UTF-16 units, so each emoji counts as 2) in
`android/.../clipboard/ClipboardSync.kt:33`. The phone then returns `ok:false "Text is too long to sync."` without a log line. The Mac
probably shows it as failed in its history (not checked in the UI).

### 6. Low — Misleading messages
- `BridgeClient.kt:296`: on an ordinary Wi-Fi network (no hotspot), the phone says "Computer not found. Open Tellora
  on the computer and join this phone's hotspot." during every Wi-Fi outage.
- `ConnectionManager.swift:256-259`: a session *replaced* by a newer one is logged as
  "closed before authenticating" (and once with "A message failed to decrypt"), even though it had authenticated.

### 7. Low — Partial files from failed transfers stay on the phone
Because of Bug 1, the three failed 300 MB attempts left their partial files in the phone app's cache
(`cacheDir/partial/<id>.part`, `FileTransfers.kt:262`). Nothing deletes them unless the Mac sends
`file_cancel`, which it doesn't do here. I couldn't measure their size without `run-as` (it's a release build),
and I couldn't delete them without clearing app data, which I wasn't allowed to do.

### Other observations (not bugs)
- After the reboot, the phone logged `Clipboard watcher: no log access (device-logs prompt not allowed)`, so automatic
  phone → Mac clipboard needs the user to allow log access again after each boot.
- After the reboot, the notification listener started at 03:05:32, but `BridgeService` only started at 03:05:49, when the boot
  broadcast arrived. That is most of the 25 s between boot completing and the connection.
- Android allows only 50 notifications per app, so "300 live notifications" can't be produced from one package.
- In the middle of test 1a, `adb` lost the phone for about 10 s while its Wi-Fi was off. This was a host/USB problem, not
  the app. Wi-Fi stayed off about 50 s longer than planned. The phone reconnected 0.4 s after Wi-Fi came back on.

## Not tested / manual
- **Phone → Mac file transfer:** manual. adb can't give Tellora read access to a file.
- **Phone → Mac clipboard:** manual. It needs the app in focus or the log-reader prompt.
- **Mac UI:** banners, transfer list, clipboard history, the "Connected" indicator. I read Mac log lines only. Where
  the report says "the Mac logged …", that is the extent of the Mac-side check.
- **Ring Phone spam:** needs the Mac UI.
- **Restricted standby bucket:** Android ignored it because the app is on the battery-optimization allowlist.
- **True screen-off idle:** the screen woke itself about 3 s after each sleep key press.
- `cmd notification cancel` doesn't exist on this Android 17 build. To remove test notifications, I snoozed them
  (`cmd notification snooze --for 1800000 <key>`). The Mac logged them as removed, and the reboot cleared them for good.

## Cleanup
- Phone: 58 `tt-*` files deleted from `Download/Tellora/` through MediaStore. Only the user's
  `Tellora-2.0.2-Android.apk` is left. No `tt-*` files in `/sdcard/Download/`. No `tt-` notifications left (`cmd notification list`).
- Phone settings: Wi-Fi **on**, airplane mode off, Doze unforced (`mForceIdle=false`), `dumpsys battery reset` done,
  standby bucket unchanged (5/EXEMPTED).
- The pairing and connection are intact (connected after the reboot). The phone app was never uninstalled or cleared, and no permission was revoked.
  `adb install -r` reinstalled the same 2.0.2 APK.
- Mac: clipboard restored from the saved copy, and its SHA-1 matches the original. No `tt-*` files in `~/Downloads/Tellora/` (no
  phone → Mac transfers ran). Scratch files were deleted. The Mac Tellora app was not restarted.
- Could not clean: the partial transfer files in the phone app's cache (Bug 7).

## Fixes (2.0.3)

Mac app 2.0.3 (phone unchanged, 2.0.2), installed in `/Applications`, retested 2026-12-04 on the same S24.
Sends used the Services path (`NSPerformService("Send to Phone", …)`), except the Open With test.

**Bug 1 (transfer never resumed) and Bug 2 (dead phone not noticed mid-transfer): fixed.**
A send interrupted by a lost or replaced connection now goes to "waiting" and is offered again with the same
`transferId` on the next session. The phone answers with its partial size and sending continues from there.
Liveness is now checked every second, independent of the ping's send, and any frame from the phone counts as
an answer.

| 300 MiB Mac → phone, Wi-Fi off ~6 s in | Mac noticed the outage | Resumed from | Result |
|---|---|---|---|
| 15 s outage | 18.0 s after Wi-Fi off (`ended: The phone stopped responding`) | 47,185,920 bytes (phone: `Receiving tt-big.bin from 47185920`) | Saved, SHA-256 matches |
| 45 s outage | 11.5 s after Wi-Fi off (`ended: The phone stopped responding`) | 22,020,096 bytes | Saved, SHA-256 matches |
| 3 s outage (extra) | 6.3 s after Wi-Fi off (connection reset, `ended: The phone disconnected.`) | 15,990,784 bytes | Saved, SHA-256 matches |

The interrupted send is now logged as `Send of tt-big.bin interrupted: … NWError error 89` (info), not
`Send failed`. In the 15 s and 45 s runs, the resumed part ran at only 2–4 MiB/s: after Wi-Fi came back the
phone rejoined on 2.4 GHz (2437 MHz). After the 3 s outage, the resumed part ran at full speed (284 MB in 24.8 s).
When idle, the session stayed up with no false "ended" (pings every 15 s).

**Bug 3 (Open With started mirroring): fixed.** The "Phone Screen" scene no longer handles external events.
I ran `open -a /Applications/Tellora.app <file>` 3 times. All 3 files arrived with matching SHA-256 hashes. There were 0 `MirrorConsent` or
`Mirroring` lines in logcat, and no "Phone Screen" window appeared. A "File Transfer" (main) window was open from the
second run on. A newly opened main window starts on Overview, so someone at the Mac probably opened it; the third run did not add a window.

**Regression:** a 200 KB file sent normally arrived with a matching SHA-256, and the phone stayed connected.

**Not verified on the device:** a *replaced* session, where the phone reconnects before the Mac notices the old
connection is dead. With the faster liveness check, all three runs ended the old session first. That path now pauses the
transfers and resumes them like a disconnect, but this was checked by reading the code only.

Cleanup: every `tt-*` file was deleted from the phone (MediaStore and `rm`) and the Mac scratch directory was removed. The phone's Wi-Fi is on.

## Fixes (2.0.4)

Phone app 2.0.4 (versionCode 15, release-signed, `adb install -r`, pairing kept) and Mac app 2.0.4 in
`/Applications`, retested 2026-12-04 on the same S24. The Windows app was not changed.

**Bug 4 (another computer answers first): fixed in code; the other computer was not on the network today.**
- Identity first: the server sends its `hello` as soon as the connection opens (Mac `runSession`, and the
  frozen Windows app's `runSession` too), so the phone now reads it, checks the computer id, and only then
  sends its own `hello` and `auth`. On a wrong id it logs `Rejected <host>: a different computer answered
  (id …); closed without sending this phone's hello` and closes.
- That host is skipped for 10 minutes (`Skipping <host> for 10 min…`, then `Skipped <host>: a different
  computer answered there recently` in later scans), and the phone searches again at once. A wrong computer
  isn't counted as a failure, so there is no backoff and no `Retrying in 15s` for it.
- 10.104.219.115 didn't answer today (port 8765 timed out from both the Mac and the phone, and ping got no
  reply), so this path was checked with unit tests (`WrongHostsTest`) and by reading the code only.
- 5 Wi-Fi off (5 s) / on cycles: reconnected **8.6, 8.8, 8.0, 8.4, 9.3 s** after Wi-Fi on (all under 10 s),
  0 `Retrying in 15s`. The handshake in the new order worked with the Mac on every connection.

**Bug 5 (clipboard limit): fixed.** Both sides count 200,000 UTF-16 code units.
- 100,000 emoji (200,000 units): Mac `Sent clipboard to phone (100000 chars, 200000 UTF-16 units)`, phone
  `Clipboard set from Mac (200000 chars)` 0.7 s after `pbcopy`, Mac `Phone set its clipboard`.
- 100,001 emoji (200,002 units): the Mac refused it before sending (`Clipboard text too long to sync (200002
  UTF-16 units, limit 200000)`); nothing reached the phone. If over-long text does reach the phone, it now
  logs it and answers `clipboard_ack` `ok:false` with the reason; the Mac logs `Phone refused the clipboard: …`
  and marks the history item failed (unit test `ClipboardLimitTest`; not triggerable from the fixed Mac).

**Bug 6 (wording): fixed.** "Computer not found. Open Tellora on your computer and connect it to the same
Wi-Fi or to this phone's hotspot." No other hotspot-only text was found in the phone app's visible strings.

**Bug 7 (partial files): fixed.** A partial is deleted when its transfer is cancelled (either side), fails to
save, or fails its checksum; a `file_cancel` for a transfer the phone no longer remembers also deletes it.
On service start, partials untouched for over 24 h are deleted: `Partial files: purged 0 older than 24 h
(0 bytes), 3 recent kept` (the 3 kept are from this morning's tests and will go after 24 h). Unit tests:
`PartialFilesTest`. The cancel path was not run on the device (cancelling needs the Mac UI).

**Regression:**
- 300 KB file Mac → phone (Services path): saved, SHA-256 matches.
- 100 MiB file Mac → phone with Wi-Fi off for 6 s about 2.7 s in: the partial was kept and the send resumed
  (`Receiving tt-fix47-big.bin from 11796480`), saved, SHA-256 matches. The connection survived the toggle;
  that reconnect took 27 s, because the quick check and the nearby scan ran while Wi-Fi was still settling
  and the wider /21 scan (1,792 addresses, about 20 s) had to finish first. That's the existing scan timing,
  not the wrong-computer path.
- Clipboard Mac → phone synced (above).
- Android lint: 0 errors (46 warnings, as before). JVM unit tests: 13 passed, 0 failed.

Cleanup: both `tt-fix47-*` files deleted from the phone (MediaStore and `rm`); the Mac scratch files were
deleted; the Mac clipboard was restored to its original (empty) state. The phone's Wi-Fi is on.

## Faster reconnect (2.0.5)

Phone app 2.0.5 (versionCode 16, release-signed, `adb install -r`, pairing kept); Mac app unchanged (2.0.4).
Retested 2026-12-04 on the same S24 and Mac, on the home router network.

What changed on the phone:
- **Readiness instead of a fixed 1.5 s wait.** A network that comes up is acted on when it can carry the
  connection: Wi-Fi has a local IPv4 address in its LinkProperties *and* is the default network; the hotspot
  (`WIFI_AP_STATE_CHANGED` enabled) has an address on its swlan/ap interface. The wait is capped at 6 s. A lost
  network is checked at once. Log: `Network ready after X ms (…)`.
  On the first try, readiness was "has an IPv4 address" only. The Mac then stayed unreachable for about 2.5 s more,
  until Wi-Fi was validated and replaced mobile data as the default network (the phone's sockets aren't bound to a
  network). That version averaged 10.3 s (4.4–12.3 s), which is why the default-network condition was added.
- **The computer's address per network.** Network key = local subnet (e.g. `10.104.216.0/21`, `10.63.122.0/24`),
  taken from the local address the system routes to the computer from. Up to 8 networks, oldest dropped. Search
  order: the remembered host of every network the phone is on now (hotspot first, 1.2 s each), then the old global
  last host, then the scans. The old single `macHost` was migrated on first start (`Remembered 10.104.218.184 for
  10.104.216.0/21 (moved from the single last host)`). Forgetting the computer, or pairing a new one, clears it.
- **Second pass.** Right after a network comes up, if the quick pass finds nothing, the phone waits up to 2 s (less
  if a network becomes ready meanwhile) and runs the quick pass once more before the wide scan. A wide scan stops early
  when a network becomes ready, so the next search starts at once.

**10 Wi-Fi off/on cycles** (gaps 3, 5, 10, 20, 3, 5, 10, 20, 3, 5 s), from the `svc wifi enable` time (phone clock)
to `Connected to`:

| | min | avg | max | wide scans | any scan |
|---|---|---|---|---|---|
| 2.0.4 baseline (5 cycles + one mid-transfer reconnect) | 8.0 s | 8.6 s | 9.3 s (27 s outlier) | 1 (the outlier) | every reconnect |
| 2.0.5 final build | **3.6 s** | **4.6 s** | **7.6 s** | **0** | **0** |
| 2.0.5, same readiness rule, earlier build (2nd-pass pause not cut short) | 3.9 s | 6.6 s | 9.9 s | 0 | 0 |

Per cycle (final build): 3.62, 3.97, 4.53, 7.63, 3.98, 4.02, 4.09, 6.67, 3.90, 3.94 s. The two slow ones followed the
20 s gaps; in all ten, the connection started within 0.3 s of `Network ready`, so the rest is Wi-Fi joining and
being validated. Every reconnect went `Network ready after ~200 ms (network available: wlan0 10.104.218.183/21)` →
`Trying remembered host 10.104.218.184 for 10.104.216.0/21` → `Connecting` → `Connected`, with no scan.
While Wi-Fi was off, the quick pass logged `Second pass: …` (mobile data coming up counts as a network change);
with no local network that costs nothing but 2 s of waiting.

**Regression:**
- 150,000-byte file Mac → phone through the Services path (`NSPerformService("Send to Phone", …)`): saved, SHA-256 matches.
- Clipboard Mac → phone: phone `Clipboard set from Mac (17 chars)`, Mac `Phone set its clipboard`. The Mac clipboard was
  restored afterwards (SHA-1 matches the saved copy).
- Watchdog: after every reconnect a "network lost" (mobile data dropped) arrived while connected, so the liveness probe
  ran (`Network change (network lost): checking the connection`), and the Mac answered: no false disconnects in 10 cycles.
  A dead connection that the phone must detect itself (silence or an unanswered probe) could not be produced without
  disturbing the Mac or its network; that code is unchanged.
- Android lint: 0 errors (46 warnings, as before). JVM unit tests: 30 passed, 0 failed (17 new in `NetworkMemoryTest`:
  subnet keys, the host memory's store/lookup order/cap/encoding/migration, the readiness and second-pass rules).

**Not verified on the devices:** switching to the phone's hotspot (the Mac would have to change Wi-Fi network). The
hotspot readiness (`WIFI_AP_STATE_CHANGED` → swlan/ap address) and the per-network lookup order (hotspot first) are
covered by unit tests and code reading only.

**Note:** after `adb install -r`, Android skipped the `MY_PACKAGE_REPLACED` broadcast twice (`mBroadcastConsumerSkip`
in `dumpsys activity broadcasts`), so the bridge didn't restart by itself; `am start` of the main activity started it.
The first install of 2.0.5 restarted on its own.

Cleanup: `tt-fast205.bin` deleted from the phone (MediaStore and `rm`); the `tt-` scratch files on the Mac were deleted;
the Mac clipboard was restored. The phone's Wi-Fi is on.

## Image clipboard (phone 2.0.6, Mac 2.0.5)

Phone 2.0.6 (versionCode 17, release-signed) installed with `adb install -r`; Mac 2.0.5 quit gracefully, copied over
`/Applications/Tellora.app` with `ditto`, reopened, `pbs -update`. Tested 2026-12-04 on the S24. Both sides now
advertise `clipboard_image` in `hello.capabilities`; images go only to a side that does (the Windows app sends `[]`).

| Test | Result | Evidence |
|---|---|---|
| Mac → phone, 640×480 PNG (2,047 bytes) | **Pass** | Mac `Sent clipboard image to phone (640x480, 2047 bytes)` → phone `Clipboard image set from Mac (640x480, 2047 bytes): content://com.tellora.android.clipboard/clipboard/clip-1.png` → Mac `Phone set its clipboard to the image`. Samsung's clipboard read the URI through the clipboard grant (`IceCone: mimetype = image/png`, `queryFileSize = 2047`, clip type 2). |
| Mac → phone, 6000×6000 noise PNG (108 MB) | **Pass** | Mac `Clipboard image downscaled from 6000x6000 to 1842x1842 (10140779 bytes)` (about 4 s) → phone `Clipboard image set from Mac (1842x1842, 10140779 bytes)` → Mac ack. Connection stayed up. |
| No echo after Mac → phone | **Pass** | No `Clipboard image sent to Mac` within 10 s of either send. |
| Phone → Mac image (manual send, `am start … SEND_CLIPBOARD`, no taps) | **Pass** | With the Mac's test PNG on the phone clipboard, the phone read its content URI and sent it: `Clipboard image sent to Mac (640x480, 2047 bytes)` → Mac `Clipboard image set from phone (640x480, 2047 bytes)` → phone `Mac set its clipboard to the image`. The Mac pasteboard then held PNG (2,047 bytes, SHA-256 identical to the original) and TIFF (LZW). The Mac didn't send it back. |
| Phone → Mac image copied in another app (gallery photo → Copy) | **Manual** | Needs a copy on the phone. Expected: phone `Clipboard image sent to Mac (WxH, N bytes)` (plus `… downscaling` lines for big photos), Mac `Clipboard image set from phone (WxH, N bytes)`, phone `Mac set its clipboard to the image`. |
| Text Mac → phone (`pbcopy`) | **Pass** | Phone `Clipboard set from Mac (21 chars)`, Mac `Phone set its clipboard`. |
| Text phone → Mac (Share intent to `ClipboardSendActivity`) | **Pass** | Phone `Clipboard sent to Mac (20 chars)`, Mac `Clipboard set from phone (20 chars)`, `pbpaste` matched. |
| File Mac → phone, 150,000 bytes, Services path | **Pass** | `Sending`/`Sent tt-img206-file.bin` on the Mac, `Receiving`/`Saved` on the phone, SHA-256 matches. |

- Android lint: 0 errors (48 warnings, none in the clipboard code). JVM unit tests: 42 passed, 0 failed (12 new in
  `ClipboardImageRulesTest`: fit/downscale decisions and the 12 MiB limit, decode sizing, PNG check, SHA-256 and
  the echo guard, cache naming and rotation (newest 3, numeric order), capability parsing). Mac: builds with no
  warnings in the changed files.
- **Windows app (unchanged, read only):** it ignores the new frame safely. It never receives one (it doesn't
  advertise `clipboard_image`); and if it did, `BinaryFrame.open` consumes the `seq`, the only binary feature
  (`FileTransferService.handleBinary`) fails to decode a header without `transferId` and returns false, and the
  connection manager logs `Ignoring a binary frame`. A 12 MiB payload is also within its 16 MiB frame limit.
- **Services path note:** an `NSPerformService` helper must keep its pasteboard alive for a few seconds after the
  call returns; releasing it at once made the app read an empty pasteboard and send nothing.

Cleanup: `tt-img206-file.bin` deleted from the phone (MediaStore and `rm`) and from `~/Downloads`; the `tt-` images in
the scratch dir were deleted. The Mac clipboard was restored (SHA-1 matches the saved copy); it is 200,000 UTF-16 units,
so it also synced to the phone as text. The phone's Wi-Fi is on.

## Remote control (2.1.0)

Phone 2.1.0 (versionCode 19, release-signed, R8 on) installed with `adb install -r`; Mac 2.1.0 quit gracefully,
copied over `/Applications/Tellora.app` with `ditto`, reopened, `pbs -update`. Pairing survived both updates
(Mac log `Authenticated … (samsung SM-S921E)` right after each install). Tested 2026-12-04 on the S24 (Android 17,
SDK 37). The Mac was driven through `tellora-mac://` debug URLs (`defaults … DebugURLs -bool YES`, removed afterwards)
because I can't click; they call the same code as the buttons.

### How to use it

1. On the phone, turn on **USB debugging** (Settings → Developer options) once.
2. Plug the phone into the Mac with USB.
3. In Tellora on the Mac, click **Start Remote Control** (Overview phone card, or the Phone Screen window). The status
   reads "Plug in your phone with USB", "Allow USB debugging on the phone" or "Starting…".
4. The first time, the phone asks **"Allow USB debugging?"** for Tellora's own adb key (different from Android
   Studio's): tap **Allow** (tick "Always allow from this computer").
5. "Ready, you can unplug the cable": unplug it. **Mirror Screen** now starts with no "Start recording or casting?"
   dialog, and the window takes the mouse (click/drag = touch, right click = Back), the trackpad / wheel (scroll) and the
   keyboard (typing, ⌘V pastes the Mac clipboard, Esc = Back), plus Back / Home / Recents / Volume / Power buttons.
6. **Phone ⇄ Desktop** in the window's toolbar switches to a separate DeX-style desktop; resize the window to resize it.
7. Remote control lasts until the phone restarts (then the button comes back). Repeat from step 2.

### Phase A: helper, mirroring without consent, input

| Test | Result | Evidence |
|---|---|---|
| Start Remote Control through the **bundled, sandboxed adb** | **Pass** | With no other adb server running: Mac `adb devices: <serial> unauthorized` → (Allow tapped on the phone) → `<serial> device` 4 s later → `Started the helper on <serial> port 28074`. adb's key is in the container (`~/Library/Containers/com.tellora.mac/Data/.android/adbkey`). |
| Helper process | **Pass** | `shell 8677 1 … app_process / com.tellora.android.helper.Helper …` (parent 1: detached), logcat `Helper 2 listening on 127.0.0.1:23079 (pid …, uid 2000, SDK 37)`. Phone app: `Connected to the remote-control helper (pid …, desktop true)`; Mac `Phone helper state: ready`. |
| Wrong token | **Pass** | A client with a random token: helper `Rejected a client: wrong proof`, connection closed before anything else. |
| Mirroring with no consent dialog | **Pass** | Helper `Mirroring display 0 (1080x2340) at 736x1600`; Mac `Mirroring active: 736x1600, source helper, mode phone`; `adb logcat \| grep -i MirrorConsent`: nothing. |
| Frames reach the Mac / frame rate | **Pass** | Mac `Mirror frames: 53.9 fps, 9456 kbit/s, 736x1600` and `38.1 fps, 5836 kbit/s` while the screen was in use; 2–9 fps when still (the encoder repeats the last frame every 250 ms). |
| Input → next frame (Mac send → Mac receipt) | **Pass** | 14 samples: 4, 7, 12, 33, 45, 49, 60, 60, 63, 96, 112, 121, 126, 161 ms (one 303 ms); median about 60 ms. This includes the phone's render and encode; it measures the first frame after the input, which may not yet show the result. |
| Touch / Back on the lock screen | **Pass** | `wake`: `mWakefulness` Dozing → Awake. Swipe up: the PIN bouncer opened (a secure window, so it's black in captures). Back: lock screen again. |
| Home / Recents / Back (unlocked) | **Pass** | `mCurrentFocus`: Recents → `com.android.quickstep.RecentsActivity`; Home → `…launcher.activities.LauncherActivity`; Recents then Back → `LauncherActivity`. (One Recents press was ignored while the launcher was busy; repeated, it worked.) |
| Helper survives unplugging USB (simulated with `adb kill-server`) | **Pass** | No adb server running; over the Tellora link only: stop/start mirroring → `Mirroring active … source helper`; Recents and Home → frames 96 ms and 121 ms later. |
| Helper survives app restarts | **Pass** | After `adb install -r` of the app the new process found it again: `Connected to the remote-control helper (pid 30890 …)` with the old pid. |
| Helper gone → button back | **Pass** | `pkill` of the helper: Mac `Phone helper state: gone` (phase back to idle, so Start Remote Control shows). Started again from the Mac: `connecting` → `ready`. An older helper version after an app update: phone `The remote-control helper is version 1, this app needs 2` → `gone` with "Tellora was updated. Start remote control again." |
| Older peers | **Pass** | Mac 2.0.5 with phone 2.1.0: `Unhandled message type mirror_helper_state`, nothing else. Nothing is sent to a phone without `remote_control`; the Windows app never sees the new messages. |
| Crashes | **Pass** | `adb logcat -b crash`: nothing from Tellora. (A helper crash during development, `KeyguardManager` → "ApplicationSharedMemory not initialized" on Android 17, was fixed by asking the window manager binder directly, and commands can no longer end the helper.) |

Bugs found and fixed while testing:
- **App Nap stalled mirroring:** with no Tellora window visible, the Mac was throttled (`AppNap adapter assertion`,
  TCP switched to background), decoding fell behind and the phone dropped the link (`The computer stopped answering`),
  then took minutes to reconnect. The Mac now holds a latency-critical activity while mirroring, and drops frames its
  display layer can't take until the next key frame.
- **Start race:** the app connected before the helper's runtime was listening (`ECONNREFUSED`, then `gone`). It now
  retries for up to 10 s after `mirror_helper`.

### Phase B: desktop mode

| Test | Result | Evidence |
|---|---|---|
| Desktop display created | **Pass** | `cmd display get-displays`: `"Tellora Desktop", displayId 13 … FLAG_PRESENTATION, FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS, FLAG_TRUSTED, FLAG_OWN_DISPLAY_GROUP, FLAG_ALWAYS_UNLOCKED, FLAG_TOUCH_FEEDBACK_DISABLED, FLAG_OWN_FOCUS, real 1920 x 1200 … density 240`. |
| DeX-style desktop | **Pass** | `Display 13 windowing: display windowing mode=freeform`; home is `com.sec.android.app.launcher/com.honeyspace.dexservice.SecondaryLauncher`, which draws a DeX taskbar (Recents/Home/Back, search, app drawer, pinned apps, status icons, clock) once the display is freeform. Works while the phone is locked (always-unlocked display). |
| Apps on it | **Pass** | Tapping Calendar on the desktop → `Task{… com.samsung.android.calendar … mode=freeform}` and focus `com.samsung.android.calendar/…MainActivity` on display 13; `am start --display` of Clock → a freeform window. |
| Stream to the Mac | **Pass** | `Mirroring active: 1920x1200, source helper, mode desktop`. |
| Input on it | **Pass** | Display 13 focus: Back → `SecondaryLauncher`; Recents → `com.android.quickstep.RecentsActivity`; Home → `SecondaryLauncher`. Display 0 was not affected. |
| Resize | **Pass** | `resize?w=1000&h=700` → `Desktop display resized to 1488x1040/240, video 1488x1040`; the taskbar and icons re-laid out. |
| Switch back to Phone | **Pass** | `Capture stopped` → `Mirroring display 0`; the desktop display is gone from `get-displays` (apps on it are closed with it). |
| Global settings | **Unchanged** | `force_desktop_mode_on_external_displays=0`, `enable_freeform_support=0`, `dex_on_external_display=0`, as before. |

**DeX investigation:**
- There is no separate DeX service on One UI 9 (`service list` has no `desktopmode`); DeX lives in the launcher
  (`com.honeyspace.dexservice`: `DesktopModeTile` for Wireless DeX, `SecondaryLauncher` for other displays).
- The Wireless DeX tile starts a Wi-Fi Display (Miracast) session to a TV or monitor; it can't be pointed at an app's
  virtual display. `dex_on_external_display` concerns HDMI displays, and our display is `type VIRTUAL`.
- WMShell's desktop windowing has commands (`wm shell desktopmode …`), but `canCreateDesk` answers "Not implemented"
  on this build, and enabling it globally (`enable_freeform_support`, `force_desktop_mode_on_external_displays`,
  `persist.wm.debug.desktop_experience_devopts`) would change system settings and likely need a reboot. Not done.
- What works without any of that: `cmd window set-display-windowing-mode -d <id> 5` (freeform) on our own display.
  Samsung's `SecondaryLauncher` then becomes a DeX-style desktop with a taskbar, and apps open in resizable windows.
  This is per display, needs no reboot, changes no global setting, and disappears with the display.

### Builds and checks

- Android lint: 0 errors (48 warnings). JVM unit tests: 61 passed, 0 failed (19 new: `HelperProtocolTest` 11, with
  HMAC vectors computed independently in Python, token/port parsing and framing; `RemoteInputTest` 8, input parsing,
  clamping and video-to-display coordinate mapping).
- Mac: builds with no warnings; `codesign --verify --deep --strict` passes; `Contents/Helpers/adb` is signed with
  `app-sandbox` + `inherit`, the app has `device.usb`, `network.client`, `network.server`. **The App Sandbox stays on.**
- `dist/`: `Tellora-2.1.0-macOS.zip`, `Tellora-2.1.0-Android.apk`, `Tellora-2.0.2-Windows.zip`.

**Not verified:** a real cable unplug (simulated with `adb kill-server`); the Mac window's mouse, keyboard and toolbar
by hand (the same messages were sent through the debug URLs; the Mac also logged input coming from the open window
during the test, followed by new frames); a phone restart (the helper then has to be started again);
the Phone ⇄ Desktop toolbar switch itself (the same `mirror_start` with `mode: "desktop"` was tested).

**Known limits:** secure windows (the PIN bouncer, banking apps) are black on the Mac, as with any capture without
MediaProjection's secure flag; the desktop display's apps close when you switch back to Phone; one adb key per Mac
user is stored in Tellora's container, so the phone asks once.

Cleanup: no files were left on the phone (`/data/local/tmp/tt-helper.apk` and its log deleted); the `tt-` files in
the scratch dir were deleted; the `DebugURLs` default was removed. The phone's Wi-Fi is on and its global settings
are as they were.

## Remote control latency (2.1.1 / 2.1.2)

Phone 2.1.1 (versionCode 20) and Mac 2.1.2, tested 2026-12-04 on the S24 (Snapdragon 8 Gen 3, `c2.qti.avc.encoder`)
and a MacBook with a 60 Hz display. The user found remote control "somewhat laggy". Measured first, then changed
only what the numbers supported, each change A/B'd.

### How it was measured

- **Per-stage times.** With `mirror_start.timing` the phone stamps each frame header with its monotonic clock:
  captured (the frame's presentation time from the virtual display), encoded, received by the app from the helper,
  handed to the WebSocket. The Mac adds: delivered by the network, picked up, decrypted, enqueued, and **displayed**
  (a display link sees a new image in the layer's renderer; the time is that refresh's target timestamp).
- **Clocks.** `mirror_clock` probes (30 at start, then 5 every 10 s); the one with the shortest round trip (5–6 ms)
  sets the offset, so cross-device stages are good to about ±3 ms.
- **Input.** Each non-move input gets an `id`; the app stamps when it got it, the helper when it injected it, and
  tags the first changed frame captured after that (bigger than a repeat of a still screen).
- **Scenario** (`tellora-mac://` debug URLs, home screen only): swipe to the next home page and back, Recents, Home,
  swipe up to the app drawer, Home; 6–10 loops (50–90 s, 2,500–4,200 moving frames, 50–90 inputs per run).
- Mac: `defaults write com.tellora.mac MirrorTiming -bool YES` (with `DebugURLs`) logs one line every 5 s
  (category `mirror-timing`). Both defaults were removed afterwards.

### Baseline (2.1.0 phone / 2.1.1 Mac settings), median / 95th percentile, ms

Mac on the phone's hotspot, 10 loops:

| Stage | Median | p95 |
|---|---|---|
| capture → encoded (phone) | 26.4 | 35.2 |
| encoded → app (helper → app, localhost) | 0.4 | 1.2 |
| app → WebSocket (queue + seal) | 0.2 | 0.4 |
| WebSocket → Mac received (Wi-Fi) | 7.6 | 77.4 |
| received → main thread | 0.1 | 0.2 |
| decrypt | 0.1 | 0.2 |
| decrypted → enqueued | 0.2 | 0.4 |
| enqueued → displayed (decode + vsync, 60 Hz) | 20.5 | 29.9 |
| **capture → displayed** | **55.8** | **96.2** |
| input: Mac event → sent | 0.9 | 1.5 |
| input: sent → phone app (Wi-Fi) | 5.4 | 67.2 |
| input: app → injected | 2.6 | 4.9 |
| input: injected → changed frame captured (the phone's own UI) | 28.1 | 137.3 |
| **input: Mac event → changed frame displayed** | **111.5** | **211.6** |

63 fps while moving (the phone composes at up to 120 Hz), 11.6 Mbit/s median (24 Mbit/s peak seconds) for an
8 Mbit/s setting, 736×1600; 14 key frames in 91 s (every 5 s plus requests), **~190 KB each**.

What the numbers said:
1. **The Wi-Fi link stalls for ~90 ms every ~524 ms.** Frames arrive in clumps after nothing for 80–100 ms. A plain
   `ping` from the Mac shows the same: to the phone (3–6 ms, then 95, 72, 47 ms…) and **to the Wi-Fi router too**,
   on the hotspot and on the router network alike, so it's the Mac's Wi-Fi going off channel (512 TU period), not
   Tellora and not the phone. This is the p95 of both network stages and can't be fixed in the app.
2. The encoder took 26 ms, nearly the same at 1600 and 1280 px, so a fixed pipeline delay, not encoding work.
3. Key frames were 190 KB bursts every 5 s (and the bitrate overshot the setting by ~45 %).
4. The Mac side was fast (under 1 ms to the decoder) while its main thread was idle, but every frame waited for
   the main thread.
5. Mac → phone: 95th percentile 67 ms on a link whose round trip is 5 ms: Nagle (the Mac's socket had no `TCP_NODELAY`).
6. Display (enqueued → on screen) is about one 60 Hz refresh plus decode; the stream's SPS has
   `max_num_reorder_frames 0` / `max_dec_frame_buffering 1`, so the decoder doesn't hold frames back.

### A/B of each change (hotspot, 4–8 loops each)

| Change | Result | Kept |
|---|---|---|
| Smooth: 1280 px, 6 Mbit/s (was 1600, 8) | capture→encoded 26.1 → 23.9; 6.6 Mbit/s; key frames 140 KB | **Yes** (default) |
| Qualcomm low-latency mode (`vendor.qti-ext-enc-low-latency.enable`) | capture→encoded **23.9 → 16.7** (p95 31 → 22.5) | **Yes** |
| `KEY_OPERATING_RATE` 120 | 22.2 (no change beyond noise) | No |
| `KEY_LATENCY` 1 | 24.0 (no change) | No |
| Intra refresh over `fps` frames, no periodic key frames | **0 key-frame bursts** (key frames only on request); capture→displayed p95 71.6 → 68.6 | **Yes** |
| CBR | bitrate fell to 2.5 Mbit/s (quality loss), latency the same | No |
| `KEY_MAX_FPS_TO_ENCODER` 60 | half the frames, capture→displayed no better | No |
| Mac `TCP_NODELAY` | input sent→phone p95 **62 → 34**, event→displayed median 110 → 80 | **Yes** |
| Mac decrypt + decode off the main thread (main thread blocked 150 ms every 250 ms) | received→enqueued **15.7 / 139.8 → 0.2 / 0.6** | **Yes** |

### What changed

- **Phone encoder** (helper and MediaProjection): intra refresh when supported (no periodic key frames; otherwise
  every 10 s instead of 5 s), Qualcomm's low-latency mode on `c2.qti.*`, still `KEY_LOW_LATENCY`, no B-frames.
- **Quality: Smooth / Sharp** (Mac, default Smooth), in the Phone Screen window's ⋯ menu and Settings → Remote
  Control, sent in `mirror_start`: phone screen 1280 px / 6 Mbit/s or 1920 px / 12 Mbit/s; desktop 1920 px /
  10 Mbit/s or 2560 px / 16 Mbit/s. Changing it restarts the stream (desktop keeps its size). Checked: Smooth →
  helper `at 592x1280`, Sharp → `at 880x1920`, desktop Smooth → `Desktop display …1920x1200, video 1920x1200`.
- **Flow control** (`mirror_ack`): the Mac acknowledges frames (coalesced, ≤ 1 per 8 ms); the phone drops frames
  instead of filling the socket when its oldest unacknowledged frame is older than 400 ms (Wi-Fi stalls of 100–300 ms
  pass by themselves; 99.9 % of frames arrived within 370 ms), then restarts at a key frame, requested at once
  (at most every 500 ms). Before, only a full 3-frame queue dropped, which needs the kernel's socket buffer (up to
  MBs) to fill first; I saw it hold 80–220 KB at times.
- **Phone receive path:** the pong (and the timing probe's answer) no longer hold up the receive loop while a video
  frame owns the send lock, so input after a ping isn't delayed.
- **Mac:** `TCP_NODELAY`; after authentication a receive pump decrypts every frame in arrival order (it is the
  only one opening frames, so the sequence check holds) off the main thread; video goes straight to the decoder,
  everything else back to the main thread in order. Several frames arriving at once (after a stall) → only the
  newest is shown (DisplayImmediately). Input is sealed and queued at once instead of through a task that waited for
  each send; finger moves ≤ ~120/s with the last one always sent (it could be held until the finger lifted).
- Helper version 3: after updating the phone app, "Tellora was updated. Start remote control again."

### Before / after (same network, back to back)

The Mac had moved from the hotspot to the Wi-Fi router by then (not by me), a busier path. "Before" = the new build
switched to the 2.1.1 behaviour (1600 px / 8 Mbit/s, key frame every 5 s, no vendor low latency, no acks, Nagle,
video and input on the main thread; a temporary switch, removed afterwards). Median / p95, ms:

| | Before run 1 | Before run 2 | After run 1 | After run 2 |
|---|---|---|---|---|
| capture → encoded | 26.2 / 34.6 | 25.8 / 34.6 | 16.6 / 23.1 | 16.5 / 22.6 |
| WebSocket → Mac received | 10.5 / 120.3 | 35.4 / 446.4 | 11.4 / 116.2 | 14.4 / 165.9 |
| received → enqueued (Mac) | 0.4 / 0.9 | 0.3 / 0.9 | 0.2 / 0.6 | 0.2 / 0.6 |
| enqueued → displayed | 21.5 / 30.8 | 21.9 / 31.1 | 22.1 / 31.5 | 22.5 / 30.8 |
| **capture → displayed** | **57.7 / 181.8** | **69.6 / 403.0** | **49.3 / 161.8** | **48.6 / 174.3** |
| input sent → phone | 8.4 / 81.3 | 8.1 / 89.9 | 8.5 / 48.5 | 6.7 / 63.1 |
| **input event → displayed** | **112.9 / 262.6** | **162.4 / 231.5** | **98.2 / 227.7** | **96.1 / 228.6** |
| bitrate (median / peak s) | 8.4 / 18.0 Mbit/s | 9.1 / 22.6 Mbit/s | 6.3 / 13.6 Mbit/s | 6.7 / 13.4 Mbit/s |
| key frames | 11 in 71 s, ~190 KB | 11 in 71 s, ~190 KB | 2 (on request) | 2 (on request) |

Sharp on the same network: capture → displayed 67.3 / 305.3, 10.8 Mbit/s: fine on a good link, worse on a busy one.
The stage the app can't change (the Mac's Wi-Fi stalls) still sets the 95th percentile.

### Builds and checks

- Android lint: 0 errors (48 warnings, as before). JVM unit tests: 65 passed, 0 failed (4 new, `FrameHeaderTest`).
- Mac builds with no warnings; `codesign --verify --deep --strict` passes.
- `dist/`: `Tellora-2.1.2-macOS.zip`, `Tellora-2.1.1-Android.apk`, `Tellora-2.0.2-Windows.zip`.
- Installed: phone `adb install -r` (pairing kept, reconnected), Mac quit gracefully → `ditto` → `open` →
  `pbs -update`; the helper was restarted from the Mac (`Started the helper … port 32621`, app `Connected to the
  remote-control helper`).

**Not verified:** the Quality picker and Settings section by hand (the same setting was exercised through the
defaults the pickers write); a 120 Hz Mac display; the upgrade message from a version-2 helper (same code path as
in 2.1.0's test).

Cleanup: `DebugURLs`, `MirrorTiming` and the A/B defaults removed; the timing CSV deleted. The phone's Wi-Fi is on.
