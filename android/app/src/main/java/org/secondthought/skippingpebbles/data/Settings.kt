package org.secondthought.skippingpebbles.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

enum class ReadoutStat(val label: String) {
    DISTANCE("Distance"),
    TOTAL_TIME("Total time"),
    LAP_TIME("Lap time"),
    PACE("Current pace"),
    AVG_PACE("Average pace"),
    LAP_PACE("Lap pace"),
}

enum class ReadoutMode { OFF, DISTANCE, TIME }

class Settings(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var units: Units
        get() = Units.entries.getOrElse(prefs.getInt("units", 0)) { Units.MILES }
        set(v) = prefs.edit { putInt("units", v.ordinal) }

    var readoutMode: ReadoutMode
        get() = ReadoutMode.entries.getOrElse(prefs.getInt("readoutMode", 1)) { ReadoutMode.DISTANCE }
        set(v) = prefs.edit { putInt("readoutMode", v.ordinal) }

    /** In units (mi/km) when mode is DISTANCE. */
    var readoutDistance: Double
        get() = prefs.getFloat("readoutDistance", 0.5f).toDouble()
        set(v) = prefs.edit { putFloat("readoutDistance", v.toFloat()) }

    /** In minutes when mode is TIME. */
    var readoutMinutes: Int
        get() = prefs.getInt("readoutMinutes", 5)
        set(v) = prefs.edit { putInt("readoutMinutes", v) }

    var readoutStats: Set<ReadoutStat>
        get() = prefs.getStringSet("readoutStats", null)
            ?.mapNotNull { n -> ReadoutStat.entries.find { it.name == n } }?.toSet()
            ?: setOf(ReadoutStat.DISTANCE, ReadoutStat.TOTAL_TIME, ReadoutStat.LAP_PACE)
        set(v) = prefs.edit { putStringSet("readoutStats", v.map { it.name }.toSet()) }

    /** Auto-lap distance in units; 0 = off. */
    var autoLapDistance: Double
        get() = prefs.getFloat("autoLap", 1.0f).toDouble()
        set(v) = prefs.edit { putFloat("autoLap", v.toFloat()) }

    /** Run/walk durations for interval workouts. */
    var intervals: IntervalPlan
        get() = IntervalPlan(
            prefs.getInt("intervalRun", IntervalPlan.DEFAULT.runSec),
            prefs.getInt("intervalWalk", IntervalPlan.DEFAULT.walkSec),
        )
        set(v) = prefs.edit { putInt("intervalRun", v.runSec); putInt("intervalWalk", v.walkSec) }

    var healthConnectEnabled: Boolean
        get() = prefs.getBoolean("hc", true)
        set(v) = prefs.edit { putBoolean("hc", v) }

    fun strideM(a: ActivityType): Double =
        prefs.getFloat("stride_${a.name}", a.defaultStrideM.toFloat()).toDouble()

    fun setStrideM(a: ActivityType, v: Double) = prefs.edit { putFloat("stride_${a.name}", v.toFloat()) }
}
