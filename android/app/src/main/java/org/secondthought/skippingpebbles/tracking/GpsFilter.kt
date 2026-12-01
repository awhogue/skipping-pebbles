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
 * After [RESET_AFTER] consecutive rejections the filter restarts at the latest
 * fix, so a genuine jump (e.g. leaving a tunnel) is accepted.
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
    private var rejects = 0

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
        rejects = 0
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
            rejects = 0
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
        if (implied > maxSpeed || dist > gate) {
            if (++rejects >= RESET_AFTER) {
                reset()
                return update(p)
            }
            return null
        }
        rejects = 0
        ax.predict(dt, q); ay.predict(dt, q)
        ax.update(zx, r); ay.update(zy, r)
        lastTime = p.time
        return output(p)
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
    }
}
