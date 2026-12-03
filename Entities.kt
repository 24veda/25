package com.grammesh.app.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.grammesh.app.core.common.DeliveryStatus
import com.grammesh.app.core.common.DestKind
import com.grammesh.app.core.common.Direction
import com.grammesh.app.core.common.GroupStatus
import com.grammesh.app.core.common.MsgType
import com.grammesh.app.core.common.PairState

@Entity(tableName = "devices")
data class DeviceEntity(
    @PrimaryKey val deviceId: String,
    val name: String,
    val pubKey: ByteArray?,
    /** Pairwise AES key, wrapped by the Android Keystore master key. */
    val sessionKeyEnc: ByteArray?,
    val pairState: PairState,
    val sas: String?,
    val firstSeen: Long,
    val lastSeen: Long,
    val lastRssi: Int?
)

@Entity(tableName = "mesh_groups")
data class GroupEntity(
    @PrimaryKey val groupId: String,
    val name: String,
    val ownerId: String,
    val epoch: Int,
    val status: GroupStatus,
    val createdAt: Long
)

@Entity(tableName = "group_keys", primaryKeys = ["groupId", "epoch"])
data class GroupKeyEntity(val groupId: String, val epoch: Int, val keyEnc: ByteArray)

/** role: OWNER, MEMBER, INVITED */
@Entity(tableName = "group_members", primaryKeys = ["groupId", "deviceId"])
data class GroupMemberEntity(val groupId: String, val deviceId: String, val name: String, val role: String)

@Entity(
    tableName = "messages",
    indices = [Index("convId"), Index("status"), Index("expiresAt"), Index("direction")]
)
data class MessageEntity(
    @PrimaryKey val messageId: String,
    val originId: String,
    val destKind: DestKind,
    val destId: String,
    val convId: String,
    val createdAt: Long,
    val expiresAt: Long,
    val hop: Int,
    val maxHop: Int,
    val type: MsgType,
    val epoch: Int,
    val blob: ByteArray,
    val direction: Direction,
    val status: DeliveryStatus,
    /** Decrypted body re-wrapped with the Keystore key (null for relay copies and control messages). */
    val bodyEnc: ByteArray?,
    val forwardable: Boolean,
    val retryCount: Int = 0,
    val receivedAt: Long? = null,
    val category: String? = null,
    /** Deleted by the user: body scrubbed, header kept until expiry so a replay is still recognised as a duplicate. */
    val hidden: Boolean = false
)

@Entity(tableName = "message_recipients", primaryKeys = ["messageId", "deviceId"])
data class MessageRecipientEntity(val messageId: String, val deviceId: String, val acked: Boolean, val updatedAt: Long)

/** direction: SENT_TO or RECEIVED_FROM */
@Entity(tableName = "forwarding", indices = [Index(value = ["messageId", "peerId", "direction"], unique = true)])
data class ForwardingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val messageId: String,
    val peerId: String,
    val direction: String,
    val at: Long
)

@Entity(tableName = "acks", primaryKeys = ["messageId", "byDeviceId"])
data class AckEntity(val messageId: String, val byDeviceId: String, val at: Long)

@Entity(tableName = "connections")
data class ConnectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceId: String,
    val at: Long,
    val event: String,
    val detail: String
)

@Entity(tableName = "pairing_requests")
data class PairingRequestEntity(
    @PrimaryKey val deviceId: String,
    val incoming: Boolean,
    val status: String,
    val sas: String?,
    val createdAt: Long
)

@Entity(tableName = "security_events")
data class SecurityEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val kind: String,
    val detail: String
)

@Entity(tableName = "prefs")
data class PrefEntity(@PrimaryKey val key: String, val value: String)
