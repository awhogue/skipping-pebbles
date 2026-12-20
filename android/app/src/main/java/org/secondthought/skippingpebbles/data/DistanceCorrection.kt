package org.secondthought.skippingpebbles.data

import kotlin.math.abs

/**
 * Applies a corrected total distance (e.g. the treadmill's readout) to a workout.
 *
 * Treadmill distance is steps × stride, so a correction means the stride was off by
 * the same factor the whole way. We scale the distance timeline by new/old and
 * rebuild laps and splits from it: each lap keeps its own pace relative to the
 * others, auto laps land at the new whole-lap distances, and a short leftover
 * lap disappears (or appears) as the corrected total dictates. Manual laps stay
 * at the moments they were pressed.
 */
object DistanceCorrection {
    /** A final partial lap/split shorter than this is folded into the previous one. */
    private const val MIN_LAST_M = 10.0
    private const val EPS_M = 0.5

    /**
     * @param defaultAutoLapM auto-lap distance to use if the workout's own laps don't
     * reveal it (no full auto lap was recorded); 0 = off.
     * @param defaultUnitM split unit to use if the workout's splits don't reveal it.
     */
    fun apply(w: Workout, newM: Double, defaultAutoLapM: Double, defaultUnitM: Double): Workout {
        val timeline = scaledTimeline(w, newM)
        val ts = DoubleArray(timeline.size) { timeline[it].first.toDouble() }
        val ds = DoubleArray(timeline.size) { timeline[it].second }
        val end = w.activeSec

        val autoLapM = inferAutoLap(w, defaultAutoLapM)
        val laps = mutableListOf<Split>()
        var startM = 0.0
        val segmentEnds = w.laps.filter { it.manual }.map { it.elapsedSec } + end
        for ((i, segEnd) in segmentEnds.withIndex()) {
            val isFinal = i == segmentEnds.lastIndex
            val segEndM = if (isFinal) newM else interp(ts, ds, segEnd.toDouble())
            if (autoLapM > 0) {
                var b = startM + autoLapM
                while (b <= segEndM + EPS_M) {
                    laps += Split(b, timeAt(ts, ds, b).toLong().coerceAtMost(segEnd), false)
                    startM = b
                    b += autoLapM
                }
            }
            if (!isFinal) {
                laps += Split(segEndM, segEnd, true)
                startM = segEndM
            }
        }
        laps.closeAt(newM, end)

        val unitM = inferUnit(w, defaultUnitM)
        val splits = mutableListOf<Split>()
        var n = 1
        while (n * unitM <= newM + EPS_M) {
            splits += Split(n * unitM, timeAt(ts, ds, n * unitM).toLong())
            n++
        }
        splits.closeAt(newM, end)

        return w.copy(
            distanceM = newM,
            distanceSamples = if (w.distanceSamples.isEmpty()) w.distanceSamples else timeline,
            laps = laps,
            splits = splits,
        )
    }

    /** Finish with the leftover partial lap/split, or stretch the last one to the end if the leftover is tiny. */
    private fun MutableList<Split>.closeAt(totalM: Double, endSec: Long) {
        val last = lastOrNull()
        if (last == null || totalM - last.distanceM > MIN_LAST_M) add(Split(totalM, endSec))
        else this[lastIndex] = last.copy(distanceM = totalM, elapsedSec = endSec)
    }

    /** (active sec, meters), monotonic, from 0 to the end, scaled to [newM]. */
    private fun scaledTimeline(w: Workout, newM: Double): List<Pair<Long, Double>> {
        val raw = (if (w.distanceSamples.size >= 2) w.distanceSamples
            else (w.laps + w.splits).map { it.elapsedSec to it.distanceM })
            .let { listOf(0L to 0.0) + it + (w.activeSec to w.distanceM) }
            .sortedBy { it.first }
        // Enforce non-decreasing distance (merged laps/splits can disagree by a rounding).
        var maxD = 0.0
        val mono = raw.map { (t, d) -> maxD = maxOf(maxD, d); t to maxD }
        // Scale by the timeline's own end, not w.distanceM: before 1.5.2 a correction
        // changed only distanceM, so older corrected workouts still have the
        // uncorrected timeline (and laps).
        val recorded = mono.last().second
        if (recorded < 1) return listOf(0L to 0.0, w.activeSec to newM)
        val k = newM / recorded
        return mono.map { (t, d) -> t to (d * k).coerceAtMost(newM) }
    }

    /** The auto-lap distance this workout was recorded with. */
    private fun inferAutoLap(w: Workout, default: Double): Double {
        var prevM = 0.0
        for ((i, l) in w.laps.withIndex()) {
            if (!l.manual && i < w.laps.lastIndex) return l.distanceM - prevM
            prevM = l.distanceM
        }
        // No full auto lap. If some stretch without a lap was longer than the default
        // auto-lap, auto-lap must have been off.
        if (default <= 0) return 0.0
        var startM = 0.0
        for (l in w.laps.filter { it.manual } + Split(w.distanceM, w.activeSec)) {
            if (l.distanceM - startM >= default + EPS_M) return 0.0
            startM = l.distanceM
        }
        return default
    }

    private fun inferUnit(w: Workout, default: Double): Double {
        val first = w.splits.firstOrNull()?.distanceM ?: return default
        return listOf(Units.MILES.meters, Units.KM.meters).firstOrNull { abs(first - it) < 1 } ?: default
    }

    private fun interp(xs: DoubleArray, ys: DoubleArray, x: Double): Double {
        if (x <= xs.first()) return ys.first()
        if (x >= xs.last()) return ys.last()
        var i = 0
        while (xs[i + 1] < x) i++
        val span = xs[i + 1] - xs[i]
        return if (span <= 0) ys[i + 1] else ys[i] + (ys[i + 1] - ys[i]) * (x - xs[i]) / span
    }

    /** First time the distance reaches [d]. */
    private fun timeAt(ts: DoubleArray, ds: DoubleArray, d: Double): Double {
        if (d <= ds.first()) return ts.first()
        if (d >= ds.last()) return ts[ds.indexOfFirst { it >= ds.last() }]
        var i = 1
        while (ds[i] < d) i++
        val span = ds[i] - ds[i - 1]
        return if (span <= 0) ts[i] else ts[i - 1] + (ts[i] - ts[i - 1]) * (d - ds[i - 1]) / span
    }
}
