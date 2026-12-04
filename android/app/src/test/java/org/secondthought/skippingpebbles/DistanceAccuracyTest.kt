package org.secondthought.skippingpebbles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.data.TrackPoint
import org.secondthought.skippingpebbles.data.Units
import org.secondthought.skippingpebbles.data.Workout
import org.secondthought.skippingpebbles.data.WorkoutRepository
import org.secondthought.skippingpebbles.tracking.EngineConfig
import org.secondthought.skippingpebbles.tracking.WorkoutEngine
import org.json.JSONObject
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Simulated walks with realistic GPS error, replayed through the real engine.
 * Also replays any exported workouts in src/test/resources/traces (see README there).
 */
class DistanceAccuracyTest {
    private val mile = Units.MILES.meters
    private val stride = mile / 1640          // the user's walking stride
    private val lat0 = 40.7085
    private val lon0 = -74.0115
    private val mPerDegLon = 111_195.0 * cos(Math.toRadians(lat0))

    /** A city-grid loop, ~1.16 mi: legs of (east, north) meters. */
    private val gridLegs = listOf(0.0 to -260.0, 120.0 to -90.0, -60.0 to -220.0, 260.0 to -70.0,
        90.0 to 180.0, 200.0 to 40.0, -80.0 to 300.0, -170.0 to 60.0, -90.0 to 100.0, -270.0 to -40.0)

    /** Long straight legs in the open, ~1.4 mi. */
    private val openLegs = listOf(0.0 to 800.0, 600.0 to 0.0, 0.0 to -800.0, -100.0 to 0.0)

    private data class Sim(val truthM: Double, val fixes: List<TrackPoint>, val steps: List<Pair<Long, Long>>, val endMs: Long)

    /**
     * Walk [legs] at [speed] m/s. GPS error per axis is AR(1) noise with correlation
     * [phi] per second and stationary std [errStd] (multipath in urban canyons is
     * slow, correlated drift, not white noise), plus [white] m of white noise.
     * Watch steps arrive in batches every [stepBatchSec] seconds.
     */
    private fun simulate(legs: List<Pair<Double, Double>>, speed: Double, errStd: Double, phi: Double,
                         white: Double, accRange: ClosedFloatingPointRange<Double>, seed: Long,
                         stepBatchSec: Int = 60): Sim {
        val rnd = Random(seed)
        val t0 = 1_700_000_000_000L
        // Expand legs into per-second true positions.
        val truePos = mutableListOf(0.0 to 0.0)
        var x = 0.0; var y = 0.0; var total = 0.0
        for ((dx, dy) in legs) {
            val len = hypot(dx, dy)
            val n = (len / speed).toInt().coerceAtLeast(1)
            repeat(n) { x += dx / n; y += dy / n; truePos += x to y }
            total += len
        }
        val innov = errStd * sqrt(1 - phi * phi)
        var ex = rnd.nextGaussian() * errStd; var ey = rnd.nextGaussian() * errStd
        val fixes = mutableListOf<TrackPoint>()
        val steps = mutableListOf<Pair<Long, Long>>()
        var walked = 0.0
        truePos.forEachIndexed { i, (px, py) ->
            if (i > 0) walked += hypot(px - truePos[i - 1].first, py - truePos[i - 1].second)
            ex = phi * ex + rnd.nextGaussian() * innov
            ey = phi * ey + rnd.nextGaussian() * innov
            val gx = px + ex + rnd.nextGaussian() * white
            val gy = py + ey + rnd.nextGaussian() * white
            val acc = accRange.start + rnd.nextDouble() * (accRange.endInclusive - accRange.start)
            val t = t0 + i * 1000L
            fixes += TrackPoint(t, lat0 + gy / 111_195.0, lon0 + gx / mPerDegLon, null, acc.toFloat())
            if (i > 0 && i % stepBatchSec == 0) steps += t to (walked / stride).toLong()
        }
        val end = t0 + truePos.size * 1000L
        steps += end to (walked / stride).toLong()
        return Sim(total, fixes, steps, end)
    }

    /** Feeds fixes, step batches and 1 Hz ticks to a fresh engine in time order. */
    private fun replay(fixes: List<TrackPoint>, steps: List<Pair<Long, Long>>, endMs: Long,
                       configStride: Double, activity: ActivityType = ActivityType.WALK,
                       pauses: List<Pair<Long, Long>> = emptyList()): Pair<Workout, WorkoutEngine> {
        var now = fixes.firstOrNull()?.time ?: steps.first().first
        val e = WorkoutEngine(activity,
            EngineConfig(Units.MILES, configStride, autoLapM = 0.0, readoutEveryM = 0.0, readoutEverySec = 0)) { now }
        e.start()
        var fi = 0; var si = 0; var pi = 0
        var t = now
        while (t <= endMs) {
            now = t
            if (pi < pauses.size && t >= pauses[pi].first && e.state.name == "RUNNING") e.pause()
            if (pi < pauses.size && t >= pauses[pi].second) { e.resume(); pi++ }
            while (si < steps.size && steps[si].first <= t) e.onSteps(steps[si++].second)
            while (fi < fixes.size && fixes[fi].time <= t) e.onLocation(fixes[fi++])
            e.tick()
            t += 1000
        }
        return e.finish() to e
    }

    private fun pctErr(got: Double, truth: Double) = (got - truth) / truth * 100

    @Test fun urbanCanyonWalkWithSteps() {
        // Downtown: ~25 m correlated multipath error, accuracy reported 10–18 m.
        val errs = (1L..5L).map { seed ->
            val sim = simulate(gridLegs, 1.75, errStd = 20.0, phi = 0.99, white = 0.5, accRange = 10.0..18.0, seed = seed)
            val (w, _) = replay(sim.fixes, sim.steps, sim.endMs, stride)
            val legacy = pctErr(w.gpsOnlyM, sim.truthM)
            val fused = pctErr(w.distanceM, sim.truthM)
            println("urban seed $seed: truth %.0f m, old GPS %+.1f%%, new %+.1f%%".format(sim.truthM, legacy, fused))
            assertTrue("simulation should reproduce the overestimate (old GPS $legacy%)", legacy > 20 && legacy < 80)
            fused
        }
        errs.forEach { assertTrue("fused error $it%", abs(it) < 5) }
    }

    @Test fun openSkyWalkLearnsStride() {
        // Open area: small errors, accuracy 3–5 m; stride starts at the 2000 steps/mi default.
        val sim = simulate(openLegs, 1.75, errStd = 2.0, phi = 0.95, white = 0.3, accRange = 3.0..5.0, seed = 7)
        val (w, e) = replay(sim.fixes, sim.steps, sim.endMs, configStride = mile / 2000)
        val learned = e.learnedStrideM
        println("open: truth %.0f m, old GPS %+.1f%%, new %+.1f%%, stride %.3f→%s (true %.3f)".format(
            sim.truthM, pctErr(w.gpsOnlyM, sim.truthM), pctErr(w.distanceM, sim.truthM), mile / 2000, learned?.let { "%.3f".format(it) }, stride))
        assertTrue("stride should be learned", learned != null)
        assertEquals(stride, learned!!, stride * 0.05)
        assertTrue("distance error ${pctErr(w.distanceM, sim.truthM)}%", abs(pctErr(w.distanceM, sim.truthM)) < 8)
    }

    @Test fun smoothingHelpsWithoutWatch() {
        // No steps at all (bike, or no watch): smoothing alone, moderate noise.
        val sim = simulate(openLegs, 5.0, errStd = 4.0, phi = 0.95, white = 1.0, accRange = 5.0..9.0, seed = 3)
        val (w, _) = replay(sim.fixes, emptyList<Pair<Long, Long>>().let { listOf(sim.fixes.first().time to 0L) }, sim.endMs,
            configStride = 0.0, activity = ActivityType.BIKE)
        val legacy = pctErr(w.gpsOnlyM, sim.truthM)
        val smoothed = pctErr(w.distanceM, sim.truthM)
        println("bike: old GPS %+.1f%%, smoothed %+.1f%%".format(legacy, smoothed))
        assertTrue("smoothed ($smoothed%) should beat old ($legacy%)", abs(smoothed) < abs(legacy))
        assertTrue(abs(smoothed) < 5)
    }

    @Test fun multipathExcursionIsNotDrawn() {
        // Straight 600 m walk north; 300 s in, GPS glides 150 m east and back over
        // ~25 s, reporting 5–7 m/s Doppler speed and ~20 m accuracy (as recorded
        // downtown). The drawn route should stay near the true line.
        val t0 = 1_700_000_000_000L
        val fixes = (0..400).map { i ->
            val y = i * 1.5
            val ex = when (i) { in 300..315 -> (i - 300) * 10.0; in 316..325 -> (325 - i) * 15.0; else -> 0.0 }
            val bad = i in 300..325
            TrackPoint(t0 + i * 1000L, lat0 + y / 111_195.0, lon0 + ex / mPerDegLon, null,
                if (bad) 20f else 4f, if (bad) 6f else 1.5f)
        }
        val steps = (0..400 step 5).map { t0 + it * 1000L to (it * 1.5 / stride).toLong() }
        val (w, _) = replay(fixes, steps, t0 + 400_000L, stride)
        val maxOff = w.points.maxOf { abs((it.lon - lon0) * mPerDegLon) }
        println("excursion: max drawn offset %.1f m, distance %+.1f%%".format(maxOff, pctErr(w.distanceM, 600.0)))
        assertTrue("drawn route strays $maxOff m", maxOff < 15)
        assertTrue(abs(pctErr(w.distanceM, 600.0)) < 5)
    }

    /**
     * Replays exported workouts. Put "Export data (JSON)" files in
     * src/test/resources/traces/ and list true distances in expected.json:
     *   { "skipping-pebbles-walk-20261130-1235.json": { "meters": 1867, "note": "FiDi loop" } }
     */
    @Test fun replayRecordedTraces() {
        val dir = File("src/test/resources/traces")
        val expected = File(dir, "expected.json").takeIf { it.exists() }?.let { JSONObject(it.readText()) } ?: return
        expected.keys().forEach { name ->
            val w = WorkoutRepository.fromJson(JSONObject(File(dir, name).readText()), withPoints = true)
            val truth = expected.getJSONObject(name).getDouble("meters")
            val stride = if (w.strideM > 0) w.strideM else w.activity.defaultStrideM
            val (r, e) = replay(w.rawPoints, w.stepSamples.map { it.time to it.steps }, w.endTime, stride, w.activity, w.pauses)
            println("%s: truth %.0f m | recorded %+.1f%% | old GPS %+.1f%% | replayed %+.1f%% | steps×stride %+.1f%% | stride %.3f→%.3f (true %.3f)".format(
                name, truth, pctErr(w.distanceM, truth), pctErr(r.gpsOnlyM, truth), pctErr(r.distanceM, truth),
                pctErr(w.steps * stride, truth), stride, r.strideM, truth / w.steps))
        }
    }
}
