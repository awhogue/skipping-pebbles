package org.secondthought.skippingpebbles.tracking

import org.secondthought.skippingpebbles.data.TrackPoint
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/**
 * Post-workout route cleanup. The live [GpsFilter] only knows the past, so its
 * track lags and zigzags; with the whole workout available, a Rauch–Tung–Striebel
 * smoother runs the same Kalman model forward and then backward, using later
 * fixes to correct earlier positions. Only the drawn route changes, not distance.
 *
 * Fixes are accepted or rejected exactly as the live filter would.
 */
object GpsSmoother {
    /** Minimum spacing of output points (keeps the saved route small). */
    private const val MIN_SPACING_M = 3.0
    /** A gap this long (a pause) starts a new segment. */
    private const val GAP_MS = 10_000L

    fun smooth(raw: List<TrackPoint>, accelSigma: Double, maxSpeed: Double, maxAccuracy: Float): List<TrackPoint> {
        if (raw.size < 3) return emptyList()
        val lat0 = raw.first().lat
        val lon0 = raw.first().lon
        val mLon = GpsFilter.METERS_PER_DEG_LAT * cos(Math.toRadians(lat0))
        val gate = GpsFilter(accelSigma, maxSpeed)

        class Fix(val p: TrackPoint, val x: Double, val y: Double, val r: Double)
        val segments = mutableListOf<MutableList<Fix>>()
        var seg = -1
        var lastTime = Long.MIN_VALUE
        for (p in raw) {
            // Raw fixes are only recorded while running, so a gap between them is a pause.
            if (lastTime != Long.MIN_VALUE && p.time - lastTime > GAP_MS) gate.reset()
            lastTime = p.time
            if (p.accuracy > maxAccuracy) continue
            gate.update(p) ?: continue
            if (gate.segment != seg) { seg = gate.segment; segments += mutableListOf<Fix>() }
            val r = max(p.accuracy.toDouble(), GpsFilter.MIN_ACCURACY_M).let { it * it }
            segments.last() += Fix(p, (p.lon - lon0) * mLon, (p.lat - lat0) * GpsFilter.METERS_PER_DEG_LAT, r)
        }

        val out = mutableListOf<TrackPoint>()
        val q = accelSigma * accelSigma
        for (fixes in segments) {
            if (fixes.isEmpty()) continue
            val times = fixes.map { it.p.time }
            val xs = smoothAxis(times, fixes.map { it.x }, fixes.map { it.r }, q)
            val ys = smoothAxis(times, fixes.map { it.y }, fixes.map { it.r }, q)
            var lx = Double.NaN; var ly = Double.NaN
            for (i in fixes.indices) {
                val last = i == fixes.lastIndex
                if (!lx.isNaN() && !last && hypot(xs[i] - lx, ys[i] - ly) < MIN_SPACING_M) continue
                lx = xs[i]; ly = ys[i]
                val src = fixes[i].p
                out += TrackPoint(src.time, lat0 + ys[i] / GpsFilter.METERS_PER_DEG_LAT, lon0 + xs[i] / mLon, src.alt, src.accuracy)
            }
        }
        return out
    }

    /** Constant-velocity Kalman filter + RTS backward pass on one axis; returns smoothed positions. */
    private fun smoothAxis(t: List<Long>, z: List<Double>, r: List<Double>, q: Double): DoubleArray {
        val n = z.size
        // Filtered state and covariance, and the prediction made for each step.
        val fx = DoubleArray(n); val fv = DoubleArray(n)
        val f00 = DoubleArray(n); val f01 = DoubleArray(n); val f11 = DoubleArray(n)
        val px = DoubleArray(n); val pv = DoubleArray(n)
        val p00 = DoubleArray(n); val p01 = DoubleArray(n); val p11 = DoubleArray(n)

        fx[0] = z[0]; fv[0] = 0.0; f00[0] = r[0]; f01[0] = 0.0; f11[0] = 4.0
        for (k in 1 until n) {
            val dt = (t[k] - t[k - 1]) / 1000.0
            val dt2 = dt * dt
            px[k] = fx[k - 1] + fv[k - 1] * dt; pv[k] = fv[k - 1]
            p00[k] = f00[k - 1] + dt * (2 * f01[k - 1] + dt * f11[k - 1]) + q * dt2 * dt2 / 4
            p01[k] = f01[k - 1] + dt * f11[k - 1] + q * dt2 * dt / 2
            p11[k] = f11[k - 1] + q * dt2
            val s = p00[k] + r[k]
            val k0 = p00[k] / s; val k1 = p01[k] / s
            val innov = z[k] - px[k]
            fx[k] = px[k] + k0 * innov; fv[k] = pv[k] + k1 * innov
            f00[k] = (1 - k0) * p00[k]; f01[k] = (1 - k0) * p01[k]; f11[k] = p11[k] - k1 * p01[k]
        }

        val sx = DoubleArray(n); val sv = DoubleArray(n)
        sx[n - 1] = fx[n - 1]; sv[n - 1] = fv[n - 1]
        for (k in n - 2 downTo 0) {
            val dt = (t[k + 1] - t[k]) / 1000.0
            // C = Pf[k] · Fᵀ · Pp[k+1]⁻¹, with F = [[1, dt], [0, 1]].
            val a00 = f00[k] + dt * f01[k]; val a01 = f01[k]
            val a10 = f01[k] + dt * f11[k]; val a11 = f11[k]
            val det = p00[k + 1] * p11[k + 1] - p01[k + 1] * p01[k + 1]
            if (det <= 1e-12) { sx[k] = fx[k]; sv[k] = fv[k]; continue }
            val i00 = p11[k + 1] / det; val i01 = -p01[k + 1] / det; val i11 = p00[k + 1] / det
            val c00 = a00 * i00 + a01 * i01; val c01 = a00 * i01 + a01 * i11
            val c10 = a10 * i00 + a11 * i01; val c11 = a10 * i01 + a11 * i11
            val dx = sx[k + 1] - px[k + 1]; val dv = sv[k + 1] - pv[k + 1]
            sx[k] = fx[k] + c00 * dx + c01 * dv
            sv[k] = fv[k] + c10 * dx + c11 * dv
        }
        return sx
    }
}
