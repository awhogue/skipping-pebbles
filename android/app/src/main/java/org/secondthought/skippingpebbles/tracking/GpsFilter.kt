package org.secondthought.skippingpebbles.tracking

import org.secondthought.skippingpebbles.data.TrackPoint
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Smooths raw GPS fixes with a constant-velocity Kalman filter (one per axis in
 * a local east/north plane), weighting each fix by its reported accuracy, and
 * rejects outliers:
 *  - fixes implying a speed no human could do for this activity, and
 *  - fixes too far from where the filter predicts us to be (innovation gate).
 * If the filter keeps rejecting fixes it may be the one that's wrong (bad
 * first fix, leaving a tunnel), so it restarts at the latest fix when either
 *  - the last [RESET_AFTER] rejected fixes form a plausible path of their own
 *    (moving no faster than [maxSpeed], and none reporting a faster Doppler
 *    speed), or
 *  - nothing has been accepted for [GIVE_UP_SEC].
 * Multipath excursions in cities glide away and back at implausible speed
 * (and report it), so they stay rejected instead of becoming a spike.
 */
class GpsFilter(
    /** Std-dev of acceleration in m/s²; higher follows turns faster but smooths less. */
    private val accelSigma: Double,
    /** Faster than this (m/s) between fixes is treated as a glitch. */
    private val maxSpeed: Double,
) {
    data class Output(val point: TrackPoint, val x: Double, val y: Double)

    private var originLat = 0.0
    private var originLon = 0.0
    private var metersPerDegLon = 0.0
    private var initialized = false
    private var originSet = false  // origin stays fixed across resets so x/y stay comparable
    private var lastTime = 0L
    private val rejected = ArrayDeque<Rejected>()
    /** Increments each time the filter (re)starts; fixes in one segment form a continuous track. */
    var segment = 0
        private set

    private class Rejected(val x: Double, val y: Double, val time: Long, val fast: Boolean)

    // Per-axis state [pos, vel] and covariance [[p00, p01], [p01, p11]].
    private val ax = Axis()
    private val ay = Axis()

    private class Axis {
        var pos = 0.0; var vel = 0.0
        var p00 = 0.0; var p01 = 0.0; var p11 = 0.0

        fun init(z: Double, r: Double) {
            pos = z; vel = 0.0; p00 = r; p01 = 0.0; p11 = 4.0 // (2 m/s)² initial velocity uncertainty
        }

        fun predict(dt: Double, q: Double) {
            pos += vel * dt
            val dt2 = dt * dt
            p00 += dt * (2 * p01 + dt * p11) + q * dt2 * dt2 / 4
            p01 += dt * p11 + q * dt2 * dt / 2
            p11 += q * dt2
        }

        fun update(z: Double, r: Double) {
            val s = p00 + r
            val k0 = p00 / s
            val k1 = p01 / s
            val innov = z - pos
            pos += k0 * innov
            vel += k1 * innov
            val n00 = (1 - k0) * p00
            val n01 = (1 - k0) * p01
            val n11 = p11 - k1 * p01
            p00 = n00; p01 = n01; p11 = n11
        }
    }

    fun reset() {
        initialized = false
        rejected.clear()
    }

    /** Returns the smoothed fix, or null if [p] was rejected as an outlier. */
    fun update(p: TrackPoint): Output? {
        val r = max(p.accuracy.toDouble(), MIN_ACCURACY_M).let { it * it }
        if (!initialized) {
            if (!originSet) {
                originLat = p.lat
                originLon = p.lon
                metersPerDegLon = METERS_PER_DEG_LAT * cos(Math.toRadians(p.lat))
                originSet = true
            }
            val (x, y) = toLocal(p)
            ax.init(x, r); ay.init(y, r)
            lastTime = p.time
            initialized = true
            segment++
            rejected.clear()
            return output(p)
        }
        val dt = (p.time - lastTime) / 1000.0
        if (dt <= 0) return null
        val (zx, zy) = toLocal(p)

        val q = accelSigma * accelSigma
        // Predict on copies so a rejected fix leaves the state untouched.
        val px = ax.pos + ax.vel * dt
        val py = ay.pos + ay.vel * dt
        val ix = zx - px
        val iy = zy - py
        val dist = sqrt(ix * ix + iy * iy)

        // 1) Impossible speed relative to where we were (with accuracy slack).
        val implied = (dist - sqrt(r)) / dt
        // 2) Innovation gate: distance vs combined predicted + measurement uncertainty.
        val predVar = ax.p00 + dt * (2 * ax.p01 + dt * ax.p11) + q * dt * dt * dt * dt / 4
        val gate = GATE_SIGMAS * sqrt(predVar + r)
        // 3) The fix's own Doppler speed is impossible: the receiver is tracking a
        //    reflected signal (it reports the glide of the multipath excursion).
        val fast = (p.speed ?: 0f) > maxSpeed
        if (fast || implied > maxSpeed || dist > gate) {
            rejected.addLast(Rejected(zx, zy, p.time, fast))
            while (rejected.size > RESET_AFTER) rejected.removeFirst()
            if (shouldRestart(p.time)) {
                reset()
                return update(p)
            }
            return null
        }
        rejected.clear()
        ax.predict(dt, q); ay.predict(dt, q)
        ax.update(zx, r); ay.update(zy, r)
        lastTime = p.time
        return output(p)
    }

    private fun shouldRestart(now: Long): Boolean {
        if ((now - lastTime) / 1000.0 >= GIVE_UP_SEC) return true
        if (rejected.size < RESET_AFTER || rejected.any { it.fast }) return false
        val a = rejected.first()
        val b = rejected.last()
        val dt = (b.time - a.time) / 1000.0
        return dt > 0 && sqrt((b.x - a.x) * (b.x - a.x) + (b.y - a.y) * (b.y - a.y)) / dt <= maxSpeed
    }

    private fun output(src: TrackPoint): Output {
        val lat = originLat + ay.pos / METERS_PER_DEG_LAT
        val lon = originLon + ax.pos / metersPerDegLon
        val acc = sqrt(max(ax.p00, ay.p00)).toFloat()
        return Output(TrackPoint(src.time, lat, lon, src.alt, acc), ax.pos, ay.pos)
    }

    private fun toLocal(p: TrackPoint) =
        (p.lon - originLon) * metersPerDegLon to (p.lat - originLat) * METERS_PER_DEG_LAT

    companion object {
        const val METERS_PER_DEG_LAT = 111_195.0
        const val MIN_ACCURACY_M = 3.0
        const val GATE_SIGMAS = 4.0
        const val RESET_AFTER = 8
        const val GIVE_UP_SEC = 60.0
    }
}
