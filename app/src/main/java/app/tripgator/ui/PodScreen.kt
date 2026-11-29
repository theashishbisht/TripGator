package app.tripgator.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tripgator.RideController
import app.tripgator.ble.LinkState
import app.tripgator.core.protocol.ClockFormat
import app.tripgator.core.protocol.Icons as PodIcons
import app.tripgator.data.PodTheme
import java.text.SimpleDateFormat
import java.time.LocalTime
import java.util.Date
import java.util.Locale

@Composable
fun PodScreen(c: RideController) {
    val link by c.link.state.collectAsState()
    val enabled by c.enabled.collectAsState()
    val settings by c.settings.flow.collectAsState()
    val ride by c.ride.collectAsState()
    var pin by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var testIndex by remember { mutableIntStateOf(0) }
    var confirmForget by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var setTime by remember { mutableStateOf(false) }
    val paired = c.settings.podAddress != null && c.settings.paired
    val reconnect = reconnectAction(c, link)
    val connected = link == LinkState.Connected

    DisposableEffect(Unit) { onDispose { if (testing) c.testIcon(null) } }

    if (showLog) {
        FrameLogScreen(c) { showLog = false }
        return
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Tripper Pod", style = MaterialTheme.typography.titleLarge)
                            Text(link.label, color = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            c.settings.podAddress?.let { Text("Pod $it", style = MaterialTheme.typography.bodySmall) }
                        }
                        Switch(enabled, { if (it) c.enable() else c.disable() })
                    }
                    Text("Keep this on: TripGator waits in the background and connects within seconds of ignition-on.",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        Button(reconnect) { Text("Reconnect") }
                        OutlinedButton({ c.enable(); c.link.startPairing() }) { Text(if (paired) "Re-pair" else "Pair Pod") }
                    }
                    if (c.settings.podAddress != null) TextButton({ confirmForget = true }) { Text("Forget this Pod") }
                }
            }
        }

        if (link == LinkState.EnterPin) item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("Type the PIN shown on the Pod", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(pin, { pin = it.filter(Char::isLetterOrDigit).take(6) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text("PIN") })
                    Button({ c.link.submitPin(pin); pin = "" }, enabled = pin.isNotEmpty(), modifier = Modifier.padding(top = 6.dp)) { Text("Send PIN") }
                }
            }
        }

        if (link == LinkState.Waiting || link == LinkState.NoPod) item {
            Text("Pairing tip: switch the ignition on, then tap Pair within ~20 s. The Pod only advertises for about 30 s " +
                "after ignition-on; if you miss it, switch the ignition off and on again. Close the official RE app first.",
                style = MaterialTheme.typography.bodySmall)
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("Pod screen mode", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PodTheme.entries.forEach { t ->
                            FilterChip(settings.podTheme == t, { c.settings.update { it.copy(podTheme = t) } }, { Text(t.label) })
                        }
                    }
                    Text("Applies to navigation, compass and icon test, not the Pod's own clock. Auto follows sunrise and sunset.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("Pod clock", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(ClockFormat.H24 to "24 h", ClockFormat.H12 to "12 h").forEach { (f, label) ->
                            FilterChip(settings.pod.clock == f,
                                { c.settings.update { it.copy(pod = it.pod.copy(clock = f)) }; c.link.syncClock() }, { Text(label) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ setTime = true }) { Text("Set time") }
                        OutlinedButton({ c.settings.update { it.copy(clockOffsetMin = 0) }; c.link.syncClock() }) { Text("Use phone time") }
                    }
                    Text((if (settings.clockOffsetMin == 0) "Showing phone time. " else "Showing your own time setting. ") +
                        if (connected) "Changes are sent now." else "Changes are sent when the Pod connects.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("Icon test (bike parked)", style = MaterialTheme.typography.titleMedium)
                    Text("Shows each icon on the Pod so you can check arrows, roundabouts and U-turns for Indian roads.",
                        style = MaterialTheme.typography.bodySmall)
                    val (code, name) = PodIcons.testable[testIndex]
                    Text("0x%02X  %s".format(code, name), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val canTest = connected && !ride.navigating
                        OutlinedButton({ testIndex = (testIndex - 1 + PodIcons.testable.size) % PodIcons.testable.size; if (testing) c.testIcon(PodIcons.testable[testIndex].first) }) { Text("Prev") }
                        Button({ testing = !testing; c.testIcon(if (testing) PodIcons.testable[testIndex].first else null) }, enabled = canTest || testing) { Text(if (testing) "Stop" else "Show") }
                        OutlinedButton({ testIndex = (testIndex + 1) % PodIcons.testable.size; if (testing) c.testIcon(PodIcons.testable[testIndex].first) }) { Text("Next") }
                    }
                }
            }
        }

        item { TextButton({ showLog = true }, Modifier.padding(bottom = 12.dp)) { Text("Show frame log") } }
    }

    if (setTime) SetTimeDialog(c) { setTime = false }

    if (confirmForget) AlertDialog(
        onDismissRequest = { confirmForget = false },
        title = { Text("Forget this Pod?") },
        text = { Text("You'll need to pair again with a PIN shown on the Pod.") },
        confirmButton = { TextButton({ c.link.forgetPod(); confirmForget = false }) { Text("Forget") } },
        dismissButton = { TextButton({ confirmForget = false }) { Text("Cancel") } },
    )
}

/** Stores the difference from phone time, so the chosen time survives reconnects. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetTimeDialog(c: RideController, close: () -> Unit) {
    val start = remember { LocalTime.now().plusMinutes(c.settings.value.clockOffsetMin.toLong()) }
    val picker = rememberTimePickerState(start.hour, start.minute, is24Hour = c.settings.value.pod.clock == ClockFormat.H24)
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Set Pod time") },
        text = { TimeInput(picker) },
        confirmButton = {
            TextButton({
                val now = LocalTime.now()
                val offset = Math.floorMod((picker.hour * 60 + picker.minute) - (now.hour * 60 + now.minute), 24 * 60)
                c.settings.update { it.copy(clockOffsetMin = offset) }
                c.link.syncClock()
                close()
            }) { Text("Set") }
        },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

@Composable
private fun FrameLogScreen(c: RideController, back: () -> Unit) {
    val log by c.link.log.collectAsState()
    val fmt = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(back) { Text("← Back") }
            Text("Frame log", style = MaterialTheme.typography.titleMedium)
        }
        if (log.isEmpty()) Text("Nothing sent or received yet.", modifier = Modifier.padding(top = 12.dp))
        LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            items(log.takeLast(150).reversed()) { f ->
                Text(
                    "${fmt.format(Date(f.atMs))} ${if (f.note.isNotEmpty() && f.hex.isEmpty()) "··" else if (f.outbound) "→" else "←"} ${f.hex} ${f.note}",
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                )
            }
        }
    }
}
