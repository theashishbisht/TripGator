package app.tripgator.data

import android.content.Context
import app.tripgator.ble.PodMemory
import app.tripgator.core.nav.BottomMode
import app.tripgator.core.nav.PodPrefs
import app.tripgator.core.nav.TrafficSide
import app.tripgator.core.protocol.ClockFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Light/dark look of the Pod's navigation and compass screens. AUTO follows sunrise and sunset. */
enum class PodTheme(val label: String) { AUTO("Auto"), LIGHT("Light"), DARK("Dark") }

/** How your own position is drawn on the map. Those that can [turn] face the way you ride. */
enum class RiderMarker(val label: String, val turn: Boolean) {
    DOT("Dot", false), BIKE("Bike", true), ARROW("Arrow", true), CUBE("Cube", false)
}

data class AppSettings(
    val pod: PodPrefs = PodPrefs(),
    val compassWhenIdle: Boolean = false,
    val routingUrl: String = DEFAULT_OSRM,
    val mapStyleUrl: String = DEFAULT_STYLE,
    val keepScreenOn: Boolean = false,
    val engine: MapEngine = MapEngine.GOOGLE,
    val twoWheeler: Boolean = true,
    val avoidTolls: Boolean = false,
    val avoidHighways: Boolean = false,
    val showTraffic: Boolean = true,
    val darkMap: Boolean = false,
    val podTheme: PodTheme = PodTheme.AUTO,
    val riderMarker: RiderMarker = RiderMarker.DOT,
    /** Minutes added to phone time when setting the Pod's clock (0 = show phone time). */
    val clockOffsetMin: Int = 0,
) {
    companion object {
        const val DEFAULT_OSRM = "https://router.project-osrm.org"
        const val DEFAULT_STYLE = "https://tiles.openfreemap.org/styles/liberty"
    }
}

/** Everything is stored locally on the phone. No account, no cloud. */
class Settings(context: Context) : PodMemory {
    private val sp = context.getSharedPreferences("tripgator", Context.MODE_PRIVATE)

    private val _flow = MutableStateFlow(read())
    val flow: StateFlow<AppSettings> = _flow.asStateFlow()
    val value get() = _flow.value

    override var podAddress: String?
        get() = sp.getString("pod_address", null)
        set(v) { sp.edit().putString("pod_address", v).apply() }
    override var paired: Boolean
        get() = sp.getBoolean("pod_paired", false)
        set(v) { sp.edit().putBoolean("pod_paired", v).apply() }
    override val clockFormat: ClockFormat get() = value.pod.clock
    override val clockOffsetMin: Int get() = value.clockOffsetMin

    fun update(f: (AppSettings) -> AppSettings) {
        val n = f(value)
        sp.edit()
            .putString("traffic", n.pod.trafficSide.name)
            .putString("bottom", n.pod.bottomMode.name)
            .putString("clock", n.pod.clock.name)
            .putBoolean("then_arrow", n.pod.thenArrow)
            .putBoolean("intensity", n.pod.intensityByDistance)
            .putBoolean("compass_idle", n.compassWhenIdle)
            .putString("routing_url", n.routingUrl)
            .putString("style_url", n.mapStyleUrl)
            .putBoolean("screen_on", n.keepScreenOn)
            .putString("engine", n.engine.name)
            .putBoolean("two_wheeler", n.twoWheeler)
            .putBoolean("avoid_tolls", n.avoidTolls)
            .putBoolean("avoid_highways", n.avoidHighways)
            .putBoolean("show_traffic", n.showTraffic)
            .putBoolean("dark_map", n.darkMap)
            .putString("pod_theme", n.podTheme.name)
            .putString("rider_marker", n.riderMarker.name)
            .putInt("clock_offset", n.clockOffsetMin)
            .apply()
        _flow.value = n
    }

    /** Up to 0.2.0 "traffic" held both the driving side (String) and the traffic layer (Boolean): accept either. */
    private val legacyTraffic: Any? get() = sp.all["traffic"]

    private fun read() = AppSettings(
        pod = PodPrefs(
            trafficSide = enumOr(legacyTraffic as? String, TrafficSide.LEFT),
            bottomMode = enumOr(sp.getString("bottom", null), BottomMode.REMAINING_DISTANCE),
            clock = enumOr(sp.getString("clock", null), ClockFormat.H24),
            thenArrow = sp.getBoolean("then_arrow", false),
            intensityByDistance = sp.getBoolean("intensity", true),
        ),
        compassWhenIdle = sp.getBoolean("compass_idle", false),
        routingUrl = sp.getString("routing_url", null) ?: AppSettings.DEFAULT_OSRM,
        mapStyleUrl = sp.getString("style_url", null) ?: AppSettings.DEFAULT_STYLE,
        keepScreenOn = sp.getBoolean("screen_on", false),
        engine = enumOr(sp.getString("engine", null), MapEngine.GOOGLE),
        twoWheeler = sp.getBoolean("two_wheeler", true),
        avoidTolls = sp.getBoolean("avoid_tolls", false),
        avoidHighways = sp.getBoolean("avoid_highways", false),
        showTraffic = sp.getBoolean("show_traffic", legacyTraffic as? Boolean ?: true),
        darkMap = sp.getBoolean("dark_map", false),
        riderMarker = enumOr(sp.getString("rider_marker", null), RiderMarker.DOT),
        podTheme = enumOr(sp.getString("pod_theme", null), PodTheme.AUTO),
        clockOffsetMin = sp.getInt("clock_offset", 0),
    )

    private inline fun <reified E : Enum<E>> enumOr(s: String?, d: E): E =
        s?.let { runCatching { enumValueOf<E>(it) }.getOrNull() } ?: d
}
