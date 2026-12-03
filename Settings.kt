@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.grammesh.app.feature.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.grammesh.app.core.common.DeliveryStatus
import com.grammesh.app.core.common.PrefKeys
import com.grammesh.app.core.repository.MeshRepository
import com.grammesh.app.ui.*

@Composable
private fun Row2(title: String, body: String, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.Medium); if (body.isNotBlank()) Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        trailing()
    }
}

@Composable
private fun Chips(options: List<String>, selected: String, label: (String) -> String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> FilterChip(selected == o, { onSelect(o) }, label = { Text(label(o)) }, modifier = Modifier.heightIn(min = 44.dp)) }
    }
}

@Composable
fun SettingsScreen(vm: MeshViewModel, nav: NavController) {
    val ctx = LocalContext.current
    val name by vm.myName.collectAsStateWithLifecycle()
    val id by vm.myId.collectAsStateWithLifecycle()
    val disc by vm.discoverable.collectAsStateWithLifecycle()
    val expiry by vm.expiryHours.collectAsStateWithLifecycle()
    val hops by vm.maxHops.collectAsStateWithLifecycle()
    val notify by vm.notifyOn.collectAsStateWithLifecycle()
    val st by vm.bleStatus.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf("") }
    var newName by remember(name) { mutableStateOf(name) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    when (dialog) {
        "name" -> AlertDialog({ dialog = "" }, title = { Text("Device name") },
            text = { OutlinedTextField(newName, { newName = it.take(32) }, singleLine = true) },
            confirmButton = { TextButton({ vm.rename(newName); dialog = "" }) { Text("Save") } },
            dismissButton = { TextButton({ dialog = "" }) { Text("Cancel") } })
        "delete" -> AlertDialog({ dialog = "" }, title = { Text("Delete all local data?") },
            text = { Text("Erases your identity, keys, paired devices, groups and every message on this phone. Other phones keep any copies they already received. This cannot be undone.") },
            confirmButton = { TextButton({ vm.deleteAll(); dialog = "" }) { Text("Delete everything") } },
            dismissButton = { TextButton({ dialog = "" }) { Text("Cancel") } })
        "help" -> AlertDialog({ dialog = "" }, title = { Text("Help") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. Open the Nearby tab on two phones and request pairing; approve on the other phone and check both show the same 6-digit code.")
                Text("2. Start the mesh from Home. Phones exchange messages when they are in Bluetooth range; this can take about half a minute.")
                Text("3. Messages to a paired phone can hop through other paired phones. Pair with your destination at least once while near it.")
                Text("Statuses:", fontWeight = FontWeight.Bold)
                DeliveryStatus.values().forEach { Text("${it.label}: ${it.meaning}", style = MaterialTheme.typography.bodySmall) }
            } },
            confirmButton = { TextButton({ dialog = "" }) { Text("OK") } })
        "about" -> AlertDialog({ dialog = "" }, title = { Text("About GRAM-MESH") },
            text = { Text("GRAM-MESH 0.1.0 — Communication Beyond Connectivity.\nStandalone, offline Bluetooth Low Energy store-and-forward messaging for Android. No internet, account, website or cloud is used.\nNot a replacement for official emergency services. Delivery is never guaranteed.") },
            confirmButton = { TextButton({ dialog = "" }) { Text("OK") } })
    }

    GmScaffold("Settings") { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { GmCard {
                Text("Device", fontWeight = FontWeight.Bold)
                Row2("Name", name) { TextButton({ dialog = "name" }) { Text("Edit") } }
                Row2("Device ID", id)
            } }
            item { GmCard {
                Text("Privacy & Bluetooth", fontWeight = FontWeight.Bold)
                Row2("Be discoverable", "Lets nearby GRAM-MESH phones see you and request pairing.") { Switch(disc, { vm.setPref(PrefKeys.DISCOVERABLE, if (it) "1" else "0") }) }
                Row2("Bluetooth", if (st.enabled) "On" else "Off") {
                    TextButton({ ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) { Text("Open settings") }
                }
                Text("GRAM-MESH never collects GPS, reads contacts, or stores unrelated Bluetooth devices.", style = MaterialTheme.typography.bodySmall)
            } }
            item { GmCard {
                Text("Message expiry", fontWeight = FontWeight.Bold)
                Text("Undelivered messages stop being forwarded after this time.", style = MaterialTheme.typography.bodySmall)
                Chips(listOf("1", "6", "24", "72"), expiry, { "$it h" }) { vm.setPref(PrefKeys.EXPIRY_H, it) }
                Spacer(Modifier.height(8.dp))
                Text("Hop limit (relay phones a message may pass through)", style = MaterialTheme.typography.bodySmall)
                Chips((1..8).map { it.toString() }, hops, { it }) { vm.setPref(PrefKeys.MAX_HOPS, it) }
                Text("Applies to messages you create from now on.", style = MaterialTheme.typography.bodySmall)
            } }
            item { GmCard {
                Text("Groups", fontWeight = FontWeight.Bold)
                OutlinedButton({ nav.navigate("groups") }, Modifier.heightIn(min = 48.dp)) { Text("Manage groups") }
            } }
            item { GmCard {
                Text("Notifications", fontWeight = FontWeight.Bold)
                Row2("Alerts for messages and requests", "Notifications never show message content.") { Switch(notify, { vm.setPref(PrefKeys.NOTIFY, if (it) "1" else "0") }) }
                if (!BlePerms.notificationsGranted(ctx)) BlePerms.notificationPermission()?.let { p ->
                    OutlinedButton({ notifLauncher.launch(p) }, Modifier.heightIn(min = 48.dp)) { Text("Allow notifications") }
                }
            } }
            item { GmCard {
                Text("Battery & background", fontWeight = FontWeight.Bold)
                Text("Android limits background Bluetooth. While the mesh is on, GRAM-MESH shows a persistent notification. Battery saver or manufacturer 'app cleaners' (Xiaomi, Oppo, Vivo, Samsung, Huawei…) may stop it. For best results open battery settings and set GRAM-MESH to 'Unrestricted' / 'Don't optimise', and allow auto-start if your phone has that option. GRAM-MESH never changes these for you.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                OutlinedButton({ ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }, Modifier.heightIn(min = 48.dp)) { Text("Open battery optimisation settings") }
                OutlinedButton({ ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }, Modifier.heightIn(min = 48.dp)) { Text("Open app settings") }
            } }
            item { GmCard {
                Text("Storage", fontWeight = FontWeight.Bold)
                OutlinedButton({ vm.cleanupNow() }, Modifier.heightIn(min = 48.dp)) { Text("Clean up expired data now") }
                Text("Expired relay copies and old logs are also removed automatically every few hours.", style = MaterialTheme.typography.bodySmall)
            } }
            item { GmCard {
                Text("Security", fontWeight = FontWeight.Bold)
                Text("AES-256-GCM encryption, ECDH P-256 pairing with a 6-digit verification code, keys wrapped by the Android Keystore. Revoke devices from the Nearby tab; remove group members from the group screen.", style = MaterialTheme.typography.bodySmall)
            } }
            item { GmCard {
                OutlinedButton({ nav.navigate("diagnostics") }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Diagnostics & security events") }
                OutlinedButton({ dialog = "help" }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Help") }
                OutlinedButton({ dialog = "about" }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("About") }
            } }
            item { Button({ dialog = "delete" }, Modifier.fillMaxWidth().heightIn(min = 52.dp), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Delete local data") } }
        }
    }
}

@Composable
fun DiagnosticsScreen(vm: MeshViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val st by vm.bleStatus.collectAsStateWithLifecycle()
    val dash by vm.dash.collectAsStateWithLifecycle()
    val sec by vm.security.collectAsStateWithLifecycle()
    var report by remember { mutableStateOf<MeshRepository.DiagReport?>(null) }
    LaunchedEffect(dash.pending, dash.sent, dash.received) { report = vm.diagnostics() }
    fun yn(b: Boolean) = if (b) "Yes" else "No"

    GmScaffold("Diagnostics", onBack) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { GmCard {
                listOf(
                    "Bluetooth LE supported" to yn(st.supported),
                    "Bluetooth enabled" to yn(st.enabled),
                    "Permissions granted" to yn(BlePerms.granted(ctx)),
                    "Location switch OK (needed on Android 11 and older)" to yn(st.locationOk),
                    "Advertising available" to yn(st.advertiseSupported),
                    "Scanning available" to yn(st.scanSupported),
                    "Advertising now" to yn(st.advertising),
                    "Scanning now" to yn(st.scanning),
                    "GATT connections (active)" to "${st.connected}",
                    "GATT connecting" to "${st.connecting}",
                    "Database" to (report?.let { if (it.dbOk) "OK (${it.total} message rows)" else "ERROR" } ?: "checking…"),
                    "Encryption self-test" to (report?.let { if (it.cryptoOk) "Passed" else "FAILED" } ?: "checking…"),
                    "Pending messages" to "${dash.pending}",
                    "Forwarding queue" to (report?.queue?.toString() ?: "…"),
                    "Last communication" to ago(dash.lastSync),
                    "Last error" to (st.lastError ?: "none")
                ).forEach { (k, v) -> Row2(k, "") { Text(v, fontWeight = FontWeight.SemiBold) } }
            } }
            item { SectionTitle("Security events (last 30 days, no secrets logged)") }
            if (sec.isEmpty()) item { Text("None.", style = MaterialTheme.typography.bodySmall) }
            items(sec, key = { it.id }) { e -> Text("${fmtTime(e.at)}  ${e.kind}  ${e.detail}", style = MaterialTheme.typography.bodySmall) }
        }
    }
}
