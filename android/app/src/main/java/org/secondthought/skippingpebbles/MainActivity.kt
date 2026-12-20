package org.secondthought.skippingpebbles

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.data.DistanceCorrection
import org.secondthought.skippingpebbles.data.Settings
import org.secondthought.skippingpebbles.data.Workout
import org.secondthought.skippingpebbles.data.WorkoutRepository
import org.secondthought.skippingpebbles.health.HealthConnectWriter
import org.secondthought.skippingpebbles.tracking.WorkoutController
import org.secondthought.skippingpebbles.tracking.WorkoutService
import org.secondthought.skippingpebbles.ui.DetailScreen
import org.secondthought.skippingpebbles.ui.HomeScreen
import org.secondthought.skippingpebbles.ui.ManualEntryScreen
import org.secondthought.skippingpebbles.ui.SettingsScreen
import org.secondthought.skippingpebbles.ui.SetupItem
import org.secondthought.skippingpebbles.ui.theme.SkippingPebblesTheme

sealed interface Screen {
    data object Home : Screen
    data class Detail(val id: String, val promptCorrection: Boolean = false) : Screen
    data object Manual : Screen
    data object Settings : Screen
}

class MainActivity : ComponentActivity() {
    private lateinit var settings: Settings
    private lateinit var repo: WorkoutRepository
    private var screen by mutableStateOf<Screen>(Screen.Home)
    private var setupVersion by mutableIntStateOf(0)
    private var hcGranted by mutableStateOf(false)

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        setupVersion++
    }
    private val hcLauncher = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        refreshHealthConnect()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WorkoutController.init(this)
        WorkoutService.createChannels(this)
        settings = Settings(this)
        repo = WorkoutRepository.get(this)
        lifecycleScope.launch { repo.refresh() }
        handleIntent(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent { SkippingPebblesTheme { App() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        setupVersion++
        refreshHealthConnect()
    }

    private fun handleIntent(intent: Intent?) {
        intent?.getStringExtra(WorkoutService.EXTRA_WORKOUT_ID)?.let {
            screen = Screen.Detail(it, promptCorrection = intent.getBooleanExtra(WorkoutService.EXTRA_PROMPT_CORRECTION, false))
            // Handled once; don't reopen it if the activity is recreated.
            intent.removeExtra(WorkoutService.EXTRA_WORKOUT_ID)
        }
    }

    private fun refreshHealthConnect() {
        lifecycleScope.launch {
            hcGranted = runCatching { HealthConnectWriter(this@MainActivity).hasPermissions() }.getOrDefault(false)
        }
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("BatteryLife")
    private fun setupItems(): List<SetupItem> = buildList {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) add(
            SetupItem("Allow location", "Needed to track outdoor workouts with GPS.") {
                permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        ) else if (!granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) add(
            SetupItem("Allow location all the time", "Lets workouts started from the watch use GPS while the phone is in your pocket.") {
                permLauncher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            }
        )
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) add(
            SetupItem("Allow notifications", "Shows live time, pace and distance during a workout.") {
                permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
        )
        if (!granted(Manifest.permission.ACTIVITY_RECOGNITION)) add(
            SetupItem("Allow physical activity", "Needed to keep treadmill workouts running in the background.") {
                permLauncher.launch(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION))
            }
        )
        val pm = getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(packageName)) add(
            SetupItem("Disable battery optimization", "Required so the watch can start a workout while the app is closed.") {
                startActivity(Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        )
        if (settings.healthConnectEnabled && !hcGranted && HealthConnectWriter.isAvailable(this@MainActivity)) add(
            SetupItem("Connect Health Connect", "Saves workouts so they show up in Google Fit.") {
                hcLauncher.launch(HealthConnectWriter.REQUIRED)
            }
        )
    }

    @Composable
    private fun App() {
        val live by WorkoutController.snapshot.collectAsStateWithLifecycle()
        val history by repo.summaries.collectAsStateWithLifecycle()
        val scope = rememberCoroutineScope()
        val units = settings.units

        // Jump to the summary when a workout finishes while the app is open.
        val lastSaved by WorkoutController.lastSaved.collectAsStateWithLifecycle()
        LaunchedEffect(lastSaved) {
            lastSaved?.let {
                screen = Screen.Detail(it.id, promptCorrection = it.activity.indoor)
                WorkoutController.clearLastSaved()
            }
        }

        BackHandler(enabled = screen != Screen.Home) { screen = Screen.Home }

        when (val s = screen) {
            Screen.Home -> {
                val setup = setupVersion.let { setupItems() }
                HomeScreen(
                    live = live,
                    history = history,
                    units = units,
                    setup = setup,
                    onStart = { a, iv -> WorkoutController.start(a, fromWatch = false, intervals = iv) },
                    onOpen = { screen = Screen.Detail(it.id) },
                    onManual = { screen = Screen.Manual },
                    onSettings = { screen = Screen.Settings },
                )
            }
            is Screen.Detail -> {
                val w by produceState<Workout?>(null, s.id, history) { value = repo.load(s.id) }
                w?.let { workout ->
                    DetailScreen(
                        w = workout,
                        units = units,
                        promptCorrection = s.promptCorrection,
                        onBack = { screen = Screen.Home },
                        onDelete = { scope.launch { repo.delete(workout.id); screen = Screen.Home } },
                        onCorrectDistance = { meters ->
                            scope.launch {
                                if (workout.intervals != null && workout.distanceM > 0) {
                                    // Run and walk phases used different strides; both were off by the same factor.
                                    val k = meters / workout.distanceM
                                    for (a in listOf(workout.activity, ActivityType.TREADMILL_WALK))
                                        settings.setStrideM(a, settings.strideM(a) * k)
                                } else if (workout.steps > 0) settings.setStrideM(workout.activity, meters / workout.steps)
                                val updated = DistanceCorrection.apply(
                                    workout, meters,
                                    defaultAutoLapM = settings.autoLapDistance * settings.units.meters,
                                    defaultUnitM = settings.units.meters,
                                )
                                repo.save(updated)
                                WorkoutController.syncHealthConnect(updated)
                            }
                        },
                    )
                }
            }
            Screen.Manual -> ManualEntryScreen(
                units = units,
                onBack = { screen = Screen.Home },
                onSave = { w ->
                    scope.launch {
                        repo.save(w)
                        WorkoutController.syncHealthConnect(w)
                        screen = Screen.Detail(w.id)
                    }
                },
            )
            Screen.Settings -> SettingsScreen(
                settings = settings,
                hcGranted = hcGranted,
                onRequestHealthConnect = { hcLauncher.launch(HealthConnectWriter.REQUIRED) },
                onBack = { screen = Screen.Home },
            )
        }
    }
}
