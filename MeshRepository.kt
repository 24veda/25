package com.grammesh.app.core.repository

import com.grammesh.app.core.common.*
import com.grammesh.app.core.database.*
import com.grammesh.app.core.protocol.WireMessage
import com.grammesh.app.core.security.KeyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class Stats(val sent: Int, val received: Int, val pending: Int)
data class UiMessage(val e: MessageEntity, val text: String, val category: String?)

/** Work to do when a peer is in range: frames to write, and what to record with the receipts that come back. */
class SyncBatch(val frames: List<ByteArray>, val onResult: suspend (Set<String>?) -> Unit)

/**
 * Store-and-forward core. All protocol decisions (accept / reject / relay / acknowledge) live here so the BLE
 * layer stays a dumb transport.
 */
class MeshRepository(
    private val dao: MeshDao,
    private val keys: KeyManager,
    private val db: MeshDatabase
) {
    /** Content-free events ("message", "pairing", "group") used for notifications. */
    val events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    @Volatile private var cachedId: String? = null

    // ================= preferences & identity =================
    suspend fun pref(k: String, def: String): String = dao.pref(k) ?: def
    suspend fun setPref(k: String, v: String) = dao.putPref(PrefEntity(k, v))
    fun prefFlow(k: String, def: String): Flow<String> = dao.prefFlow(k).map { it ?: def }

    suspend fun myId(): String = cachedId ?: dao.pref(PrefKeys.DEVICE_ID)?.also { cachedId = it } ?: ""
    suspend fun myName(): String = pref(PrefKeys.NAME, "GRAM-MESH user")

    suspend fun completeSetup(name: String, discoverable: Boolean) {
        withContext(Dispatchers.Default) { keys.ensureIdentity() }
        if (dao.pref(PrefKeys.DEVICE_ID) == null) {
            val id = newId(); setPref(PrefKeys.DEVICE_ID, id); cachedId = id
        }
        setPref(PrefKeys.NAME, cleanName(name))
        setPref(PrefKeys.DISCOVERABLE, if (discoverable) "1" else "0")
        setPref(PrefKeys.ONBOARDED, "1")
    }

    // ================= flows for the UI =================
    val devices: Flow<List<DeviceEntity>> = dao.devicesFlow()
    val groups: Flow<List<GroupEntity>> = dao.groupsFlow()
    fun group(id: String): Flow<GroupEntity?> = dao.groupFlow(id)
    fun members(gid: String): Flow<List<GroupMemberEntity>> = dao.membersFlow(gid)
    val recipients: Flow<List<MessageRecipientEntity>> = dao.recipientsFlow()
    val acks: Flow<List<AckEntity>> = dao.acksFlow()
    val forwarding: Flow<List<ForwardingEntity>> = dao.forwardingFlow()
    val securityEvents: Flow<List<SecurityEventEntity>> = dao.secFlow()
    fun lastSync(): Flow<Long?> = dao.lastSyncFlow()
    fun stats(): Flow<Stats> = combine(dao.sentCount(), dao.receivedCount(), dao.pendingCount(nowMs())) { a, b, c -> Stats(a, b, c) }

    private fun toUi(m: MessageEntity): UiMessage {
        var text = ""
        var cat: String? = m.category
        m.bodyEnc?.let {
            try {
                val o = JSONObject(String(keys.localDecrypt(it)))
                text = o.optString("text"); if (cat == null) cat = o.optString("cat").ifBlank { null }
            } catch (_: Exception) { }
        }
        return UiMessage(m, text, cat)
    }
    fun chat(conv: String): Flow<List<UiMessage>> = dao.chatFlow(conv).map { l -> l.map(::toUi) }.flowOn(Dispatchers.Default)
    fun emergency(): Flow<List<UiMessage>> = dao.emergencyFlow().map { l -> l.map(::toUi) }.flowOn(Dispatchers.Default)
    fun centre(): Flow<List<UiMessage>> = dao.centreFlow().map { l -> l.map(::toUi) }.flowOn(Dispatchers.Default)

    // ================= pairing =================
    suspend fun touchPeer(id: String, rssi: Int) { if (dao.device(id) != null) dao.touchDevice(id, nowMs(), rssi) }

    suspend fun requestPairing(peerId: String) {
        val ex = dao.device(peerId)
        if (ex != null && ex.pairState in listOf(PairState.PAIRED, PairState.REQUEST_RECEIVED, PairState.APPROVED_SEND_PENDING, PairState.REVOKED)) return
        val t = nowMs()
        dao.upsertDevice(DeviceEntity(peerId, ex?.name ?: "Device ${peerId.take(6)}", ex?.pubKey, null, PairState.REQUEST_SENT, null, ex?.firstSeen ?: t, t, ex?.lastRssi))
        dao.upsertPairingRequest(PairingRequestEntity(peerId, false, "PENDING", null, t))
    }

    suspend fun approvePairing(peerId: String) {
        val d = dao.device(peerId) ?: return
        val pub = d.pubKey ?: return
        if (d.pairState != PairState.REQUEST_RECEIVED) return
        val sk = keys.sessionKey(pub, myId(), peerId)
        dao.upsertDevice(d.copy(sessionKeyEnc = keys.localEncrypt(sk), pairState = PairState.APPROVED_SEND_PENDING))
        dao.upsertPairingRequest(PairingRequestEntity(peerId, true, "APPROVED", d.sas, nowMs()))
        sec("PAIR_APPROVED", "device=$peerId")
    }

    suspend fun rejectPairing(peerId: String) {
        val d = dao.device(peerId) ?: return
        dao.upsertDevice(d.copy(pairState = PairState.REJECTED, sessionKeyEnc = null))
        dao.upsertPairingRequest(PairingRequestEntity(peerId, true, "REJECTED", d.sas, nowMs()))
        sec("PAIR_REJECTED", "device=$peerId")
    }

    suspend fun forgetDevice(peerId: String) { dao.deleteDevice(peerId) }

    /** Revokes a device: its key is deleted, it is removed from every group I own and those groups get a new key. */
    suspend fun revokeDevice(peerId: String) {
        val d = dao.device(peerId) ?: return
        dao.upsertDevice(d.copy(pairState = PairState.REVOKED, sessionKeyEnc = null))
        val me = myId()
        for (g in dao.groups()) if (g.ownerId == me && dao.member(g.groupId, peerId) != null) removeMember(g.groupId, peerId)
        sec("DEVICE_REVOKED", "device=$peerId")
    }

    // ================= sending =================
    private suspend fun createOutgoing(
        type: MsgType, kind: DestKind, destId: String, plain: ByteArray,
        category: String? = null, keepBody: Boolean = false, forceEpoch: Int? = null
    ): MessageEntity? {
        val me = myId()
        var key: ByteArray? = null
        var epoch = 0
        if (kind == DestKind.DEVICE) {
            val d = dao.device(destId)
            if (d?.pairState == PairState.PAIRED && d.sessionKeyEnc != null) key = keys.localDecrypt(d.sessionKeyEnc)
        } else {
            val g = dao.group(destId)
            if (g != null && g.status == GroupStatus.JOINED) {
                epoch = forceEpoch ?: g.epoch
                dao.groupKey(destId, epoch)?.let { key = keys.localDecrypt(it.keyEnc) }
            }
        }
        val k = key ?: return null
        val t = nowMs()
        val hours = pref(PrefKeys.EXPIRY_H, Limits.DEFAULT_EXPIRY_H.toString()).toLongOrNull() ?: Limits.DEFAULT_EXPIRY_H.toLong()
        val maxHop = pref(PrefKeys.MAX_HOPS, Limits.DEFAULT_MAX_HOPS.toString()).toIntOrNull() ?: Limits.DEFAULT_MAX_HOPS
        val mid = newId()
        val header = WireMessage(mid, me, kind, destId, t, t + hours * 3_600_000L, 0, maxHop, type, epoch, ByteArray(0))
        val blob = keys.seal(k, plain, header.aad())
        val m = MessageEntity(
            messageId = mid, originId = me, destKind = kind, destId = destId, convId = destId,
            createdAt = t, expiresAt = header.exp, hop = 0, maxHop = maxHop, type = type, epoch = epoch, blob = blob,
            direction = Direction.OUT, status = DeliveryStatus.WAITING_FOR_DEVICE,
            bodyEnc = if (keepBody) keys.localEncrypt(plain) else null,
            forwardable = true, category = category
        )
        dao.insertMessage(m)
        return m
    }

    private suspend fun addRecipients(m: MessageEntity) {
        val ids = if (m.destKind == DestKind.DEVICE) listOf(m.destId)
        else dao.members(m.destId).map { it.deviceId }.filter { it != m.originId }
        dao.insertRecipients(ids.map { MessageRecipientEntity(m.messageId, it, false, nowMs()) })
    }

    suspend fun sendText(conv: String, isGroup: Boolean, text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.length > Limits.MAX_TEXT_CHARS) return false
        val payload = JSONObject().put("text", t).toString().toByteArray()
        val m = createOutgoing(MsgType.TEXT, if (isGroup) DestKind.GROUP else DestKind.DEVICE, conv, payload, keepBody = true) ?: return false
        addRecipients(m); return true
    }

    /** groupId != null -> one group message; otherwise one direct message per paired device. Returns messages created. */
    suspend fun sendEmergency(cat: EmergencyCategory, text: String, groupId: String?): Int {
        val t = text.trim()
        if (t.isEmpty() || t.length > Limits.MAX_TEXT_CHARS) return 0
        val payload = JSONObject().put("cat", cat.name).put("text", t).toString().toByteArray()
        var n = 0
        if (groupId != null) {
            createOutgoing(MsgType.EMERGENCY, DestKind.GROUP, groupId, payload, cat.name, true)?.let { addRecipients(it); n++ }
        } else for (d in dao.pairedDevices()) {
            createOutgoing(MsgType.EMERGENCY, DestKind.DEVICE, d.deviceId, payload, cat.name, true)?.let { addRecipients(it); n++ }
        }
        return n
    }

    suspend fun retry(messageId: String) = dao.retryFailed(messageId)

    suspend fun deleteConversation(conv: String) = dao.scrubConversation(conv)

    // ================= groups =================
    suspend fun createGroup(name: String): String {
        val me = myId(); val gid = newId(); val t = nowMs()
        dao.upsertGroup(GroupEntity(gid, cleanName(name), me, 1, GroupStatus.JOINED, t))
        dao.upsertGroupKey(GroupKeyEntity(gid, 1, keys.localEncrypt(keys.randomKey())))
        dao.upsertMember(GroupMemberEntity(gid, me, myName(), "OWNER"))
        return gid
    }

    private suspend fun groupPayload(g: GroupEntity): ByteArray? {
        val gk = dao.groupKey(g.groupId, g.epoch) ?: return null
        val arr = JSONArray()
        for (m in dao.members(g.groupId)) arr.put(JSONObject().put("id", m.deviceId).put("name", m.name).put("role", m.role))
        return JSONObject().put("gid", g.groupId).put("name", g.name).put("owner", g.ownerId).put("epoch", g.epoch)
            .put("key", keys.localDecrypt(gk.keyEnc).b64()).put("members", arr).toString().toByteArray()
    }

    suspend fun inviteMember(gid: String, deviceId: String): Boolean {
        val g = dao.group(gid) ?: return false
        if (g.ownerId != myId()) return false
        val d = dao.device(deviceId) ?: return false
        if (d.pairState != PairState.PAIRED) return false
        dao.upsertMember(GroupMemberEntity(gid, deviceId, d.name, "INVITED"))
        val p = groupPayload(g) ?: return false
        return createOutgoing(MsgType.GROUP_INVITE, DestKind.DEVICE, deviceId, p) != null
    }

    suspend fun acceptInvite(gid: String) {
        val g = dao.group(gid) ?: return
        if (g.status != GroupStatus.INVITED) return
        dao.upsertGroup(g.copy(status = GroupStatus.JOINED))
        dao.upsertMember(GroupMemberEntity(gid, myId(), myName(), "MEMBER"))
        val p = JSONObject().put("gid", gid).toString().toByteArray()
        createOutgoing(MsgType.GROUP_JOIN, DestKind.DEVICE, g.ownerId, p)
    }

    suspend fun declineInvite(gid: String) = removeGroupLocally(gid)

    suspend fun leaveGroup(gid: String) { dao.group(gid)?.let { dao.upsertGroup(it.copy(status = GroupStatus.LEFT)) } }

    suspend fun removeGroupLocally(gid: String) {
        dao.deleteMembers(gid); dao.deleteGroupKeys(gid); dao.deleteGroup(gid); dao.scrubConversation(gid)
    }

    /** Owner only: removes a member, rotates the group key (new epoch) and sends the new key to remaining members. */
    suspend fun removeMember(gid: String, deviceId: String) {
        val g = dao.group(gid) ?: return
        if (g.ownerId != myId()) return
        dao.deleteMember(gid, deviceId)
        val epoch = g.epoch + 1
        dao.upsertGroupKey(GroupKeyEntity(gid, epoch, keys.localEncrypt(keys.randomKey())))
        dao.upsertGroup(g.copy(epoch = epoch))
        broadcastGroupUpdate(gid)
        sec("MEMBER_REMOVED", "group=$gid device=$deviceId newEpoch=$epoch")
    }

    private suspend fun broadcastGroupUpdate(gid: String) {
        val g = dao.group(gid) ?: return
        val p = groupPayload(g) ?: return
        val me = myId()
        for (m in dao.members(gid)) if (m.deviceId != me && m.role == "MEMBER")
            createOutgoing(MsgType.GROUP_KEY_UPDATE, DestKind.DEVICE, m.deviceId, p)
    }

    private suspend fun replaceMembers(gid: String, arr: JSONArray) {
        dao.deleteMembers(gid)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            dao.upsertMember(GroupMemberEntity(gid, o.getString("id"), cleanName(o.getString("name")), o.getString("role")))
        }
    }

    // ================= outbound sync =================
    private suspend fun envelope(body: JSONObject, sessionKey: ByteArray?): ByteArray {
        val b = body.toString()
        val o = JSONObject().put("from", myId()).put("body", b)
        if (sessionKey != null) o.put("auth", keys.hmac(sessionKey, b.toByteArray()).b64())
        return o.toString().toByteArray()
    }

    private suspend fun isDirectRecipient(m: MessageEntity, peer: String): Boolean =
        if (m.destKind == DestKind.DEVICE) m.destId == peer else dao.member(m.destId, peer) != null

    /** Returns what to send to `peerId` right now, or null if there is nothing worth a Bluetooth connection. */
    suspend fun prepareSync(peerId: String): SyncBatch? {
        val d = dao.device(peerId) ?: return null
        val me = myId()
        when (d.pairState) {
            PairState.REQUEST_SENT -> {
                val body = JSONObject().put("t", "pair").put("id", me).put("name", myName()).put("pub", keys.publicKey().b64())
                return SyncBatch(listOf(envelope(body, null))) { r ->
                    logConn(peerId, if (r?.contains("#pair") == true) "PAIR_REQUEST_SENT" else "PAIR_REQUEST_FAILED", "")
                }
            }
            PairState.APPROVED_SEND_PENDING -> {
                val sk = keys.localDecrypt(d.sessionKeyEnc ?: return null)
                val body = JSONObject().put("t", "pairok").put("id", me).put("name", myName()).put("pub", keys.publicKey().b64())
                return SyncBatch(listOf(envelope(body, sk))) { r ->
                    if (r?.contains("#pairok") == true) {
                        dao.device(peerId)?.let { dao.upsertDevice(it.copy(pairState = PairState.PAIRED)) }
                        logConn(peerId, "PAIRED", "")
                    } else logConn(peerId, "PAIR_OK_FAILED", "")
                }
            }
            PairState.PAIRED -> {
                val sk = keys.localDecrypt(d.sessionKeyEnc ?: return null)
                val msgs = dao.eligibleFor(peerId, nowMs(), 20)
                if (msgs.isEmpty()) return null
                val frames = msgs.map { m ->
                    val wire = WireMessage(m.messageId, m.originId, m.destKind, m.destId, m.createdAt, m.expiresAt, m.hop + 1, m.maxHop, m.type, m.epoch, m.blob)
                    envelope(JSONObject().put("t", "msg").put("m", wire.toJson(wire.hop)), sk)
                }
                return SyncBatch(frames) { receipts ->
                    if (receipts == null) {
                        dao.bumpRetry(msgs.map { it.messageId }); logConn(peerId, "SYNC_FAILED", "${msgs.size} queued")
                    } else {
                        var ok = 0
                        for (m in msgs) {
                            val accepted = receipts.contains(m.messageId)
                            val rejected = receipts.contains("!" + m.messageId)
                            if (!accepted && !rejected) continue
                            dao.insertForward(ForwardingEntity(messageId = m.messageId, peerId = peerId, direction = "SENT_TO", at = nowMs()))
                            if (accepted) {
                                ok++
                                when (m.direction) {
                                    Direction.OUT -> dao.advanceStatus(
                                        m.messageId,
                                        if (isDirectRecipient(m, peerId)) DeliveryStatus.SENT_TO_DIRECT_DEVICE else DeliveryStatus.RECEIVED_BY_RELAY
                                    )
                                    Direction.RELAY -> dao.advanceStatus(m.messageId, DeliveryStatus.FORWARDED)
                                    else -> {}
                                }
                            }
                        }
                        logConn(peerId, "SYNC_OK", "$ok/${msgs.size} accepted")
                    }
                }
            }
            else -> return null
        }
    }

    // ================= inbound =================
    /** Handles one frame written by a peer. Returns receipt tokens: "<mid>" accepted, "!<mid>" rejected, "#pair"/"#pairok". */
    suspend fun handleFrame(bytes: ByteArray): List<String> = try {
        val env = JSONObject(String(bytes))
        val from = env.getString("from")
        val body = env.getString("body")
        val auth = env.optString("auth", "")
        val j = JSONObject(body)
        when (j.getString("t")) {
            "pair" -> onPairRequest(from, j)
            "pairok" -> onPairOk(from, j, body, auth)
            "msg" -> onMsg(from, j, body, auth)
            else -> emptyList()
        }
    } catch (e: Exception) {
        sec("MALFORMED_FRAME", e.javaClass.simpleName); emptyList()
    }

    private suspend fun onPairRequest(from: String, j: JSONObject): List<String> {
        if (j.getString("id") != from) { sec("PAIR_ID_MISMATCH", ""); return emptyList() }
        val pub = j.getString("pub").fromB64()
        if (keys.parsePublic(pub) == null) { sec("PAIR_BAD_KEY", "from=$from"); return emptyList() }
        val ex = dao.device(from)
        if (ex != null && ex.pairState in listOf(PairState.PAIRED, PairState.APPROVED_SEND_PENDING)) {
            if (ex.pubKey?.contentEquals(pub) != true) sec("PAIR_KEY_CHANGED", "from=$from (ignored)")
            return emptyList()
        }
        if (ex != null && ex.pairState in listOf(PairState.REVOKED, PairState.REJECTED)) { sec("PAIR_BLOCKED", "from=$from state=${ex.pairState}"); return emptyList() }
        if (ex?.pairState != PairState.REQUEST_RECEIVED && dao.pendingRequestCount() >= Limits.MAX_PENDING_PAIR_REQUESTS) { sec("PAIR_FLOOD", "dropped"); return emptyList() }
        val t = nowMs()
        val sas = keys.sas(myId(), keys.publicKey(), from, pub)
        dao.upsertDevice(DeviceEntity(from, cleanName(j.optString("name")), pub, null, PairState.REQUEST_RECEIVED, sas, ex?.firstSeen ?: t, t, ex?.lastRssi))
        dao.upsertPairingRequest(PairingRequestEntity(from, true, "PENDING", sas, t))
        events.tryEmit("pairing")
        return listOf("#pair")
    }

    private suspend fun onPairOk(from: String, j: JSONObject, body: String, auth: String): List<String> {
        val d = dao.device(from)
        if (d == null || d.pairState != PairState.REQUEST_SENT || j.getString("id") != from) { sec("PAIROK_UNEXPECTED", "from=$from"); return emptyList() }
        val pub = j.getString("pub").fromB64()
        val sk = keys.sessionKey(pub, myId(), from)
        if (auth.isEmpty() || !keys.hmacMatches(sk, body.toByteArray(), auth.fromB64())) { sec("PAIROK_AUTH_FAIL", "from=$from"); return emptyList() }
        val sas = keys.sas(myId(), keys.publicKey(), from, pub)
        dao.upsertDevice(d.copy(name = cleanName(j.optString("name")), pubKey = pub, sessionKeyEnc = keys.localEncrypt(sk), pairState = PairState.PAIRED, sas = sas, lastSeen = nowMs()))
        dao.upsertPairingRequest(PairingRequestEntity(from, false, "PAIRED", sas, nowMs()))
        events.tryEmit("pairing")
        return listOf("#pairok")
    }

    private suspend fun onMsg(from: String, j: JSONObject, body: String, auth: String): List<String> {
        val d = dao.device(from)
        val sk = if (d?.pairState == PairState.PAIRED) d.sessionKeyEnc?.let { keys.localDecrypt(it) } else null
        if (sk == null || auth.isEmpty() || !keys.hmacMatches(sk, body.toByteArray(), auth.fromB64())) {
            sec("UNAUTHORISED_SENDER", "from=$from"); return emptyList()
        }
        val w = WireMessage.fromJson(j.getJSONObject("m")) ?: run { sec("MALFORMED_MESSAGE", "from=$from"); return emptyList() }
        return listOf(if (acceptMessage(w, from)) w.mid else "!" + w.mid)
    }

    private suspend fun markReceivedFrom(mid: String, from: String) =
        dao.insertForward(ForwardingEntity(messageId = mid, peerId = from, direction = "RECEIVED_FROM", at = nowMs()))

    private suspend fun acceptMessage(w: WireMessage, from: String): Boolean {
        val t = nowMs()
        if (dao.message(w.mid) != null) { markReceivedFrom(w.mid, from); return true } // duplicate: ignore, but confirm we have it
        if (w.exp <= t) { sec("EXPIRED_REJECTED", "id=${w.mid}"); return false }
        if (w.ts > t + Limits.SKEW_MS || w.exp <= w.ts || w.exp - w.ts > Limits.MAX_TTL_MS) { sec("TIMESTAMP_REJECTED", "id=${w.mid}"); return false }
        if (w.maxHop !in 1..Limits.MAX_ABS_HOPS || w.hop !in 1..w.maxHop) { sec("HOP_LIMIT_REJECTED", "id=${w.mid} hop=${w.hop}/${w.maxHop}"); return false }
        if (w.blob.isEmpty() || w.blob.size > Limits.MAX_BLOB) { sec("SIZE_REJECTED", "id=${w.mid}"); return false }

        val me = myId()
        var plain: ByteArray? = null
        if (w.destKind == DestKind.DEVICE && w.dest == me) {
            val d = dao.device(w.origin)
            val key = if (d?.pairState == PairState.PAIRED) d.sessionKeyEnc?.let { keys.localDecrypt(it) } else null
            plain = key?.let { keys.open(it, w.blob, w.aad()) }
            if (plain == null) { sec("INTEGRITY_FAILURE", "direct id=${w.mid} origin=${w.origin}"); return false }
        } else if (w.destKind == DestKind.GROUP) {
            val g = dao.group(w.dest)
            if (g != null && g.status == GroupStatus.JOINED) {
                val gk = dao.groupKey(g.groupId, w.epoch)
                if (gk != null) {
                    plain = keys.open(keys.localDecrypt(gk.keyEnc), w.blob, w.aad())
                    if (plain == null) { sec("INTEGRITY_FAILURE", "group id=${w.mid}"); return false }
                }
            }
        }
        if (plain != null) consume(w, plain) else storeRelay(w)
        markReceivedFrom(w.mid, from)
        return true
    }

    private suspend fun storeRelay(w: WireMessage) {
        dao.insertMessage(MessageEntity(
            messageId = w.mid, originId = w.origin, destKind = w.destKind, destId = w.dest, convId = w.dest,
            createdAt = w.ts, expiresAt = w.exp, hop = w.hop, maxHop = w.maxHop, type = w.type, epoch = w.epoch, blob = w.blob,
            direction = Direction.RELAY, status = DeliveryStatus.STORED_LOCALLY, bodyEnc = null, forwardable = true, receivedAt = nowMs()
        ))
    }

    private suspend fun consume(w: WireMessage, plain: ByteArray) {
        val me = myId()
        val o = JSONObject(String(plain))
        val conv = if (w.destKind == DestKind.GROUP) w.dest else w.origin
        val groupDest = w.destKind == DestKind.GROUP
        fun row(status: DeliveryStatus, body: ByteArray?, cat: String?) = MessageEntity(
            messageId = w.mid, originId = w.origin, destKind = w.destKind, destId = w.dest, convId = conv,
            createdAt = w.ts, expiresAt = w.exp, hop = w.hop, maxHop = w.maxHop, type = w.type, epoch = w.epoch, blob = w.blob,
            direction = Direction.IN, status = status, bodyEnc = body, forwardable = groupDest, receivedAt = nowMs(), category = cat
        )
        when (w.type) {
            MsgType.TEXT, MsgType.EMERGENCY -> {
                dao.insertMessage(row(DeliveryStatus.RECEIVED_BY_DESTINATION, keys.localEncrypt(plain), o.optString("cat").ifBlank { null }))
                sendAck(w)
                events.tryEmit("message")
            }
            MsgType.ACK -> {
                dao.insertMessage(row(DeliveryStatus.RECEIVED_BY_DESTINATION, null, null))
                val orig = dao.message(o.optString("ack"))
                // Verified: decrypted with the pair/group key, and it comes from the intended destination.
                if (orig != null && orig.direction == Direction.OUT && orig.destKind == w.destKind &&
                    (orig.destKind == DestKind.GROUP && orig.destId == w.dest || orig.destKind == DestKind.DEVICE && orig.destId == w.origin)
                ) {
                    dao.insertAck(AckEntity(orig.messageId, w.origin, nowMs()))
                    dao.ackRecipient(orig.messageId, w.origin, nowMs())
                    dao.setStatus(orig.messageId, DeliveryStatus.ACKNOWLEDGED)
                }
            }
            MsgType.GROUP_INVITE -> {
                dao.insertMessage(row(DeliveryStatus.RECEIVED_BY_DESTINATION, null, null))
                val gid = o.getString("gid")
                if (dao.group(gid) == null && o.getString("owner") == w.origin) {
                    val ep = o.getInt("epoch")
                    dao.upsertGroup(GroupEntity(gid, cleanName(o.getString("name")), w.origin, ep, GroupStatus.INVITED, nowMs()))
                    dao.upsertGroupKey(GroupKeyEntity(gid, ep, keys.localEncrypt(o.getString("key").fromB64())))
                    replaceMembers(gid, o.getJSONArray("members"))
                    events.tryEmit("group")
                }
            }
            MsgType.GROUP_JOIN -> {
                dao.insertMessage(row(DeliveryStatus.RECEIVED_BY_DESTINATION, null, null))
                val gid = o.getString("gid")
                val g = dao.group(gid)
                val mem = dao.member(gid, w.origin)
                if (g != null && g.ownerId == me && mem != null && mem.role == "INVITED") {
                    dao.upsertMember(mem.copy(role = "MEMBER"))
                    broadcastGroupUpdate(gid)
                }
            }
            MsgType.GROUP_KEY_UPDATE -> {
                dao.insertMessage(row(DeliveryStatus.RECEIVED_BY_DESTINATION, null, null))
                val gid = o.getString("gid")
                val g = dao.group(gid)
                val ep = o.getInt("epoch")
                if (g != null && g.ownerId == w.origin && ep >= g.epoch) {
                    dao.upsertGroupKey(GroupKeyEntity(gid, ep, keys.localEncrypt(o.getString("key").fromB64())))
                    dao.upsertGroup(g.copy(epoch = ep, name = cleanName(o.optString("name", g.name))))
                    replaceMembers(gid, o.getJSONArray("members"))
                }
            }
        }
    }

    private suspend fun sendAck(w: WireMessage) {
        val payload = JSONObject().put("ack", w.mid).toString().toByteArray()
        if (w.destKind == DestKind.DEVICE) createOutgoing(MsgType.ACK, DestKind.DEVICE, w.origin, payload)
        else createOutgoing(MsgType.ACK, DestKind.GROUP, w.dest, payload, forceEpoch = w.epoch)
    }

    // ================= bookkeeping =================
    suspend fun logConn(deviceId: String, event: String, detail: String) =
        dao.insertConn(ConnectionEntity(deviceId = deviceId, at = nowMs(), event = event, detail = detail))

    /** Never put keys, plaintext or message bodies in `detail`. */
    suspend fun sec(kind: String, detail: String) = dao.insertSec(SecurityEventEntity(at = nowMs(), kind = kind, detail = detail))

    suspend fun cleanup() {
        val t = nowMs()
        dao.expireOutgoing(t)
        dao.deleteStale(t - 3_600_000L)
        dao.pruneForwarding(); dao.pruneRecipients()
        dao.pruneSecurity(t - 30L * 86_400_000L); dao.pruneConnections(t - 30L * 86_400_000L)
    }

    suspend fun deleteAllLocalData() = withContext(Dispatchers.IO) {
        db.clearAllTables(); keys.wipe(); cachedId = null
    }

    // ================= diagnostics =================
    data class DiagReport(val dbOk: Boolean, val cryptoOk: Boolean, val total: Int, val queue: Int)
    suspend fun diagnostics(): DiagReport = withContext(Dispatchers.Default) {
        var dbOk = true; var total = 0; var queue = 0
        try { total = dao.totalMessages(); queue = dao.forwardQueueSize(nowMs()) } catch (e: Exception) { dbOk = false }
        DiagReport(dbOk, keys.selfTest(), total, queue)
    }
}
