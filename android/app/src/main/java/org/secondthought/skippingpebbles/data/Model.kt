package org.secondthought.skippingpebbles.data

const val METERS_PER_MILE = 1609.344
const val METERS_PER_KM = 1000.0

/** Outdoor activities whose GPS distance is cross-checked against watch steps. */
val ActivityType.usesStepFusion get() = this == ActivityType.RUN || this == ActivityType.WALK

enum class ActivityType(val label: String, val indoor: Boolean, val defaultStrideM: Double) {
    RUN("Run", false, 1609.344 / 1400), // 1400 steps/mi
    WALK("Walk", false, 1609.344 / 2000), // 2000 steps/mi
    BIKE("Bike", false, 0.0),
    TREADMILL_RUN("Treadmill Run", true, 1609.344 / 1400), // 1400 steps/mi
    TREADMILL_WALK("Treadmill Walk", true, 1609.344 / 2000); // 2000 steps/mi

    companion object {
        fun fromIndex(i: Int) = entries.getOrElse(i) { RUN }
    }
}

enum class Units(val label: String, val meters: Double, val paceLabel: String) {
    MILES("mi", METERS_PER_MILE, "min/mi"),
    KM("km", METERS_PER_KM, "min/km");
}

data class TrackPoint(
    val time: Long,      // epoch millis
    val lat: Double,
    val lon: Double,
    val alt: Double?,    // meters
    val accuracy: Float,
    val speed: Float? = null, // m/s, Doppler-derived (raw fixes only)
)

/** Cumulative watch step count as received by the phone. */
data class StepSample(val time: Long, val steps: Long)

/** A split/lap: cumulative values at its end. */
data class Split(
    val distanceM: Double,
    val elapsedSec: Long,
    val manual: Boolean = false,
)

data class Workout(
    val id: String,
    val activity: ActivityType,
    val startTime: Long,       // epoch millis
    val endTime: Long,         // epoch millis
    val activeSec: Long,       // excludes pauses
    val distanceM: Double,
    val steps: Long,
    val manualEntry: Boolean = false,
    val points: List<TrackPoint> = emptyList(),      // filtered route (map + distance)
    val rawPoints: List<TrackPoint> = emptyList(),   // every fix received while running
    val stepSamples: List<StepSample> = emptyList(),
    val strideM: Double = 0.0,      // stride at start (for replaying the workout)
    val gpsOnlyM: Double = 0.0,     // distance by the old raw-GPS method, for comparison
    val distanceSamples: List<Pair<Long, Double>> = emptyList(), // (active sec, meters) every few seconds, for charts
    val splits: List<Split> = emptyList(),   // per whole unit (mile/km)
    val laps: List<Split> = emptyList(),     // auto + manual laps
    val pauses: List<Pair<Long, Long>> = emptyList(), // epoch millis ranges
    val healthConnectVersion: Long = 0,
    val intervals: IntervalPlan? = null, // run/walk interval workout
) {
    fun avgPaceSecPerUnit(units: Units): Long =
        if (distanceM < 1) 0 else (activeSec * units.meters / distanceM).toLong()
}
