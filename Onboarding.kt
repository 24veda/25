@file:OptIn(ExperimentalMaterial3Api::class)

package com.grammesh.app.feature.onboarding

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.grammesh.app.core.ble.BlePerms
import com.grammesh.app.ui.*

@Composable
fun WelcomeScreen(onContinue: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(24.dp))
        MeshLogo(112.dp)
        Spacer(Modifier.height(12.dp))
        Text("GRAM-MESH", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text("Communication Beyond Connectivity", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        GmCard {
            Text("Offline messaging between phones", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text("GRAM-MESH sends encrypted messages directly between nearby phones over Bluetooth Low Energy, with no internet, account or server. A message can hop through other GRAM-MESH phones when they pass within range.")
        }
        Spacer(Modifier.height(12.dp))
        GmCard {
            Text("Privacy", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text("Everything stays on your phone. No contacts are read, no location is collected, and only phones you approve can exchange messages with you.")
        }
        Spacer(Modifier.height(12.dp))
        GmCard {
            Text("Permissions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            BlePerms.required().forEach { Text("• " + BlePerms.explain(it), style = MaterialTheme.typography.bodyMedium); Spacer(Modifier.height(4.dp)) }
            Text("Nothing is requested until you start the mesh, and Bluetooth is never turned on without asking you.", style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(12.dp))
        Disclaimer("GRAM-MESH is an opportunistic Bluetooth store-and-forward network. It cannot guarantee delivery, range or continuous connectivity, and it is not a replacement for official emergency services.")
        Spacer(Modifier.height(20.dp))
        Button(onClick = onContinue, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Continue") }
    }
}

@Composable
fun SetupScreen(vm: MeshViewModel, onDone: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var discoverable by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    GmScaffold("Set up this device") { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Create your device identity. A random device ID and encryption keys are generated on this phone; nothing is uploaded.")
            OutlinedTextField(name, { name = it.take(32) }, label = { Text("Display name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("Shown to phones you pair with. Use any name you like.") })
            GmCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Be discoverable", fontWeight = FontWeight.SemiBold)
                        Text("Lets nearby GRAM-MESH phones see this phone so they can request pairing. You can change this any time.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(discoverable, { discoverable = it })
                }
            }
            GmCard {
                Text("Encryption keys", fontWeight = FontWeight.SemiBold)
                Text("Messages use AES-256-GCM. Keys are protected by the Android Keystore. You will compare a 6-digit code with each new contact to confirm no one is in the middle.", style = MaterialTheme.typography.bodySmall)
            }
            Button(
                onClick = { busy = true; vm.completeSetup(name.ifBlank { "GRAM-MESH user" }, discoverable, onDone) },
                enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) { Text(if (busy) "Creating…" else "Create identity") }
            Spacer(Modifier.height(16.dp))
        }
    }
}
