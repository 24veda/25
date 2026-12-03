# Architecture
Layers (all under `app/src/main/java/com/grammesh/app`):

| Layer | Package | Role |
|---|---|---|
| UI | `feature/*`, `ui/` | Compose screens, theme (project palette), navigation |
| ViewModel | `ui/MeshViewModel` | Exposes flows (StateFlow) and forwards user actions |
| Repository | `core/repository/MeshRepository` | All store-and-forward decisions: accept/reject/relay/ack, pairing, groups |
| BLE | `core/ble` | `BleEngine` (advertise, scan, GATT server + client), `MeshService` (foreground service), `BlePerms` |
| Protocol | `core/protocol` | `WireMessage` header, length-prefixed framing |
| Security | `core/security/KeyManager` | Keystore wrapping, ECDH+HKDF, AES-GCM, HMAC, SAS code |
| Database | `core/database` | Room v1: devices, groups, group_keys, group_members, messages, message_recipients, forwarding, acks, connections, pairing_requests, security_events, prefs |

## Transport
Every phone is both peripheral (GATT server + advertiser) and central (scanner + client). The advertisement carries the
GRAM-MESH service UUID; the 8-byte device ID is in the scan response. Only results matching both are shown, so unrelated
Bluetooth devices are never listed or stored. A phone connects out only when it has something for that peer (pairing frame or
eligible messages), writes length-prefixed frames to the RX characteristic, then reads the RECEIPT characteristic: the list of
message IDs the peer actually stored/recognised. Status changes are made only from receipts. One outgoing connection at a time;
scan duty cycle ~8 s per ~30 s; per-peer retry back-off.

## Message lifecycle
Header (visible to relays): id, origin, dest kind + id, created, expires, hop, max hop, type, key epoch. Payload: AES-256-GCM,
header bound as AAD (hop count excluded as it changes per hop). Each hop is also HMAC-authenticated with the pairwise key, so only
paired devices can inject frames.

Receiving: duplicate → ignore (but confirm) · expired/future-dated/over-TTL/bad hop → reject, log · addressed to me or my
group → decrypt, store, send ACK · otherwise store as relay copy. Forwarding: only to paired, non-revoked peers, only unexpired
messages with hop < max hop, never back to a peer already exchanged with (forwarding table), max 20 per connection.

## Statuses
WAITING_FOR_DEVICE → SENT_TO_DIRECT_DEVICE or RECEIVED_BY_RELAY (receipt from that peer) → ACKNOWLEDGED (verified, decrypted ACK
from the destination). FORWARDED = relay copy passed on. RECEIVED_BY_DESTINATION = shown on the destination's own copy. EXPIRED /
FAILED as named. CREATED and STORED_LOCALLY exist in the enum; messages are written directly as WAITING_FOR_DEVICE, and
STORED_LOCALLY is used for relay copies.

## Groups
Owner creates a group (random 256-bit key, epoch 1) and invites **paired** devices via encrypted direct messages. The invitee must
accept (GROUP_JOIN back to the owner). Removing a member (or revoking a device) rotates the key (epoch+1) and sends it only to
remaining members. Group delivery is shown as "n/m acknowledged".

## Background
`MeshService` is a user-visible foreground service (type connectedDevice). `CleanupWorker` (WorkManager, 6 h) marks expired
messages and purges stale data without using the radio.
