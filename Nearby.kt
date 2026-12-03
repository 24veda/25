@file:OptIn(ExperimentalMaterial3Api::class)

package com.grammesh.app.feature.devices

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grammesh.app.core.common.PairState
import com.grammesh.app.core.database.DeviceEntity
import com.grammesh.app.ui.*

/** Approximate only: RSSI varies with phone model, orientation and obstacles. */
private fun signal(rssi: Int) = when { rssi > -60 -> "Very close"; rssi > -75 -> "Near"; rssi > -90 -> "Far"; else -> "Weak" }

@Composable
fun NearbyScreen(vm: MeshViewModel) {
    val rows by vm.nearbyRows.collectAsStateWithLifecycle()
    val devices by vm.devices.collectAsStateWithLifecycle()
    val st by vm.bleStatus.collectAsStateWithLifecycle()
    var confirmRevoke by remember { mutableStateOf<DeviceEntity?>(null) }
    val requests = devices.filter { it.pairState == PairState.REQUEST_RECEIVED }
    val nearbyIds = rows.map { it.id }.toSet()
    val known = devices.filter { it.deviceId !in nearbyIds && it.pairState != PairState.REQUEST_RECEIVED }

    confirmRevoke?.let { d ->
        AlertDialog(onDismissRequest = { confirmRevoke = null }, title = { Text("Revoke ${d.name}?") },
            text = { Text("Its keys are deleted, it is removed from groups you own (they get a new key), and it will no longer exchange or relay messages with you. Messages it already received stay on its phone.") },
            confirmButton = { TextButton({ vm.revoke(d.deviceId); confirmRevoke = null }) { Text("Revoke") } },
            dismissButton = { TextButton({ confirmRevoke = null }) { Text("Cancel") } })
    }

    GmScaffold("Nearby devices", actions = {
        IconButton({ vm.scanNow() }) { Icon(Icons.Filled.Refresh, "Scan now") }
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(if (!st.running) "Mesh is stopped. Start it from Home to scan." else if (st.scanning) "Scanning…" else "Scans run briefly every ~30 s to save battery.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (requests.isNotEmpty()) {
                item { SectionTitle("Pairing requests") }
                items(requests, key = { it.deviceId }) { d ->
                    GmCard {
                        Text(d.name, fontWeight = FontWeight.SemiBold)
                        Text("Compare this code with the one shown on ${d.name}'s phone:", style = MaterialTheme.typography.bodySmall)
                        Text(d.sas ?: "", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text("Only approve if both phones show the same code. A different code means someone may be intercepting.", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ vm.approve(d.deviceId) }, Modifier.heightIn(min = 48.dp)) { Text("Approve") }
                            OutlinedButton({ vm.reject(d.deviceId) }, Modifier.heightIn(min = 48.dp)) { Text("Reject") }
                        }
                    }
                }
            }
            item { SectionTitle("GRAM-MESH devices in range") }
            if (rows.isEmpty()) item { EmptyState(Icons.Filled.BluetoothSearching, "No GRAM-MESH devices seen", "Only phones advertising the GRAM-MESH protocol are listed. Other Bluetooth devices are ignored and not stored.") }
            items(rows, key = { it.id }) { r ->
                val d = r.device
                GmCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d?.name ?: "GRAM-MESH ${r.id.take(6)}", fontWeight = FontWeight.SemiBold)
                            Text("${signal(r.rssi)} (approximate) • seen ${ago(r.lastSeen)}", style = MaterialTheme.typography.bodySmall)
                        }
                        Pill(d?.pairState?.name?.replace('_', ' ')?.lowercase() ?: "not paired")
                    }
                    Spacer(Modifier.height(8.dp))
                    when (d?.pairState) {
                        null, PairState.REJECTED -> Button({ vm.requestPairing(r.id) }, Modifier.heightIn(min = 48.dp)) { Text("Request pairing") }
                        PairState.REQUEST_SENT -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Waiting for the other phone to approve…", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton({ vm.forget(r.id) }) { Text("Cancel") }
                        }
                        PairState.PAIRED -> PairedBlock(d) { confirmRevoke = d }
                        PairState.APPROVED_SEND_PENDING -> Text("Approved. Completing handshake when both phones are in range…", style = MaterialTheme.typography.bodySmall)
                        else -> {}
                    }
                }
            }
            if (known.isNotEmpty()) {
                item { SectionTitle("Known devices (not in range)") }
                items(known, key = { it.deviceId }) { d ->
                    GmCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(d.name, fontWeight = FontWeight.SemiBold)
                                Text("Last seen ${ago(d.lastSeen)} • ${d.pairState.name.replace('_', ' ').lowercase()}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (d.pairState == PairState.PAIRED) TextButton({ confirmRevoke = d }) { Text("Revoke") }
                            else TextButton({ vm.forget(d.deviceId) }) { Text("Forget") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PairedBlock(d: DeviceEntity, onRevoke: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Verification code: ${d.sas ?: "—"}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text("Must match the other phone. If it differs, revoke.", style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onRevoke) { Text("Revoke") }
    }
}
