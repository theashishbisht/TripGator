package app.tripgator.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.tripgator.core.nav.LatLon
import app.tripgator.core.nav.Route
import app.tripgator.data.RiderMarker
import app.tripgator.data.Stop
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.JointType
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.RoundCap
import com.google.maps.android.compose.CameraMoveStartedReason
import com.google.maps.android.compose.ComposeMapColorScheme
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberMarkerState

/**
 * Phone map using the Google Maps SDK: live traffic, your position, the chosen route, other route choices in grey
 * (tap one to choose it), start and stops. [onCenter] reports the point under the middle of the map.
 */
@Composable
fun GoogleRideMap(
    routes: List<Route>,
    route: Route?,
    stops: List<Stop>,
    origin: LatLon?,
    me: LatLon?,
    marker: RiderMarker,
    heading: Float,
    recenter: Int,
    follow: Boolean,
    traffic: Boolean,
    dark: Boolean,
    onLongPress: (LatLon) -> Unit,
    onTap: () -> Unit,
    onSelectRoute: (Int) -> Unit,
    onCenter: (LatLon) -> Unit,
    topPadding: Int,
    bottomPadding: Int,
    modifier: Modifier = Modifier,
) {
    val camera = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(LatLng(me?.lat ?: 20.6, me?.lon ?: 78.9), if (me != null) 14f else 4f)
    }
    var loaded by remember { mutableStateOf(false) }
    val center by rememberUpdatedState(onCenter)
    val select by rememberUpdatedState(onSelectRoute)

    val context = LocalContext.current
    val custom = marker != RiderMarker.DOT && me != null

    GoogleMap(
        modifier = modifier,
        cameraPositionState = camera,
        properties = MapProperties(isMyLocationEnabled = !custom, // until the first GPS fix there is no place for our own marker
            isTrafficEnabled = traffic),
        uiSettings = MapUiSettings(zoomControlsEnabled = false, myLocationButtonEnabled = false, // RideScreen has its own, for every marker
            mapToolbarEnabled = false),
        mapColorScheme = if (dark) ComposeMapColorScheme.DARK else ComposeMapColorScheme.LIGHT,
        contentPadding = PaddingValues(top = topPadding.dp, bottom = bottomPadding.dp),
        onMapLoaded = { loaded = true },
        onMapClick = { onTap() },
        onMapLongClick = { onLongPress(LatLon(it.latitude, it.longitude)) },
    ) {
        routes.forEachIndexed { i, r ->
            key(i, r) {
                val pts = remember(r) { r.points.map { LatLng(it.lat, it.lon) } }
                if (r === route) {
                    Polyline(points = pts, color = Palette.RouteEdge, width = 22f, startCap = RoundCap(), endCap = RoundCap(), jointType = JointType.ROUND, zIndex = 2f)
                    Polyline(points = pts, color = Palette.Route, width = 14f, startCap = RoundCap(), endCap = RoundCap(), jointType = JointType.ROUND, zIndex = 3f)
                } else {
                    Polyline(points = pts, color = Palette.OtherRoute, width = 18f, startCap = RoundCap(), endCap = RoundCap(), jointType = JointType.ROUND,
                        zIndex = 1f, clickable = true, onClick = { select(i) })
                }
            }
        }
        if (custom) {
            val at = LatLng(me.lat, me.lon)
            val state = rememberMarkerState(key = "rider", position = at)
            LaunchedEffect(at) { state.position = at }
            val icon = remember(marker) { marker.bitmap(context)?.let(BitmapDescriptorFactory::fromBitmap) }
            Marker(state = state, title = "You", icon = icon, anchor = Offset(0.5f, 0.5f), flat = marker.turn,
                rotation = if (marker.turn) heading else 0f, zIndex = 10f)
        }
        origin?.let { at ->
            key(at) {
                Marker(state = rememberMarkerState(key = "start-$at", position = LatLng(at.lat, at.lon)), title = "Start",
                    icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_GREEN))
            }
        }
        stops.forEachIndexed { i, s ->
            val at = s.at ?: return@forEachIndexed
            key(i, at) { Marker(state = rememberMarkerState(key = "$i-$at", position = LatLng(at.lat, at.lon)), title = s.label) }
        }
    }

    LaunchedEffect(loaded) {
        if (loaded) snapshotFlow { camera.position.target }.collect { center(LatLon(it.latitude, it.longitude)) }
    }
    // Fit all route choices when planning (not again just because another one was chosen).
    LaunchedEffect(routes, loaded, follow) {
        val points = routes.flatMap { it.points }
        if (!loaded || follow || points.size < 2) return@LaunchedEffect
        val b = LatLngBounds.builder().apply { points.forEach { include(LatLng(it.lat, it.lon)) } }.build()
        runCatching { camera.animate(CameraUpdateFactory.newLatLngBounds(b, 80), 700) }
    }
    // Dragging or zooming while riding pauses following, until My location is tapped.
    var following by remember(follow) { mutableStateOf(follow) }
    LaunchedEffect(follow) {
        snapshotFlow { camera.isMoving && camera.cameraMoveStartedReason == CameraMoveStartedReason.GESTURE }
            .collect { if (it) following = false }
    }
    LaunchedEffect(recenter) {
        if (recenter > 0) following = follow
        if (recenter > 0 && loaded && me != null) runCatching { camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(me.lat, me.lon), 16f), 600) }
    }
    // Follow the rider while navigating; centre once otherwise.
    var centred by remember { mutableStateOf(false) }
    LaunchedEffect(me, loaded, following) {
        if (!loaded || me == null) return@LaunchedEffect
        if (following) runCatching { camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(me.lat, me.lon), 16.5f), 600) }
        else if (!follow && !centred && route == null) { centred = true; runCatching { camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(me.lat, me.lon), 14f), 600) } }
    }
}
