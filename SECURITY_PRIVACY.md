# Security and privacy
## Crypto (standard JCA primitives only)
AES-256-GCM · ECDH P-256 · HKDF-SHA256 · HMAC-SHA256 · SHA-256. No custom algorithms.
- Identity: random 8-byte device ID + EC key pair generated on the phone. The private key is stored wrapped by a non-exportable
  Android Keystore AES-GCM key. Pairwise keys, group keys and decrypted message bodies are stored wrapped the same way.
- Pairing: both phones show a 6-digit Short Authentication String derived from both public keys and IDs. The user must compare
  it. The responder must press Approve; the requester sees the code under Nearby and should revoke on mismatch.
- Replay/duplicates: unique message IDs kept until expiry (user-deleted messages keep a scrubbed header row), timestamp skew limit
  (5 min), max TTL 7 days, hop limit ≤ 8.
- Revocation: key deleted, device removed from owned groups, group key rotated. Revoked devices are blocked from re-pairing.
- Logs and the security-event table never contain keys, plaintext or message bodies. `allowBackup=false`; DB/prefs excluded from backup.

## What an observer or relay can see
Headers: origin, destination ID, timestamps, hop counts, message type, size. Not the content. Phones that relay your messages learn
that you communicate with the destination.

## Limitations of the design
- A revoked/removed device keeps messages it already received; it cannot read later group messages.
- Group ACKs use the shared group key, so a group member could forge another member's acknowledgement.
- Group messages that arrive before a key update are kept only as relay copies and are not retroactively decrypted.
- Pairing needs one in-person encounter; the 6-digit comparison is only as strong as the users' diligence.
- This code has had no independent security review.

## Privacy
No GPS, no contacts, no unrelated Bluetooth devices stored, no analytics, no network access (the app declares no INTERNET
permission). Discoverability is user-controlled. Delete conversation / Delete local data are in the app.
