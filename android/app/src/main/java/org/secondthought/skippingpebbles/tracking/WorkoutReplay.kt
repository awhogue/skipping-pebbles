package org.secondthought.skippingpebbles.tracking

import org.secondthought.skippingpebbles.data.Units
import org.secondthought.skippingpebbles.data.Workout

/**
 * Re-runs a saved workout's raw GPS fixes and step samples through the engine.
 * Used to rebuild the distance timeline for workouts recorded before it was
 * saved (Android app 1.1–1.3), and by the distance tests.
 */
object WorkoutReplay {
    fun run(w: Workout, strideM: Double = if (w.strideM > 0) w.strideM else w.activity.defaultStrideM): Workout? {
        if (w.rawPoints.isEmpty() && w.stepSamples.isEmpty()) return null
        var now = minOf(w.rawPoints.firstOrNull()?.time ?: Long.MAX_VALUE, w.stepSamples.firstOrNull()?.time ?: Long.MAX_VALUE)
        val e = WorkoutEngine(w.activity, EngineConfig(Units.MILES, strideM, 0.0, 0.0, 0)) { now }
        e.start()
        val fixes = w.rawPoints
        val steps = w.stepSamples
        val pauses = w.pauses
        var fi = 0; var si = 0; var pi = 0
        var t = now
        while (t <= w.endTime) {
            now = t
            if (pi < pauses.size && t >= pauses[pi].first && e.state == WorkoutState.RUNNING) e.pause()
            if (pi < pauses.size && t >= pauses[pi].second) { e.resume(); pi++ }
            while (si < steps.size && steps[si].time <= t) e.onSteps(steps[si++].steps)
            while (fi < fixes.size && fixes[fi].time <= t) e.onLocation(fixes[fi++])
            e.tick()
            t += 1000
        }
        return e.finish()
    }

    /** The saved distance timeline, or one rebuilt by replaying the workout. */
    fun distanceSamples(w: Workout): List<Pair<Long, Double>> =
        w.distanceSamples.ifEmpty { runCatching { run(w)?.distanceSamples }.getOrNull().orEmpty() }
}
