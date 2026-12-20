package org.secondthought.skippingpebbles.tracking

import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.data.IntervalPhase
import org.secondthought.skippingpebbles.data.IntervalPlan
import org.secondthought.skippingpebbles.data.Split
import org.secondthought.skippingpebbles.data.StepSample
import org.secondthought.skippingpebbles.data.TrackPoint
import org.secondthought.skippingpebbles.data.Units
import org.secondthought.skippingpebbles.data.Workout
import org.secondthought.skippingpebbles.data.usesStepFusion
import java.util.UUID
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class WorkoutState(val wire: Int) { IDLE(0), RUNNING(1), PAUSED(2) }

data class EngineConfig(
    val units: Units,
    val strideM: Double,
    val autoLapM: Double,          // 0 = off
    val readoutEveryM: Double,     // 0 = off
    val readoutEverySec: Long,     // 0 = off
    val maxAccuracyM: Float = 25f, // legacy raw-GPS distance only
    val intervals: IntervalPlan? = null,
    /** Treadmill intervals: stride during walk phases (0 = same as [strideM]). */
    val walkStrideM: Double = 0.0,
)

data class Snapshot(
    val state: WorkoutState,
    val activity: ActivityType,
    val units: Units,
    val activeSec: Long,
    val distanceM: Double,
    val paceSecPerUnit: Long,
    val avgPaceSecPerUnit: Long,
    val lapSec: Long,
    val lapDistanceM: Double,
    val lapNumber: Int,
    val steps: Long,
    val gpsAcquiring: Boolean,
    val gpsLost: Boolean,
    val intervals: IntervalPlan? = null,
) {
    /** Current run/walk phase of an interval workout. */
    val interval: IntervalPhase? get() = intervals?.phaseAt(activeSec)

    val flags: Int get() = (if (gpsAcquiring) 1 else 0) or (if (gpsLost) 2 else 0)

    /** The same stats in other units (paces are per unit; distances are meters). */
    fun withUnits(u: Units): Snapshot {
        if (u == units) return this
        val f = u.meters / units.meters
        return copy(units = u, paceSecPerUnit = (paceSecPerUnit * f).toLong(), avgPaceSecPerUnit = (avgPaceSecPerUnit * f).toLong())
    }
}

sealed interface EngineEvent {
    /** A lap finished; values describe the completed lap. */
    data class LapCompleted(val number: Int, val lapSec: Long, val lapDistanceM: Double, val manual: Boolean) : EngineEvent
    data object ReadoutDue : EngineEvent
    /** An interval workout switched between running and walking. */
    data class IntervalSwitch(val run: Boolean, val rep: Int) : EngineEvent
}

/**
 * Pure workout state machine & stats calculator. No Android dependencies so it
 * can be unit tested. All times are epoch millis from [clock].
 */
class WorkoutEngine(
    val activity: ActivityType,
    private val config: EngineConfig,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var state = WorkoutState.IDLE
        private set
    val startTime: Long = clock()
    private var activeMsBefore = 0L
    private var segmentStart = 0L
    private var pauseStart = 0L
    private val pauses = mutableListOf<Pair<Long, Long>>()

    var distanceM = 0.0
        private set
    var steps = 0L
        private set

    private val points = mutableListOf<TrackPoint>()      // filtered route
    private val rawPoints = mutableListOf<TrackPoint>()   // every fix while running
    private val stepSamples = mutableListOf<StepSample>()
    /** Display units; can change mid-workout (long-press UP on the watch). */
    var units: Units = config.units
    private val distanceSamples = mutableListOf<Pair<Long, Double>>()
    private val accelSigma = when (activity) { ActivityType.RUN -> 1.5; ActivityType.BIKE -> 2.5; else -> 1.0 }
    private val maxSpeed = when (activity) { ActivityType.RUN -> 8.0; ActivityType.BIKE -> 25.0; else -> 3.5 }
    private val gpsFilter = GpsFilter(accelSigma, maxSpeed)
    private var anchor: GpsFilter.Output? = null
    private val fusion: StepFusion? = if (activity.usesStepFusion)
        StepFusion(config.strideM, tolerance = if (activity == ActivityType.RUN) 0.15 else 0.10) else null
    private val filterMaxAccuracy = if (fusion != null) MAX_FUSED_FIX_ACCURACY_M else MAX_FIX_ACCURACY_M

    // The previous raw-GPS method, kept for comparison in the saved workout.
    private var legacyAnchor: TrackPoint? = null
    private var gpsOnlyM = 0.0

    /** Stride recalibrated from good GPS during this workout, if any. */
    val learnedStrideM: Double? get() = fusion?.takeIf { it.strideLearned }?.strideM
    private var lastFixTime = 0L
    private var hadFix = false

    private val splits = mutableListOf<Split>()
    private val laps = mutableListOf<Split>()
    private var lapStartM = 0.0
    private var lapStartSec = 0L

    private var nextReadoutM = config.readoutEveryM
    private var nextReadoutSec = config.readoutEverySec

    // (activeSec, distanceM) samples for rolling pace.
    private val paceWindow = ArrayDeque<Pair<Double, Double>>()
    // Exponentially smoothed speed (m/s) on top of the window; null until enough data.
    private var smoothSpeed: Double? = null

    private val pendingEvents = mutableListOf<EngineEvent>()

    // Interval workouts.
    private var lastPhaseKey = -1
    private var indoorSteps = 0L
    private var indoorStepsSec = 0.0

    fun start() {
        check(state == WorkoutState.IDLE)
        state = WorkoutState.RUNNING
        segmentStart = clock()
    }

    fun pause() {
        if (state != WorkoutState.RUNNING) return
        val now = clock()
        activeMsBefore += now - segmentStart
        pauseStart = now
        state = WorkoutState.PAUSED
        anchor = null  // don't count movement while paused
        legacyAnchor = null
        gpsFilter.reset()
        fusion?.onPause(activeMs() / 1000.0)
        updateFused()
        paceWindow.clear()
        smoothSpeed = null
    }

    fun resume() {
        if (state != WorkoutState.PAUSED) return
        val now = clock()
        pauses += pauseStart to now
        segmentStart = now
        state = WorkoutState.RUNNING
    }

    fun activeMs(): Long =
        activeMsBefore + if (state == WorkoutState.RUNNING) clock() - segmentStart else 0

    fun activeSec(): Long = activeMs() / 1000

    fun lap(manual: Boolean = true) {
        if (state == WorkoutState.IDLE) return
        val sec = activeSec()
        val lapDist = distanceM - lapStartM
        laps += Split(distanceM, sec, manual)
        pendingEvents += EngineEvent.LapCompleted(laps.size, sec - lapStartSec, lapDist, manual)
        lapStartM = distanceM
        lapStartSec = sec
    }

    /** Total steps for this workout as reported by the watch. */
    fun onSteps(watchSteps: Long) {
        if (watchSteps <= steps) return
        steps = watchSteps
        stepSamples += StepSample(clock(), steps)
        if (state == WorkoutState.IDLE) return
        if (activity.indoor) {
            setDistance(distanceM + treadmillMeters(steps - indoorSteps))
            indoorSteps = steps
        } else if (fusion != null) {
            if (state == WorkoutState.RUNNING) fusion.onSteps(steps, activeMs() / 1000.0) else fusion.baseline(steps)
            updateFused()
        }
    }

    /**
     * Treadmill distance for [newSteps] since the last batch: steps × stride. In an
     * interval workout, walk phases use the walking stride. The watch reports steps
     * in batches (up to a minute apart), so a batch is spread evenly over the time
     * since the previous one, each second at its phase's stride. The distance
     * timeline since then is rewritten the same way, so it doesn't jump at batches
     * (that would credit a minute of running to a walk phase).
     */
    private fun treadmillMeters(newSteps: Long): Double {
        val t1 = activeMs() / 1000.0
        val t0 = indoorStepsSec
        indoorStepsSec = t1
        val plan = config.intervals?.takeIf { config.walkStrideM > 0 }
        if (t1 <= t0) {
            val run = plan == null || plan.phaseAt(t1.toLong()).run
            return newSteps * (if (run) config.strideM else config.walkStrideM)
        }
        val stepsPerSec = newSteps / (t1 - t0)
        fun metersUpTo(t: Double): Double {
            val run = plan?.runSecondsBetween(t0, t) ?: (t - t0)
            return stepsPerSec * (run * config.strideM + (t - t0 - run) * config.walkStrideM)
        }
        val d0 = distanceM
        for (i in distanceSamples.indices.reversed()) {
            val t = distanceSamples[i].first.toDouble()
            if (t <= t0) break
            if (t <= t1) distanceSamples[i] = distanceSamples[i].first to d0 + metersUpTo(t)
        }
        return metersUpTo(t1)
    }

    fun onLocation(p: TrackPoint) {
        if (state != WorkoutState.RUNNING || activity.indoor) return
        rawPoints += p
        if (p.accuracy > MAX_FIX_ACCURACY_M) return
        lastFixTime = clock()
        hadFix = true
        legacyDistance(p)

        // With steps to fall back on, skip poor fixes: in cities they're mostly
        // multipath excursions that would otherwise drag the track off course.
        if (p.accuracy > filterMaxAccuracy) return
        val f = gpsFilter.update(p) ?: return
        val a = anchor
        if (a == null) {
            anchor = f
            points += f.point
            return
        }
        val d = hypot(f.x - a.x, f.y - a.y)
        if (d < MIN_MOVE_M) return
        anchor = f
        points += f.point
        if (fusion != null) {
            fusion.onGps(d, p.accuracy, activeMs() / 1000.0)
            updateFused()
        } else {
            setDistance(distanceM + d)
        }
    }

    /** Distance never goes backwards even if a window settles below its provisional value. */
    private fun updateFused() {
        val f = fusion ?: return
        val t = f.total(activeMs() / 1000.0)
        if (t > distanceM) setDistance(t)
    }

    private fun legacyDistance(p: TrackPoint) {
        if (p.accuracy > config.maxAccuracyM) return
        val a = legacyAnchor ?: run { legacyAnchor = p; return }
        val d = haversine(a.lat, a.lon, p.lat, p.lon)
        if (d >= max(3.0, p.accuracy / 2.0)) {
            legacyAnchor = p
            gpsOnlyM += d
        }
    }

    private fun setDistance(newM: Double) {
        val unitM = units.meters
        // Whole-unit splits (interpolated time).
        val sec = activeMs() / 1000.0
        var nextSplit = (splits.size + 1) * unitM
        while (newM >= nextSplit) {
            splits += Split(nextSplit, sec.toLong())
            nextSplit = (splits.size + 1) * unitM
        }
        distanceM = newM
        if (config.autoLapM > 0 && distanceM - lapStartM >= config.autoLapM) {
            // Lap boundary exactly at the auto-lap distance; leftover carries over.
            val boundary = lapStartM + config.autoLapM
            val s = sec.toLong()
            laps += Split(boundary, s, false)
            pendingEvents += EngineEvent.LapCompleted(laps.size, s - lapStartSec, config.autoLapM, false)
            lapStartM = boundary
            lapStartSec = s
        }
        if (config.readoutEveryM > 0 && distanceM >= nextReadoutM) {
            while (nextReadoutM <= distanceM) nextReadoutM += config.readoutEveryM
            pendingEvents += EngineEvent.ReadoutDue
        }
    }

    /** Call about once per second. Returns events since the last tick. */
    fun tick(): List<EngineEvent> {
        if (state == WorkoutState.RUNNING) {
            val sec = activeMs() / 1000.0
            updateFused()
            paceWindow.addLast(sec to distanceM)
            while (paceWindow.size > 2 && sec - paceWindow.first().first > PACE_WINDOW_SEC) paceWindow.removeFirst()
            updateSmoothSpeed()
            if (sec - (distanceSamples.lastOrNull()?.first ?: -DISTANCE_SAMPLE_SEC) >= DISTANCE_SAMPLE_SEC)
                distanceSamples += sec.toLong() to distanceM
            config.intervals?.phaseAt(sec.toLong())?.let { ph ->
                val key = ph.rep * 2 + if (ph.run) 0 else 1
                if (lastPhaseKey >= 0 && key != lastPhaseKey) pendingEvents += EngineEvent.IntervalSwitch(ph.run, ph.rep)
                lastPhaseKey = key
            }
            if (config.readoutEverySec > 0 && sec >= nextReadoutSec) {
                while (nextReadoutSec <= sec) nextReadoutSec += config.readoutEverySec
                pendingEvents += EngineEvent.ReadoutDue
            }
        }
        val out = pendingEvents.toList()
        pendingEvents.clear()
        return out
    }

    /**
     * Speed over the trailing window, then an exponential moving average so a
     * single noisy GPS fix only nudges the displayed pace.
     */
    private fun updateSmoothSpeed() {
        if (paceWindow.size < 2) return
        val (t0, d0) = paceWindow.first()
        val (t1, d1) = paceWindow.last()
        if (t1 - t0 < MIN_PACE_SPAN_SEC) return
        val raw = (d1 - d0) / (t1 - t0)
        val prev = smoothSpeed
        smoothSpeed = if (prev == null) raw else prev + (raw - prev) * PACE_EMA_ALPHA
    }

    fun currentPace(): Long {
        val v = smoothSpeed ?: return 0
        if (v < MIN_MOVING_SPEED) return 0  // standing still: show --:--
        return (units.meters / v).toLong()
    }

    fun avgPace(): Long {
        if (distanceM < 10) return 0
        return (activeMs() / 1000.0 / distanceM * units.meters).toLong()
    }

    fun snapshot(): Snapshot {
        val sec = activeSec()
        val now = clock()
        return Snapshot(
            state = state,
            activity = activity,
            units = units,
            activeSec = sec,
            distanceM = distanceM,
            paceSecPerUnit = currentPace(),
            avgPaceSecPerUnit = avgPace(),
            lapSec = sec - lapStartSec,
            lapDistanceM = distanceM - lapStartM,
            lapNumber = laps.size + 1,
            steps = steps,
            gpsAcquiring = !activity.indoor && !hadFix,
            gpsLost = !activity.indoor && hadFix && state == WorkoutState.RUNNING && now - lastFixTime > 15_000,
            intervals = config.intervals,
        )
    }

    fun finish(): Workout {
        pause()
        val end = clock()
        if (pauseStart > 0 && end - pauseStart > 1000) pauses += pauseStart to end
        val sec = activeSec()
        val finalLaps = laps.toMutableList()
        if (distanceM - lapStartM > 1 || sec - lapStartSec > 5) finalLaps += Split(distanceM, sec, false)
        val finalSplits = splits.toMutableList()
        if (distanceM > (finalSplits.lastOrNull()?.distanceM ?: 0.0) + 1) finalSplits += Split(distanceM, sec)
        state = WorkoutState.IDLE
        return Workout(
            id = UUID.randomUUID().toString(),
            activity = activity,
            startTime = startTime,
            endTime = end,
            activeSec = sec,
            distanceM = distanceM,
            steps = steps,
            // The drawn route: smoothed with hindsight; the live track if that fails.
            points = GpsSmoother.smooth(rawPoints, accelSigma, maxSpeed, filterMaxAccuracy).ifEmpty { points.toList() },
            rawPoints = rawPoints.toList(),
            stepSamples = stepSamples.toList(),
            distanceSamples = distanceSamples + (sec to distanceM),
            strideM = fusion?.strideM ?: config.strideM,
            gpsOnlyM = gpsOnlyM,
            splits = finalSplits,
            laps = finalLaps,
            pauses = pauses.toList(),
            intervals = config.intervals,
        )
    }

    companion object {
        const val PACE_WINDOW_SEC = 30.0
        /** How often the distance timeline (for charts) is sampled. */
        const val DISTANCE_SAMPLE_SEC = 5L
        /** Fixes worse than this are ignored entirely (the Kalman filter down-weights the rest). */
        const val MAX_FIX_ACCURACY_M = 50f
        /** Walks and runs (steps cover the gaps) are stricter. */
        const val MAX_FUSED_FIX_ACCURACY_M = 25f
        /** Distance accrues once the smoothed position moves this far, so wiggles don't add up. */
        const val MIN_MOVE_M = 5.0
        const val MIN_PACE_SPAN_SEC = 10.0
        /** Per-second EMA weight; ~10 s time constant. */
        const val PACE_EMA_ALPHA = 0.1
        /** Below this (≈ 0.7 mph) we treat the user as stopped. */
        const val MIN_MOVING_SPEED = 0.3

        fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371008.8
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            return 2 * r * asin(sqrt(a))
        }
    }
}
