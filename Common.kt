package com.grammesh.app.core.common

import android.util.Base64
import java.security.SecureRandom

private val rng = SecureRandom()

/** 8 random bytes as 16 hex chars. Used for device, group and message IDs. */
fun newId(): String = ByteArray(8).also { rng.nextBytes(it) }.toHex()
fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
fun ByteArray.b64(): String = Base64.encodeToString(this, Base64.NO_WRAP)
fun String.fromB64(): ByteArray = Base64.decode(this, Base64.NO_WRAP)
fun nowMs(): Long = System.currentTimeMillis()
fun cleanName(s: String): String = s.filter { !it.isISOControl() }.trim().take(32).ifBlank { "Unnamed" }

object PrefKeys {
    const val DEVICE_ID = "device_id"
    const val NAME = "display_name"
    const val DISCOVERABLE = "discoverable"
    const val EXPIRY_H = "expiry_hours"
    const val MAX_HOPS = "max_hops"
    const val ONBOARDED = "onboarded"
    const val NOTIFY = "notify"
    const val MESH_ON = "mesh_on"
}

object Limits {
    const val MAX_FRAME = 16 * 1024
    const val MAX_BLOB = 8 * 1024
    const val MAX_TEXT_CHARS = 1000
    const val MAX_ABS_HOPS = 8
    const val MAX_TTL_MS = 7L * 24 * 3600 * 1000
    const val SKEW_MS = 5 * 60 * 1000L
    const val MAX_PENDING_PAIR_REQUESTS = 10
    const val DEFAULT_EXPIRY_H = 24
    const val DEFAULT_MAX_HOPS = 4
}

enum class DeliveryStatus(val label: String, val meaning: String) {
    CREATED("Created", "The message object was created."),
    STORED_LOCALLY("Stored locally", "Saved in a phone's local database (also used for relay copies held on behalf of others)."),
    WAITING_FOR_DEVICE("Waiting for device", "Stored on this phone. It will be sent when a paired GRAM-MESH phone comes into range."),
    SENT_TO_DIRECT_DEVICE("Sent to direct device", "Handed to a phone that is itself a recipient. This is NOT a delivery confirmation until an acknowledgement returns."),
    RECEIVED_BY_RELAY("Received by relay", "An intermediate phone confirmed it stored the message for forwarding. This does NOT mean the destination has it."),
    FORWARDED("Forwarded", "This phone passed on a message that was not addressed to it."),
    RECEIVED_BY_DESTINATION("Received by destination", "This phone is the destination and decrypted the message successfully."),
    ACKNOWLEDGED("Acknowledged", "A verified, decrypted acknowledgement came back from the destination."),
    EXPIRED("Expired", "Expired before a verified acknowledgement. It is no longer forwarded. Delivery is unknown."),
    FAILED("Failed", "The message could not be created or encrypted.")
}

enum class MsgType { TEXT, EMERGENCY, ACK, GROUP_INVITE, GROUP_JOIN, GROUP_KEY_UPDATE }
enum class Direction { OUT, IN, RELAY }
enum class DestKind { DEVICE, GROUP }
enum class PairState { REQUEST_SENT, REQUEST_RECEIVED, APPROVED_SEND_PENDING, PAIRED, REJECTED, REVOKED }
enum class GroupStatus { INVITED, JOINED, LEFT }

enum class EmergencyCategory(val label: String) {
    FLOOD("Flood information"),
    ROAD("Road obstruction report"),
    SHELTER("Shelter information"),
    MEDICAL("Medical assistance request"),
    GENERAL("General emergency information"),
    COMMUNITY("Community safety message")
}
