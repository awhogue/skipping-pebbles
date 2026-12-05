package org.secondthought.skippingpebbles.data

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pace and elevation along a GPS workout, for the post-workout charts.
 *
 * Pace comes from the engine's distance timeline (the same step-checked distance
 * as the summary), because downtown the GPS route alone wanders enough to show
 * 5:00/mi bursts on a walk. Workouts without a timeline fall back to the route.
 * Elevation comes from the route's GPS altitude.
 */
data class WorkoutProfile(
    /** Distance (m) → pace in seconds per meter; null where stopped. */
    val pace: List<Pair<Double, Double?>>,
    /** Distance (m) → elevation (m) relative to the start; empty if the GPS gave no altitude. */
    val elevation: List<Pair<Double, Double>>,
    val totalM: Double,
    val gainM: Double,
    val lossM: Double,
) {
    companion object {
        private const val MIN_POINTS = 10
        /** Pace averages over this much active time (centered), so a single fix doesn't spike it. */
        private const val PACE_WINDOW_SEC = 60.0
        /** Slower than this counts as stopped (no pace drawn). */
        private const val MIN_MOVING_SPEED = 0.5
        /** Elevation is averaged over ± this many meters of route; GPS altitude is noisy. */
        private const val ELEV_HALF_WINDOW_M = 60.0
        /** Climbs and descents smaller than this aren't counted toward gain/loss. */
        private const val ELEV_HYSTERESIS_M = 3.0
        /** Output is resampled to about this many points. */
        private const val SAMPLES = 240

        /**
         * @param timeline (active sec, meters) as recorded by the engine (see
         * Workout.distanceSamples); when empty, distance comes from the GPS route.
         */
        fun of(w: Workout, timeline: List<Pair<Long, Double>> = w.distanceSamples): WorkoutProfile? {
            if (w.activity.indoor || w.manualEntry) return null
            val pts = w.points.sortedBy { it.time }
            if (pts.size < MIN_POINTS) return null

            // Active (non-paused) seconds at each route point.
            val ptSec = DoubleArray(pts.size) { i ->
                val t = pts[i].time
                val paused = w.pauses.sumOf { (s, e) -> if (t <= s) 0L else min(t, e) - s }
                (t - w.startTime - paused) / 1000.0
            }

            // Distance over active time: the engine's (step-checked) distance if we
            // have it, otherwise cumulative GPS route length.
            val ts: DoubleArray
            val ds: DoubleArray
            if (timeline.size >= MIN_POINTS) {
                ts = DoubleArray(timeline.size) { timeline[it].first.toDouble() }
                ds = DoubleArray(timeline.size) { timeline[it].second }
            } else {
                val mLon = 111_195.0 * cos(Math.toRadians(pts.first().lat))
                ts = ptSec
                ds = DoubleArray(pts.size)
                for (i in 1 until pts.size) {
                    val a = pts[i - 1]; val b = pts[i]
                    ds[i] = ds[i - 1] + hypot((b.lon - a.lon) * mLon, (b.lat - a.lat) * 111_195.0)
                }
            }
            if (ds.last() < 50) return null
            // Scale so the charts end at the recorded distance (matches summary and splits).
            val scale = if (w.distanceM > 0) w.distanceM / ds.last() else 1.0
            for (i in ds.indices) ds[i] *= scale
            val total = ds.last()

            val step = total / SAMPLES
            val pace = mutableListOf<Pair<Double, Double?>>()
            for (k in 0..SAMPLES) {
                val d = k * step
                val t = timeAt(ts, ds, d)
                val t0 = max(ts.first(), t - PACE_WINDOW_SEC / 2)
                val t1 = min(ts.last(), t + PACE_WINDOW_SEC / 2)
                val speed = if (t1 > t0) (interp(ts, ds, t1) - interp(ts, ds, t0)) / (t1 - t0) else 0.0
                pace += d to (if (speed >= MIN_MOVING_SPEED) 1 / speed else null)
            }

            val elevation = mutableListOf<Pair<Double, Double>>()
            var gain = 0.0; var loss = 0.0
            val altIdx = pts.indices.filter { pts[it].alt != null }
            if (altIdx.size >= MIN_POINTS) {
                val ad = DoubleArray(altIdx.size) { interp(ts, ds, ptSec[altIdx[it]]) }
                val av = DoubleArray(altIdx.size) { pts[altIdx[it]].alt!! }
                var a = 0; var b = 0; var sum = 0.0
                val smooth = DoubleArray(SAMPLES + 1)
                for (k in 0..SAMPLES) {
                    val d = k * step
                    while (b < ad.size && ad[b] <= d + ELEV_HALF_WINDOW_M) sum += av[b++]
                    while (a < b && ad[a] < d - ELEV_HALF_WINDOW_M) sum -= av[a++]
                    smooth[k] = if (b > a) sum / (b - a) else av[indexAt(ad, d)]
                }
                val base = smooth[0]
                var ref = smooth[0]
                for (k in 0..SAMPLES) {
                    elevation += k * step to smooth[k] - base
                    val diff = smooth[k] - ref
                    if (abs(diff) >= ELEV_HYSTERESIS_M) {
                        if (diff > 0) gain += diff else loss -= diff
                        ref = smooth[k]
                    }
                }
            }
            return WorkoutProfile(pace, elevation, total, gain, loss)
        }

        /** Linear interpolation of [ys] at [x] over ascending [xs], clamped at the ends. */
        private fun interp(xs: DoubleArray, ys: DoubleArray, x: Double): Double {
            if (x <= xs.first()) return ys.first()
            if (x >= xs.last()) return ys.last()
            val i = indexAt(xs, x)
            val span = xs[i + 1] - xs[i]
            return if (span <= 0) ys[i] else ys[i] + (ys[i + 1] - ys[i]) * (x - xs[i]) / span
        }

        /** First time the (non-decreasing) distance reaches [d]. */
        private fun timeAt(ts: DoubleArray, ds: DoubleArray, d: Double): Double {
            if (d <= ds.first()) return ts.first()
            if (d >= ds.last()) return ts.last()
            var lo = 0; var hi = ds.size - 1
            while (lo < hi) { val mid = (lo + hi) / 2; if (ds[mid] < d) lo = mid + 1 else hi = mid }
            val span = ds[lo] - ds[lo - 1]
            return if (span <= 0) ts[lo] else ts[lo - 1] + (ts[lo] - ts[lo - 1]) * (d - ds[lo - 1]) / span
        }

        /** Index of the last element ≤ [d] in ascending [arr]. */
        private fun indexAt(arr: DoubleArray, d: Double): Int {
            var lo = 0; var hi = arr.size - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) / 2
                if (arr[mid] <= d) lo = mid else hi = mid - 1
            }
            return lo
        }
    }
}
