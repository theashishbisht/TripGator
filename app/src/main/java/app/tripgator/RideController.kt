package app.tripgator

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import app.tripgator.ble.LinkState
import app.tripgator.ble.TripperLink
import app.tripgator.core.nav.Geo
import app.tripgator.core.nav.GpsGap
import app.tripgator.core.nav.Guidance
import app.tripgator.core.nav.LatLon
import app.tripgator.core.nav.ManeuverKind
import app.tripgator.core.nav.PodFrameBuilder
import app.tripgator.core.nav.Route
import app.tripgator.core.nav.RerouteGate
import app.tripgator.core.nav.RouteTracker
import app.tripgator.core.nav.SunClock
import app.tripgator.core.protocol.Commands
import app.tripgator.core.protocol.CompassDir
import app.tripgator.core.protocol.Icons
import app.tripgator.core.protocol.NavFrame
import app.tripgator.core.protocol.BottomLine
import app.tripgator.data.MapsServices
import app.tripgator.data.PodTheme
import app.tripgator.data.RouteStore
import app.tripgator.data.Settings
import app.tripgator.data.Stop
import app.tripgator.map.OfflineMaps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalTime

data class RideState(
    val navigating: Boolean = false,
    val route: Route? = null,
    val stops: List<Stop> = emptyList(),
    val provider: String = "",
    val guidance: Guidance? = null,
    val frame: NavFrame? = null,
    val status: String = "",
    val rerouting: Boolean = false,
    val gpsLost: Boolean = false, // too long without GPS to trust any distance
)

data class Fix(val at: LatLon, val accuracyM: Float, val speedMps: Float, val bearing: Float?, val timeMs: Long)

/**
 * Application-wide brain: owns the Pod link, GPS and turn-by-turn guidance. The foreground service
 * only exists to keep this process alive with the screen off.
 */
@SuppressLint("MissingPermission")
class RideController(private val app: Context, val settings: Settings, val routes: RouteStore, val maps: MapsServices) {

    val link = TripperLink(app, settings)
    val offlineMaps = OfflineMaps(app) { settings.value.mapStyleUrl }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _ride = MutableStateFlow(RideState())
    val ride: StateFlow<RideState> = _ride.asStateFlow()
    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix.asStateFlow()
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private var tracker: RouteTracker? = null
    private var routeStartedAt = 0L
    private var arrivedAt = 0L
    private var gate = RerouteGate()
    private var rerouteJob: Job? = null
    private val gap = GpsGap()
    private var lastGuidance: Guidance? = null // from the last GPS fix on the current route
    private var gapJob: Job? = null
    private var testIconCode: Int? = null

    private val wakeLock = (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TripGator:link")

    init {
        // Hold a CPU wake lock only while the Pod is actually connected (ignition on) or we are navigating,
        // so keepalives are never late with the screen off. Released as soon as the bike is switched off.
        scope.launch {
            link.state.collectLatest { s ->
                val needed = s == LinkState.Connected || _ride.value.navigating
                if (needed && !wakeLock.isHeld) wakeLock.acquire(12 * 60 * 60 * 1000L)
                if (!needed && wakeLock.isHeld) wakeLock.release()
                updateLocationNeed()
            }
        }
        scope.launch {
            settings.flow.collectLatest {
                updateLocationNeed()
                if (!it.compassWhenIdle && !_ride.value.navigating && testIconCode == null) { lastCompass = null; link.setScreen(null) }
                testIconCode?.let(::testIcon) // redraw in case the Pod theme changed
            }
        }
    }

    // ---------------------------------------------------------------- service on/off

    fun enable() {
        if (_enabled.value) return
        _enabled.value = true
        ContextCompat.startForegroundService(app, Intent(app, RideService::class.java))
        link.start()
    }

    /** Android restarted our service after killing the app: pick the Pod link up again. False = nothing to resume. */
    fun resumeFromService(): Boolean {
        if (_enabled.value) return true
        val allowed = android.os.Build.VERSION.SDK_INT < 31 ||
            listOf(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT).all {
                ContextCompat.checkSelfPermission(app, it) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }
        if (settings.podAddress == null || !allowed) return false
        _enabled.value = true
        link.start()
        return true
    }

    fun disable() {
        stopNavigation()
        _enabled.value = false
        link.stop()
        app.stopService(Intent(app, RideService::class.java))
        if (wakeLock.isHeld) wakeLock.release()
        updateLocationNeed()
    }

    // ---------------------------------------------------------------- navigation

    fun startNavigation(route: Route, stops: List<Stop>, provider: String) {
        enable()
        rerouteJob?.cancel()
        gate = RerouteGate()
        tracker = RouteTracker(route)
        routeStartedAt = System.currentTimeMillis()
        arrivedAt = 0L
        lastGuidance = null
        gapJob?.cancel()
        gapJob = scope.launch { while (isActive) { delay(1_000); checkGps() } }
        _ride.value = RideState(navigating = true, route = route, stops = stops, provider = provider, status = "Navigating")
        link.setScreen(Commands.routeStarted(isNight()))
        if (!wakeLock.isHeld) wakeLock.acquire(12 * 60 * 60 * 1000L)
        updateLocationNeed()
        RideService.refresh(app)
    }

    fun stopNavigation() {
        rerouteJob?.cancel()
        gapJob?.cancel()
        tracker = null
        lastGuidance = null
        _ride.value = _ride.value.copy(navigating = false, guidance = null, frame = null, status = "", rerouting = false, gpsLost = false)
        // Clearing the screen lets the Pod time out and come back on its own clock; we reconnect automatically.
        link.setScreen(null)
        if (link.state.value != LinkState.Connected && wakeLock.isHeld) wakeLock.release()
        updateLocationNeed()
        RideService.refresh(app)
    }

    /** Show one icon on the Pod (Icon Test screen). null ends the test. */
    fun testIcon(code: Int?) {
        testIconCode = code
        if (code == null) { link.setScreen(null); return }
        if (_ride.value.navigating) return
        link.setScreen(Commands.navigation(NavFrame(code, 123, if (isNight()) 1 else 0, bottom = BottomLine.TotalDistance(4500))))
    }

    private fun onFix(f: Fix) {
        _fix.value = f
        val t = tracker
        if (t == null) { idleScreen(f); return }
        val now = System.currentTimeMillis()
        val g = t.update(f.at, f.accuracyM.toDouble())
        lastGuidance = g
        if (_ride.value.gpsLost) _ride.value = _ride.value.copy(gpsLost = false)
        val prefs = settings.value.pod
        val night = isNight()

        if (g.arrived) {
            if (arrivedAt == 0L) arrivedAt = now
            val frame = NavFrame(Icons.DESTINATION, 0, (if (night) 1 else 0) or 0x50, bottom = BottomLine.TotalDistance(0))
            link.setScreen(Commands.navigation(frame))
            _ride.value = _ride.value.copy(guidance = g, frame = frame, status = "You have arrived")
            if (now - arrivedAt > 8_000) stopNavigation()
            return
        }

        when (gate.onFix(now, g.offRoute)) {
            RerouteGate.Action.START -> reroute(f, g)
            RerouteGate.Action.CANCEL -> { rerouteJob?.cancel(); _ride.value = _ride.value.copy(rerouting = false) }
            RerouteGate.Action.NONE -> {}
        }
        if (gate.showRecalculating(now)) return

        val frame = PodFrameBuilder.build(g, prefs, LocalTime.now().toSecondOfDay(), night)
        _ride.value = _ride.value.copy(guidance = g, frame = frame, status = when {
            g.offRoute && gate.running -> "Off route - weak signal, still looking for a new route"
            g.offRoute -> "Off route - follow the line back"
            else -> "Navigating"
        })
        if (now - routeStartedAt < 2_000) return // let "route started" show briefly
        link.setScreen(Commands.navigation(frame))
    }

    /** Every second while navigating: GPS can go quiet (a tunnel), and then nothing else would update the Pod. */
    private fun checkGps() {
        if (arrivedAt != 0L) {
            if (System.currentTimeMillis() - arrivedAt > 8_000) stopNavigation()
            return
        }
        if (_ride.value.guidance == null) return // no position yet on this ride
        val now = SystemClock.elapsedRealtime()
        when (gap.state(now)) {
            GpsGap.State.FRESH -> {}
            GpsGap.State.ESTIMATE -> {
                val g = lastGuidance ?: return
                if (g.offRoute || gate.showRecalculating(System.currentTimeMillis())) return
                val e = gap.estimate(g, now)
                val frame = PodFrameBuilder.build(e, settings.value.pod, LocalTime.now().toSecondOfDay(), isNight())
                _ride.value = _ride.value.copy(guidance = e, frame = frame, status = "No GPS - distance estimated")
                link.setScreen(Commands.navigation(frame))
            }
            // The Pod has no known "GPS lost" screen; this one shows no distance.
            GpsGap.State.LOST -> {
                _ride.value = _ride.value.copy(gpsLost = true,
                    status = if (locationOn) "Guidance resumes when GPS returns" else "Turn on Location to continue")
                link.setScreen(Commands.recalculating(isNight()))
            }
        }
    }

    private fun reroute(f: Fix, g: Guidance) {
        val route = _ride.value.route ?: return gate.finished()
        val stops = _ride.value.stops
        // Remaining destinations = waypoint/arrival manoeuvres still ahead of us.
        val ahead = route.maneuvers.count {
            (it.kind == ManeuverKind.WAYPOINT || it.kind == ManeuverKind.ARRIVE) &&
                route.cumulative[it.pointIndex] > g.alongM
        }.coerceAtLeast(1)
        val remaining = stops.takeLast(ahead.coerceAtMost(stops.size))
        _ride.value = _ride.value.copy(rerouting = true, status = "Recalculating...")
        link.setScreen(Commands.recalculating(isNight()))
        rerouteJob = scope.launch {
            val router = maps.routerFor(_ride.value.provider)
            val result = runCatching { router.routes(Stop("My location", f.at), remaining).first() }
            ensureActive() // ride ended or replaced, or route rejoined meanwhile: don't touch its state
            gate.finished()
            result.onSuccess { r ->
                tracker = RouteTracker(r)
                lastGuidance = null // belongs to the old route
                _ride.value = _ride.value.copy(route = r, stops = remaining, rerouting = false, status = "Navigating")
            }.onFailure {
                // No signal: keep guiding along the stored route; the tracker re-snaps when we rejoin it.
                _ride.value = _ride.value.copy(rerouting = false, status = "Off route - no data, follow the line back")
            }
        }
    }

    private var lastCompass: CompassDir? = null

    private fun idleScreen(f: Fix) {
        if (testIconCode != null) return
        if (!settings.value.compassWhenIdle) return
        val b = f.bearing
        if (b != null && f.speedMps > 1.5f) {
            val d = CompassDir.fromBearing(b.toDouble())
            // Hysteresis: only switch sector once we're clearly inside the new one.
            val keep = lastCompass?.let { cur -> angleDiff(b.toDouble(), sectorCentre(cur)) < 30 } ?: false
            if (!keep) lastCompass = d
        }
        lastCompass?.let { link.setScreen(Commands.compass(it, isNight())) }
    }

    private fun sectorCentre(d: CompassDir) = when (d) {
        CompassDir.N -> 0.0; CompassDir.NE -> 45.0; CompassDir.E -> 90.0; CompassDir.SE -> 135.0
        CompassDir.S -> 180.0; CompassDir.SW -> 225.0; CompassDir.W -> 270.0; CompassDir.NW -> 315.0
    }
    private fun angleDiff(a: Double, b: Double) = Math.abs(((a - b + 540) % 360) - 180)

    private var nightCache = false
    private var nightCheckedAt = 0L
    private fun isNight(): Boolean {
        when (settings.value.podTheme) {
            PodTheme.LIGHT -> return false
            PodTheme.DARK -> return true
            PodTheme.AUTO -> {}
        }
        val now = System.currentTimeMillis()
        val at = _fix.value?.at ?: return LocalTime.now().let { it.hour >= 18 || it.hour < 6 }
        if (now - nightCheckedAt > 60_000) { nightCache = SunClock.isNight(at.lat, at.lon, now); nightCheckedAt = now }
        return nightCache
    }

    // ---------------------------------------------------------------- GPS

    private val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var listening = false
    private var lastGpsAt = -NETWORK_AFTER_MS
    val locationOn: Boolean get() = LocationManagerCompat.isLocationEnabled(lm)
    private var uiWatchers = 0

    /** The map screen asks for location while visible; navigation and compass ask while active. */
    fun watchLocation(on: Boolean) { uiWatchers = (uiWatchers + if (on) 1 else -1).coerceAtLeast(0); updateLocationNeed() }

    // An explicit object (not a lambda): on Android < 11 the other LocationListener methods are abstract.
    private val listener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            val now = SystemClock.elapsedRealtime()
            if (now - l.elapsedRealtimeNanos / 1_000_000 > FRESH_MS) return // "last known" can be hours old and far away
            if (l.provider == LocationManager.GPS_PROVIDER) {
                lastGpsAt = now
                gap.onFix(l.elapsedRealtimeNanos / 1_000_000, if (l.hasSpeed()) l.speed.toDouble() else 0.0)
            }
            // Network position helps indoors while planning; guidance only ever uses GPS.
            else if (_ride.value.navigating || now - lastGpsAt < NETWORK_AFTER_MS || l.accuracy > 300) return
            onFix(Fix(LatLon(l.latitude, l.longitude), l.accuracy, l.speed, if (l.hasBearing()) l.bearing else null, l.time))
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    }

    private fun updateLocationNeed() {
        val compass = settings.value.compassWhenIdle && link.state.value == LinkState.Connected
        val need = _ride.value.navigating || uiWatchers > 0 || compass
        if (need && !listening) {
            _fix.value?.let { if (System.currentTimeMillis() - it.timeMs > FRESH_MS) _fix.value = null }
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) runCatching {
                if (provider !in lm.allProviders) return@runCatching
                lm.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
                listening = true
                lm.getLastKnownLocation(provider)?.let { listener.onLocationChanged(it) }
            }
        } else if (!need && listening) {
            lm.removeUpdates(listener); listening = false
        }
    }

    private companion object {
        const val FRESH_MS = 120_000L
        const val NETWORK_AFTER_MS = 10_000L
    }

    fun distanceToRouteStart(r: Route): Double? = _fix.value?.let { Geo.distance(it.at, r.points.first()) }
}
