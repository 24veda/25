@file:OptIn(ExperimentalMaterial3Api::class)

package com.grammesh.app.feature.dashboard

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.grammesh.app.core.ble.BlePerms
import com.grammesh.app.ui.*

@Composable
fun DashboardScreen(vm: MeshViewModel, nav: NavController) {
    val ui by vm.dash.collectAsStateWithLifecycle()
    val name by vm.myName.collectAsStateWithLifecycle()
    val activity by vm.activity.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var askPerm by remember { mutableStateOf(false) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refreshBle(); if (BlePerms.granted(ctx)) vm.setMesh(true)
    }
    val btLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.refreshBle() }
    LaunchedEffect(Unit) { vm.autoStart() }

    if (askPerm) AlertDialog(
        onDismissRequest = { askPerm = false },
        title = { Text("Permissions needed") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BlePerms.required().forEach { Text("• " + BlePerms.explain(it)) }
            BlePerms.notificationPermission()?.let { Text("• Notifications: shows that the mesh is running and alerts you to new messages.") }
        } },
        confirmButton = { TextButton(onClick = {
            askPerm = false
            permLauncher.launch((BlePerms.required() + listOfNotNull(BlePerms.notificationPermission())).toTypedArray())
        }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = { askPerm = false }) { Text("Not now") } }
    )

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MeshLogo(48.dp); Spacer(Modifier.width(12.dp))
                Column {
                    Text("GRAM-MESH", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(if (name.isBlank()) "Communication Beyond Connectivity" else "This device: $name", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                }
            }
        }
        item {
            val bad = ui.state == DashState.PERMISSION || ui.state == DashState.BT_DISABLED
            GmCard(container = if (bad) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer) {
                Text(ui.state.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(when (ui.state) {
                    DashState.PERMISSION -> "Grant Nearby-devices access so GRAM-MESH can find and talk to phones."
                    DashState.BT_DISABLED -> "Bluetooth is off. GRAM-MESH will not turn it on for you."
                    DashState.OFFLINE -> "The mesh is not running. Messages are still stored and readable."
                    DashState.SCANNING -> "Looking for GRAM-MESH phones in range."
                    DashState.CONNECTING -> "Exchanging messages with a nearby phone."
                    DashState.NO_NEARBY -> "No GRAM-MESH phones seen recently. Queued messages wait here."
                    DashState.ONLINE -> "A paired GRAM-MESH phone is in range. This is not a delivery confirmation."
                }, style = MaterialTheme.typography.bodyMedium)
                if (!ui.locationOk) { Spacer(Modifier.height(4.dp)); Text("Android 11 and older also need the system Location switch ON for Bluetooth scanning.", style = MaterialTheme.typography.bodySmall) }
                if (!ui.supported) { Spacer(Modifier.height(4.dp)); Text("This phone does not report Bluetooth Low Energy support.", style = MaterialTheme.typography.bodySmall) }
                Spacer(Modifier.height(12.dp))
                when {
                    ui.state == DashState.PERMISSION -> Button({ askPerm = true }, Modifier.heightIn(min = 48.dp)) { Text("Grant permissions") }
                    ui.state == DashState.BT_DISABLED -> Button({ btLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }, Modifier.heightIn(min = 48.dp)) { Text("Turn on Bluetooth…") }
                    !ui.locationOk -> Button({ btLauncher.launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }, Modifier.heightIn(min = 48.dp)) { Text("Open location settings") }
                    ui.running -> OutlinedButton({ vm.setMesh(false) }, Modifier.heightIn(min = 48.dp)) { Text("Stop mesh") }
                    else -> Button({ vm.setMesh(true) }, Modifier.heightIn(min = 48.dp)) { Text("Start mesh") }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat("Nearby devices", "${ui.nearby}", Modifier.weight(1f)); Stat("Connected", "${ui.connected}", Modifier.weight(1f))
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat("Waiting to forward", "${ui.pending}", Modifier.weight(1f)); Stat("Last communication", ago(ui.lastSync), Modifier.weight(1f))
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat("Messages received", "${ui.received}", Modifier.weight(1f)); Stat("Messages sent", "${ui.sent}", Modifier.weight(1f))
            }
        }
        item {
            GmCard {
                Text("Device status", fontWeight = FontWeight.SemiBold)
                Text(
                    "Advertising: ${if (ui.advertising) "on" else "off"}  •  Mesh: ${if (ui.running) "running" else "stopped"}",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NavChip("Messages", Icons.Filled.Inbox, Modifier.weight(1f)) { nav.navigate("messages") }
                NavChip("Network", Icons.Filled.Hub, Modifier.weight(1f)) { nav.navigate("network") }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NavChip("Groups", Icons.Filled.Group, Modifier.weight(1f)) { nav.navigate("groups") }
                NavChip("Diagnostics", Icons.Filled.Sensors, Modifier.weight(1f)) { nav.navigate("diagnostics") }
            }
        }
        item { SectionTitle("Network activity") }
        if (activity.isEmpty()) item { Text("No activity yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        else items(activity.take(8)) { Text(it, style = MaterialTheme.typography.bodySmall) }
        item { Disclaimer("GRAM-MESH can only reach phones running GRAM-MESH that are within Bluetooth range of each other, directly or through relays. Delivery is not guaranteed. Not a replacement for official emergency services.") }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    GmCard(modifier) {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NavChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick, modifier.heightIn(min = 48.dp)) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(label) }
}
