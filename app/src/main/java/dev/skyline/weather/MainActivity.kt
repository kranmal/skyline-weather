package dev.skyline.weather

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: WeatherViewModel by viewModels { WeatherViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Dark icons over Keith's sky, light ones over the dark menu.
        enableEdgeToEdge(SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT), SystemBarStyle.dark(AndroidColor.TRANSPARENT))
        if (savedInstanceState == null) open(intent)
        setContent {
            val state by vm.state.collectAsStateWithLifecycle()
            var allowed by remember { mutableStateOf(canNotify(this)) }
            // What to switch on once the notification permission has been granted.
            var wanted by remember { mutableStateOf<(() -> Unit)?>(null) }
            val askLocation = rememberLauncherForActivityResult(RequestPermission()) { granted ->
                if (granted) vm.useMyLocation() else vm.locationDenied()
            }
            val askNotify = rememberLauncherForActivityResult(RequestPermission()) {
                allowed = canNotify(this)
                if (allowed) wanted?.invoke() else openNotificationSettings()
                wanted = null
            }
            fun allowThen(action: () -> Unit) {
                when {
                    canNotify(this) -> action()
                    Build.VERSION.SDK_INT >= 33 -> { wanted = action; askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    else -> openNotificationSettings()
                }
            }
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            LaunchedEffect(lifecycle) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    while (true) {
                        allowed = canNotify(this@MainActivity)
                        vm.tick()
                        delay(60_000)
                    }
                }
            }
            AppTheme {
                AppScreen(
                    state = state,
                    actions = Actions(
                        onTab = vm::show,
                        onRefresh = vm::refresh,
                        onSearch = vm::search,
                        onSelect = { vm.select(it) },
                        onRemove = vm::remove,
                        onUseLocation = {
                            val permission = Manifest.permission.ACCESS_COARSE_LOCATION
                            if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) vm.useMyLocation()
                            else askLocation.launch(permission)
                        },
                        onAlerts = { on -> if (on) allowThen { vm.setWarningAlerts(true) } else vm.setWarningAlerts(false) },
                        onRadarRetry = { vm.loadRadar(force = true) },
                        onQuakeAlerts = { on -> if (on) allowThen { vm.setQuakeAlerts(true) } else vm.setQuakeAlerts(false) },
                        onQuakeLimits = vm::setQuakeLimits,
                        onQuakesRetry = { vm.loadQuakes(force = true) },
                        onAirRetry = { vm.loadAir(force = true) },
                        onMood = vm::setMood,
                    ),
                    alertsAllowed = allowed,
                    map = { place, frame, quakes, modifier -> RadarMap(place, frame, quakes, modifier) },
                )
            }
        }
    }

    /** The place, the forecast or Keith's manners may have changed while the app was open. */
    override fun onStop() {
        super.onStop()
        val app = applicationContext
        widgetScope.launch { updateWidgets(app) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    private fun open(intent: Intent) {
        val place = intent.getStringExtra(EXTRA_PLACE) ?: return
        // Notifications posted by version 0.2 carry no tab, and were all warnings.
        vm.openAlert(place, Tab.entries.find { it.name == intent.getStringExtra(EXTRA_TAB) } ?: Tab.WARNINGS)
    }

    private fun openNotificationSettings() =
        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
}
