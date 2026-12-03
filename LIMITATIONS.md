# Known limitations
- **Not compiled or run** by the author of this tree; first build may need fixes. No APK included.
- **No multi-phone testing performed.** Nothing here claims a test passed.
- Not guaranteed delivery, unlimited range or continuous connectivity. Only GRAM-MESH phones with Bluetooth on, permissions granted
  and the app/service alive take part.
- Latency is tens of seconds to minutes because of duty-cycled scanning; both phones must overlap in range during a scan window.
- Android restricts background Bluetooth; OEM battery managers may kill the service. The app works (store, read, queue) without it.
- Phones differ in BLE advertising/GATT support; the app uses a single outgoing connection and reports capability in Diagnostics.
- Pairing with the final destination is required before sending to it (keys are pairwise); relays only need to be paired with their neighbours.
- Manufacturer ID 0xFFFF (test ID) is used in the scan response; a production build should register a proper identifier.
- Android 11 and older need the Location permission and system Location switch for BLE scanning (never read or stored).
- Receipts prove a peer stored a message, not that the peer's user saw it.
- Not implemented: Room migration tests, instrumented/unit tests, release signing, localisation, multi-device group member discovery beyond the owner's member list, retroactive decryption of early group messages.
