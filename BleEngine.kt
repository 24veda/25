package com.grammesh.app.core.ble

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.grammesh.app.core.common.PrefKeys
import com.grammesh.app.core.common.nowMs
import com.grammesh.app.core.common.toHex
import com.grammesh.app.core.protocol.FrameParser
import com.grammesh.app.core.protocol.Protocol
import com.grammesh.app.core.repository.MeshRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

object BleConst {
    val SERVICE: UUID = UUID.fromString("7a1d4e00-6b3c-4f0a-9a52-47524d4d4501")
    val RX: UUID = UUID.fromString("7a1d4e01-6b3c-4f0a-9a52-47524d4d4501")      // peers WRITE frames here
    val RECEIPT: UUID = UUID.fromString("7a1d4e02-6b3c-4f0a-9a52-47524d4d4501") // peers READ what we accepted
    const val MFG_ID = 0xFFFF // test/prototype company ID; carries the 8-byte GRAM-MESH device ID in the scan response
    const val SCAN_WINDOW_MS = 8_000L
    const val SCAN_PAUSE_MS = 22_000L      // duty cycle: ~8 s scanning every ~30 s
    const val CONNECT_TIMEOUT_MS = 25_000L
    const val RETRY_MS = 15_000L
    const val FAIL_BACKOFF_MS = 45_000L
    const val NEARBY_TTL_MS = 75_000L
}

data class BleStatus(
    val running: Boolean = false, val supported: Boolean = true, val enabled: Boolean = false,
    val permissions: Boolean = false, val locationOk: Boolean = true,
    val advertiseSupported: Boolean = true, val scanSupported: Boolean = true,
    val advertising: Boolean = false, val scanning: Boolean = false,
    val connecting: Int = 0, val connected: Int = 0, val lastError: String? = null
)

data class NearbyPeer(val id: String, val rssi: Int, val lastSeen: Long, val device: BluetoothDevice)

/**
 * BLE transport. Every phone is BOTH peripheral (GATT server + advertiser) and central (scanner + GATT client).
 * Exchange model: a phone that has something to send connects out, writes length-prefixed frames to the peer's RX
 * characteristic, then reads the peer's RECEIPT characteristic to learn which message IDs the peer really stored.
 * One outgoing connection at a time (works on phones with tight connection limits). Scanning is duty-cycled.
 */
@SuppressLint("MissingPermission") // every entry point is gated by BlePerms.granted() in the run loop
class BleEngine(private val ctx: Context, private val repo: MeshRepository) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val btManager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    val status = MutableStateFlow(BleStatus())
    val nearby = MutableStateFlow<Map<String, NearbyPeer>>(emptyMap())
    val lastSyncAt = MutableStateFlow<Long?>(null)
    val activity = MutableStateFlow<List<String>>(emptyList())

    private var loop: Job? = null
    private var server: BluetoothGattServer? = null
    private var advCallback: AdvertiseCallback? = null
    private var advOn = false
    private var receiverRegistered = false
    private val trigger = Channel<Unit>(Channel.CONFLATED)
    private val lastAttempt = ConcurrentHashMap<String, Long>()
    @Volatile private var myId = ""

    private class ServerSession { val parser = FrameParser(); var job: Job? = null; val receipts = LinkedHashSet<String>() }
    private val sessions = ConcurrentHashMap<String, ServerSession>()

    private fun log(s: String) { activity.update { (listOf("${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())}  $s") + it).take(40) } }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            refreshStatus()
            if (!status.value.enabled) { stopRadio(); log("Bluetooth turned off") }
            trigger.trySend(Unit)
        }
    }

    fun refreshStatus() {
        val ad = btManager?.adapter
        val supported = ad != null && ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val enabled = try { ad?.isEnabled == true } catch (e: SecurityException) { false }
        status.update {
            it.copy(
                supported = supported, enabled = enabled, permissions = BlePerms.granted(ctx), locationOk = BlePerms.locationOk(ctx),
                advertiseSupported = ad?.isMultipleAdvertisementSupported == true, scanSupported = supported
            )
        }
    }

    /** Ask the loop to run a scan/sync cycle now (after sending a message or approving a pairing). */
    fun nudge() { trigger.trySend(Unit) }

    fun start() {
        if (loop?.isActive == true) return
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(ctx, btReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        status.update { it.copy(running = true) }
        loop = scope.launch { myId = repo.myId(); runLoop() }
        log("Mesh started")
    }

    fun stop() {
        loop?.cancel(); loop = null
        stopRadio()
        if (receiverRegistered) { try { ctx.unregisterReceiver(btReceiver) } catch (_: Exception) { }; receiverRegistered = false }
        nearby.value = emptyMap()
        status.update { it.copy(running = false, scanning = false, connecting = 0, connected = 0) }
        log("Mesh stopped")
    }

    // ------------------------------------------------------------------ main loop
    private suspend fun runLoop() {
        while (currentCoroutineContext().isActive) {
            refreshStatus()
            pruneNearby()
            val s = status.value
            if (!s.supported || !s.enabled || !s.permissions || !s.locationOk) {
                stopRadio(); delay(5_000); continue
            }
            ensureRadio()
            val seen = scanWindow()
            pruneNearby()
            syncPeers(seen)
            withTimeoutOrNull(BleConst.SCAN_PAUSE_MS) { trigger.receive() }
        }
    }

    private fun pruneNearby() {
        val cutoff = nowMs() - BleConst.NEARBY_TTL_MS
        nearby.update { m -> m.filterValues { it.lastSeen >= cutoff } }
    }

    // ------------------------------------------------------------------ advertising + GATT server
    private suspend fun ensureRadio() {
        if (server == null) openServer()
        val wantAdv = repo.pref(PrefKeys.DISCOVERABLE, "1") == "1"
        if (wantAdv && !advOn) startAdvertising() else if (!wantAdv && advOn) stopAdvertising()
    }

    private fun openServer() {
        val s = btManager?.openGattServer(ctx, serverCb) ?: run { status.update { it.copy(lastError = "GATT server unavailable") }; return }
        val svc = BluetoothGattService(BleConst.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        svc.addCharacteristic(BluetoothGattCharacteristic(BleConst.RX, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE))
        svc.addCharacteristic(BluetoothGattCharacteristic(BleConst.RECEIPT, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ))
        s.addService(svc)
        server = s
    }

    private fun startAdvertising() {
        val adv = btManager?.adapter?.bluetoothLeAdvertiser ?: run { status.update { it.copy(advertiseSupported = false) }; return }
        val idBytes = myId.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        if (idBytes.size != 8) return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true).setTimeout(0).build()
        val data = AdvertiseData.Builder().setIncludeDeviceName(false).addServiceUuid(ParcelUuid(BleConst.SERVICE)).build()
        // Device ID goes in the scan response: a 128-bit UUID + ID would not fit in the 31-byte legacy advertisement.
        val scanResp = AdvertiseData.Builder().setIncludeDeviceName(false).addManufacturerData(BleConst.MFG_ID, idBytes).build()
        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(s: AdvertiseSettings) { advOn = true; status.update { it.copy(advertising = true) } }
            override fun onStartFailure(code: Int) { advOn = false; status.update { it.copy(advertising = false, lastError = "Advertise failed ($code)") }; log("Advertising failed ($code)") }
        }
        advCallback = cb
        try { adv.startAdvertising(settings, data, scanResp, cb) } catch (e: Exception) { log("Advertising error: ${e.javaClass.simpleName}") }
    }

    private fun stopAdvertising() {
        try { advCallback?.let { btManager?.adapter?.bluetoothLeAdvertiser?.stopAdvertising(it) } } catch (_: Exception) { }
        advCallback = null; advOn = false; status.update { it.copy(advertising = false) }
    }

    private fun stopRadio() {
        stopAdvertising()
        try { server?.close() } catch (_: Exception) { }
        server = null; sessions.clear()
    }

    private val serverCb = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, st: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) status.update { it.copy(connected = it.connected + 1) }
            else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                status.update { it.copy(connected = (it.connected - 1).coerceAtLeast(0)) }
                sessions.remove(device.address)
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, c: BluetoothGattCharacteristic, preparedWrite: Boolean,
            responseNeeded: Boolean, offset: Int, value: ByteArray?
        ) {
            val srv = server ?: return
            if (c.uuid != BleConst.RX || preparedWrite || value == null) {
                if (responseNeeded) srv.sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset, null)
                return
            }
            val sess = sessions.getOrPut(device.address) { ServerSession() }
            if (sess.parser.totalBytes > 512 * 1024) { // abuse guard
                if (responseNeeded) srv.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null)
                return
            }
            for (frame in sess.parser.feed(value)) {
                val prev = sess.job
                sess.job = scope.launch {
                    prev?.join()
                    val tokens = try { repo.handleFrame(frame) } catch (e: Exception) { emptyList() }
                    synchronized(sess.receipts) { sess.receipts.addAll(tokens) }
                }
            }
            if (responseNeeded) srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
        }

        override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, c: BluetoothGattCharacteristic) {
            val srv = server ?: return
            if (c.uuid != BleConst.RECEIPT) { srv.sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset, null); return }
            val sess = sessions[device.address]
            scope.launch {
                sess?.job?.join() // answer only after every frame of this connection was processed
                val arr = JSONArray()
                if (sess != null) synchronized(sess.receipts) { sess.receipts.forEach { arr.put(it) } }
                val bytes = arr.toString().toByteArray()
                val slice = if (offset <= bytes.size) bytes.copyOfRange(offset, bytes.size) else ByteArray(0)
                try { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice) } catch (_: Exception) { }
            }
        }
    }

    // ------------------------------------------------------------------ scanning
    private fun parseId(r: ScanResult): String? {
        val md = r.scanRecord?.getManufacturerSpecificData(BleConst.MFG_ID) ?: return null
        return if (md.size == 8) md.toHex() else null // only valid GRAM-MESH advertisements are recognised
    }

    private suspend fun scanWindow(): Set<String> {
        val scanner = btManager?.adapter?.bluetoothLeScanner ?: return emptySet()
        val seen = HashSet<String>()
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                val id = parseId(r) ?: return
                if (id == myId) return
                seen.add(id)
                nearby.update { it + (id to NearbyPeer(id, r.rssi, nowMs(), r.device)) }
                scope.launch { repo.touchPeer(id, r.rssi) }
            }
            override fun onScanFailed(code: Int) { status.update { it.copy(lastError = "Scan failed ($code)") }; log("Scan failed ($code)") }
        }
        val filters = listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(BleConst.SERVICE)).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build()
        return try {
            scanner.startScan(filters, settings, cb)
            status.update { it.copy(scanning = true) }
            delay(BleConst.SCAN_WINDOW_MS)
            seen
        } catch (e: SecurityException) { log("Scan blocked: permission"); emptySet() }
        finally {
            try { scanner.stopScan(cb) } catch (_: Exception) { }
            status.update { it.copy(scanning = false) }
        }
    }

    // ------------------------------------------------------------------ client exchange
    private suspend fun syncPeers(seen: Set<String>) {
        for (id in seen) {
            if (nowMs() - (lastAttempt[id] ?: 0L) < BleConst.RETRY_MS) continue
            val batch = repo.prepareSync(id) ?: continue // nothing to send -> no connection (saves battery)
            val peer = nearby.value[id] ?: continue
            lastAttempt[id] = nowMs()
            val payload = batch.frames.fold(ByteArray(0)) { acc, f -> acc + Protocol.frame(f) }
            status.update { it.copy(connecting = it.connecting + 1) }
            val receipts = withTimeoutOrNull(BleConst.CONNECT_TIMEOUT_MS) { exchange(peer.device, payload) }
            status.update { it.copy(connecting = (it.connecting - 1).coerceAtLeast(0)) }
            batch.onResult(receipts)
            if (receipts != null) { lastSyncAt.value = nowMs(); log("Exchanged with ${id.take(6)}") }
            else { lastAttempt[id] = nowMs() + BleConst.FAIL_BACKOFF_MS; log("Connection to ${id.take(6)} failed") }
        }
    }

    private fun parseReceipts(b: ByteArray?): Set<String>? = try {
        val a = JSONArray(String(b ?: return null))
        (0 until a.length()).map { a.getString(it) }.toSet()
    } catch (e: Exception) { null }

    @Suppress("DEPRECATION")
    private fun legacyWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, part: ByteArray): Boolean {
        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        c.value = part
        return g.writeCharacteristic(c)
    }

    private suspend fun exchange(dev: BluetoothDevice, payload: ByteArray): Set<String>? =
        suspendCancellableCoroutine { cont ->
            var gatt: BluetoothGatt? = null
            val done = AtomicBoolean(false)
            var wasConnected = false
            var chunk = 20
            var pos = 0
            var rx: BluetoothGattCharacteristic? = null
            var receipt: BluetoothGattCharacteristic? = null

            fun finish(result: Set<String>?) {
                if (!done.compareAndSet(false, true)) return
                try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) { }
                if (wasConnected) status.update { it.copy(connected = (it.connected - 1).coerceAtLeast(0)) }
                if (cont.isActive) cont.resume(result)
            }

            fun writeNext(g: BluetoothGatt) {
                val c = rx ?: return finish(null)
                if (pos >= payload.size) {
                    val rc = receipt ?: return finish(null)
                    if (!g.readCharacteristic(rc)) finish(null)
                    return
                }
                val end = minOf(pos + chunk, payload.size)
                val part = payload.copyOfRange(pos, end)
                pos = end
                val ok = if (Build.VERSION.SDK_INT >= 33)
                    g.writeCharacteristic(c, part, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
                else legacyWrite(g, c, part)
                if (!ok) finish(null)
            }

            val cb = object : BluetoothGattCallback() {
                override fun onConnectionStateChange(g: BluetoothGatt, st: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_CONNECTED && st == BluetoothGatt.GATT_SUCCESS) {
                        wasConnected = true
                        status.update { it.copy(connected = it.connected + 1) }
                        if (!g.requestMtu(247)) g.discoverServices()
                    } else finish(null)
                }
                override fun onMtuChanged(g: BluetoothGatt, mtu: Int, st: Int) {
                    chunk = ((if (st == BluetoothGatt.GATT_SUCCESS) mtu else 23) - 3).coerceAtLeast(20)
                    if (!g.discoverServices()) finish(null)
                }
                override fun onServicesDiscovered(g: BluetoothGatt, st: Int) {
                    val s = g.getService(BleConst.SERVICE)
                    rx = s?.getCharacteristic(BleConst.RX)
                    receipt = s?.getCharacteristic(BleConst.RECEIPT)
                    if (st != BluetoothGatt.GATT_SUCCESS || rx == null || receipt == null) finish(null) else writeNext(g)
                }
                override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, st: Int) {
                    if (st != BluetoothGatt.GATT_SUCCESS) finish(null) else writeNext(g)
                }
                override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, st: Int) {
                    finish(if (st == BluetoothGatt.GATT_SUCCESS) parseReceipts(value) else null)
                }
                @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
                override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, st: Int) {
                    finish(if (st == BluetoothGatt.GATT_SUCCESS) parseReceipts(c.value) else null)
                }
            }
            cont.invokeOnCancellation { finish(null) }
            try {
                gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
                if (gatt == null) finish(null)
            } catch (e: Exception) { finish(null) }
        }
}
