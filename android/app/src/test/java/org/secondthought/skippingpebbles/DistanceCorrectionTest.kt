package org.secondthought.skippingpebbles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.data.DistanceCorrection
import org.secondthought.skippingpebbles.data.Split
import org.secondthought.skippingpebbles.data.Units
import org.secondthought.skippingpebbles.data.Workout

class DistanceCorrectionTest {
    private val mile = Units.MILES.meters

    /** A treadmill workout at the given per-mile paces (sec), recorded the way the engine does. */
    private fun treadmill(paces: List<Double>, tailM: Double, tailSec: Long): Workout {
        val samples = mutableListOf<Pair<Long, Double>>()
        val segs = paces.map { mile to it } + (tailM to tailSec.toDouble())
        var t = 0.0; var d = 0.0
        for ((m, sec) in segs) {
            val speed = m / sec
            val endT = t + sec
            while (t < endT - 1e-9) {
                val dt = minOf(5.0, endT - t)
                t += dt; d += speed * dt
                samples += t.toLong() to d
            }
        }
        val total = paces.size * mile + tailM
        val end = t.toLong()
        val laps = mutableListOf<Split>()
        var acc = 0.0
        for (p in paces) { acc += p; laps += Split(laps.size * mile + mile, acc.toLong()) }
        laps += Split(total, end)
        return Workout(
            id = "t", activity = ActivityType.TREADMILL_RUN, startTime = 0, endTime = end * 1000,
            activeSec = end, distanceM = total, steps = 5642,
            distanceSamples = samples, laps = laps, splits = laps.filter { !it.manual },
        )
    }

    @Test fun trimmingDropsTheLeftoverLapAndStretchesTheOthers() {
        // Like the screenshot: four miles at 9:14, 9:30, 10:40, 10:05, then 0.06 mi in 0:27.
        val w = treadmill(listOf(554.0, 570.0, 640.0, 605.0), 0.06 * mile, 27)
        val c = DistanceCorrection.apply(w, 4.00 * mile, mile, mile)

        assertEquals(4, c.laps.size)
        assertEquals(4.00 * mile, c.distanceM, 0.01)
        assertEquals(w.activeSec, c.laps.last().elapsedSec)
        val times = c.laps.mapIndexed { i, l -> l.elapsedSec - (if (i == 0) 0 else c.laps[i - 1].elapsedSec) }
        // Every lap is a full mile now, so each takes a bit longer (×4.06/4 ≈ +1.5%),
        // and the laps keep their relative paces.
        val k = 4.06 / 4.00
        val expected = listOf(554.0, 570.0, 640.0, 605.0).map { it * k }
        println("Corrected laps: " + times.joinToString { "%d:%02d".format(it / 60, it % 60) })
        for (i in 0..2) assertEquals(expected[i], times[i].toDouble(), 3.0)
        // The last lap also absorbs the old 0:27 tail's rounding.
        assertEquals(times.sum(), w.activeSec)
        assertEquals(4, c.splits.size)
        assertEquals(c.distanceSamples.last().second, 4.00 * mile, 0.01)
    }

    @Test fun lengtheningAddsAPartialLap() {
        val w = treadmill(listOf(600.0, 600.0), 0.0, 0)
        val c = DistanceCorrection.apply(w, 2.2 * mile, mile, mile)
        assertEquals(3, c.laps.size)
        assertEquals(0.2 * mile, c.laps[2].distanceM - c.laps[1].distanceM, 0.01)
        // Steady pace: 1 mi of 2.2 takes 1200 / 2.2 s.
        assertEquals(1200 / 2.2, c.laps[0].elapsedSec.toDouble(), 2.0)
    }

    @Test fun manualLapsKeepTheirTime() {
        // Manual lap at 0.5 mi (5:00); auto laps restart from there: 1.5 mi, then the end.
        val w = treadmill(listOf(600.0, 600.0), 0.0, 0).let {
            it.copy(laps = listOf(Split(0.5 * mile, 300, true), Split(1.5 * mile, 900), Split(2 * mile, 1200)))
        }
        val c = DistanceCorrection.apply(w, 1.8 * mile, mile, mile)
        val manual = c.laps.single { it.manual }
        assertEquals(300L, manual.elapsedSec)
        assertEquals(0.5 * 1.8 / 2 * mile, manual.distanceM, 5.0)
        // Auto laps restart after a manual lap, every mile from there.
        val autos = c.laps.filter { !it.manual }
        assertEquals(manual.distanceM + mile, autos.first().distanceM, 0.5)
        assertTrue(c.laps.last().elapsedSec == w.activeSec)
    }

    @Test fun repeatedCorrectionIsStable() {
        val w = treadmill(listOf(554.0, 570.0, 640.0, 605.0), 0.06 * mile, 27)
        val once = DistanceCorrection.apply(w, 4.0 * mile, mile, mile)
        val twice = DistanceCorrection.apply(DistanceCorrection.apply(w, 3.5 * mile, mile, mile), 4.0 * mile, mile, mile)
        assertEquals(once.laps.map { it.elapsedSec }, twice.laps.map { it.elapsedSec })
    }

    @Test fun fixesAWorkoutCorrectedByAnOlderVersion() {
        // Before: correcting set only distanceM; timeline and laps still say 4.06 mi.
        val w = treadmill(listOf(554.0, 570.0, 640.0, 605.0), 0.06 * mile, 27)
        val old = w.copy(distanceM = 4.00 * mile)
        val c = DistanceCorrection.apply(old, 4.00 * mile, mile, mile)
        val fresh = DistanceCorrection.apply(w, 4.00 * mile, mile, mile)
        assertEquals(fresh.laps, c.laps)
    }
}
