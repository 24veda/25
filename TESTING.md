# Testing guide
**Status of every test below: NOT TESTED.** Update the Result column only after running it on real phones. Record phone models and Android versions.

## Setup
2 phones for tests 1–11, 3 phones (A, B, C) for store-and-forward. Android 8+ with BLE. Install the debug APK on all.

## Direct messaging (2 phones)
Nearby → Request pairing on A; approve on B; confirm identical 6-digit codes; Home → Start mesh on both; send a message in Chats; wait up to ~1 min.
Expect on A: *Waiting for device* → *Sent to direct device* → *Acknowledged*. On B: message appears.

## Store-and-forward (3 phones)
1. While all three are together, pair A↔B, B↔C and A↔C (needed so A holds C's key).
2. Move A and C out of Bluetooth range of each other, B between them (or A and C far apart, B carries it). Stop the mesh on C.
3. A sends a message to C. A shows *Waiting for device*, then *Received by relay* when B is in range (B stored it).
4. Start the mesh on C near B. B's Message centre → *Forwarded*. C shows the message.
5. Move B back near A: A shows *Acknowledged* only once the ACK has travelled back.
Expect: A never shows *Acknowledged* before step 5.

## Test matrix
| # | Test | How | Result |
|---|---|---|---|
| 1 | First installation | Fresh install, welcome → setup | NOT TESTED |
| 2 | Device identity creation | Create identity; Settings shows ID | NOT TESTED |
| 3 | Permission handling | Grant/deny at Start mesh | NOT TESTED |
| 4 | BLE discovery | Nearby lists only GRAM-MESH phones | NOT TESTED |
| 5 | Device approval | Approve/reject requests | NOT TESTED |
| 6 | Pairing | Matching 6-digit code | NOT TESTED |
| 7 | Direct message | A→B | NOT TESTED |
| 8 | Message reception | B shows message | NOT TESTED |
| 9 | Acknowledgement | A reaches *Acknowledged* | NOT TESTED |
| 10 | Offline message creation | Send with B out of range → *Waiting* | NOT TESTED |
| 11 | Store-and-forward | Three-phone procedure | NOT TESTED |
| 12 | Duplicate prevention | Same message via two relays appears once | NOT TESTED |
| 13 | Expired rejection | Set expiry 1 h, wait/adjust clock; Diagnostics shows EXPIRED_REJECTED | NOT TESTED |
| 14 | Hop limit | Set hop limit 1, chain A-B-C: C must not receive | NOT TESTED |
| 15 | Group messaging | Create, invite, join, send, n/m acks | NOT TESTED |
| 16 | Unauthorised device rejection | Unpaired phone cannot inject; UNAUTHORISED_SENDER logged | NOT TESTED |
| 17 | Device revocation | Revoke; no more exchange; group key rotates | NOT TESTED |
| 18 | App restart | Force-stop, reopen; mesh resumes if enabled | NOT TESTED |
| 19 | Database persistence | History survives restart/reboot | NOT TESTED |
| 20 | Bluetooth disabled | Dashboard shows BLUETOOTH DISABLED; no silent enable | NOT TESTED |
| 21 | Permission denied | PERMISSION REQUIRED state, app still usable offline | NOT TESTED |
| 22 | Device disconnection | Walk away mid-exchange; retry later | NOT TESTED |
| 23 | Background restrictions | Screen off 30 min with/without battery exemption | NOT TESTED |
| 24 | Battery-saving behaviour | Measure drain with mesh on | NOT TESTED |
| 25 | Integrity verification | Needs a modified build that flips a payload byte; INTEGRITY_FAILURE logged | NOT TESTED |
