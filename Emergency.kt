@file:OptIn(ExperimentalMaterial3Api::class)

package com.grammesh.app.feature.emergency

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grammesh.app.core.common.*
import com.grammesh.app.ui.*

@Composable
fun EmergencyScreen(vm: MeshViewModel) {
    val groups by vm.groups.collectAsStateWithLifecycle()
    val devices by vm.devices.collectAsStateWithLifecycle()
    val history by vm.emergency.collectAsStateWithLifecycle()
    val recipients by vm.recipients.collectAsStateWithLifecycle()
    var cat by remember { mutableStateOf(EmergencyCategory.GENERAL) }
    var text by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<String?>("ALL") } // "ALL" or a group id
    var confirm by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val joined = groups.filter { it.status == GroupStatus.JOINED }
    val paired = devices.count { it.pairState == PairState.PAIRED }
    val targetName = if (target == "ALL") "all $paired paired device(s)" else joined.firstOrNull { it.groupId == target }?.name ?: "group"

    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Send emergency message?") },
        text = { Text("Category: ${cat.label}\nTo: $targetName\n\nIt is sent only over Bluetooth to GRAM-MESH phones. Official emergency services are NOT contacted. Delivery is not guaranteed.") },
        confirmButton = { TextButton({
            confirm = false
            vm.sendEmergency(cat, text, if (target == "ALL") null else target) { n -> result = if (n > 0) "Stored for sending ($n). Status will show once a phone confirms." else "Nothing sent: no paired recipient or empty text."; if (n > 0) text = "" }
        }) { Text("Send") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } })

    GmScaffold("Emergency") { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Disclaimer("GRAM-MESH is NOT a replacement for official emergency services. Call your local emergency number if you can. Messages here only reach GRAM-MESH phones, and an emergency message is only shown as delivered after a verified acknowledgement.") }
            item { SectionTitle("Category") }
            item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(EmergencyCategory.values().toList()) { c -> FilterChip(cat == c, { cat = c }, label = { Text(c.label) }, modifier = Modifier.heightIn(min = 44.dp)) }
            } }
            item { OutlinedTextField(text, { text = it.take(Limits.MAX_TEXT_CHARS) }, Modifier.fillMaxWidth(), label = { Text("Message") }, minLines = 3) }
            item { SectionTitle("Send to") }
            item { Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(target == "ALL", { target = "ALL" }); Text("All paired devices ($paired)")
                }
                joined.forEach { g -> Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(target == g.groupId, { target = g.groupId }); Text("Group: ${g.name}")
                } }
            } }
            item {
                Button({ confirm = true }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = text.isNotBlank() && (target != "ALL" || paired > 0),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Review and send…") }
                result?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
            }
            item { SectionTitle("Emergency history") }
            if (history.isEmpty()) item { EmptyState(Icons.Filled.Warning, "No emergency messages", "Sent and received emergency messages appear here with their forwarding and acknowledgement status.") }
            items(history, key = { it.e.messageId }) { m ->
                val mine = m.e.direction == Direction.OUT
                val rec = recipients.filter { it.messageId == m.e.messageId }
                GmCard {
                    Text(m.category?.let { runCatching { EmergencyCategory.valueOf(it).label }.getOrDefault(it) } ?: "Emergency", fontWeight = FontWeight.Bold)
                    Text(m.text)
                    Spacer(Modifier.height(4.dp))
                    Text(fmtTime(m.e.createdAt) + if (mine) "  ·  ${m.e.status.label}" + if (rec.isNotEmpty()) "  ·  ${rec.count { it.acked }}/${rec.size} acknowledged" else "" else "  ·  received",
                        style = MaterialTheme.typography.labelSmall, color = if (mine) statusColor(m.e.status) else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
