# NotifyBridge Protocol — v1

The wire protocol between the Mac app (server) and the Android app (client).
Both implementations must match this document:

- Android: `android/app/src/main/java/com/notifybridge/android/networking/Protocol.kt`
- macOS: `macos/MyApp/Protocol/Envelope.swift`

## Transport

| | |
|---|---|
| Server | **Mac**: `NWListener` + `NWProtocolWebSocket`, all interfaces |
| Client | **Phone**: Ktor CIO WebSocket client in `BridgeService` |
| Port | `8765` |
| Path | `/notifybridge` (the Mac accepts any path) |
| URL | `ws://<mac-address>:8765/notifybridge` |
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

> **Security:** v1 is plain, unauthenticated `ws://`, for development only.
> Pairing (QR code, device keys) and `wss://` with certificate pinning are
> planned. Until then, anyone on the hotspot can connect.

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

## Connection lifecycle

```
Phone (client)                         Mac (server)
 |------ WebSocket upgrade ------------>|
 |------ hello ------------------------>|   both sides send hello at once
 |<----------------- hello -------------|
 |                                      |
 |<----------------- ping (every 15 s) -|
 |------ pong (re=ping.id) ------------>|
```

- Each side counts as **connected** once it receives the other's `hello`.
  Without one within **8 s**, it closes the connection.
- The Mac sends `ping` every **15 s**. If a ping still has no `pong` after
  **10 s**, the Mac treats the connection as dead.
- The phone also sends WebSocket-level pings every 15 s (Ktor), which the
  Mac's WebSocket layer answers on its own.
- On failure the phone retries with backoff: 1, 2, 4, 8, then every 15 s,
  searching for the Mac each time. The Mac keeps listening.

## Message types (implemented)

### `hello` — both directions

```json
"payload": {
  "deviceName": "Galaxy S24",
  "model": "samsung SM-S921B",
  "platform": "android",
  "appVersion": "1.0",
  "capabilities": []
}
```

| Field | Type | Meaning |
|---|---|---|
| `deviceName` | string | Name the user gave the device. |
| `model` | string | Hardware model. |
| `platform` | string | `"android"` or `"macos"`. |
| `appVersion` | string | NotifyBridge app version. |
| `capabilities` | string[] | Features this side supports. Empty in v1; later e.g. `"notifications"`, `"clipboard"`. |

### `ping` — either direction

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
| `not_a_phone` | Sent by the Mac when a non-Android client says `hello`; the connection closes. |

## Planned message types (not implemented)

These names are reserved. Their schemas will be added here as each feature
is built.

| Phase | Types |
|---|---|
| Pairing | `pair_request`, `pair_response` |
| Status | `device_status` |
| Notifications | `notification_received`, `notification_removed`, `notification_dismiss`, `notification_reply`, `notification_action` |
| CallBridge | `incoming_call`, `call_state`, `answer_call`, `reject_call`, `end_call` |
| Clipboard | `clipboard_update` |
| Files | `file_transfer_request`, `file_transfer_progress`, `file_transfer_complete` |
