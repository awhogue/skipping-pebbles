package org.secondthought.skippingpebbles.tracking

import kotlin.math.max

/**
 * Cross-checks GPS distance against watch steps × stride for walks and runs.
 *
 * GPS distance accumulates in a window; when enough new steps arrive the window
 * closes and its distance is committed as:
 *
 *     stepDist = Δsteps × stride
 *     fused    = q·clamp(gps, stepDist·(1−tol), stepDist·(1+tol)) + (1−q)·stepDist
 *
 * where q ∈ [0, 1] is GPS quality from the window's mean reported accuracy. In
 * open sky GPS is trusted (within the band, which still allows for stride
 * changing with speed); in urban canyons the result leans on steps. Windows
 * with accurate GPS that agrees roughly with steps also refine the stride
 * for this workout (stride varies with pace and terrain).
 *
 * The watch reports steps in batches, so between windows [total] adds a
 * provisional amount: the window's GPS distance capped by recent step speed.
 * All times are active (non-paused) seconds.
 */
class StepFusion(
    strideM: Double,
    private val tolerance: Double,
    private val learnStride: Boolean = true,
) {
    var strideM = strideM
        private set
    /** True once at least one window recalibrated the stride. */
    var strideLearned = false
        private set

    private val priorStride = strideM
    private var learnGps = 0.0
    private var learnSteps = 0L

    private var committed = 0.0
    private var lastSteps: Long? = null
    private var stepsSeen = false
    private var stepSpeed = 0.0         // m/s from the last closed window

    // Current window.
    private var winGps = 0.0
    private var winSteps = 0L
    private var winStartSec = 0.0
    private var winAccSum = 0.0
    private var winAccN = 0

    /** GPS moved [meters] (on the smoothed track) with raw accuracy [accuracy]. */
    fun onGps(meters: Double, accuracy: Float, activeSec: Double) {
        if (!stepsSeen) {
            // No watch steps (yet): plain GPS.
            committed += meters
            return
        }
        winGps += meters
        winAccSum += accuracy
        winAccN++
        // Watch present but silent for a long time (standing still, or watch
        // disconnected): commit GPS weighted by quality, so drift in bad GPS
        // while stopped counts little but a walk in good GPS still counts.
        if (activeSec - winStartSec > SILENT_WINDOW_SEC) {
            committed += winGps * quality()
            resetWindow(activeSec)
        }
    }

    /** Cumulative watch steps for this workout. */
    fun onSteps(total: Long, activeSec: Double) {
        val prev = lastSteps
        lastSteps = total
        if (prev == null) {
            // First sample: GPS so far was committed as plain GPS; steps
            // taken before now belong to that period, so just baseline.
            stepsSeen = true
            resetWindow(activeSec)
            return
        }
        winSteps += max(0L, total - prev)
        if (winSteps < MIN_WINDOW_STEPS) return
        closeWindow(activeSec)
    }

    /** Steps that arrived while paused: absorb them without counting distance. */
    fun baseline(total: Long) {
        if (lastSteps != null) lastSteps = total
    }

    private fun closeWindow(activeSec: Double) {
        val stepDist = winSteps * strideM
        val q = quality()
        val lo = stepDist * (1 - LOW_TOLERANCE)
        val hi = stepDist * (1 + tolerance)
        val fused = q * winGps.coerceIn(lo, hi) + (1 - q) * stepDist
        committed += fused
        val dur = activeSec - winStartSec
        if (dur > 0) stepSpeed = fused / dur

        if (learnStride && q >= LEARN_MIN_QUALITY && winSteps >= LEARN_MIN_STEPS) {
            // Pool GPS distance over steps across this workout's windows, starting
            // from the configured stride as a prior. Windows far from the current
            // estimate are GPS errors (multipath adds distance) and are skipped.
            val ratio = winGps / winSteps / strideM
            if (ratio in (1 - LEARN_GATE)..(1 + LEARN_GATE)) {
                learnGps += winGps
                learnSteps += winSteps
                strideM = (PRIOR_STEPS * priorStride + learnGps) / (PRIOR_STEPS + learnSteps)
                strideLearned = true
            }
        }
        resetWindow(activeSec)
    }

    /**
     * Committed distance plus a provisional estimate for the open window, using
     * the same formula as [closeWindow] with steps predicted from recent step
     * speed. Slightly conservative so the (monotonic) distance doesn't ratchet
     * up past what the window will settle at.
     */
    fun total(activeSec: Double): Double {
        if (!stepsSeen) return committed
        val q = quality()
        if (stepSpeed <= 0) return committed + winGps * q
        val dur = max(0.0, activeSec - winStartSec)
        val predicted = stepSpeed * dur
        val fused = q * winGps.coerceIn(predicted * (1 - LOW_TOLERANCE), predicted * (1 + tolerance)) + (1 - q) * predicted
        return committed + fused * PROVISIONAL_FACTOR
    }

    /** GPS quality from mean reported accuracy: 1 at ≤ GOOD_ACC, 0 at ≥ BAD_ACC. */
    private fun quality(): Double {
        if (winAccN == 0) return 0.0
        val acc = winAccSum / winAccN
        return ((BAD_ACC_M - acc) / (BAD_ACC_M - GOOD_ACC_M)).coerceIn(0.0, 1.0)
    }

    private fun resetWindow(activeSec: Double) {
        winGps = 0.0
        winSteps = 0
        winStartSec = activeSec
        winAccSum = 0.0
        winAccN = 0
    }

    /** Pausing (or finishing): settle the open window so nothing is lost or double counted. */
    fun onPause(activeSec: Double) {
        if (!stepsSeen) return
        if (winSteps > 0) closeWindow(activeSec) else committed += winGps * quality()
        resetWindow(activeSec)
    }

    companion object {
        const val MIN_WINDOW_STEPS = 50
        const val SILENT_WINDOW_SEC = 120.0
        const val GOOD_ACC_M = 5.0
        const val BAD_ACC_M = 15.0
        const val PROVISIONAL_FACTOR = 0.97
        /** GPS may fall further below steps than above: steps without moving (waiting, a dog
         *  stopping to sniff) are common, whereas GPS error almost always adds distance. */
        const val LOW_TOLERANCE = 0.25
        const val LEARN_MIN_QUALITY = 0.5
        const val LEARN_MIN_STEPS = 40
        /** Windows whose GPS/steps differs from the current stride by more than this are ignored. */
        const val LEARN_GATE = 0.25
        /** Weight of the configured stride, in steps. */
        const val PRIOR_STEPS = 100.0
    }
}
