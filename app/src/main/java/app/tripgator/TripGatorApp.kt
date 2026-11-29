package app.tripgator

import android.app.Application
import app.tripgator.data.MapsServices
import app.tripgator.data.RouteStore
import app.tripgator.data.Settings
import org.maplibre.android.MapLibre

class TripGatorApp : Application() {
    lateinit var controller: RideController
        private set

    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        val settings = Settings(this)
        val maps = MapsServices(this, settings)
        controller = RideController(this, settings, RouteStore(this), maps)
        planner = Planner(controller, maps)
    }

    lateinit var planner: Planner
        private set
}
