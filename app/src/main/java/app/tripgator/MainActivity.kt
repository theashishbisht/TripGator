package app.tripgator

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.tripgator.core.nav.GeoLink
import app.tripgator.data.Stop
import app.tripgator.ui.PodScreen
import app.tripgator.ui.RideScreen
import app.tripgator.ui.RoutesScreen
import app.tripgator.ui.SettingsScreen
import app.tripgator.ui.TripGatorTheme

class MainActivity : ComponentActivity() {
    private val app get() = application as TripGatorApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleGeoIntent(intent) // not again after a rotation or restore
        setContent {
            TripGatorTheme {
                var granted by remember { mutableStateOf(hasPermissions()) }
                // Coming back from the phone's settings may have granted (or removed) something.
                LifecycleResumeEffect(Unit) { granted = hasPermissions(); onPauseOrDispose {} }
                if (!granted) PermissionGate { granted = hasPermissions() } else AppShell()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Restores the service's location type if Android restarted it while the app was in the background.
        if (app.controller.enabled.value) RideService.refresh(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleGeoIntent(intent)
    }

    /** A place from a link, waiting for the rider to accept it. */
    private var linkedPlace by mutableStateOf<Stop?>(null)

    /**
     * "Open with TripGator" from other apps that share geo: links. Any app or web page can send one, so nothing is
     * planned (which would send your position to the routing service) until you confirm.
     */
    private fun handleGeoIntent(i: Intent?) {
        val uri = i?.data ?: return
        if (uri.scheme != "geo") return
        val ssp = uri.schemeSpecificPart ?: return
        val place = GeoLink.parse(ssp) ?: return
        linkedPlace = Stop(place.label ?: "Shared place", place.at)
    }

    private fun required(): List<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_SCAN); add(Manifest.permission.BLUETOOTH_CONNECT) }
    }

    private fun hasPermissions() = required().all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    @Composable
    private fun PermissionGate(onResult: () -> Unit) {
        var asked by remember { mutableStateOf(false) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { asked = true; onResult() }
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("TRIPGATOR", style = MaterialTheme.typography.headlineLarge)
            Text("To talk to your Tripper Pod and guide you, TripGator needs:")
            Text("• Nearby devices (Bluetooth) - to connect to the Pod\n• Location - GPS for turn-by-turn\n• Notifications - the ongoing ride notification")
            Text("Everything stays on your phone. No account.", style = MaterialTheme.typography.bodySmall)
            Button({
                val all = required() + if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
                launcher.launch(all.toTypedArray())
            }) { Text("Allow") }
            if (asked) {
                Text("Something is still not allowed. Location must be Precise. If Allow does nothing, use the phone's settings.")
                OutlinedButton({
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                }) { Text("Open app settings") }
            }
        }
    }

    @Composable
    private fun AppShell() {
        val c = app.controller
        var tab by rememberSaveable { mutableIntStateOf(0) }
        BackHandler(tab != 0) { tab = 0 }
        val settings by c.settings.flow.collectAsState()
        val ride by c.ride.collectAsState()
        LaunchedEffect(settings.keepScreenOn, ride.navigating) {
            if (settings.keepScreenOn && ride.navigating) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        // Start waiting for the Pod in the background as soon as we're set up (paired users).
        LaunchedEffect(Unit) { if (c.settings.podAddress != null) c.enable() }

        linkedPlace?.let { p ->
            AlertDialog(
                onDismissRequest = { linkedPlace = null },
                title = { Text("Add this place?") },
                text = { Text("Another app or web page sent:\n" + p.label + "\n" + "%.5f, %.5f".format(p.at!!.lat, p.at.lon)) },
                confirmButton = { TextButton({ app.planner.addStop(p); linkedPlace = null; tab = 0 }) { Text("Add") } },
                dismissButton = { TextButton({ linkedPlace = null }) { Text("Ignore") } },
            )
        }

        Scaffold(bottomBar = {
            NavigationBar {
                listOf("Ride" to Icons.Default.Place, "Routes" to Icons.AutoMirrored.Filled.List, "Pod" to Icons.Default.Build, "Settings" to Icons.Default.Settings)
                    .forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, label) }, label = { Text(label) })
                    }
            }
        }) { pad ->
            Column(Modifier.padding(pad)) {
                when (tab) {
                    0 -> RideScreen(c, app.planner)
                    1 -> RoutesScreen(c, app.planner) { tab = 0 }
                    2 -> PodScreen(c)
                    else -> SettingsScreen(c)
                }
            }
        }
    }
}
