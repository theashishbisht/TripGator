package app.tripgator.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.tripgator.Planner
import app.tripgator.RideController
import app.tripgator.data.SavedRoute
import java.text.DateFormat
import java.util.Date

@Composable
fun RoutesScreen(c: RideController, planner: Planner, openRide: () -> Unit) {
    val routes by c.routes.routes.collectAsState()
    val packs by c.offlineMaps.packs.collectAsState()
    val settings by c.settings.flow.collectAsState()
    val fix by c.fix.collectAsState()
    var confirmDelete by remember { mutableStateOf<SavedRoute?>(null) }
    var areaDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { c.offlineMaps.refresh(); c.routes.refresh() }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("SAVED ROUTES", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 12.dp)) }
        item {
            Text("Saved routes ride with no mobile data: turn-by-turn runs from GPS alone. Google routes are kept for 30 days " +
                "(Google's rule), then re-planned automatically the next time you ride them online.", style = MaterialTheme.typography.bodySmall)
        }
        if (routes.isEmpty()) item { Text("Nothing saved yet. Plan a route on the Ride tab and tap Save.") }
        items(routes, key = { it.id }) { r ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(r.name, style = MaterialTheme.typography.titleMedium)
                    val by = if (r.provider == app.tripgator.data.GoogleApis.ID) "Google" else "OpenStreetMap"
                    Text(r.route?.let { "%.1f km · %s · ".format(it.distanceM / 1000, formatDuration(it.durationS)) }.orEmpty() +
                        "${r.stops.size} stops · $by · ${DateFormat.getDateInstance().format(Date(r.createdAt))}", style = MaterialTheme.typography.bodySmall)
                    if (r.needsReplan) Text("Re-plans online when you tap Ride (Google routes can be kept for only 30 days)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState())) {
                        Button({ planner.ride(r); openRide() }) { Text("Ride") }
                        OutlinedButton({ planner.load(r); openRide() }) { Text("Show") }
                        r.route?.let { rt -> if (r.provider != app.tripgator.data.GoogleApis.ID)
                            OutlinedButton({ c.offlineMaps.downloadRoute(r.name, rt.points) }) { Text("Offline map") } }
                        TextButton({ confirmDelete = r }) { Text("Delete") }
                    }
                }
            }
        }

        item { Text("OFFLINE MAPS (OPENSTREETMAP MODE)", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp)) }
        item {
            Text("Google doesn't allow third-party apps to download its maps. For rides with no signal, switch Settings → Maps to " +
                "OpenStreetMap and download areas here. The Pod's turn-by-turn never needs a map either way.",
                style = MaterialTheme.typography.bodySmall)
        }
        item { OutlinedButton({ areaDialog = true }, enabled = fix != null) { Text(if (fix == null) "Waiting for GPS..." else "Download area around me") } }
        items(packs, key = { it.group }) { p ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium)
                    val pct = if (p.required > 0) p.completed.toFloat() / p.required else 0f
                    if (!p.done) LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                    Text((if (p.done) "Ready offline" else "Downloading ${(pct * 100).toInt()}%") + " · %.0f MB".format(p.bytes / 1e6),
                        style = MaterialTheme.typography.bodySmall)
                    p.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    TextButton({ c.offlineMaps.delete(p) }) { Text("Delete") }
                }
            }
        }
        item { Text("Offline map data © OpenStreetMap contributors · tiles by OpenFreeMap", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(vertical = 16.dp)) }
    }

    confirmDelete?.let { r ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete \"${r.name}\"?") },
            text = { Text("This removes the saved route from this phone. It can't be undone.") },
            confirmButton = { TextButton({ c.routes.delete(r.id); confirmDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton({ confirmDelete = null }) { Text("Cancel") } },
        )
    }

    if (areaDialog) {
        var km by remember { mutableStateOf("25") }
        AlertDialog(
            onDismissRequest = { areaDialog = false },
            title = { Text("Download area") },
            text = {
                Column {
                    OutlinedTextField(km, { km = it.filter(Char::isDigit).take(3) }, label = { Text("Radius (km)") }, singleLine = true)
                    Text("25 km of city at street detail is roughly 50-150 MB.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton({
                    val r = (km.toIntOrNull() ?: 25).coerceIn(2, 150)
                    fix?.let { c.offlineMaps.downloadArea("Area $r km", it.at, r.toDouble(), if (r > 60) 12.0 else 14.0) }
                    areaDialog = false
                }) { Text("Download") }
            },
            dismissButton = { TextButton({ areaDialog = false }) { Text("Cancel") } },
        )
    }
}
