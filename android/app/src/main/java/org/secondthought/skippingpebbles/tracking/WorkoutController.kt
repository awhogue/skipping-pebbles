package org.secondthought.skippingpebbles.tracking

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.data.ReadoutMode
import org.secondthought.skippingpebbles.data.Settings
import org.secondthought.skippingpebbles.data.TrackPoint
import org.secondthought.skippingpebbles.data.Workout
import org.secondthought.skippingpebbles.data.WorkoutRepository
import org.secondthought.skippingpebbles.data.activityTitle
import org.secondthought.skippingpebbles.health.HealthConnectWriter
import org.secondthought.skippingpebbles.pebble.WatchLink

/**
 * App-wide owner of the active workout. Commands arrive from the watch
 * (PebbleListenerService), the notification, or the UI; all run on Main.
 */
@SuppressLint("StaticFieldLeak") // holds application context only
object WorkoutController {
    private const val TAG = "WorkoutController"
    private const val WATCH_SYNC_MS = 5_000L

    private lateinit var app: Context
    private lateinit var settings: Settings
    private lateinit var watch: WatchLink
    private var announcer: Announcer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var engine: WorkoutEngine? = null
    private var tickJob: Job? = null
    private var lastWatchSync = 0L
    /** Final stats of the last workout, so the watch's summary can switch units afterwards. */
    private var lastFinal: Snapshot? = null

    private val _snapshot = MutableStateFlow<Snapshot?>(null)
    /** Live stats; null when no workout is in progress. */
    val snapshot: StateFlow<Snapshot?> = _snapshot

    private val _lastSaved = MutableStateFlow<Workout?>(null)
    /** Most recently finished workout (UI navigates to it). */
    val lastSaved: StateFlow<Workout?> = _lastSaved

    fun clearLastSaved() { _lastSaved.value = null }

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        settings = Settings(app)
        watch = WatchLink(app)
    }

    val isActive get() = engine != null

    /** @param intervals run/walk intervals with the durations from Settings. */
    fun start(activity: ActivityType, fromWatch: Boolean, intervals: Boolean = false) {
        if (engine != null) {
            // Already running (e.g. watch re-sent START): just resync.
            pushToWatch(force = true)
            return
        }
        WorkoutService.cancelWorkoutSaved(app)
        lastFinal = null
        val units = settings.units
        val cfg = EngineConfig(
            units = units,
            strideM = settings.strideM(activity),
            autoLapM = settings.autoLapDistance * units.meters,
            readoutEveryM = if (settings.readoutMode == ReadoutMode.DISTANCE) settings.readoutDistance * units.meters else 0.0,
            readoutEverySec = if (settings.readoutMode == ReadoutMode.TIME) settings.readoutMinutes * 60L else 0L,
            intervals = if (intervals) settings.intervals else null,
            walkStrideM = if (intervals && activity.indoor) settings.strideM(ActivityType.TREADMILL_WALK) else 0.0,
        )
        val e = WorkoutEngine(activity, cfg)
        e.start()
        engine = e
        announcer = Announcer(app).also { it.speak("${activityTitle(activity, cfg.intervals)} started") }
        WorkoutService.start(app)
        if (!fromWatch) watch.launchWatchapp()
        tickJob = scope.launch {
            while (isActive) {
                tick()
                delay(1000 - System.currentTimeMillis() % 1000 + 5)
            }
        }
        publish(forceWatch = true)
    }

    fun pause() {
        val e = engine ?: return
        if (e.state != WorkoutState.RUNNING) { pushToWatch(true); return }
        e.pause()
        announcer?.speak("Paused")
        publish(forceWatch = true)
    }

    fun resume() {
        val e = engine ?: return
        if (e.state != WorkoutState.PAUSED) { pushToWatch(true); return }
        e.resume()
        announcer?.speak("Resumed")
        publish(forceWatch = true)
    }

    fun togglePause() {
        if (engine?.state == WorkoutState.RUNNING) pause() else resume()
    }

    fun lap() {
        engine?.lap(manual = true) ?: return
        tick()
    }

    fun stop(save: Boolean) {
        val e = engine ?: run { watch.sendIdle(settings.units.ordinal, settings.intervals); return }
        engine = null
        tickJob?.cancel()
        val last = e.snapshot()
        val workout = e.finish()
        lastFinal = if (save) last.copy(state = WorkoutState.IDLE) else null
        watch.send(last.copy(state = WorkoutState.IDLE), settings.intervals)
        _snapshot.value = null
        val a = announcer
        announcer = null
        if (save && (workout.activeSec >= 5)) {
            a?.speak("Workout saved. ${org.secondthought.skippingpebbles.data.Format.spokenDistance(workout.distanceM, last.units)} in ${org.secondthought.skippingpebbles.data.Format.spokenDuration(workout.activeSec)}")
            scope.launch {
                WorkoutRepository.get(app).save(workout)
                _lastSaved.value = workout
                WorkoutService.notifyWorkoutSaved(app, workout)
                syncHealthConnect(workout)
            }
        } else {
            a?.speak("Workout discarded")
        }
        WorkoutService.stop(app)
        // Let the final utterance finish before releasing TTS.
        scope.launch { delay(8000); a?.shutdown() }
    }

    /** Long-press UP on the watch: switch miles/kilometers everywhere. */
    fun setUnits(u: org.secondthought.skippingpebbles.data.Units) {
        settings.units = u
        val e = engine
        if (e != null) {
            e.units = u
            publish(forceWatch = true)
        } else {
            val f = lastFinal
            if (f != null) { lastFinal = f.withUnits(u); watch.send(lastFinal!!, settings.intervals) } else watch.sendIdle(u.ordinal, settings.intervals)
        }
    }

    fun onWatchSteps(steps: Long) {
        engine?.onSteps(steps)
    }

    fun onWatchHello() {
        if (engine == null) watch.sendIdle(settings.units.ordinal, settings.intervals) else pushToWatch(force = true)
    }

    fun onLocation(p: TrackPoint) {
        engine?.onLocation(p)
    }

    /** Used by the service to know whether it needs GPS. */
    fun currentActivity(): ActivityType? = engine?.activity

    suspend fun syncHealthConnect(w: Workout) {
        if (!settings.healthConnectEnabled) return
        runCatching {
            val writer = HealthConnectWriter(app)
            if (writer.hasPermissions()) {
                val updated = w.copy(healthConnectVersion = w.healthConnectVersion + 1)
                writer.write(updated)
                WorkoutRepository.get(app).save(updated)
            }
        }.onFailure { Log.w(TAG, "Health Connect write failed", it) }
    }

    private fun tick() {
        val e = engine ?: return
        val events = e.tick()
        val snap = e.snapshot()
        val lap = events.filterIsInstance<EngineEvent.LapCompleted>().lastOrNull()
        val switch = events.filterIsInstance<EngineEvent.IntervalSwitch>().lastOrNull()
        // The watch vibrates on its own clock; this is the spoken cue.
        if (switch != null) announcer?.speak(if (switch.run) "Run" else "Walk")
        if (events.any { it is EngineEvent.ReadoutDue }) {
            announcer?.readout(snap, settings.readoutStats, lap)
        } else if (lap != null && lap.manual) {
            announcer?.speak("Lap ${lap.number}")
        }
        publish(forceWatch = lap != null || switch != null)
    }

    private fun publish(forceWatch: Boolean) {
        val e = engine ?: return
        _snapshot.value = e.snapshot()
        pushToWatch(forceWatch)
    }

    private fun pushToWatch(force: Boolean) {
        val s = engine?.snapshot() ?: return
        val now = System.currentTimeMillis()
        if (force || now - lastWatchSync >= WATCH_SYNC_MS) {
            lastWatchSync = now
            watch.send(s, settings.intervals)
        }
    }
}
