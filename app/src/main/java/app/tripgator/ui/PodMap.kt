package app.tripgator.ui

import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.tripgator.core.nav.LatLon
import app.tripgator.core.nav.Route
import app.tripgator.data.RiderMarker
import app.tripgator.data.Stop
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource

private const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

@Composable
fun PodMap(
    styleUrl: String,
    routes: List<Route>,
    route: Route?,
    stops: List<Stop>,
    origin: LatLon?,
    me: LatLon?,
    marker: RiderMarker,
    heading: Float,
    recenter: Int,
    follow: Boolean,
    onLongPress: (LatLon) -> Unit,
    onTap: () -> Unit,
    onSelectRoute: (Int) -> Unit,
    onCenter: (LatLon) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { MapView(context).apply { onCreate(null) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val longPress by rememberUpdatedState(onLongPress)
    val tap by rememberUpdatedState(onTap)
    val select by rememberUpdatedState(onSelectRoute)
    val center by rememberUpdatedState(onCenter)

    var following by remember(follow) { mutableStateOf(follow) }
    val pause by rememberUpdatedState { following = false }

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        // Catch up if we joined after START/RESUME (e.g. switching tabs).
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStart()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onResume()
        onDispose {
            lifecycle.removeObserver(obs)
            mapView.onPause(); mapView.onStop(); mapView.onDestroy()
        }
    }

    LaunchedEffect(styleUrl) {
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.isCompassEnabled = true
            m.uiSettings.isAttributionEnabled = true
            m.cameraPosition = CameraPosition.Builder().target(LatLng(me?.lat ?: 20.6, me?.lon ?: 78.9)).zoom(if (me != null) 14.0 else 4.0).build()
            m.addOnMapLongClickListener { p -> longPress(LatLon(p.latitude, p.longitude)); true }
            m.addOnMapClickListener { p ->
                tap()
                // A finger is wider than a line: look for a grey route within a few pixels of the tap.
                val at = m.projection.toScreenLocation(p)
                val r = 24 * context.resources.displayMetrics.density / 2
                val hit = m.queryRenderedFeatures(RectF(at.x - r, at.y - r, at.x + r, at.y + r), "alt-line").firstOrNull()
                hit?.getNumberProperty("i")?.let { select(it.toInt()) }
                hit != null
            }
            fun report() { m.cameraPosition.target?.let { center(LatLon(it.latitude, it.longitude)) } }
            m.addOnCameraIdleListener { report() }
            // Dragging or zooming while riding pauses following, until My location is tapped.
            m.addOnCameraMoveStartedListener { if (it == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) pause() }
            report()
            m.setStyle(Style.Builder().fromUri(styleUrl)) { s ->
                s.addSource(GeoJsonSource("alt", EMPTY))
                s.addSource(GeoJsonSource("start", EMPTY))
                s.addSource(GeoJsonSource("route", EMPTY))
                s.addSource(GeoJsonSource("stops", EMPTY))
                s.addSource(GeoJsonSource("me", EMPTY))
                s.addLayer(LineLayer("alt-line", "alt").withProperties(
                    PropertyFactory.lineColor(Palette.OtherRoute.hex()), PropertyFactory.lineWidth(7f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(LineLayer("route-casing", "route").withProperties(
                    PropertyFactory.lineColor(Palette.RouteEdge.hex()), PropertyFactory.lineWidth(9f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(LineLayer("route-line", "route").withProperties(
                    PropertyFactory.lineColor(Palette.Route.hex()), PropertyFactory.lineWidth(6f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)))
                s.addLayer(CircleLayer("stops-dot", "stops").withProperties(
                    PropertyFactory.circleRadius(8f), PropertyFactory.circleColor(Palette.StopDot.hex()),
                    PropertyFactory.circleStrokeWidth(2f), PropertyFactory.circleStrokeColor(Palette.DotEdge.hex())))
                s.addLayer(CircleLayer("start-dot", "start").withProperties(
                    PropertyFactory.circleRadius(8f), PropertyFactory.circleColor(Palette.StartDot.hex()),
                    PropertyFactory.circleStrokeWidth(2f), PropertyFactory.circleStrokeColor(Palette.DotEdge.hex())))
                s.addLayer(CircleLayer("me-dot", "me").withProperties(
                    PropertyFactory.circleRadius(8f), PropertyFactory.circleColor(Palette.MeDot.hex()),
                    PropertyFactory.circleStrokeWidth(3f), PropertyFactory.circleStrokeColor(Palette.DotEdge.hex())))
                s.addLayer(SymbolLayer("me-icon", "me").withProperties(
                    PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true),
                    PropertyFactory.visibility(Property.NONE)))
                style = s
            }
        }
    }

    LaunchedEffect(style, routes, route) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("route")?.setGeoJson(route?.let { lineJson(it.points) } ?: EMPTY)
        s.getSourceAs<GeoJsonSource>("alt")?.setGeoJson(alternativesJson(routes, route))
    }

    // Fit all route choices when planning (not again just because another one was chosen).
    LaunchedEffect(style, routes) {
        val points = routes.flatMap { it.points }
        if (style != null && points.size >= 2 && !follow) {
            val b = LatLngBounds.Builder().includes(points.map { LatLng(it.lat, it.lon) }).build()
            map?.animateCamera(CameraUpdateFactory.newLatLngBounds(b, 120))
        }
    }

    LaunchedEffect(style, origin) {
        style?.getSourceAs<GeoJsonSource>("start")?.setGeoJson(pointsJson(listOfNotNull(origin)))
    }

    LaunchedEffect(style, stops) {
        style?.getSourceAs<GeoJsonSource>("stops")?.setGeoJson(pointsJson(stops.mapNotNull { it.at }))
    }

    var centredOnce by remember { mutableStateOf(false) }
    LaunchedEffect(style, me, following) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("me")?.setGeoJson(me?.let { pointsJson(listOf(it)) } ?: EMPTY)
        if (me != null && (following || (!follow && !centredOnce && route == null))) {
            centredOnce = true
            map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(me.lat, me.lon), if (following) 16.0 else 14.0), 600)
        }
    }

    LaunchedEffect(style, marker, heading) {
        val s = style ?: return@LaunchedEffect
        val picture = marker.bitmap(context)
        if (picture != null && s.getImage(marker.name) == null) s.addImage(marker.name, picture)
        s.getLayer("me-dot")?.setProperties(PropertyFactory.visibility(if (picture == null) Property.VISIBLE else Property.NONE))
        val icon = s.getLayer("me-icon") ?: return@LaunchedEffect
        if (picture == null) icon.setProperties(PropertyFactory.visibility(Property.NONE))
        else icon.setProperties(
            PropertyFactory.visibility(Property.VISIBLE),
            PropertyFactory.iconImage(marker.name),
            PropertyFactory.iconRotate(if (marker.turn) heading else 0f),
            PropertyFactory.iconRotationAlignment(if (marker.turn) Property.ICON_ROTATION_ALIGNMENT_MAP else Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
        )
    }

    LaunchedEffect(recenter) {
        if (recenter > 0) following = follow
        if (recenter > 0 && me != null) map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(me.lat, me.lon), 16.0), 600)
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

/** The routes other than [chosen], each tagged with its index so a tap can pick it. */
private fun alternativesJson(routes: List<Route>, chosen: Route?): String = JSONObject().put("type", "FeatureCollection")
    .put("features", JSONArray().apply {
        routes.forEachIndexed { i, r -> if (r !== chosen) put(JSONObject(lineJson(r.points)).put("properties", JSONObject().put("i", i))) }
    }).toString()

private fun lineJson(points: List<LatLon>): String = JSONObject().put("type", "Feature")
    .put("properties", JSONObject())
    .put("geometry", JSONObject().put("type", "LineString").put("coordinates", JSONArray().apply {
        points.forEach { put(JSONArray().put(it.lon).put(it.lat)) }
    })).toString()

private fun pointsJson(points: List<LatLon>): String = JSONObject().put("type", "FeatureCollection")
    .put("features", JSONArray().apply {
        points.forEach {
            put(JSONObject().put("type", "Feature").put("properties", JSONObject())
                .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(it.lon).put(it.lat))))
        }
    }).toString()
