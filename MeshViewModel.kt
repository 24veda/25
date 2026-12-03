package com.grammesh.app.ui

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.grammesh.app.MeshApp
import com.grammesh.app.core.ble.BlePerms
import com.grammesh.app.core.ble.MeshService
import com.grammesh.app.core.common.*
import com.grammesh.app.core.database.DeviceEntity
import com.grammesh.app.core.repository.Stats
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

enum class DashState(val label: String) {
    ONLINE("ONLINE TO NEARBY DEVICES"), OFFLINE("OFFLINE"), SCANNING("SCANNING"), CONNECTING("CONNECTING"),
    NO_NEARBY("NO NEARBY DEVICES"), BT_DISABLED("BLUETOOTH DISABLED"), PERMISSION("PERMISSION REQUIRED")
}

data class DashUi(
    val state: DashState = DashState.OFFLINE, val nearby: Int = 0, val connected: Int = 0,
    val pending: Int = 0, val received: Int = 0, val sent: Int = 0, val lastSync: Long? = null,
    val running: Boolean = false, val advertising: Boolean = false, val supported: Boolean = true, val locationOk: Boolean = true
)

data class NearbyRow(val id: String, val rssi: Int, val lastSeen: Long, val device: DeviceEntity?)

/** One ViewModel for the whole (small) app: exposes repository/engine state as flows and forwards user actions. */
class MeshViewModel(private val app: Application) : AndroidViewModel(app) {
    private val a = app as MeshApp
    val repo = a.repo
    val ble = a.ble

    private fun <T> Flow<T>.state(init: T) = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), init)

    val onboarded: StateFlow<Boolean?> = repo.prefFlow(PrefKeys.ONBOARDED, "0").map<String, Boolean?> { it == "1" }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val myName = repo.prefFlow(PrefKeys.NAME, "").state("")
    val myId = repo.prefFlow(PrefKeys.DEVICE_ID, "").state("")
    val discoverable = repo.prefFlow(PrefKeys.DISCOVERABLE, "1").map { it == "1" }.state(true)
    val expiryHours = repo.prefFlow(PrefKeys.EXPIRY_H, Limits.DEFAULT_EXPIRY_H.toString()).state(Limits.DEFAULT_EXPIRY_H.toString())
    val maxHops = repo.prefFlow(PrefKeys.MAX_HOPS, Limits.DEFAULT_MAX_HOPS.toString()).state(Limits.DEFAULT_MAX_HOPS.toString())
    val notifyOn = repo.prefFlow(PrefKeys.NOTIFY, "1").map { it == "1" }.state(true)
    val meshOn = repo.prefFlow(PrefKeys.MESH_ON, "0").map { it == "1" }.state(false)

    val devices = repo.devices.state(emptyList())
    val groups = repo.groups.state(emptyList())
    val recipients = repo.recipients.state(emptyList())
    val acks = repo.acks.state(emptyList())
    val forwarding = repo.forwarding.state(emptyList())
    val security = repo.securityEvents.state(emptyList())
    val bleStatus = ble.status
    val lastSyncAt = ble.lastSyncAt
    val activity = ble.activity

    val dash: StateFlow<DashUi> = combine(ble.status, ble.nearby, repo.stats(), repo.devices, repo.lastSync()) { s, nb, st: Stats, devs, last ->
        val pairedNearby = nb.keys.count { id -> devs.any { it.deviceId == id && it.pairState == PairState.PAIRED } }
        val state = when {
            !s.permissions -> DashState.PERMISSION
            !s.enabled -> DashState.BT_DISABLED
            !s.running -> DashState.OFFLINE
            s.connecting > 0 -> DashState.CONNECTING
            pairedNearby > 0 -> DashState.ONLINE
            s.scanning -> DashState.SCANNING
            else -> DashState.NO_NEARBY
        }
        DashUi(state, nb.size, s.connected, st.pending, st.received, st.sent, last, s.running, s.advertising, s.supported, s.locationOk)
    }.state(DashUi())

    val nearbyRows: StateFlow<List<NearbyRow>> = combine(ble.nearby, repo.devices) { nb, devs ->
        nb.values.sortedByDescending { it.rssi }.map { p -> NearbyRow(p.id, p.rssi, p.lastSeen, devs.firstOrNull { it.deviceId == p.id }) }
    }.state(emptyList())

    init {
        viewModelScope.launch { while (true) { ble.refreshStatus(); delay(2_000) } }
    }

    fun refreshBle() = ble.refreshStatus()

    fun completeSetup(name: String, discoverable: Boolean, onDone: () -> Unit) = viewModelScope.launch { repo.completeSetup(name, discoverable); onDone() }

    fun setMesh(on: Boolean) {
        viewModelScope.launch { repo.setPref(PrefKeys.MESH_ON, if (on) "1" else "0") }
        val i = Intent(app, MeshService::class.java)
        if (on) { if (BlePerms.granted(app)) ContextCompat.startForegroundService(app, i) } else app.stopService(i)
    }

    /** Resume the mesh after an app restart if the user had it on and permissions are still granted. */
    fun autoStart() {
        viewModelScope.launch {
            if (repo.pref(PrefKeys.MESH_ON, "0") == "1" && BlePerms.granted(app) && !ble.status.value.running) setMesh(true)
        }
    }

    fun setPref(k: String, v: String) = viewModelScope.launch { repo.setPref(k, v); ble.nudge() }
    fun rename(name: String) = viewModelScope.launch { repo.setPref(PrefKeys.NAME, cleanName(name)) }
    fun scanNow() = ble.nudge()

    // pairing
    fun requestPairing(id: String) = viewModelScope.launch { repo.requestPairing(id); ble.nudge() }
    fun approve(id: String) = viewModelScope.launch { repo.approvePairing(id); ble.nudge() }
    fun reject(id: String) = viewModelScope.launch { repo.rejectPairing(id) }
    fun forget(id: String) = viewModelScope.launch { repo.forgetDevice(id) }
    fun revoke(id: String) = viewModelScope.launch { repo.revokeDevice(id) }

    // messaging
    fun chat(conv: String) = repo.chat(conv)
    val centre = repo.centre().state(emptyList())
    val emergency = repo.emergency().state(emptyList())
    fun send(conv: String, group: Boolean, text: String) = viewModelScope.launch { if (repo.sendText(conv, group, text)) ble.nudge() }
    fun sendEmergency(cat: EmergencyCategory, text: String, groupId: String?, onDone: (Int) -> Unit) = viewModelScope.launch {
        val n = repo.sendEmergency(cat, text, groupId); if (n > 0) ble.nudge(); onDone(n)
    }
    fun retry(id: String) = viewModelScope.launch { repo.retry(id); ble.nudge() }
    fun deleteConversation(conv: String) = viewModelScope.launch { repo.deleteConversation(conv) }

    // groups
    fun group(id: String) = repo.group(id)
    fun members(id: String) = repo.members(id)
    fun createGroup(name: String, onDone: (String) -> Unit) = viewModelScope.launch { onDone(repo.createGroup(name)) }
    fun invite(gid: String, did: String) = viewModelScope.launch { repo.inviteMember(gid, did); ble.nudge() }
    fun accept(gid: String) = viewModelScope.launch { repo.acceptInvite(gid); ble.nudge() }
    fun decline(gid: String) = viewModelScope.launch { repo.declineInvite(gid) }
    fun leave(gid: String) = viewModelScope.launch { repo.leaveGroup(gid) }
    fun deleteGroup(gid: String) = viewModelScope.launch { repo.removeGroupLocally(gid) }
    fun removeMember(gid: String, did: String) = viewModelScope.launch { repo.removeMember(gid, did); ble.nudge() }

    // maintenance
    fun cleanupNow() = viewModelScope.launch { repo.cleanup() }
    suspend fun diagnostics() = repo.diagnostics()
    fun deleteAll() = viewModelScope.launch {
        setMesh(false); ble.stop(); repo.deleteAllLocalData()
    }
}
