package org.secondthought.skippingpebbles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.data.Format
import org.secondthought.skippingpebbles.data.TrackPoint
import org.secondthought.skippingpebbles.data.Units
import org.secondthought.skippingpebbles.data.WorkoutRepository
import org.secondthought.skippingpebbles.tracking.EngineConfig
import org.secondthought.skippingpebbles.tracking.EngineEvent
import org.secondthought.skippingpebbles.tracking.WorkoutEngine
import org.secondthought.skippingpebbles.tracking.WorkoutState

class WorkoutEngineTest {
    private var now = 1_700_000_000_000L
    private val mile = Units.MILES.meters

    private fun cfg(readoutM: Double = 0.0, autoLap: Double = mile) =
        EngineConfig(Units.MILES, strideM = 0.8, autoLapM = autoLap, readoutEveryM = readoutM, readoutEverySec = 0)

    /** Run north at [mps] for [sec] seconds, one fix per second. */
    private fun WorkoutEngine.run(sec: Int, mps: Double, startLat: Double = 40.0): Double {
        var lat = startLat
        val events = mutableListOf<EngineEvent>()
        repeat(sec) {
            now += 1000
            lat += mps / 111_195.0
            onLocation(TrackPoint(now, lat, -74.0, 50.0, 5f))
            events += tick()
        }
        lastEvents = events
        return lat
    }
    private var lastEvents: List<EngineEvent> = emptyList()

    @Test fun switchUnitsMidWorkout() {
        val e = WorkoutEngine(ActivityType.BIKE, cfg()) { now }
        e.start()
        e.run(300, 4.0)
        val mi = e.snapshot()
        e.units = Units.KM
        val km = e.snapshot()
        assertEquals(Units.KM, km.units)
        assertEquals(mi.distanceM, km.distanceM, 0.01)
        assertEquals(mi.avgPaceSecPerUnit / 1.609344, km.avgPaceSecPerUnit.toDouble(), 2.0)
        val back = km.withUnits(Units.MILES)
        assertEquals(mi.avgPaceSecPerUnit.toDouble(), back.avgPaceSecPerUnit.toDouble(), 2.0)
    }

    @Test fun gpsDistanceAndPace() {
        val e = WorkoutEngine(ActivityType.RUN, cfg()) { now }
        e.start()
        e.run(600, 2.68)  // ~10:00/mi for 10 min
        val s = e.snapshot()
        assertEquals(600, s.activeSec)
        assertEquals(1608.0, s.distanceM, 15.0)
        assertEquals(600.0, s.avgPaceSecPerUnit.toDouble(), 10.0)
        assertEquals(600.0, s.paceSecPerUnit.toDouble(), 15.0)
    }

    @Test fun paceIsSmoothedAgainstGpsNoise() {
        val e = WorkoutEngine(ActivityType.RUN, cfg()) { now }
        e.start()
        // Steady 10:00/mi, but each fix wobbles ±2 m along the track.
        val rnd = java.util.Random(42)
        var lat = 40.0
        val paces = mutableListOf<Long>()
        repeat(600) { i ->
            now += 1000
            lat += 2.68 / 111_195.0
            val noisy = lat + (rnd.nextDouble() * 4 - 2) / 111_195.0
            e.onLocation(TrackPoint(now, noisy, -74.0, null, 5f))
            e.tick()
            if (i >= 120) paces += e.snapshot().paceSecPerUnit
        }
        // After warm-up, displayed pace stays within ±30 s of the true 10:00.
        assertTrue("pace range ${paces.min()}..${paces.max()}", paces.all { it in 570..630 })
    }

    @Test fun pauseExcludesTimeAndMovement() {
        val e = WorkoutEngine(ActivityType.RUN, cfg()) { now }
        e.start()
        var lat = e.run(60, 3.0)
        e.pause()
        // Move 500 m while paused over 5 minutes.
        repeat(300) { now += 1000; lat += 1.67 / 111_195.0; e.onLocation(TrackPoint(now, lat, -74.0, null, 5f)); e.tick() }
        e.resume()
        e.run(60, 3.0, lat)
        val s = e.snapshot()
        assertEquals(120, s.activeSec)
        assertEquals(360.0, s.distanceM, 10.0)
        assertEquals(WorkoutState.RUNNING, s.state)
        val w = e.finish()
        assertEquals(1, w.pauses.size)
    }

    @Test fun inaccurateFixesIgnored() {
        val e = WorkoutEngine(ActivityType.WALK, cfg()) { now }
        e.start()
        repeat(30) { now += 1000; e.onLocation(TrackPoint(now, 40.0 + it * 0.0001, -74.0, null, 80f)); e.tick() }
        assertEquals(0.0, e.distanceM, 0.0)
        assertTrue(e.snapshot().gpsAcquiring)
    }

    @Test fun autoLapsSplitsAndReadouts() {
        val e = WorkoutEngine(ActivityType.RUN, cfg(readoutM = 0.5 * mile)) { now }
        e.start()
        val all = mutableListOf<EngineEvent>()
        var lat = 40.0
        repeat(4) { lat = e.run(600, 2.68, lat); all += lastEvents }  // ~4 miles
        val laps = all.filterIsInstance<EngineEvent.LapCompleted>()
        val readouts = all.filter { it is EngineEvent.ReadoutDue }
        assertEquals(3, laps.size)   // 1, 2, 3 (4th lands right at the end, maybe not yet)
        assertTrue(readouts.size in 7..8)
        laps.forEach { assertEquals(600.0, it.lapSec.toDouble(), 15.0) }
        val w = e.finish()
        assertTrue(w.splits.size >= 3)
    }

    @Test fun treadmillDistanceFromSteps() {
        val e = WorkoutEngine(ActivityType.TREADMILL_RUN, cfg()) { now }
        e.start()
        repeat(60) { now += 1000; e.onSteps((it + 1) * 3L); e.tick() }
        assertEquals(180L, e.steps)
        assertEquals(144.0, e.distanceM, 0.01)
        e.onSteps(100)  // stale lower count ignored
        assertEquals(180L, e.steps)
    }

    @Test fun formatting() {
        assertEquals("23:29", Format.duration(1409))
        assertEquals("1:02:03", Format.duration(3723))
        assertEquals("2.33", Format.distance(2.33 * mile, Units.MILES))
        assertEquals("--:--", Format.pace(0))
        assertEquals("10 minutes 6 seconds per mile", Format.spokenPace(606, Units.MILES))
    }
}
