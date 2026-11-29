package app.tripgator.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tripgator.PlanState
import app.tripgator.Planner
import app.tripgator.RideController
import app.tripgator.ble.LinkState
import app.tripgator.core.nav.LatLon
import app.tripgator.core.protocol.Icons as PodIcons
import app.tripgator.data.GoogleApis
import app.tripgator.data.MapEngine

@Composable
fun RideScreen(c: RideController, planner: Planner) {
    val plan by planner.state.collectAsState()
    val ride by c.ride.collectAsState()
    val fix by c.fix.collectAsState()
    val link by c.link.state.collectAsState()
    val settings by c.settings.flow.collectAsState()
    var query by remember { mutableStateOf("") }
    var saveDialog by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var center by remember { mutableStateOf<LatLon?>(null) }
    val reconnect = reconnectAction(c, link)
    val pickingNow = picking && !ride.navigating
    var recenter by remember { mutableIntStateOf(0) }
    // GPS gives no direction when standing still: keep facing the last one.
    var heading by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(fix) { fix?.let { f -> if (f.speedMps > 1.5f) f.bearing?.let { heading = it } } }

    DisposableEffect(Unit) { c.watchLocation(true); onDispose { c.watchLocation(false) } }
    BackHandler(pickingNow) { picking = false }

    Box(Modifier.fillMaxSize()) {
        val shownRoute = if (ride.navigating) ride.route else plan.route
        val shownRoutes = if (ride.navigating) remember(ride.route) { listOfNotNull(ride.route) } else plan.alternatives
        val shownStops = if (ride.navigating) ride.stops else plan.stops
        val shownOrigin = if (ride.navigating) null else plan.origin?.at
        val longPress: (LatLon) -> Unit = { if (!ride.navigating && !picking) planner.addPoint(it) }
        // Google route content may only be shown on a Google map, whatever the current setting.
        val shownProvider = if (ride.navigating) ride.provider else plan.provider
        val useGoogle = c.maps.hasGoogleKey && (c.maps.engine == MapEngine.GOOGLE || shownProvider == GoogleApis.ID)
        if (useGoogle) {
            // While picking, no padding: the map's centre must be exactly under the pin in the middle of the screen.
            GoogleRideMap(shownRoutes, shownRoute, shownStops, shownOrigin, fix?.at, settings.riderMarker, heading, recenter, follow = ride.navigating,
                traffic = settings.showTraffic, dark = settings.darkMap, onLongPress = longPress,
                onSelectRoute = planner::selectRoute, onCenter = { center = it },
                topPadding = if (pickingNow) 0 else 120,
                bottomPadding = if (pickingNow) 0 else if (ride.navigating) 170 else if (plan.stops.isNotEmpty()) 280 else 70,
                modifier = Modifier.fillMaxSize())
        } else {
            PodMap(
                styleUrl = settings.mapStyleUrl, routes = shownRoutes, route = shownRoute, stops = shownStops, origin = shownOrigin,
                me = fix?.at, marker = settings.riderMarker, heading = heading, recenter = recenter, follow = ride.navigating, onLongPress = longPress, onSelectRoute = planner::selectRoute,
                onCenter = { center = it }, modifier = Modifier.fillMaxSize(),
            )
        }

        if (pickingNow) {
            // Lifted by half its height so the tip of the pin, not its middle, marks the spot.
            Icon(Icons.Default.Place, "Pin", Modifier.align(Alignment.Center).offset(y = (-22).dp).size(48.dp),
                tint = MaterialTheme.colorScheme.error)
            PickCard(hasDestination = plan.stops.isNotEmpty(), center = center, planner = planner,
                done = { picking = false }, modifier = Modifier.align(Alignment.BottomCenter))
            return@Box
        }

        Column(Modifier.fillMaxWidth().padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PodChip(link) { c.enable(); c.link.connectNow() }
                Spacer(Modifier.weight(1f))
                FilledTonalButton(reconnect) { Text("Reconnect Pod") }
            }
            if (settings.engine == MapEngine.GOOGLE && !c.maps.hasGoogleKey) {
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.padding(top = 4.dp)) {
                    Text("No Google Maps API key in this build: using OpenStreetMap. See README → Google Maps setup.",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
                }
            }
            Spacer(Modifier.padding(3.dp))
            if (!ride.navigating) {
                Surface(shape = RoundedCornerShape(14.dp), tonalElevation = 3.dp, shadowElevation = 4.dp) {
                    Column {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it; planner.search(it) },
                            placeholder = { Text(if (plan.searchingStart) "Search a starting point" else "Search a destination") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { planner.search(query, submit = true) }),
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            trailingIcon = {
                                if (plan.searching) CircularProgressIndicator(Modifier.width(20.dp), strokeWidth = 2.dp)
                                else if (query.isNotEmpty() || plan.searchingStart) IconButton({
                                    query = ""; planner.clearResults(); planner.searchForStart(false)
                                }) { Icon(Icons.Default.Clear, "Clear") }
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (plan.results.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 280.dp)) {
                            items(plan.results) { p ->
                                Column(Modifier.fillMaxWidth().clickable { planner.addPlace(p); query = "" }.padding(12.dp)) {
                                    Text(p.name, fontWeight = FontWeight.SemiBold)
                                    Text(p.detail, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                HorizontalDivider()
                            }
                            item { Text(plan.attribution, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(8.dp)) }
                        }
                    }
                }
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp)) {
            if (ride.navigating) NavCard(ride, onStop = { c.stopNavigation() })
            else if (plan.results.isEmpty()) {
                Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ recenter++ }, enabled = fix != null) { Text("My location") }
                    FilledTonalButton({ picking = true }) {
                        Icon(Icons.Default.Place, null, Modifier.size(18.dp))
                        Text(" Pick on map")
                    }
                }
                if (plan.stops.isNotEmpty() || plan.origin != null || plan.error != null)
                    PlanCard(c, planner, plan, onSave = { saveDialog = true })
            }
        }
    }

    plan.awayFromStartM?.let { away ->
        AlertDialog(
            onDismissRequest = planner::dismissAwayFromStart,
            title = { Text("You're not at the start") },
            text = { Text("The starting point is ${formatDistance(away)} away. Navigate from where you are, through that point, to your destination?") },
            confirmButton = { TextButton(planner::rideViaStart) { Text("Navigate") } },
            dismissButton = { TextButton(planner::dismissAwayFromStart) { Text("Cancel") } },
        )
    }

    if (saveDialog) {
        var name by remember { mutableStateOf(plan.stops.lastOrNull()?.label ?: "") }
        AlertDialog(
            onDismissRequest = { saveDialog = false },
            title = { Text("Save route") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton({ planner.save(name); saveDialog = false }) { Text("Save") } },
            dismissButton = { TextButton({ saveDialog = false }) { Text("Cancel") } },
        )
    }
}

/** "Reconnect" for the Ride and Pod screens. Dropping a working link has a catch, so that case asks first. */
@Composable
fun reconnectAction(c: RideController, link: LinkState): () -> Unit {
    var confirm by remember { mutableStateOf(false) }
    val now = { c.enable(); c.link.reconnect(); Unit }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Reconnect the Pod?") },
        text = { Text("The Pod is connected. After disconnecting, it may only be found again once you switch the ignition off and on.") },
        confirmButton = { TextButton({ confirm = false; now() }) { Text("Reconnect") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
    )
    return { if (link == LinkState.Connected) confirm = true else now() }
}

@Composable
private fun PodChip(link: LinkState, onTap: () -> Unit) {
    val ok = link == LinkState.Connected
    AssistChip(
        onClick = onTap,
        colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surface),
        label = { Text(if (ok) "Pod connected" else "Pod: ${link.label}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Box(Modifier.size(10.dp).background(if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, RoundedCornerShape(5.dp))) },
        modifier = Modifier.width(210.dp),
    )
}

/** Shown while a pin sits in the middle of the map. */
@Composable
private fun PickCard(hasDestination: Boolean, center: LatLon?, planner: Planner, done: () -> Unit, modifier: Modifier) {
    fun use(f: (LatLon) -> Unit) { center?.let(f); done() }
    Card(modifier.fillMaxWidth().padding(10.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Move the map so the pin is on the spot", style = MaterialTheme.typography.titleMedium)
            Button({ use(planner::setDestinationPin) }, Modifier.fillMaxWidth(), enabled = center != null) { Text("Set as destination") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ use(planner::setStartPin) }, enabled = center != null) { Text("Set as start") }
                if (hasDestination) OutlinedButton({ use(planner::addViaPin) }, enabled = center != null) { Text("Go via here") }
            }
            TextButton(done) { Text("Cancel") }
        }
    }
}

@Composable
private fun PlanCard(c: RideController, planner: Planner, plan: PlanState, onSave: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).heightIn(max = 130.dp).verticalScroll(rememberScrollState())) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("From: ${plan.origin?.label ?: "Your location"}  ✎",
                            Modifier.weight(1f).clickable { planner.searchForStart(true) }.padding(vertical = 8.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (plan.searchingStart) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        if (plan.origin != null) IconButton({ planner.setStart(null) }) { Icon(Icons.Default.Close, "Start from my location") }
                    }
                    plan.stops.forEachIndexed { i, s ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${if (i == plan.stops.lastIndex) "To" else "Via"}: ${s.label}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton({ planner.removeStop(i) }) { Icon(Icons.Default.Close, "Remove stop") }
                        }
                    }
                }
                if (plan.stops.isNotEmpty()) OutlinedButton(planner::swap) { Text("⇅ Swap") }
            }
            if (plan.alternatives.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    plan.alternatives.forEachIndexed { i, r ->
                        FilterChip(r === plan.route, { planner.selectRoute(i) },
                            { Text("${formatDuration(r.durationS)} · %.1f km".format(r.distanceM / 1000)) })
                    }
                }
                Text("Tap a grey road on the map, or a button above, to choose a route", style = MaterialTheme.typography.labelSmall)
            }
            plan.route?.let { r ->
                Text("%.1f km  ·  %s  ·  %d turns".format(r.distanceM / 1000, formatDuration(r.durationS), r.maneuvers.size),
                    style = MaterialTheme.typography.titleMedium)
            }
            if (plan.busy) Text("Finding route...")
            if (plan.route != null && plan.attribution.isNotBlank()) Text(plan.attribution, style = MaterialTheme.typography.labelSmall)
            plan.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState())) {
                if (plan.route == null && plan.error != null) Button({ planner.computeRoute() }) { Text("Retry") }
                Button({ planner.go() }, enabled = plan.route != null) { Text("Ride") }
                OutlinedButton(onSave, enabled = plan.route != null) { Text(if (plan.savedId != null) "Saved" else "Save") }
                if (c.maps.engine == MapEngine.OSM) OutlinedButton({ plan.route?.let { c.offlineMaps.downloadRoute(plan.stops.lastOrNull()?.label ?: "Route", it.points) } },
                    enabled = plan.route != null) { Text("Offline map") }
                TextButton({ planner.clear() }) { Text("Clear") }
            }
        }
    }
}

@Composable
private fun NavCard(ride: app.tripgator.RideState, onStop: () -> Unit) {
    val g = ride.guidance
    val f = ride.frame
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(f?.let { iconName(it.icon) } ?: "Waiting for GPS...", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                if (g != null) {
                    Text("in ${formatDistance(g.distToNextM)}" + (g.next?.road?.takeIf { it.isNotBlank() }?.let { "  ·  $it" } ?: ""), fontSize = 18.sp)
                    Text("${formatDistance(g.remainingM)} left  ·  ${formatDuration(g.remainingS)}", style = MaterialTheme.typography.bodyMedium)
                }
                Text(ride.status, style = MaterialTheme.typography.bodySmall,
                    color = if (g?.offRoute == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onStop) { Text("End") }
        }
    }
}

fun iconName(code: Int): String = PodIcons.testable.firstOrNull { it.first == code }?.second ?: "Icon 0x%02X".format(code)

fun formatDistance(m: Double): String = if (m < 1000) "${(m / 10).toInt() * 10} m" else "%.1f km".format(m / 1000)

fun formatDuration(s: Double): String {
    val min = (s / 60).toInt()
    return if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
}
