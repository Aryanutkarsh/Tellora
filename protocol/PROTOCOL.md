# Tellora Protocol — v1

The wire protocol between the Mac app (server) and the Android app (client).
Both implementations must match this document:

- Android: `android/app/src/main/java/com/tellora/android/networking/Protocol.kt`
- macOS: `macos/Tellora/Protocol/Envelope.swift`
- Windows: `windows/src/main/kotlin/com/tellora/windows/core/Protocol.kt` (the PC plays the Mac's part)

**Renamed in 2.0.** Tellora 2.0 renamed the pairing URL scheme
(`tellora://pair`) and the WebSocket path (`/tellora`), so 2.0 doesn't pair
with 1.x builds. Two things deliberately kept their old values: the port
`8765`, and the crypto labels (`nb-auth-phone`, `nb-auth-mac`,
`nb-phone-to-mac`, `nb-mac-to-phone`), so the interop test vectors stay valid.
Don't rename them.

## Transport

| | |
|---|---|
| Server | **Mac**: `NWListener` + `NWProtocolWebSocket`, all interfaces |
| Client | **Phone**: Ktor CIO WebSocket client in `BridgeService` |
| Port | `8765` |
| Path | `/tellora` (the Mac accepts any path) |
| URL | `ws://<mac-address>:8765/tellora` |
| Frames | Text frames, UTF-8 JSON, one message per frame, max 16 MiB |

**Why the Mac is the server:** the Mac joins the phone's hotspot, and the
hotspot firewall drops connections from hotspot clients to the phone. The
phone is allowed to connect out to its clients. (Tested on the Galaxy S24,
Android 17.)

**Finding the Mac:** the phone tries the last address that worked, then
tries port 8765 on every address of its local subnets (the hotspot
interface, e.g. `swlan0`; mobile-data interfaces are skipped).

**Android 17+:** the app needs the runtime permission
`android.permission.ACCESS_LOCAL_NETWORK` ("Nearby devices") to connect to
anything on the local network.

Security (pairing, authentication, encryption) is described in
[Security](#security) below.

## Envelope

Every message has this shape:

```json
{
  "v": 1,
  "id": "6F1C2A9E-3B7D-4E0A-9C55-1D2E3F4A5B6C",
  "type": "hello",
  "ts": 1764700000000,
  "re": null,
  "payload": {}
}
```

| Field | Type | Required | Meaning |
|---|---|---|---|
| `v` | int | yes | Sender's protocol version. Currently `1`. |
| `id` | string | yes | Unique id for this message (UUID). |
| `type` | string | yes | Message type, see below. |
| `ts` | int64 | yes | Sender's clock, milliseconds since the Unix epoch. |
| `re` | string | no | `id` of the message this one answers (`pong`, `error`). |
| `payload` | object | yes | Type-specific fields. `{}` if none. |

### Rules

- The Mac treats a connection as the phone only after it sends a `hello`
  with `platform: "android"`. Until then it doesn't replace the current
  phone, so port probes can't disturb a working session. A newer phone
  connection that completes `hello` replaces the older one.
- A receiver that gets an envelope with a different `v` replies with
  `error` / `unsupported_version` and closes the connection.
- A frame that isn't a valid envelope gets `error` / `bad_message`, and the
  connection stays open.
- An unknown `type` with the right `v` gets `error` / `unknown_type` from the
  phone. The Mac ignores unknown types, so a newer phone won't break an
  older Mac.
- Unknown fields in a payload are ignored, so fields can be added without a
  version change. Removing or changing a field's meaning needs a new `v`.

## Security

### Pairing

1. On the Mac: **Devices → Pair Phone** shows a QR code:
   `tellora://pair?v=1&host=<mac-ip>&port=8765&id=<mac-id>&name=<mac-name>&secret=<base64url>`
   `secret` is 32 random bytes. The code is single use and expires after
   5 minutes or when the sheet closes.
2. The phone scans it (Google code scanner, no camera permission), connects
   to `host`, and authenticates with `mode: "pair"` using `secret` as the key.
3. On success the secret becomes the **pairing key** shared by that phone
   and Mac. The Mac stores it in the Keychain; the phone stores it encrypted
   with a non-exportable Android Keystore AES key.

### Authentication (every connection)

```
Phone                                   Mac
 |<------- hello {deviceId, nonce_m} ---|   sent as soon as the connection opens
 |-- hello {deviceId, nonce_p} -------->|   both nonces: 32 random bytes, base64
 |-- auth {deviceId, mode, proof_p} --->|   mode: "pair" | "reconnect"
 |<-------------- auth_ok {proof_m} ----|
 |<========= sealed messages ==========>|
```

- `proof_p = HMAC-SHA256(K, "nb-auth-phone" ‖ nonce_m ‖ nonce_p ‖ phoneId)`
- `proof_m = HMAC-SHA256(K, "nb-auth-mac" ‖ nonce_p ‖ nonce_m ‖ macId)`
- `‖` is byte concatenation; labels and ids are UTF-8; nonces are raw bytes.
- **Identity first.** The server (Mac, and the Windows app) sends its
  `hello` as soon as the connection opens, without waiting for the phone.
  The phone reads it and checks its `deviceId` against the paired (or QR)
  computer id **before sending anything about itself**. On a mismatch it
  closes the connection having sent nothing, skips that address for 10
  minutes and searches again at once (another Tellora computer on a shared
  Wi-Fi is not a failure and doesn't grow the backoff). Phone apps before
  2.0.4 sent their `hello` first; servers accept either order.
- The phone verifies `proof_m` before trusting the Mac.
- The Mac picks `K` by mode: the active QR secret for `pair`, the stored key
  for `reconnect`. Errors: `not_pairing` (no valid QR code), `not_paired`
  (unknown phone; the phone then forgets its pairing), `auth_failed`
  (wrong proof). Each closes the connection.
- Authentication must finish within 8 s of connecting.

### Encryption

After `auth_ok`, every message in both directions is an envelope of type
`sealed`; any other type closes the connection.

```json
{"v":1,"id":"…","type":"sealed","ts":…,"payload":{"seq":0,"box":"<base64>"}}
```

- Keys: `HKDF-SHA256(ikm = K, salt = nonce_m ‖ nonce_p, info, 32 bytes)`
  with `info = "nb-phone-to-mac"` or `"nb-mac-to-phone"`, one per direction.
- `box = AES-256-GCM(key, nonce = 0x00000000 ‖ seq as 8-byte big-endian,
  plaintext = the inner envelope's JSON)`, as ciphertext ‖ 16-byte tag, no AAD.
- `seq` starts at 0 for each direction of each connection and must arrive
  exactly in order. Gaps, repeats or failed tags close the connection.
- The inner envelope is an ordinary v1 envelope (`ping`, `pong`, `error`,
  and later the feature messages).
- Fresh nonces mean fresh keys per connection. There is no forward secrecy:
  someone who later steals `K` and recorded traffic could decrypt it.
  Adding an ephemeral X25519 exchange would fix that.

Cross-implementation test vectors: `android/app/src/androidTest/…/SecureChannelInteropTest.kt`.

## Connection lifecycle

```
Phone (client)                         Mac (server)
 |------ WebSocket upgrade ------------>|
 |<------------------------------ hello |   identity first (see Security)
 |------ hello / auth ----------------->|
 |<---------------------------- auth_ok |
 |                                      |
 |<----------------- ping (every 15 s) -|   sealed
 |------ pong (re=ping.id) ------------>|   sealed
```

- Each side counts as **connected** once authentication succeeds.
  Without that within **8 s**, it closes the connection.
- The Mac sends `ping` every **15 s**. If a ping still has no `pong` after
  **10 s**, the Mac treats the connection as dead.
- The phone also sends WebSocket-level pings every 15 s (Ktor), which the
  Mac's WebSocket layer answers on its own.
- When nothing has come from the Mac for **6 s**, or the phone's network
  changed, the phone sends a sealed `ping`. No frame within **6 s** means
  the connection is dead (so a Mac that left the network is noticed in
  about 12 s).
- **Discovery.** The Mac announces itself with Bonjour as `_tellora._tcp`
  on port 8765, TXT `id=<Mac deviceId>`, `v=1`. While looking for its
  computer the phone listens for that announcement and, at the same time,
  tries remembered addresses and scans its local subnets; whichever finds
  the paired Mac first wins. The scan covers networks that block multicast.
- **USB mode.** While a phone with USB debugging allowed is plugged into the
  Mac, the Mac runs `adb reverse tcp:8765 tcp:8765` (it watches USB for an
  interface with class 0xFF, subclass 0x42, protocol 1, and runs adb only
  then). The phone tries `127.0.0.1:8765` before anything else; the session
  is the same protocol, just over the cable. Connected over Wi-Fi, the phone
  checks for the cable every 3 s and moves to it, but not during a file
  transfer or screen sharing, and only after reading the computer's `hello`
  over the cable (sending nothing) and finding the paired Mac's id; if
  that check fails it stays on Wi-Fi and leaves the cable alone for 30 s. Unplugging closes the cable connection and the
  phone goes back to Wi-Fi or the hotspot as usual. If the cable answers but
  the session fails, the phone ignores the cable for 30 s. Wi-Fi discovery
  and the listener are unchanged.
- **Hello deadline.** The computer's `hello` must arrive within **8 s** of
  the phone starting to connect (TCP, the WebSocket upgrade and the hello
  together). An address that takes the connection but misses this is
  skipped for **1 min** and the search goes on at once. An address whose
  `hello` names a different computer is skipped for **10 min**.
- On failure the phone retries with backoff: 1, 2, 4, 8, then every 15 s,
  searching for the Mac each time. The Mac keeps listening.

## Message types (implemented)

### `hello` — both directions, unencrypted

```json
"payload": {
  "deviceId": "3F2504E0-4F89-11D3-9A0C-0305E82C3301",
  "nonce": "<32 random bytes, base64>",
  "deviceName": "Galaxy S24",
  "model": "samsung SM-S921B",
  "platform": "android",
  "appVersion": "1.0",
  "capabilities": []
}
```

| Field | Type | Meaning |
|---|---|---|
| `deviceId` | string | Stable id of the device (UUID). |
| `nonce` | string | 32 random bytes, base64, new for every connection. |
| `deviceName` | string | Name the user gave the device. |
| `model` | string | Hardware model. |
| `platform` | string | `"android"` or `"macos"`. |
| `appVersion` | string | Tellora app version. |
| `capabilities` | string[] | Optional features this side supports. Unknown values are ignored. Defined so far: `"clipboard_image"` (see [Clipboard images](#clipboard-images)); phone only: `"remote_control"` and `"desktop_mode"` (see [Remote control](#remote-control-sealed)), and `"app_update"` (2.1.11+, see [Phone app updates](#phone-app-updates-sealed)). The Mac (2.0.5+) and the phone (2.0.6+) send it; the Windows app sends `[]`. |

### `auth` — phone → Mac, unencrypted

`{"deviceId": "…", "mode": "pair" | "reconnect", "proof": "<base64>"}`

### `auth_ok` — Mac → phone, unencrypted

`{"proof": "<base64>"}`

### `sealed` — both directions, after `auth_ok`

`{"seq": 0, "box": "<base64>"}`. See [Encryption](#encryption).

### `ping` — either direction (sealed)

Empty payload. The receiver must answer with `pong`.

### `pong` — reply to `ping`

Empty payload. `re` must be the `ping`'s `id`.

### `error` — either direction

```json
"payload": { "code": "unknown_type", "message": "Unknown message type 'foo'" }
```

| Code | Meaning |
|---|---|
| `bad_message` | The frame wasn't a valid envelope. |
| `unsupported_version` | `v` isn't supported; the connection will close. |
| `unknown_type` | `type` isn't known to the receiver. |
| `not_pairing` | `auth` with `mode: "pair"` but no valid QR code is showing. |
| `not_paired` | `auth` from a phone the Mac doesn't know. |
| `auth_failed` | The proof didn't match. |
| `not_a_phone` | Sent by the Mac when a non-Android client says `hello`; the connection closes. |

## Device status (sealed)

| Type | Direction | Payload |
|---|---|---|
| `device_status` | phone → Mac | `{"battery": 0–100, "charging": bool, "plugged": bool, "network": "5G" \| "4G" \| "3G" \| "2G" \| "Wi-Fi calling" \| null, "localNetworks": ["10.38.84.0/24", …]}` |

Sent right after authentication and whenever any value changes (the phone
listens to `ACTION_BATTERY_CHANGED` and charger connect/disconnect).
`charging` means power is going into the battery; `plugged` means a charger is
connected, which can be true while `charging` is false (full, or battery
protection). `network` needs `READ_PHONE_STATE`
and is null without it.

`localNetworks` (phone 2.1.5+) lists the phone's Wi-Fi and hotspot address
ranges; it is re-sent when they change. The Mac keeps the last list, and when
no phone is connected and none of its own addresses is in any of them for
20 s, it says the phone isn't on its Wi-Fi. Ranges, not Wi-Fi names: reading
names needs Location permission on both devices.

When the Mac's own network changes while connected, it pings the phone at
once; no frame within 5 s ends the session.

## Find my phone (sealed)

| Type | Direction | Payload |
|---|---|---|
| `find_phone` | Mac → phone | `{"ring": true}` to start, `{"ring": false}` to stop |
| `find_phone_state` | phone → Mac | `{"ringing": bool}` whenever ringing starts or stops |

The phone plays the default alarm sound (`USAGE_ALARM`, which sounds in
silent and vibrate mode) with the alarm volume raised to maximum, vibrates,
and shows a notification with **Stop**. It stops on `ring: false`, on Stop,
when Tellora is opened, or after 60 s, and then restores the alarm
volume. Do Not Disturb settings that silence alarms still apply.

## Notifications (sealed)

Requires **Notification access** on the phone (Settings → Notifications →
Device & app notifications → Tellora). The phone forwards every
notification except ongoing, foreground-service, group-summary and its own.

### Notification object

```json
{
  "key": "0|com.whatsapp|1|…",
  "packageName": "com.whatsapp",
  "appName": "WhatsApp",
  "title": "Alex",
  "text": "Are we still on for 7?",
  "postedAt": 1764700000000,
  "clearable": true,
  "icon": "<base64 PNG, 96×96, or null>",
  "actions": [
    {"index": 0, "title": "Reply", "reply": true},
    {"index": 1, "title": "Mark as read", "reply": false}
  ],
  "alert": true,
  "latestMessage": "Are we still on for 7?"
}
```

| Field | Meaning |
|---|---|
| `key` | Android's notification key. Unique while the notification exists; a repost with the same key replaces it. |
| `text` | Big text if present, else text. For chats: the last 5 messages, one per line, with `Sender: ` prefixes in group chats. |
| `clearable` | False for notifications that can't be swiped away. |
| `actions[].index` | Index into the Android notification's actions; send it back in `notification_action`. |
| `actions[].reply` | The action takes free-form text. |
| `alert` | This post would alert on the phone: not "alert once", channel importance ≥ default. The Mac shows a banner when content is new or changed and `alert` isn't false. |
| `latestMessage` | Chats only: the newest message line (banner text); otherwise null. |

Muting apps is Mac-side only: the phone sends everything, and the Mac hides
apps the user turned off (no banner, not listed, not counted).

### Messages

| Type | Direction | Payload |
|---|---|---|
| `notification_list` | phone → Mac | `{"access": bool, "notifications": [Notification]}`. Sent right after authentication and when access is turned on. Replaces the Mac's whole list. |
| `notification_posted` | phone → Mac | `{"notification": Notification}`: new or updated. |
| `notification_removed` | phone → Mac | `{"key": "…"}` |
| `notification_dismiss` | Mac → phone | `{"key": "…"}`: dismiss it on the phone. |
| `notification_action` | Mac → phone | `{"key": "…", "actionIndex": 1, "text": "optional reply text"}`: runs the action; with `text`, fills its reply field. |
| `notification_action_result` | phone → Mac | `{"key", "actionIndex", "ok": bool, "message": "error or null"}`. Always sent for actions; for dismissals only on failure (`actionIndex: -1`). |

While disconnected, the phone drops updates; the next `notification_list`
brings the Mac back in sync.

## CallBridge (sealed)

Ordinary cellular calls on the phone. **Audio stays on the phone**: Android
doesn't let ordinary apps route SIM-call audio to another device.

Phone permissions (runtime): `READ_PHONE_STATE` (call state),
`READ_CALL_LOG` (numbers), `READ_CONTACTS` (names, photos),
`ANSWER_PHONE_CALLS` (answer / decline / end). The phone uses the
`ACTION_PHONE_STATE_CHANGED` broadcast and
`TelecomManager.acceptRingingCall()` / `endCall()`. These are deprecated in
favour of `InCallService` / `CallScreeningService`, which would require
Tellora to replace the phone app or the spam filter. The ringer can't be
silenced (system-only permission), and emergency calls can't be ended.

### Call object

```json
{
  "callId": "b7c9…",
  "direction": "incoming",
  "number": "+91 98765 43210",
  "name": "Alex",
  "photo": "<base64 JPEG or null>",
  "state": "ringing",
  "startedAt": null,
  "endedReason": null,
  "talkSeconds": null
}
```

| Field | Meaning |
|---|---|
| `callId` | Made up by the phone for each call. |
| `direction` | `incoming` \| `outgoing` |
| `number` / `name` / `photo` | Null when unknown or not permitted. |
| `state` | Incoming: `ringing` → `active` → `ended`. Outgoing: `dialing` → `ended`. Android only gives ordinary apps "off hook" for outgoing calls. Knowing when the other side answers needs `READ_PRECISE_PHONE_STATE`, which is signature/privileged, so outgoing calls never report `active`. |
| `startedAt` | Epoch ms (phone clock) when answered. The Mac times calls with its own clock. |
| `endedReason` | With `ended`: `missed`, `declined` (from the Mac), `no_answer` (outgoing, 0 s talk time) or `completed`. |
| `talkSeconds` | With `ended` (not for unanswered incoming): connected time from the phone's call log. The phone sends `ended` at once with `talkSeconds: null`, then about 1.5 s later a second `ended` for the same `callId` with `talkSeconds` (and `no_answer` if it was 0). The receiver updates the existing entry. |

### Messages

| Type | Direction | Payload |
|---|---|---|
| `call_access` | phone → Mac | `{"callState", "callerNumber", "callerName", "control"}`: booleans for the permissions above. Sent after authentication and when permissions change. |
| `call_state` | phone → Mac | A call object, on every change. After authentication the phone resends the current call, if any. |
| `call_action` | Mac → phone | `{"action": "answer" \| "decline" \| "end"}` |
| `call_action_result` | phone → Mac | `{"action", "ok": bool, "message": "error or null"}` |

## Clipboard (sealed)

Text, and images between sides that both advertise `clipboard_image` (see
[Clipboard images](#clipboard-images)). Text is up to **200,000 UTF-16 code units** (an emoji outside the
BMP counts as 2; Swift `text.utf16.count`, Kotlin `String.length`). The
sender doesn't send longer text; a receiver that gets it anyway answers
`clipboard_ack` with `ok: false` and a message saying it's too long.

| Type | Direction | Payload |
|---|---|---|
| `clipboard_update` | both | `{"text": "…"}` |
| `clipboard_ack` | both | `{"ok": bool, "message": "error or null"}`, `re` = the update's id |

- **Mac → phone, automatic.** The Mac polls `NSPasteboard.changeCount` every
  0.5 s while the phone is connected (no privacy prompt) and reads the text
  only when it changes. Since macOS 15.4 that read asks the user unless
  Tellora is set to Always Allow. Items with the
  `org.nspasteboard.ConcealedType` / `TransientType` / `AutoGeneratedType`
  markers (password managers) are never sent. Text already on the clipboard
  when the phone connects isn't sent.
- **Phone → Mac.** Android 10+ only lets the focused app read the clipboard.
  - *Automatic* (optional setup): the app registers a clip-changed
    listener. The system refuses it in the background and logs
    `ClipboardService: Denying clipboard access to com.tellora.android`.
    With `READ_LOGS` (granted once: `adb shell pm grant
    com.tellora.android android.permission.READ_LOGS`) the app tails
    `logcat ClipboardService:V`. On that line it opens an invisible activity
    (needs "Display over other apps" to start from the background), which
    reads the clipboard once it has focus, sends it if new, and closes. This
    is the same technique as KDE Connect. Android 13+ shows an "Allow access
    to device logs?" dialog when the reader starts. The app's own writes
    (text from the Mac) are ignored for 2 s.
  - *Manual*: the text-selection menu (`PROCESS_TEXT`, "Send to computer"),
    Share, the "Send clipboard to computer" notification button, and when the
    Tellora app gains focus.
- **No echo.** Each side remembers the last text that crossed and doesn't
  send it back. The Mac also ignores the pasteboard change made by its own write.

### Clipboard images

Images are sent only to a side whose `hello.capabilities` contains
`"clipboard_image"`; a side that didn't advertise it (the Windows app, older
apps) never receives one. They travel in a sealed
[binary frame](#binary-frames-file-data) with the header

```json
{"type": "clipboard_image", "mime": "image/png", "width": 1920, "height": 1080}
```

and the PNG bytes as the payload. Always PNG; `width` and `height` are its
pixel size.

- **Limit: 12 MiB** (12,582,912 bytes) of PNG, which keeps the frame under
  the 16 MiB WebSocket limit. A sender whose PNG is larger downscales it (by
  about √(limit / size), keeping the aspect ratio) and re-encodes, up to 6
  times; if it still doesn't fit it skips the image and logs it. A receiver
  refuses a larger payload, or one that isn't a PNG, with `ok: false`.
- **Ack.** The receiver answers with `clipboard_ack`, `re` null:
  `{"kind": "image", "ok": bool, "message": "error or null"}`. Text acks have
  no `kind`.
- **Mac → phone.** When `changeCount` changes and the pasteboard holds an
  image (`public.png`, `public.tiff`, or anything `NSImage` can read) but no
  text, the Mac sends it as PNG. Text wins when both are present. Concealed /
  transient / auto-generated items are skipped and the auto-send setting
  applies, as for text. The phone saves the PNG as
  `cache/clipboard/clip-<n>.png` (keeping the last 3), shares it through its
  FileProvider (`<package>.clipboard`) and sets
  `ClipData.newUri(…, "Image", uri)`.
- **Phone → Mac.** In the same flows as text (the invisible reader activity,
  the app gaining focus, "Send clipboard"), if the first clip item is a
  `content:` URI with an `image/*` type, the phone reads it through
  `ContentResolver`, decodes it (applying EXIF rotation) and re-encodes it as
  PNG; a PNG that already fits is sent unchanged. The Mac writes it to the
  pasteboard as PNG and TIFF.
- **No echo.** Each side remembers the SHA-256 of the last image that crossed
  in either direction (the phone also remembers the hash of the source bytes
  it re-encoded) and doesn't send it back automatically. Its own clipboard
  writes are ignored as for text: the Mac records the new `changeCount`, the
  phone ignores clipboard events for 2 s and never resends a URI from its
  own FileProvider. Text crossing clears the remembered image and vice versa.

## File transfer (sealed)

Either side can send. One outgoing transfer at a time per side; files are
streamed, never loaded whole.

### Binary frames (file data)

File data (and [clipboard images](#clipboard-images) and
[mirrored video](#screen-mirroring-sealed)) travels in **binary WebSocket frames**, encrypted with the same
keys, and sharing the **same per-direction sequence counter** as text
`sealed` messages:

```
frame     = seq (8 bytes, big-endian) ‖ AES-256-GCM(plaintext) as ciphertext ‖ tag
nonce     = 0x00000000 ‖ seq (8 bytes, big-endian)
plaintext = header length (4 bytes, big-endian) ‖ header JSON ‖ payload bytes
header    = {"type": "file_chunk", "transferId": "…", "offset": 0}
```

Binary frames before authentication close the connection. The header's
`type` says what the frame is (`file_chunk`, `clipboard_image`,
`mirror_frame`); a receiver ignores a binary frame whose header it doesn't
recognise (the frame still uses up its `seq`).

### Messages

| Type | Direction | Payload |
|---|---|---|
| `file_offer` | sender → receiver | `{"transferId", "name", "size", "mimeType"}`, and `"purpose": "app_update"` for a [phone app update](#phone-app-updates-sealed) (Mac → phone only; absent otherwise) |
| `file_accept` | receiver → sender | `{"transferId", "offset"}`: bytes already received (0 for new; more when resuming). |
| `file_chunk` (binary) | sender → receiver | 256 KiB of data at `offset`. |
| `file_progress` | receiver → sender | `{"transferId", "received"}`: acknowledgement, every 1 MiB and at the end. |
| `file_complete` | sender → receiver | `{"transferId", "sha256"}`: hex SHA-256 of the whole file. |
| `file_done` | receiver → sender | `{"transferId", "ok", "message"}`: after checking the hash and saving. |
| `file_cancel` | either | `{"transferId", "reason"}` |

- **Flow control:** the sender keeps at most 4 MiB beyond the last
  `file_progress`.
- **Order:** a chunk whose `offset` equals the bytes received so far is
  appended; an earlier one is a repeat and is ignored; a later one cancels
  the transfer.
- **Resume:** on disconnect both sides keep their state (the receiver keeps
  the partial file). After reconnecting the sender offers the same
  `transferId` again and the receiver answers with its partial size.
- **Integrity:** the receiver hashes the full file. On a mismatch it deletes
  it and sends `file_done` with `ok: false`.
- **Where files go:** Mac: `~/Downloads/Tellora/` (sandbox entitlement
  `files.downloads.read-write`; partial files live in the app container).
  Phone: `Download/Tellora/` through MediaStore (no storage
  permission; partial files in the app cache). Name clashes get " (2)" etc.
  on the Mac and MediaStore's own renaming on the phone.

## Phone app updates (sealed)

The Mac app carries the phone app (`Tellora.app/Contents/Resources/PhoneApp/`:
the APK and `version.json` with `versionName` and `versionCode`, copied in at
build time by `scripts/bundle-phone-app.sh`). When the phone's
`hello.appVersion` is older, the Mac offers to update it and, on request,
sends the APK as an ordinary [file transfer](#file-transfer-sealed) whose
`file_offer` has `"purpose": "app_update"`.

- **A phone that lists `"app_update"`** (2.1.11+) keeps the file in its app
  cache instead of Downloads. After the hash check it makes sure the file is
  Tellora (`com.tellora.android`), not older than the installed version and
  signed with the same key; otherwise `file_done` has `ok: false` and the
  reason. Then it answers `file_done` with `ok: true` and hands the file to
  Android's `PackageInstaller` as a self-update
  (`USER_ACTION_NOT_REQUIRED`, `UPDATE_PACKAGES_WITHOUT_USER_ACTION`).
  Android asks the user to confirm, and the first time to allow Tellora to
  install apps, unless it lets Tellora update itself without asking. Android
  refuses an update signed with another key, whatever the Mac sends.
- **An older phone app** ignores `purpose` and saves the file to
  `Download/Tellora/` like any other; the user opens it there with the Files
  app to install it.

Installing replaces the running app: Android stops it and starts it again
(`MY_PACKAGE_REPLACED`), so success shows on the Mac as the phone reconnecting
with the new `appVersion`.

| Type | Direction | Payload |
|---|---|---|
| `app_update_state` | phone → Mac | `{"state": "installing" \| "confirm" \| "failed" \| "cancelled", "message": "why, or null"}`. `installing`: handed to the installer. `confirm`: waiting for the user to tap Update on the phone. `failed` / `cancelled`: not installed. |

## Screen mirroring (sealed)

The Mac asks; the phone streams its screen as H.264 in binary frames. How
the phone captures depends on [remote control](#remote-control-sealed): with
its helper running, there's no dialog and the Mac can send input; without it,
the phone shows Android's screen-capture consent (every time) and it's view
only.

| Type | Direction | Payload |
|---|---|---|
| `mirror_start` | Mac → phone | `{maxSize, bitrate, fps, mode?, width?, height?, dpi?, ack?, timing?}`: long side in pixels, bits/s, frames/s. `mode` is `"phone"` (default) or `"desktop"` (helper only; `width`/`height`/`dpi` size the desktop display). `ack: true` (Mac 2.1.2+): number the frames and expect `mirror_ack` (see Flow control). `timing: true`: latency measurement (below). A second `mirror_start` while streaming switches mode or quality. |
| `mirror_stop` | Mac → phone | `{}` |
| `mirror_keyframe` | Mac → phone | `{}`: send a key frame now (after a decode error) |
| `mirror_ack` | Mac → phone | `{sn}`: every frame up to send number `sn` has arrived. Only when `mirror_start.ack` was set and frames carry `sn`; at most one every 8 ms. |
| `mirror_state` | phone → Mac | `{state, width?, height?, message?, source?, mode?}`; state is `asking`, `active`, `stopped`, `denied` or `error`; `source` is `"helper"` (no consent, input works) or `"projection"` (MediaProjection); `mode` is `"phone"` or `"desktop"`. Phones before 2.1 send neither. |

Video goes in binary frames (same format as file data) with the header
`{"type":"mirror_frame","key":bool,"pts":µs,"w":int,"h":int}` and an H.264
Annex B payload. Key frames start with the SPS and PPS. Width and height change
when the phone rotates (or the desktop is resized). With `mirror_start.ack`
the header also has `"sn"`, the phone's send number (0, 1, 2, … per
connection).

**Quality.** The Mac's Smooth (default) / Sharp setting picks `maxSize` and
`bitrate`: phone screen 1280 px at 6 Mbit/s or 1920 px at 12 Mbit/s; desktop
1920 px at 10 Mbit/s or 2560 px at 16 Mbit/s; `fps` 60. The phone accepts
480–3840 px and 1–20 Mbit/s.

**Encoder (phone 2.1.1+).** H.264, no B-frames, `KEY_LOW_LATENCY` (and
Qualcomm's vendor low-latency mode on `c2.qti.*`). If the encoder supports
intra refresh, the picture is refreshed a stripe at a time over `fps` frames
and there are no periodic key frames, so no 100–200 KB bursts; otherwise a
key frame every 10 s. Key frames are also sent on request (start, a drop,
`mirror_keyframe`). The last frame is repeated every 250 ms while the screen
is still.

**Flow control.** The phone never builds up delay: frames wait in a queue of
3 at most; when it's full, frames are dropped until the next key frame, which
is requested at once (at most every 500 ms). With `ack`, the phone also keeps
the time since its oldest unacknowledged frame under 400 ms (Wi-Fi stalls of
100–300 ms are normal and pass by themselves): past that, the
network is behind, and it drops frames instead of filling the socket, then
restarts at a key frame once the Mac has caught up. The Mac drops frames its
display layer can't take yet and asks for a key frame (at most once a
second); it decodes off its main thread, and with several frames arriving at
once (after a Wi-Fi stall) only the newest is shown.

**Latency measurement (debug).** With `mirror_start.timing`, frame headers
also carry the phone's monotonic clock (`System.nanoTime`, µs): `n` frame
number, `tc` captured, `te` encoded, `ta` received by the app from the
helper, `tw` handed to the WebSocket; and, on the first changed frame after a
`mirror_input` that has an `id`, `in` (that id), `ar` (the app got the
input) and `ij` (the helper injected it). `mirror_clock` lines the clocks up:
Mac → phone `{n}`, answered at once with `{n, t}` (phone µs); the Mac keeps
the answer with the shortest round trip. Mac: `defaults write com.tellora.mac
MirrorTiming -bool YES` logs a breakdown every 5 s (category `mirror-timing`).

## Remote control (sealed)

Only between a phone that advertises `"remote_control"` (Tellora 2.1+) and a
Mac that knows it; other peers (the Windows app, older apps) never see these
messages.

**The helper.** A separate process from Tellora's own APK, started from the
Mac over USB with adb and running as the Android shell user, which may
capture the screen without MediaProjection (`CAPTURE_VIDEO_OUTPUT`), create
trusted displays (`ADD_TRUSTED_DISPLAY`) and inject input (`INJECT_EVENTS`):

```
adb shell "pkill -f 'tellora.android.helper.Helpe[r]'; H=com.tellora.android.helper;
  CLASSPATH='<pm path com.tellora.android>' setsid nohup app_process / \"$H.Helper\" <token> <port> >/dev/null 2>&1 </dev/null &"
```

`token` is 32 random bytes as 64 hex digits, `port` a random port
(20000–45000). `setsid nohup` detaches it from the adb session, so it keeps
running after the cable is unplugged, until the phone restarts or it's told
to exit. The `pkill` ends an older helper (the class name is split so it
can't match the shell running the command).

**Phone app ↔ helper** (on the phone only): TCP on `127.0.0.1:<port>`; the
helper listens on loopback only. Handshake, both sides proving they hold the
token without sending it:

```
helper → app : "TLH1" ‖ serverNonce (32 bytes)
app → helper : clientNonce (32) ‖ HMAC-SHA256(token, "tellora-helper-client" ‖ serverNonce ‖ clientNonce)
helper → app : HMAC-SHA256(token, "tellora-helper-server" ‖ clientNonce ‖ serverNonce)
```

A wrong proof closes the connection; 5 s to finish. Then frames
`kind (1 byte) ‖ length (4, big-endian) ‖ body`: kind 1 is a JSON object
(commands `hello`, `start`, `stop`, `keyframe`, `resize`, `input`, `ping`,
`exit`; events `hello {version, desktop}`, `stream {state, width, height,
mode, displayId}`), kind 2 is video (`header length ‖ mirror_frame header ‖
Annex B`), forwarded to the Mac unchanged. The app keeps the port and token
so it finds the helper again after it restarts. Code:
`android/…/helper/HelperProtocol.kt`.

| Type | Direction | Payload |
|---|---|---|
| `mirror_helper` | Mac → phone | `{port, token}`: the Mac just started a helper; connect to it. |
| `mirror_helper_stop` | Mac → phone | `{}`: end the helper (`exit`). |
| `mirror_helper_state` | phone → Mac | `{state, desktop?, message?}`. `state`: `none` (never started), `connecting`, `ready` (connected; `desktop` says whether it can create a desktop display), `gone` (it was running but isn't reachable any more, e.g. after a restart, or it's from an older app version; `message` says what to do). Sent after authentication and on every change. |
| `mirror_input` | Mac → phone | See below. Ignored unless the helper is ready. |
| `mirror_resize` | Mac → phone | `{width, height, dpi}`: desktop mode, the window was resized; the phone resizes the display. |

`hello.capabilities` of the phone: `"remote_control"` always (2.1+);
`"desktop_mode"` when the helper was already connected and able to create a
desktop display at the time of the `hello`. `mirror_helper_state.desktop` is
the live value.

**`mirror_input`** (`kind` and its fields):

Any `mirror_input` may carry `id` (an integer) for latency measurement.

| `kind` | Fields | Meaning |
|---|---|---|
| `touch` | `action` (`down`, `move`, `up`, `cancel`), `x`, `y` | One finger. `x`, `y` are 0…1 across the video (so across the display; the Mac maps window points through the letterboxing). |
| `scroll` | `x`, `y`, `dx`, `dy` | Mouse-wheel scroll at a point, in Android scroll units (`AXIS_HSCROLL` / `AXIS_VSCROLL`; positive `dy` scrolls up, positive `dx` right). Clamped to ±10 per message. |
| `key` | `code`, `action` (`down`, `up`, `press`; default `press`), `meta?` | An Android `KeyEvent` key code (1…400), e.g. 3 Home, 4 Back, 187 Recents, 26 Power, 24/25 Volume, 66 Enter, 67 Delete, 19–22 arrows. |
| `text` | `text` | Typed into the focused field (up to 10,000 UTF-16 units). Printable ASCII, tab and newline are typed as key events; anything else is put on the phone's clipboard (as text from the Mac, so it isn't echoed back) and pasted (`KEYCODE_PASTE`). |
| `wake` | | Turns the screen on and swipes up past the lock screen. A PIN, pattern or password still has to be entered (the bouncer is a secure window, so it shows black on the Mac). |

**Desktop mode** (`mirror_start` with `mode: "desktop"`): the helper creates
a new virtual display (public, presentation, own content only, touch,
system decorations, trusted, own display group, always unlocked, own focus)
of `width`×`height` at `dpi`, the system puts its secondary-display home on
it (on Samsung: `com.honeyspace.dexservice.SecondaryLauncher`), and that
display is streamed instead of the phone's screen. Input goes to that
display. Switching back to `"phone"` removes the display and the apps on it.

## Planned message types (not implemented)

These names are reserved. Their schemas will be added here as each feature
is built.

| Phase | Types |
|---|---|
| Status | `device_status` |
