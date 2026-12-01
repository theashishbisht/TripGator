package app.tripgator.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.tripgator.RideController
import app.tripgator.core.nav.BottomMode
import app.tripgator.core.nav.TrafficSide
import app.tripgator.data.MapEngine
import app.tripgator.data.RiderMarker
import app.tripgator.data.RouteFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@SuppressLint("BatteryLife")
@Composable
fun SettingsScreen(c: RideController) {
    val s by c.settings.flow.collectAsState()
    val ctx = LocalContext.current
    val pm = ctx.getSystemService(PowerManager::class.java)
    var routing by remember(s.routingUrl) { mutableStateOf(s.routingUrl) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("MAPS & ROUTING", style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MapEngine.entries.forEach { e -> FilterChip(s.engine == e, { c.settings.update { it.copy(engine = e) } }, { Text(e.label) }) }
        }
        Text(when {
            s.engine == MapEngine.GOOGLE && !c.maps.hasGoogleKey -> "This build has no Google Maps API key, so TripGator uses OpenStreetMap. Add MAPS_API_KEY (README) and rebuild."
            s.engine == MapEngine.GOOGLE -> "Google map with live traffic, Google search and two-wheeler routes. Planning needs data; a planned route rides without it. Google routes are kept 30 days."
            else -> "OpenStreetMap: downloadable offline maps (Routes tab) and saved routes that never expire."
        }, style = MaterialTheme.typography.bodySmall)
        if (s.engine == MapEngine.GOOGLE) {
            Toggle("Two-wheeler routes", "Google's motorbike/scooter routing (falls back to car routes where unavailable)", s.twoWheeler) { v -> c.settings.update { it.copy(twoWheeler = v) } }
            Toggle("Avoid tolls", "", s.avoidTolls) { v -> c.settings.update { it.copy(avoidTolls = v) } }
            Toggle("Avoid highways", "Good for relaxed rides", s.avoidHighways) { v -> c.settings.update { it.copy(avoidHighways = v) } }
            Toggle("Show live traffic on the map", "", s.showTraffic) { v -> c.settings.update { it.copy(showTraffic = v) } }
            Toggle("Dark map", "Off is easier to read in daylight", s.darkMap) { v -> c.settings.update { it.copy(darkMap = v) } }
        }

        Label("Your marker on the map")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            RiderMarker.entries.forEach { m ->
                FilterChip(s.riderMarker == m, { c.settings.update { it.copy(riderMarker = m) } }, { Text(m.label) },
                    leadingIcon = {
                        val picture = m.drawable
                        if (picture != null) Image(painterResource(picture), null, Modifier.size(28.dp))
                        else Box(Modifier.size(14.dp).background(Palette.MeDot, CircleShape))
                    })
            }
        }
        Text("Bike and Arrow turn the way you ride. Dot also shows how accurate the position is on a Google map.", style = MaterialTheme.typography.bodySmall)

        HorizontalDivider()
        Text("POD DISPLAY", style = MaterialTheme.typography.titleLarge)

        Label("Bottom line")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(BottomMode.REMAINING_DISTANCE to "Distance left", BottomMode.TIME_REMAINING to "Time left", BottomMode.ARRIVAL_TIME to "Arrival time").forEach { (m, t) ->
                FilterChip(s.pod.bottomMode == m, { c.settings.update { it.copy(pod = it.pod.copy(bottomMode = m)) } }, { Text(t) })
            }
        }
        Label("Driving side (sets roundabout and U-turn icons)")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(s.pod.trafficSide == TrafficSide.LEFT, { c.settings.update { it.copy(pod = it.pod.copy(trafficSide = TrafficSide.LEFT)) } }, { Text("Left (India)") })
            FilterChip(s.pod.trafficSide == TrafficSide.RIGHT, { c.settings.update { it.copy(pod = it.pod.copy(trafficSide = TrafficSide.RIGHT)) } }, { Text("Right") })
        }
        Toggle("\"Then\" arrow for back-to-back turns", "Small second arrow when the next turn follows within 150 m (experimental)", s.pod.thenArrow) { v ->
            c.settings.update { it.copy(pod = it.pod.copy(thenArrow = v)) }
        }
        Toggle("Brighten as the turn gets close", "Same behaviour as the official app", s.pod.intensityByDistance) { v ->
            c.settings.update { it.copy(pod = it.pod.copy(intensityByDistance = v)) }
        }
        Toggle("Compass when not navigating", "Uses GPS, so it costs some battery. Off = the Pod shows its clock.", s.compassWhenIdle) { v ->
            c.settings.update { it.copy(compassWhenIdle = v) }
        }

        HorizontalDivider()
        Text("BATTERY & RELIABILITY", style = MaterialTheme.typography.titleLarge)
        val exempt = pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true
        Text(if (exempt) "Battery optimisation: off for TripGator ✓" else
            "Phones like Redmi, Realme, Vivo and Samsung kill background apps. Allow TripGator to run unrestricted, or the Pod will disconnect with the screen off.",
            style = MaterialTheme.typography.bodySmall)
        if (!exempt) Button({
            ctx.startActivity(Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
        }) { Text("Allow unrestricted battery") }
        TextButton({ ctx.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }) {
            Text("Open app settings (autostart / battery saver)")
        }
        Toggle("Keep phone screen on while riding", "Uses more battery; the Pod works fine with the screen off", s.keepScreenOn) { v ->
            c.settings.update { it.copy(keepScreenOn = v) }
        }

        HorizontalDivider()
        RouteBackup(c)

        HorizontalDivider()
        Text("OPENSTREETMAP ROUTING SERVER", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(routing, { routing = it }, label = { Text("OSRM server") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ c.settings.update { it.copy(routingUrl = routing.trim().ifBlank { app.tripgator.data.AppSettings.DEFAULT_OSRM }) } }) { Text("Save") }
            TextButton({ routing = app.tripgator.data.AppSettings.DEFAULT_OSRM; c.settings.update { it.copy(routingUrl = routing) } }) { Text("Reset") }
        }
        Text("Default is the public OSRM demo server (car profile, fair-use). Planning a route needs data; riding it doesn't.",
            style = MaterialTheme.typography.bodySmall)

        HorizontalDivider()
        Text("ABOUT", style = MaterialTheme.typography.titleLarge)
        Text("TripGator is an independent personal project and is not affiliated with or endorsed by Royal Enfield. " +
            "It only sends display commands to the Pod (it can't update firmware). Keep your eyes on the road.",
            style = MaterialTheme.typography.bodySmall)
        Text("Google mode: Map data ©Google, routing & search by Google Maps Platform. OpenStreetMap mode: © OpenStreetMap contributors, OSRM, Nominatim, OpenFreeMap. Title font: Inter Tight, SIL Open Font License 1.1.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun RouteBackup(c: RideController) {
    val routes by c.routes.routes.collectAsState()
    val files = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun run(what: String, job: () -> String) {
        busy = true; note = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(job) }
            note = r.getOrElse { "$what failed. ${it.message?.take(160).orEmpty()}" }
            busy = false
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) run("Export") {
            val all = c.routes.routes.value
            val bytes = RouteFile.write(all)
            (files.openOutputStream(uri, "wt") ?: throw java.io.IOException("The file could not be opened")).use { it.write(bytes) }
            "Routes exported: ${all.size}"
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run("Import") {
            val found = (files.openInputStream(uri) ?: throw java.io.IOException("The file could not be opened")).use { RouteFile.read(it, System.currentTimeMillis()) }
            val added = c.routes.addMissing(found.routes)
            listOfNotNull("Routes added: $added",
                (found.routes.size - added).takeIf { it > 0 }?.let { "$it already here" },
                found.unreadable.takeIf { it > 0 }?.let { "$it could not be read" }).joinToString(", ")
        }
    }

    Text("SAVED ROUTES", style = MaterialTheme.typography.titleLarge)
    Text("Keep a copy before uninstalling or changing phones. Google routes are exported as places and planned again online. " +
        "The file lists your places in plain text, so keep it private.", style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ note = null; runCatching { export.launch("TripGator-routes-${LocalDate.now()}.json") }.onFailure { note = "No file app found" } },
            enabled = !busy && routes.isNotEmpty()) { Text("Export") }
        OutlinedButton({ note = null; runCatching { import.launch(arrayOf("*/*")) }.onFailure { note = "No file app found" } },
            enabled = !busy) { Text("Import") }
    }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun Label(t: String) = Text(t, style = MaterialTheme.typography.labelLarge)

@Composable
private fun Toggle(title: String, sub: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall)
        }
        Switch(value, onChange)
    }
}
