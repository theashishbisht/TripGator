package app.tripgator.data

import android.content.Context
import app.tripgator.BuildConfig
import app.tripgator.core.nav.LatLon
import app.tripgator.core.nav.Route

/** Which map/routing stack to use. Google = live traffic + best search; OSM = works fully offline. */
enum class MapEngine(val label: String) { GOOGLE("Google Maps"), OSM("OpenStreetMap (offline)") }

/** Swappable route engine. Add a new engine by implementing this and registering it in [MapsServices]. */
interface RouteProvider {
    val id: String
    val attribution: String
    /**
     * Routes from [origin] through every stop in order, best first. Never empty. With [alternatives], engines may
     * return other roads too (only when there is a single destination).
     */
    suspend fun routes(origin: Stop, stops: List<Stop>, alternatives: Boolean = false): List<Route>
}

interface PlaceProvider {
    val attribution: String
    suspend fun search(query: String, near: LatLon?): List<Place>
}

/** Picks the engines for the current settings. Everything map-vendor-specific lives behind these interfaces. */
class MapsServices(private val context: Context, private val settings: Settings) {
    val googleKey: String = BuildConfig.MAPS_API_KEY
    val hasGoogleKey: Boolean get() = googleKey.isNotBlank()

    val engine: MapEngine get() = if (settings.value.engine == MapEngine.GOOGLE && hasGoogleKey) MapEngine.GOOGLE else MapEngine.OSM

    private val google by lazy { GoogleApis(context, googleKey) }

    fun router(): RouteProvider = routerFor(engine.name)

    fun routerFor(id: String): RouteProvider = when {
        id.equals(GoogleApis.ID, true) || id == MapEngine.GOOGLE.name -> if (hasGoogleKey) google.router { settings.value } else osrm()
        else -> osrm()
    }

    fun places(): PlaceProvider = if (engine == MapEngine.GOOGLE) google.places else Nominatim

    private fun osrm() = OsrmRouter { settings.value.routingUrl }
}
