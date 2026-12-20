package org.secondthought.skippingpebbles.data

import kotlin.math.max
import kotlin.math.min

/**
 * Run/walk intervals: run [runSec], walk [walkSec], repeat until the workout ends.
 * The phase is a pure function of active (non-paused) seconds, so the phone and
 * the watch agree on it without exchanging any interval state.
 */
data class IntervalPlan(val runSec: Int, val walkSec: Int) {
    val cycleSec get() = runSec + walkSec

    /** The phase [sec] seconds into the workout. */
    fun phaseAt(sec: Long): IntervalPhase {
        val cycle = (sec / cycleSec).toInt()
        val t = (sec % cycleSec).toInt()
        return if (t < runSec) IntervalPhase(true, cycle + 1, runSec - t)
        else IntervalPhase(false, cycle + 1, cycleSec - t)
    }

    /** Seconds of running phase within [t0, t1] (active seconds). */
    fun runSecondsBetween(t0: Double, t1: Double): Double {
        if (t1 <= t0) return 0.0
        fun runUpTo(t: Double): Double {
            val full = Math.floor(t / cycleSec)
            return full * runSec + min(t - full * cycleSec, runSec.toDouble())
        }
        return max(0.0, runUpTo(t1) - runUpTo(t0))
    }

    /** e.g. "1:30 / 0:30". */
    val label get() = "${Format.duration(runSec.toLong())} / ${Format.duration(walkSec.toLong())}"

    companion object {
        val DEFAULT = IntervalPlan(90, 30)
        const val MIN_SEC = 5
        const val MAX_SEC = 3600
    }
}

/** @param remainingSec seconds until the next switch (1..phase length). */
data class IntervalPhase(val run: Boolean, val rep: Int, val remainingSec: Int)

/** Run vs. walk totals for a finished interval workout. */
data class IntervalSummary(
    val reps: Int,
    val runSec: Long, val runM: Double,
    val walkSec: Long, val walkM: Double,
) {
    companion object {
        /** From the distance timeline (active sec → meters). Null if there's no timeline. */
        fun of(w: Workout): IntervalSummary? {
            val plan = w.intervals ?: return null
            val tl = (listOf(0L to 0.0) + w.distanceSamples).sortedBy { it.first }
            if (tl.size < 3) return null
            // Scale to the recorded total (matches summary, laps, and corrected treadmill distance).
            val scale = if (tl.last().second > 0) w.distanceM / tl.last().second else 1.0
            var runSec = 0.0; var runM = 0.0; var walkSec = 0.0; var walkM = 0.0
            for (i in 1 until tl.size) {
                val (t0, d0) = tl[i - 1]; val (t1, d1) = tl[i]
                val span = (t1 - t0).toDouble()
                if (span <= 0) continue
                val r = plan.runSecondsBetween(t0.toDouble(), t1.toDouble())
                val m = (d1 - d0) * scale
                runSec += r; runM += m * r / span
                walkSec += span - r; walkM += m * (span - r) / span
            }
            val reps = plan.phaseAt(max(0, w.activeSec - 1)).rep
            return IntervalSummary(reps, runSec.toLong(), runM, walkSec.toLong(), walkM)
        }
    }
}

/** Display name, e.g. "Run Intervals" / "Treadmill Intervals". */
fun activityTitle(a: ActivityType, intervals: IntervalPlan?): String = when {
    intervals == null -> a.label
    a == ActivityType.TREADMILL_RUN -> "Treadmill Intervals"
    else -> "${a.label} Intervals"
}

val Workout.title get() = activityTitle(activity, intervals)
