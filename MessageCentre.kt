@file:OptIn(ExperimentalMaterial3Api::class)

package com.grammesh.app.feature.messages

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grammesh.app.core.common.*
import com.grammesh.app.core.repository.UiMessage
import com.grammesh.app.ui.*

private val tabs = listOf("Sent", "Received", "Pending", "Forwarded", "Expired", "Failed", "Acks")
private val pending = setOf(DeliveryStatus.CREATED, DeliveryStatus.STORED_LOCALLY, DeliveryStatus.WAITING_FOR_DEVICE, DeliveryStatus.SENT_TO_DIRECT_DEVICE, DeliveryStatus.RECEIVED_BY_RELAY)

@Composable
fun MessageCentreScreen(vm: MeshViewModel, onBack: () -> Unit) {
    val all by vm.centre.collectAsStateWithLifecycle()
    val acks by vm.acks.collectAsStateWithLifecycle()
    val devices by vm.devices.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    fun who(id: String) = devices.firstOrNull { it.deviceId == id }?.name ?: id.take(6)

    val list: List<UiMessage> = when (tab) {
        0 -> all.filter { it.e.direction == Direction.OUT }
        1 -> all.filter { it.e.direction == Direction.IN }
        2 -> all.filter { it.e.direction == Direction.OUT && it.e.status in pending }
        3 -> all.filter { it.e.direction == Direction.RELAY && it.e.status == DeliveryStatus.FORWARDED }
        4 -> all.filter { it.e.status == DeliveryStatus.EXPIRED }
        5 -> all.filter { it.e.status == DeliveryStatus.FAILED }
        else -> emptyList()
    }

    GmScaffold("Message centre", onBack) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            ScrollableTabRow(tab, edgePadding = 8.dp, containerColor = MaterialTheme.colorScheme.background) {
                tabs.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, Modifier.heightIn(min = 48.dp), text = { Text(t) }) }
            }
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tab == 6) {
                    if (acks.isEmpty()) item { EmptyState(Icons.Filled.Inbox, "No acknowledgements", "Appear when a destination phone's verified acknowledgement reaches this phone.") }
                    items(acks, key = { it.messageId + it.byDeviceId }) { a ->
                        GmCard { Text("Acknowledged by ${who(a.byDeviceId)}", fontWeight = FontWeight.SemiBold); Text("Message ${a.messageId.take(8)} • ${fmtTime(a.at)}", style = MaterialTheme.typography.bodySmall) }
                    }
                } else {
                    if (list.isEmpty()) item { EmptyState(Icons.Filled.Inbox, "Nothing here", "No ${tabs[tab].lowercase()} messages.") }
                    items(list, key = { it.e.messageId }) { m ->
                        GmCard {
                            val relay = m.e.direction == Direction.RELAY
                            Text(if (relay) "Relayed for others (content not readable here)" else m.text.take(120), fontWeight = FontWeight.Medium)
                            Text("${fmtTime(m.e.createdAt)} • id ${m.e.messageId.take(8)} • hop ${m.e.hop}/${m.e.maxHop} • expires ${fmtTime(m.e.expiresAt)}", style = MaterialTheme.typography.bodySmall)
                            Text(m.e.status.label, style = MaterialTheme.typography.labelMedium, color = statusColor(m.e.status))
                        }
                    }
                }
            }
        }
    }
}
