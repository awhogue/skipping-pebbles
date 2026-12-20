package org.secondthought.skippingpebbles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.data.IntervalPlan
import org.secondthought.skippingpebbles.data.IntervalSummary
import org.secondthought.skippingpebbles.data.Units
import org.secondthought.skippingpebbles.tracking.EngineConfig
import org.secondthought.skippingpebbles.tracking.EngineEvent
import org.secondthought.skippingpebbles.tracking.WorkoutEngine

class IntervalsTest {
    private val plan = IntervalPlan(90, 30)
    private var now = 1_700_000_000_000L

    @Test fun phases() {
        with(plan.phaseAt(0)) { assertTrue(run); assertEquals(1, rep); assertEquals(90, remainingSec) }
        with(plan.phaseAt(85)) { assertTrue(run); assertEquals(5, remainingSec) }
        with(plan.phaseAt(90)) { assertFalse(run); assertEquals(1, rep); assertEquals(30, remainingSec) }
        with(plan.phaseAt(119)) { assertFalse(run); assertEquals(1, remainingSec) }
        with(plan.phaseAt(120)) { assertTrue(run); assertEquals(2, rep); assertEquals(90, remainingSec) }
        assertEquals(90.0, plan.runSecondsBetween(0.0, 120.0), 1e-9)
        assertEquals(10.0 + 90.0, plan.runSecondsBetween(80.0, 240.0), 1e-9)
        assertEquals(0.0, plan.runSecondsBetween(95.0, 115.0), 1e-9)
    }

    private fun treadmill(): WorkoutEngine = WorkoutEngine(
        ActivityType.TREADMILL_RUN,
        EngineConfig(Units.MILES, strideM = 1.2, autoLapM = 0.0, readoutEveryM = 0.0, readoutEverySec = 0,
            intervals = plan, walkStrideM = 0.8),
    ) { now }

    @Test fun switchEventsAndTreadmillStrides() {
        val e = treadmill()
        e.start()
        val switches = mutableListOf<EngineEvent.IntervalSwitch>()
        var steps = 0L
        // 3 rounds; steps arrive in 60 s batches: 165/min running, 115/min walking.
        for (s in 1..360) {
            now += 1000
            val run = plan.phaseAt((s - 1).toLong()).run
            stepAcc += if (run) 165.0 / 60 else 115.0 / 60
            if (s % 60 == 0) { steps = stepAcc.toLong(); e.onSteps(steps) }
            switches += e.tick().filterIsInstance<EngineEvent.IntervalSwitch>()
        }
        // Walk at 90, run at 120, walk 210, run 240, walk 330 (360 = run 4 starts at the last tick).
        assertEquals(listOf(false, true, false, true, false, true), switches.map { it.run })
        assertEquals(listOf(1, 2, 2, 3, 3, 4), switches.map { it.rep })
        // True distance: 270 s running at 165 spm × 1.2 m + 90 s walking at 115 spm × 0.8 m.
        val truth = 270 * 165 / 60.0 * 1.2 + 90 * 115 / 60.0 * 0.8
        val w = e.finish()
        assertEquals(truth, w.distanceM, truth * 0.02)
        assertEquals(plan, w.intervals)

        val sum = IntervalSummary.of(w)
        assertNotNull(sum)
        assertEquals(3, sum!!.reps)
        assertEquals(270L, sum.runSec)
        assertEquals(90L, sum.walkSec)
        assertEquals(w.distanceM, sum.runM + sum.walkM, 0.5)
    }
    private var stepAcc = 0.0

    @Test fun phaseFollowsActiveTimeAcrossPauses() {
        val e = treadmill()
        e.start()
        repeat(80) { now += 1000; e.tick() }
        e.pause()
        now += 60_000
        e.resume()
        val events = mutableListOf<EngineEvent>()
        repeat(15) { now += 1000; events += e.tick() }
        // 80 s before + 15 after = 95 active seconds: walking, switch at 90.
        assertEquals(1, events.filterIsInstance<EngineEvent.IntervalSwitch>().size)
        assertEquals(25, e.snapshot().interval!!.remainingSec)
    }
}
