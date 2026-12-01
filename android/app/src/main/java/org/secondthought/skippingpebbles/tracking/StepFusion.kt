package org.secondthought.skippingpebbles.tracking

import kotlin.math.max
import kotlin.math.sqrt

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
 * with accurate, straight GPS also recalibrate the stride.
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
    private var winStartXY: Pair<Double, Double>? = null
    private var winLastXY: Pair<Double, Double>? = null

    /** GPS moved [meters] (on the smoothed track) with raw accuracy [accuracy]. */
    fun onGps(meters: Double, accuracy: Float, x: Double, y: Double, activeSec: Double) {
        if (!stepsSeen) {
            // No watch steps (yet): plain GPS.
            committed += meters
            return
        }
        if (winStartXY == null) winStartXY = x to y
        winLastXY = x to y
        winGps += meters
        winAccSum += accuracy
        winAccN++
        // Watch present but silent for a long time (standing still, or watch
        // disconnected): commit GPS weighted by quality, so drift in bad GPS
        // while stopped counts little but a walk in good GPS still counts.
        if (activeSec - winStartSec > SILENT_WINDOW_SEC) {
            committed += winGps * quality()
            resetWindow(activeSec, keepPosition = true)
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
            resetWindow(activeSec, keepPosition = false)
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
        val lo = stepDist * (1 - tolerance)
        val hi = stepDist * (1 + tolerance)
        val fused = q * winGps.coerceIn(lo, hi) + (1 - q) * stepDist
        committed += fused
        val dur = activeSec - winStartSec
        if (dur > 0) stepSpeed = fused / dur

        if (learnStride && q >= CALIBRATE_MIN_QUALITY && winSteps >= CALIBRATE_MIN_STEPS &&
            straightness() >= CALIBRATE_MIN_STRAIGHTNESS) {
            // On a straight stretch the start-to-end displacement is the walked
            // distance, and unlike the summed path it isn't inflated by jitter.
            val sample = displacement() / winSteps
            // Ignore wild samples (e.g. GPS jump the filter didn't catch).
            if (sample in strideM * 0.6..strideM * 1.6) {
                strideM += CALIBRATE_RATE * (sample - strideM)
                strideLearned = true
            }
        }
        resetWindow(activeSec, keepPosition = true)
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
        val fused = q * winGps.coerceIn(predicted * (1 - tolerance), predicted * (1 + tolerance)) + (1 - q) * predicted
        return committed + fused * PROVISIONAL_FACTOR
    }

    /** GPS quality from mean reported accuracy: 1 at ≤ GOOD_ACC, 0 at ≥ BAD_ACC. */
    private fun quality(): Double {
        if (winAccN == 0) return 0.0
        val acc = winAccSum / winAccN
        return ((BAD_ACC_M - acc) / (BAD_ACC_M - GOOD_ACC_M)).coerceIn(0.0, 1.0)
    }

    private fun displacement(): Double {
        val a = winStartXY ?: return 0.0
        val b = winLastXY ?: return 0.0
        val dx = b.first - a.first
        val dy = b.second - a.second
        return sqrt(dx * dx + dy * dy)
    }

    /** Net displacement / path length over the window (1 = perfectly straight). */
    private fun straightness(): Double = if (winGps < 1) 0.0 else displacement() / winGps

    private fun resetWindow(activeSec: Double, keepPosition: Boolean) {
        winGps = 0.0
        winSteps = 0
        winStartSec = activeSec
        winAccSum = 0.0
        winAccN = 0
        winStartXY = if (keepPosition) winLastXY else null
        if (!keepPosition) winLastXY = null
    }

    /** Pausing (or finishing): settle the open window so nothing is lost or double counted. */
    fun onPause(activeSec: Double) {
        if (!stepsSeen) return
        if (winSteps > 0) closeWindow(activeSec) else committed += winGps * quality()
        resetWindow(activeSec, keepPosition = false)
    }

    companion object {
        const val MIN_WINDOW_STEPS = 50
        const val SILENT_WINDOW_SEC = 120.0
        const val GOOD_ACC_M = 5.0
        const val BAD_ACC_M = 15.0
        const val CALIBRATE_MIN_QUALITY = 0.8
        const val CALIBRATE_MIN_STEPS = 80
        const val CALIBRATE_MIN_STRAIGHTNESS = 0.95
        const val PROVISIONAL_FACTOR = 0.97
        const val CALIBRATE_RATE = 0.2
    }
}
