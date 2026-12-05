package org.secondthought.skippingpebbles

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.data.TrackPoint
import org.secondthought.skippingpebbles.data.Workout
import org.secondthought.skippingpebbles.data.WorkoutProfile
import org.secondthought.skippingpebbles.data.WorkoutRepository
import java.io.File

class WorkoutProfileTest {
    private fun workout(points: List<TrackPoint>, distanceM: Double, pauses: List<Pair<Long, Long>> = emptyList()) = Workout(
        id = "x", activity = ActivityType.RUN, startTime = points.first().time, endTime = points.last().time,
        activeSec = (points.last().time - points.first().time) / 1000, distanceM = distanceM, steps = 0,
        points = points, pauses = pauses,
    )

    @Test fun steadyRunUphill() {
        // 3 m/s due north for 10 min, climbing 30 m evenly.
        val t0 = 1_700_000_000_000L
        val pts = (0..600).map { TrackPoint(t0 + it * 1000L, 40.0 + it * 3.0 / 111_195.0, -74.0, 10.0 + it * 0.05, 4f) }
        val p = WorkoutProfile.of(workout(pts, 1800.0))
        assertNotNull(p); p!!
        val mid = p.pace.filter { it.first in 300.0..1500.0 }.mapNotNull { it.second }
        mid.forEach { assertEquals(1 / 3.0, it, 0.01) }
        assertEquals(30.0, p.gainM, 5.0)
        assertEquals(0.0, p.lossM, 0.1)
        assertEquals(1800.0, p.totalM, 1.0)
    }

    @Test fun pauseIsNotSlowPace() {
        // Run 300 s, pause 120 s (no points), run 300 s: pace stays steady around the pause.
        val t0 = 1_700_000_000_000L
        val pts = (0..300).map { TrackPoint(t0 + it * 1000L, 40.0 + it * 3.0 / 111_195.0, -74.0, null, 4f) } +
            (0..300).map { TrackPoint(t0 + (420 + it) * 1000L, 40.0 + (900 + it * 3.0) / 111_195.0, -74.0, null, 4f) }
        val p = WorkoutProfile.of(workout(pts, 1800.0, listOf(t0 + 300_000L to t0 + 420_000L)))!!
        p.pace.mapNotNull { it.second }.forEach { assertEquals(1 / 3.0, it, 0.02) }
        assertTrue(p.elevation.isEmpty())
    }

    @Test fun recordedTraces() {
        val dir = File("src/test/resources/traces")
        dir.listFiles { f -> f.name.endsWith(".json") && f.name != "expected.json" }?.forEach { f ->
            val w = WorkoutRepository.fromJson(JSONObject(f.readText()), withPoints = true)
            val p = WorkoutProfile.of(w, org.secondthought.skippingpebbles.tracking.WorkoutReplay.distanceSamples(w)) ?: return@forEach
            val paces = p.pace.mapNotNull { it.second?.times(1609.344) }.sorted()
            println("%s: pace p10 %.0f p50 %.0f p90 %.0f s/mi, gain %.0f m loss %.0f m, stopped %d/%d".format(
                f.name, paces[paces.size / 10], paces[paces.size / 2], paces[paces.size * 9 / 10],
                p.gainM, p.lossM, p.pace.count { it.second == null }, p.pace.size))
        }
    }
}
