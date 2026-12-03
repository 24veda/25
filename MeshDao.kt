package com.grammesh.app.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.grammesh.app.core.common.DeliveryStatus
import kotlinx.coroutines.flow.Flow

private const val PENDING = "('CREATED','STORED_LOCALLY','WAITING_FOR_DEVICE','SENT_TO_DIRECT_DEVICE','RECEIVED_BY_RELAY','FORWARDED')"
private const val ADVANCEABLE = "('CREATED','STORED_LOCALLY','WAITING_FOR_DEVICE','SENT_TO_DIRECT_DEVICE','RECEIVED_BY_RELAY')"

@Dao
interface MeshDao {
    // ---- preferences ----
    @Query("SELECT value FROM prefs WHERE `key` = :k") suspend fun pref(k: String): String?
    @Query("SELECT value FROM prefs WHERE `key` = :k") fun prefFlow(k: String): Flow<String?>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putPref(p: PrefEntity)

    // ---- devices ----
    @Query("SELECT * FROM devices ORDER BY lastSeen DESC") fun devicesFlow(): Flow<List<DeviceEntity>>
    @Query("SELECT * FROM devices WHERE deviceId = :id") suspend fun device(id: String): DeviceEntity?
    @Query("SELECT * FROM devices WHERE pairState = 'PAIRED'") suspend fun pairedDevices(): List<DeviceEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertDevice(d: DeviceEntity)
    @Query("DELETE FROM devices WHERE deviceId = :id") suspend fun deleteDevice(id: String)
    @Query("UPDATE devices SET lastSeen = :t, lastRssi = :rssi WHERE deviceId = :id") suspend fun touchDevice(id: String, t: Long, rssi: Int)
    @Query("SELECT COUNT(*) FROM devices WHERE pairState = 'REQUEST_RECEIVED'") suspend fun pendingRequestCount(): Int
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertPairingRequest(p: PairingRequestEntity)

    // ---- groups ----
    @Query("SELECT * FROM mesh_groups WHERE status != 'LEFT' ORDER BY createdAt DESC") fun groupsFlow(): Flow<List<GroupEntity>>
    @Query("SELECT * FROM mesh_groups") suspend fun groups(): List<GroupEntity>
    @Query("SELECT * FROM mesh_groups WHERE groupId = :id") suspend fun group(id: String): GroupEntity?
    @Query("SELECT * FROM mesh_groups WHERE groupId = :id") fun groupFlow(id: String): Flow<GroupEntity?>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertGroup(g: GroupEntity)
    @Query("SELECT * FROM group_keys WHERE groupId = :g AND epoch = :e") suspend fun groupKey(g: String, e: Int): GroupKeyEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertGroupKey(k: GroupKeyEntity)
    @Query("SELECT * FROM group_members WHERE groupId = :g") suspend fun members(g: String): List<GroupMemberEntity>
    @Query("SELECT * FROM group_members WHERE groupId = :g") fun membersFlow(g: String): Flow<List<GroupMemberEntity>>
    @Query("SELECT * FROM group_members WHERE groupId = :g AND deviceId = :d") suspend fun member(g: String, d: String): GroupMemberEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertMember(m: GroupMemberEntity)
    @Query("DELETE FROM group_members WHERE groupId = :g AND deviceId = :d") suspend fun deleteMember(g: String, d: String)
    @Query("DELETE FROM group_members WHERE groupId = :g") suspend fun deleteMembers(g: String)
    @Query("DELETE FROM mesh_groups WHERE groupId = :g") suspend fun deleteGroup(g: String)
    @Query("DELETE FROM group_keys WHERE groupId = :g") suspend fun deleteGroupKeys(g: String)

    // ---- messages ----
    @Query("SELECT * FROM messages WHERE messageId = :id") suspend fun message(id: String): MessageEntity?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertMessage(m: MessageEntity): Long
    @Query("UPDATE messages SET status = :s WHERE messageId = :id") suspend fun setStatus(id: String, s: DeliveryStatus)
    @Query("UPDATE messages SET status = :s WHERE messageId = :id AND status IN $ADVANCEABLE") suspend fun advanceStatus(id: String, s: DeliveryStatus)
    @Query("UPDATE messages SET retryCount = retryCount + 1 WHERE messageId IN (:ids)") suspend fun bumpRetry(ids: List<String>)
    @Query("UPDATE messages SET status = 'WAITING_FOR_DEVICE' WHERE messageId = :id AND status = 'FAILED'") suspend fun retryFailed(id: String)

    @Query("SELECT * FROM messages WHERE convId = :c AND type IN ('TEXT','EMERGENCY') AND direction != 'RELAY' AND hidden = 0 ORDER BY createdAt ASC")
    fun chatFlow(c: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE hidden = 0 AND ((direction = 'RELAY' AND type != 'ACK') OR type IN ('TEXT','EMERGENCY')) ORDER BY createdAt DESC LIMIT 500")
    fun centreFlow(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE type = 'EMERGENCY' AND direction != 'RELAY' AND hidden = 0 ORDER BY createdAt DESC")
    fun emergencyFlow(): Flow<List<MessageEntity>>

    @Query("SELECT COUNT(*) FROM messages WHERE direction = 'OUT' AND type IN ('TEXT','EMERGENCY') AND hidden = 0") fun sentCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM messages WHERE direction = 'IN' AND type IN ('TEXT','EMERGENCY') AND hidden = 0") fun receivedCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM messages WHERE forwardable = 1 AND direction != 'IN' AND type != 'ACK' AND expiresAt > :now AND status IN $PENDING")
    fun pendingCount(now: Long): Flow<Int>
    @Query("SELECT COUNT(*) FROM messages") suspend fun totalMessages(): Int
    @Query("SELECT COUNT(*) FROM messages WHERE forwardable = 1 AND hidden = 0 AND expiresAt > :now") suspend fun forwardQueueSize(now: Long): Int

    /** Messages this phone may hand to `peer`: unexpired, hop budget left, not already exchanged with that peer. */
    @Query(
        "SELECT * FROM messages WHERE forwardable = 1 AND expiresAt > :now AND hop < maxHop AND originId != :peer " +
            "AND status NOT IN ('EXPIRED','FAILED') " +
            "AND messageId NOT IN (SELECT messageId FROM forwarding WHERE peerId = :peer) " +
            "ORDER BY createdAt ASC LIMIT :limit"
    )
    suspend fun eligibleFor(peer: String, now: Long, limit: Int): List<MessageEntity>

    @Query("UPDATE messages SET bodyEnc = NULL, hidden = 1, forwardable = 0 WHERE convId = :c AND type IN ('TEXT','EMERGENCY') AND direction != 'RELAY'")
    suspend fun scrubConversation(c: String)

    // ---- recipients / acks / forwarding ----
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertRecipients(list: List<MessageRecipientEntity>)
    @Query("UPDATE message_recipients SET acked = 1, updatedAt = :t WHERE messageId = :m AND deviceId = :d") suspend fun ackRecipient(m: String, d: String, t: Long)
    @Query("SELECT * FROM message_recipients") fun recipientsFlow(): Flow<List<MessageRecipientEntity>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertAck(a: AckEntity)
    @Query("SELECT * FROM acks ORDER BY at DESC LIMIT 200") fun acksFlow(): Flow<List<AckEntity>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertForward(f: ForwardingEntity)
    @Query("SELECT * FROM forwarding ORDER BY at DESC LIMIT 100") fun forwardingFlow(): Flow<List<ForwardingEntity>>

    // ---- connections / security ----
    @Insert suspend fun insertConn(c: ConnectionEntity)
    @Query("SELECT MAX(at) FROM connections WHERE event = 'SYNC_OK'") fun lastSyncFlow(): Flow<Long?>
    @Insert suspend fun insertSec(e: SecurityEventEntity)
    @Query("SELECT * FROM security_events ORDER BY at DESC LIMIT 100") fun secFlow(): Flow<List<SecurityEventEntity>>

    // ---- expiry cleanup ----
    @Query("UPDATE messages SET status = 'EXPIRED' WHERE expiresAt < :t AND direction != 'IN' AND status IN $PENDING") suspend fun expireOutgoing(t: Long)
    @Query("DELETE FROM messages WHERE (direction = 'RELAY' OR hidden = 1 OR type IN ('ACK','GROUP_INVITE','GROUP_JOIN','GROUP_KEY_UPDATE')) AND expiresAt < :t")
    suspend fun deleteStale(t: Long)
    @Query("DELETE FROM forwarding WHERE messageId NOT IN (SELECT messageId FROM messages)") suspend fun pruneForwarding()
    @Query("DELETE FROM message_recipients WHERE messageId NOT IN (SELECT messageId FROM messages)") suspend fun pruneRecipients()
    @Query("DELETE FROM security_events WHERE at < :t") suspend fun pruneSecurity(t: Long)
    @Query("DELETE FROM connections WHERE at < :t") suspend fun pruneConnections(t: Long)
}
