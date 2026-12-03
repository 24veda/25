@file:OptIn(ExperimentalMaterial3Api::class)

package com.grammesh.app.feature.groups

import androidx.compose.foundation.clickable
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
import androidx.navigation.NavController
import com.grammesh.app.core.common.GroupStatus
import com.grammesh.app.core.common.PairState
import com.grammesh.app.ui.*

@Composable
fun GroupsScreen(vm: MeshViewModel, nav: NavController, onBack: () -> Unit) {
    val groups by vm.groups.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    if (creating) AlertDialog(onDismissRequest = { creating = false }, title = { Text("New local group") },
        text = { OutlinedTextField(name, { name = it.take(32) }, label = { Text("Group name") }, singleLine = true) },
        confirmButton = { TextButton({ vm.createGroup(name.ifBlank { "Group" }) { gid -> nav.navigate("group/$gid") }; creating = false; name = "" }, enabled = true) { Text("Create") } },
        dismissButton = { TextButton({ creating = false }) { Text("Cancel") } })
    GmScaffold("Groups", onBack, actions = { IconButton({ creating = true }) { Icon(Icons.Filled.Add, "New group") } }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (groups.isEmpty()) item { EmptyState(Icons.Filled.Group, "No groups", "Create a group, then invite phones you have already paired with. Each member must accept before they can read group messages.") }
            items(groups, key = { it.groupId }) { g ->
                GmCard(Modifier.clickable { nav.navigate("group/${g.groupId}") }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(g.name, fontWeight = FontWeight.SemiBold); Text("Key epoch ${g.epoch}", style = MaterialTheme.typography.bodySmall) }
                        Pill(g.status.name.lowercase())
                    }
                }
            }
        }
    }
}

@Composable
fun GroupDetailScreen(vm: MeshViewModel, gid: String, onBack: () -> Unit) {
    val g by remember(gid) { vm.group(gid) }.collectAsStateWithLifecycle(null)
    val members by remember(gid) { vm.members(gid) }.collectAsStateWithLifecycle(emptyList())
    val devices by vm.devices.collectAsStateWithLifecycle()
    val me by vm.myId.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<String?>(null) }
    val group = g
    val owner = group != null && group.ownerId == me

    confirm?.let { did ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("Remove member?") },
            text = { Text("The group key is replaced and sent only to remaining members, so the removed phone cannot read future group messages. Messages it already received stay readable on that phone.") },
            confirmButton = { TextButton({ vm.removeMember(gid, did); confirm = null }) { Text("Remove") } },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } })
    }

    GmScaffold(group?.name ?: "Group", onBack) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text(if (owner) "You own this group. Only you can invite or remove members." else "Owner: ${members.firstOrNull { it.role == "OWNER" }?.name ?: "unknown"}", style = MaterialTheme.typography.bodyMedium) }
            item { SectionTitle("Members") }
            items(members, key = { it.deviceId }) { m ->
                GmCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(if (m.deviceId == me) "${m.name} (you)" else m.name, fontWeight = FontWeight.SemiBold); Text(if (m.role == "INVITED") "Invitation pending acceptance" else m.role.lowercase(), style = MaterialTheme.typography.bodySmall) }
                        if (owner && m.role != "OWNER") IconButton({ confirm = m.deviceId }) { Icon(Icons.Filled.Delete, "Remove member") }
                    }
                }
            }
            if (owner) {
                val invitable = devices.filter { d -> d.pairState == PairState.PAIRED && members.none { it.deviceId == d.deviceId } }
                item { SectionTitle("Invite a paired device") }
                if (invitable.isEmpty()) item { Text("No paired devices left to invite. Pair with phones from the Nearby tab first.", style = MaterialTheme.typography.bodySmall) }
                items(invitable, key = { "inv" + it.deviceId }) { d ->
                    GmCard { Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(d.name, Modifier.weight(1f)); Button({ vm.invite(gid, d.deviceId) }, Modifier.heightIn(min = 48.dp)) { Text("Invite") }
                    } }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
            item {
                if (group != null && group.status == GroupStatus.JOINED) {
                    OutlinedButton({ if (owner) vm.deleteGroup(gid) else vm.leave(gid); onBack() }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (owner) "Delete group from this phone" else "Leave group") }
                }
            }
        }
    }
}
