package app.tripgator

import app.tripgator.core.nav.Geo
import app.tripgator.core.nav.LatLon
import app.tripgator.core.nav.Route
import app.tripgator.data.MapEngine
import app.tripgator.data.MapsServices
import app.tripgator.data.Place
import app.tripgator.data.SavedRoute
import app.tripgator.data.Stop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException

/** [Stop.source] of a stop that stands for "where the rider is". */
private const val ME = "me"

/** Farther than this from a chosen start, "Ride" first asks whether to go there. */
private const val NEAR_START_M = 300.0

/** [PlanState.editing] value for the starting point. */
const val START = -1

data class PlanState(
    val origin: Stop? = null,              // null = start from your position
    val stops: List<Stop> = emptyList(),   // destinations in order
    val route: Route? = null,              // the chosen one of [alternatives]
    val alternatives: List<Route> = emptyList(),
    val provider: String = "",
    val fetchedAt: Long = 0,
    val savedId: String? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val results: List<Place> = emptyList(),
    val searching: Boolean = false,
    val attribution: String = "",
    val editing: Int? = null,              // what the next search result replaces: a stop, or [START]; null = add a stop
    val searchError: String? = null,
    val awayFromStartM: Double? = null,    // set when "Ride" needs the rider's confirmation
)

/** Route planning state shared by the screens (survives tab switches). */
class Planner(private val c: RideController, private val maps: MapsServices) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _s = MutableStateFlow(PlanState())
    val state: StateFlow<PlanState> = _s.asStateFlow()
    private var searchJob: Job? = null
    private var planJob: Job? = null

    /**
     * Searches as you type with Google. Nominatim's usage policy forbids autocomplete, so in OpenStreetMap mode
     * it only searches when the keyboard's search key is pressed ([submit]).
     */
    fun search(q: String, submit: Boolean = false) {
        searchJob?.cancel()
        if (q.length < 3 || (maps.engine == MapEngine.OSM && !submit)) { _s.value = _s.value.copy(results = emptyList(), searching = false, searchError = null); return }
        searchJob = scope.launch {
            if (!submit) delay(450) // debounce while typing
            _s.value = _s.value.copy(searching = true)
            val provider = maps.places()
            val r = runCatching { provider.search(q, c.fix.value?.at) }
            ensureActive() // superseded by a newer search: don't overwrite its results
            _s.value = _s.value.copy(
                results = r.getOrDefault(emptyList()), searching = false, attribution = provider.attribution,
                searchError = r.exceptionOrNull()?.let { describe("Search", it) } ?: if (r.getOrNull()?.isEmpty() == true) "No places found" else null,
            )
        }
    }

    fun clearResults() { searchJob?.cancel(); _s.value = _s.value.copy(results = emptyList(), searching = false, searchError = null) }

    /** The next place found or long-pressed replaces this stop (or [START]); null = it is added as a stop. */
    fun edit(target: Int?) { _s.value = _s.value.copy(editing = target) }

    fun addPlace(p: Place) = place(Stop(p.name, p.at, p.placeId, p.source))

    private fun place(s: Stop) {
        val i = _s.value.editing
        when {
            i == null -> addStop(s)
            i in _s.value.stops.indices -> replan(stops = _s.value.stops.toMutableList().apply { set(i, s) })
            else -> setStart(s)
        }
    }

    private fun pin(at: LatLon) = Stop("Pin %.5f, %.5f".format(at.lat, at.lon), at)

    /** Change where the route starts or goes, then plan again. */
    private fun replan(origin: Stop? = _s.value.origin, stops: List<Stop> = _s.value.stops) {
        clearResults()
        _s.value = _s.value.copy(
            origin = origin?.takeUnless { it.source == ME }, stops = stops, route = null, alternatives = emptyList(),
            savedId = null, error = null, editing = null, awayFromStartM = null,
        )
        computeRoute()
    }

    fun addStop(s: Stop) = replan(stops = _s.value.stops + s)

    fun addPoint(at: LatLon) = place(pin(at))

    /** null = back to starting from your position. */
    fun setStart(s: Stop?) = replan(origin = s)

    fun setStartPin(at: LatLon) = setStart(pin(at))

    /** Replaces the final destination. */
    fun setDestinationPin(at: LatLon) = replan(stops = _s.value.stops.dropLast(1) + pin(at))

    /** A stop before the destination, e.g. to force the route along a particular road. */
    fun addViaPin(at: LatLon) {
        val stops = _s.value.stops
        replan(stops = stops.dropLast(1) + pin(at) + stops.takeLast(1))
    }

    fun removeStop(i: Int) = replan(stops = _s.value.stops.toMutableList().apply { removeAt(i) })

    /** Ride the other way: reverses start, stops and destination. */
    fun swap() {
        val s = _s.value
        if (s.stops.isEmpty()) return
        val start = s.origin ?: c.fix.value?.let { Stop("My location", it.at, source = ME) }
            ?: run { _s.value = s.copy(error = "Waiting for GPS before the route can be reversed"); return }
        val reversed = (listOf(start) + s.stops).reversed()
        replan(origin = reversed.first(), stops = reversed.drop(1))
    }

    fun selectRoute(i: Int) {
        val r = _s.value.alternatives.getOrNull(i) ?: return
        if (r === _s.value.route) return
        _s.value = _s.value.copy(route = r, savedId = null)
    }

    fun clear() { cancelJobs(); _s.value = PlanState() }

    private fun cancelJobs() { searchJob?.cancel(); planJob?.cancel() }

    fun load(r: SavedRoute) {
        cancelJobs()
        _s.value = PlanState(origin = r.origin, stops = r.stops, route = r.route, alternatives = listOfNotNull(r.route),
            provider = r.provider, fetchedAt = r.fetchedAt, savedId = r.id)
        if (r.needsReplan) computeRoute()
    }

    fun computeRoute(then: (() -> Unit)? = null) {
        planJob?.cancel() // only the newest plan may publish its result
        val stops = _s.value.stops
        if (stops.isEmpty()) { _s.value = _s.value.copy(busy = false, error = null); return }
        val origin = _s.value.origin
        planJob = scope.launch {
            if (origin == null && c.fix.value == null) _s.value = _s.value.copy(busy = false, 
                error = if (c.locationOn) "Waiting for GPS to plan from your position" else "Turn on Location to plan from your position")
            val from = origin ?: Stop("My location", c.fix.filterNotNull().first().at, source = ME)
            val router = maps.router()
            _s.value = _s.value.copy(busy = true, error = null)
            val r = runCatching { router.routes(from, stops, alternatives = true) }
            ensureActive()
            val best = r.getOrNull()?.firstOrNull()
            _s.value = _s.value.copy(
                busy = false, route = best, alternatives = r.getOrDefault(emptyList()), provider = router.id,
                fetchedAt = System.currentTimeMillis(), attribution = router.attribution,
                error = r.exceptionOrNull()?.let { describe("Routing", it) },
            )
            if (best != null) {
                // Keep a saved route's stored copy fresh (this also restarts Google's 30-day cache clock).
                _s.value.savedId?.let { id -> c.routes.routes.value.find { it.id == id }?.let { saved ->
                    c.routes.save(saved.name, stops, best, router.id, System.currentTimeMillis(), id, origin) } }
                then?.invoke()
            }
        }
    }

    private fun describe(what: String, e: Throwable) =
        if (e is IOException) "$what needs internet (${e.message?.take(80)})"
        else "$what failed. ${e.message?.take(240)}"

    fun save(name: String) {
        val s = _s.value
        val r = s.route ?: return
        val saved = c.routes.save(name.ifBlank { s.stops.lastOrNull()?.label ?: "Route" }, s.stops, r, s.provider, s.fetchedAt,
            s.savedId ?: java.util.UUID.randomUUID().toString(), s.origin)
        _s.value = s.copy(savedId = saved.id)
    }

    fun go() {
        val s = _s.value
        val r = s.route ?: return
        val start = s.origin?.at
        val here = c.fix.value?.at
        if (start != null && here != null) {
            val away = Geo.distance(here, start)
            if (away > NEAR_START_M) { _s.value = s.copy(awayFromStartM = away); return }
        }
        c.startNavigation(r, s.stops, s.provider)
    }

    fun dismissAwayFromStart() { _s.value = _s.value.copy(awayFromStartM = null) }

    /** Guide from where the rider is, through the chosen start, then on to the destinations. */
    fun rideViaStart() {
        val s = _s.value
        val start = s.origin ?: return
        _s.value = s.copy(origin = null, stops = listOf(start) + s.stops, route = null, alternatives = emptyList(),
            savedId = null, awayFromStartM = null)
        computeRoute { go() }
    }

    /** Ride a saved route; re-plans first if its Google copy expired. */
    fun ride(r: SavedRoute) {
        load(r)
        if (r.route != null) go() else computeRoute { go() }
    }
}
