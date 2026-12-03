@file:OptIn(ExperimentalMaterial3Api::class)

package com.grammesh.app.feature.network

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grammesh.app.core.common.PairState
import com.grammesh.app.ui.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Composable
fun NetworkScreen(vm: MeshViewModel, onBack: () -> Unit) {
    val devices by vm.devices.collectAsStateWithLifecycle()
    val nearby by vm.ble.nearby.collectAsStateWithLifecycle()
    val fwd by vm.forwarding.collectAsStateWithLifecycle()
    val known = devices.filter { it.pairState == PairState.PAIRED }
    val tm = rememberTextMeasurer()
    val line = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.outline
    val node = MaterialTheme.colorScheme.secondary
    val core = MaterialTheme.colorScheme.tertiary
    val txt = MaterialTheme.colorScheme.onBackground
    fun who(id: String) = devices.firstOrNull { it.deviceId == id }?.name ?: id.take(6)

    GmScaffold("Network view", onBack) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Canvas(Modifier.fillMaxWidth().height(300.dp)) {
                    val c = Offset(size.width / 2, size.height / 2)
                    val r = min(size.width, size.height) / 2 - 56.dp.toPx()
                    known.forEachIndexed { i, d ->
                        val ang = 2 * PI * i / known.size - PI / 2
                        val p = Offset(c.x + (r * cos(ang)).toFloat(), c.y + (r * sin(ang)).toFloat())
                        val inRange = nearby.containsKey(d.deviceId)
                        drawLine(if (inRange) line else dim, c, p, strokeWidth = 3.dp.toPx(), pathEffect = if (inRange) null else PathEffect.dashPathEffect(floatArrayOf(12f, 12f)))
                        drawCircle(node, 14.dp.toPx(), p)
                        drawText(tm, d.name.take(12), Offset(p.x - 32.dp.toPx(), p.y + 18.dp.toPx()), TextStyle(color = txt, fontSize = 11.sp))
                    }
                    drawCircle(core, 22.dp.toPx(), c)
                    drawText(tm, "This device", Offset(c.x - 30.dp.toPx(), c.y + 26.dp.toPx()), TextStyle(color = txt, fontSize = 11.sp))
                }
            }
            item { Disclaimer("Solid line: the device is in Bluetooth range now. Dashed line: paired but not in range. A line never means a message was delivered. Positions are only for layout; no locations are used.") }
            item { SectionTitle("Known participating devices") }
            if (known.isEmpty()) item { Text("No paired devices yet.", style = MaterialTheme.typography.bodySmall) }
            items(known, key = { it.deviceId }) { d ->
                Text("${d.name} — ${if (nearby.containsKey(d.deviceId)) "in range" else "last seen ${ago(d.lastSeen)}"}")
            }
            item { SectionTitle("Recorded forwarding paths") }
            if (fwd.isEmpty()) item { Text("Nothing recorded yet.", style = MaterialTheme.typography.bodySmall) }
            items(fwd, key = { it.id }) { f ->
                Text("Message ${f.messageId.take(8)}: " + (if (f.direction == "SENT_TO") "this device → ${who(f.peerId)}" else "${who(f.peerId)} → this device") + " (${fmtTime(f.at)})",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
