package com.grammesh.app.core.protocol

import com.grammesh.app.core.common.DestKind
import com.grammesh.app.core.common.Limits
import com.grammesh.app.core.common.MsgType
import com.grammesh.app.core.common.b64
import com.grammesh.app.core.common.fromB64
import org.json.JSONObject
import java.nio.ByteBuffer

/**
 * Wire format of a mesh message. The header is visible to relays (they need it for expiry/hop/dedupe);
 * the payload is AES-GCM encrypted and the header (except hop count) is bound to it as AAD.
 */
data class WireMessage(
    val mid: String,
    val origin: String,
    val destKind: DestKind,
    val dest: String,
    val ts: Long,
    val exp: Long,
    val hop: Int,
    val maxHop: Int,
    val type: MsgType,
    val epoch: Int,
    val blob: ByteArray
) {
    fun aad(): ByteArray = "$mid|$origin|${destKind.name}|$dest|$ts|$exp|${type.name}|$epoch".toByteArray()

    fun toJson(hopToSend: Int): JSONObject = JSONObject()
        .put("mid", mid).put("o", origin).put("dk", destKind.name).put("d", dest)
        .put("ts", ts).put("exp", exp).put("hop", hopToSend).put("max", maxHop)
        .put("ty", type.name).put("ep", epoch).put("b", blob.b64())

    companion object {
        fun fromJson(o: JSONObject): WireMessage? = try {
            WireMessage(
                o.getString("mid"), o.getString("o"), DestKind.valueOf(o.getString("dk")), o.getString("d"),
                o.getLong("ts"), o.getLong("exp"), o.getInt("hop"), o.getInt("max"),
                MsgType.valueOf(o.getString("ty")), o.getInt("ep"), o.getString("b").fromB64()
            )
        } catch (e: Exception) { null }
    }
}

object Protocol {
    /** Length-prefixed frame: 4-byte big-endian length + payload. */
    fun frame(payload: ByteArray): ByteArray = ByteBuffer.allocate(4 + payload.size).putInt(payload.size).put(payload).array()
}

/** Re-assembles length-prefixed frames from arbitrary GATT write chunks. */
class FrameParser {
    private var buf = ByteArray(0)
    var totalBytes = 0L
        private set

    fun feed(chunk: ByteArray): List<ByteArray> {
        totalBytes += chunk.size
        buf += chunk
        val out = mutableListOf<ByteArray>()
        while (buf.size >= 4) {
            val len = ByteBuffer.wrap(buf, 0, 4).int
            if (len <= 0 || len > Limits.MAX_FRAME) { buf = ByteArray(0); break }
            if (buf.size < 4 + len) break
            out += buf.copyOfRange(4, 4 + len)
            buf = buf.copyOfRange(4 + len, buf.size)
        }
        return out
    }
}
