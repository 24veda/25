@file:OptIn(ExperimentalMaterial3Api::class)

package com.grammesh.app.feature.chats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.grammesh.app.core.common.*
import com.grammesh.app.ui.*

private data class Conv(val id: String, val title: String, val subtitle: String, val group: Boolean)

@Composable
fun ChatsScreen(vm: MeshViewModel, nav: NavController) {
    val devices by vm.devices.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var del by remember { mutableStateOf<Conv?>(null) }

    val invites = groups.filter { it.status == GroupStatus.INVITED }
    val convs = (devices.filter { it.pairState == PairState.PAIRED }.map { Conv(it.deviceId, it.name, "Direct chat", false) } +
        groups.filter { it.status == GroupStatus.JOINED }.map { Conv(it.groupId, it.name, "Group", true) })
        .filter { it.title.contains(query, ignoreCase = true) }

    del?.let { c ->
        AlertDialog(onDismissRequest = { del = null }, title = { Text("Delete conversation?") },
            text = { Text("Messages in \"${c.title}\" are erased from this phone and no longer forwarded by it. Copies already on other phones are not affected.") },
            confirmButton = { TextButton({ vm.deleteConversation(c.id); del = null }) { Text("Delete") } },
            dismissButton = { TextButton({ del = null }) { Text("Cancel") } })
    }

    GmScaffold("Chats", actions = { IconButton({ nav.navigate("groups") }) { Icon(Icons.Filled.Group, "Groups") } }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search conversations") }, leadingIcon = { Icon(Icons.Filled.Search, null) }) }
            items(invites, key = { "inv" + it.groupId }) { g ->
                GmCard(container = MaterialTheme.colorScheme.secondaryContainer) {
                    Text("Group invitation: ${g.name}", fontWeight = FontWeight.SemiBold)
                    Text("Joining shares this group's key with you so you can read its messages.", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ vm.accept(g.groupId) }, Modifier.heightIn(min = 48.dp)) { Text("Join") }
                        OutlinedButton({ vm.decline(g.groupId) }, Modifier.heightIn(min = 48.dp)) { Text("Decline") }
                    }
                }
            }
            if (convs.isEmpty()) item {
                EmptyState(Icons.Filled.Forum, "No conversations yet", "Pair with a nearby GRAM-MESH phone from the Nearby tab, or create a group. Chats appear here once a device is paired.")
            }
            items(convs, key = { it.id }) { c ->
                GmCard(Modifier.clickable { nav.navigate("chat/${c.id}/${c.group}") }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (c.group) Icons.Filled.Group else Icons.Filled.Person, null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Text(c.title, fontWeight = FontWeight.SemiBold); Text(c.subtitle, style = MaterialTheme.typography.bodySmall) }
                        IconButton({ del = c }) { Icon(Icons.Filled.Delete, "Delete conversation") }
                    }
                }
            }
        }
    }
}

@Composable
fun ChatScreen(vm: MeshViewModel, id: String, group: Boolean, onBack: () -> Unit) {
    val msgs by remember(id) { vm.chat(id) }.collectAsStateWithLifecycle(emptyList())
    val devices by vm.devices.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val recipients by vm.recipients.collectAsStateWithLifecycle()
    val expiry by vm.expiryHours.collectAsStateWithLifecycle()
    var text by remember { mutableStateOf("") }
    var help by remember { mutableStateOf(false) }
    val title = if (group) groups.firstOrNull { it.groupId == id }?.name ?: "Group" else devices.firstOrNull { it.deviceId == id }?.name ?: "Chat"
    val canSend = if (group) groups.any { it.groupId == id && it.status == GroupStatus.JOINED } else devices.any { it.deviceId == id && it.pairState == PairState.PAIRED }
    val listState = rememberLazyListState()
    LaunchedEffect(msgs.size) { if (msgs.isNotEmpty()) listState.animateScrollToItem(msgs.size - 1) }

    if (help) AlertDialog(onDismissRequest = { help = false }, title = { Text("What the statuses mean") },
        text = { LazyColumn { items(DeliveryStatus.values().toList()) { s -> Text("${s.label}: ${s.meaning}", Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall) } } },
        confirmButton = { TextButton({ help = false }) { Text("OK") } })

    GmScaffold(title, onBack, actions = { IconButton({ help = true }) { Icon(Icons.Filled.Info, "Status help") } }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding()) {
            Text("Messages expire after $expiry h if undelivered. Delivery is not guaranteed.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (msgs.isEmpty()) item { EmptyState(Icons.Filled.Forum, "No messages yet", "Messages you write are stored here and sent when a paired phone is in range.") }
                items(msgs, key = { it.e.messageId }) { m ->
                    val mine = m.e.direction == Direction.OUT
                    val rec = recipients.filter { it.messageId == m.e.messageId }
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                        Surface(
                            color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(18.dp), modifier = Modifier.widthIn(max = 300.dp)
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                if (m.e.type == MsgType.EMERGENCY) Pill("EMERGENCY • ${m.category?.let { runCatching { EmergencyCategory.valueOf(it).label }.getOrDefault(it) } ?: ""}", MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)
                                Text(m.text)
                            }
                        }
                        val extra = if (mine && group && rec.isNotEmpty()) " • ${rec.count { it.acked }}/${rec.size} acknowledged" else ""
                        Text(fmtTime(m.e.createdAt) + if (mine) "  ·  ${m.e.status.label}$extra" else "  ·  received", style = MaterialTheme.typography.labelSmall, color = if (mine) statusColor(m.e.status) else MaterialTheme.colorScheme.onSurfaceVariant)
                        if (mine && m.e.status == DeliveryStatus.FAILED) TextButton({ vm.retry(m.e.messageId) }) { Text("Retry") }
                    }
                }
            }
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it.take(Limits.MAX_TEXT_CHARS) }, Modifier.weight(1f), enabled = canSend, maxLines = 4,
                    placeholder = { Text(if (canSend) "Message" else "Not available (not paired / not a member)") })
                Spacer(Modifier.width(8.dp))
                FilledIconButton({ vm.send(id, group, text); text = "" }, Modifier.size(48.dp), enabled = canSend && text.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
            }
        }
    }
}
