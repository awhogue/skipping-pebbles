package org.secondthought.skippingpebbles.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Stores each workout as a JSON file in filesDir/workouts. Simple, debuggable,
 * and plenty fast for a personal workout history.
 */
class WorkoutRepository private constructor(context: Context) {
    private val dir = File(context.filesDir, "workouts").apply { mkdirs() }
    private val _summaries = MutableStateFlow<List<Workout>>(emptyList())

    /** All workouts without points, newest first. */
    val summaries: StateFlow<List<Workout>> = _summaries

    suspend fun refresh() = withContext(Dispatchers.IO) {
        _summaries.value = dir.listFiles { f -> f.extension == "json" }.orEmpty()
            .mapNotNull { runCatching { fromJson(JSONObject(it.readText()), withPoints = false) }.getOrNull() }
            .sortedByDescending { it.startTime }
    }

    suspend fun load(id: String): Workout? = withContext(Dispatchers.IO) {
        val f = File(dir, "$id.json")
        if (!f.exists()) null else fromJson(JSONObject(f.readText()), withPoints = true)
    }

    suspend fun save(w: Workout) = withContext(Dispatchers.IO) {
        val tmp = File(dir, "${w.id}.json.tmp")
        tmp.writeText(toJson(w).toString())
        tmp.renameTo(File(dir, "${w.id}.json"))
        refresh()
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        File(dir, "$id.json").delete()
        refresh()
    }

    companion object {
        @Volatile private var instance: WorkoutRepository? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: WorkoutRepository(context.applicationContext).also { instance = it }
        }

        private fun splitsToJson(l: List<Split>) = JSONArray().apply {
            l.forEach { put(JSONArray().put(it.distanceM).put(it.elapsedSec).put(it.manual)) }
        }

        private fun splitsFromJson(a: JSONArray?) = (0 until (a?.length() ?: 0)).map {
            val s = a!!.getJSONArray(it)
            Split(s.getDouble(0), s.getLong(1), s.optBoolean(2))
        }

        fun toJson(w: Workout): JSONObject = JSONObject().apply {
            put("v", 1)
            put("id", w.id)
            put("activity", w.activity.name)
            put("start", w.startTime)
            put("end", w.endTime)
            put("activeSec", w.activeSec)
            put("distanceM", w.distanceM)
            put("steps", w.steps)
            put("manual", w.manualEntry)
            put("hcVersion", w.healthConnectVersion)
            put("splits", splitsToJson(w.splits))
            put("laps", splitsToJson(w.laps))
            put("pauses", JSONArray().apply { w.pauses.forEach { put(JSONArray().put(it.first).put(it.second)) } })
            put("strideM", w.strideM)
            put("gpsOnlyM", w.gpsOnlyM)
            put("points", pointsToJson(w.points))
            put("raw", pointsToJson(w.rawPoints))
            put("stepSamples", JSONArray().apply { w.stepSamples.forEach { put(JSONArray().put(it.time).put(it.steps)) } })
            w.intervals?.let { put("intervals", JSONArray().put(it.runSec).put(it.walkSec)) }
            put("distSamples", JSONArray().apply { w.distanceSamples.forEach { (t, m) -> put(JSONArray().put(t).put(Math.round(m * 10) / 10.0)) } })
        }

        // Compact point encoding: [t, lat, lon, alt|null, acc, speed|null]
        private fun pointsToJson(l: List<TrackPoint>) = JSONArray().apply {
            l.forEach { p ->
                put(JSONArray().put(p.time).put(p.lat).put(p.lon).put(p.alt ?: JSONObject.NULL)
                    .put(p.accuracy.toDouble()).put(p.speed?.toDouble() ?: JSONObject.NULL))
            }
        }

        private fun pointsFromJson(a: JSONArray?) = (0 until (a?.length() ?: 0)).map {
            val p = a!!.getJSONArray(it)
            TrackPoint(p.getLong(0), p.getDouble(1), p.getDouble(2),
                if (p.isNull(3)) null else p.getDouble(3), p.getDouble(4).toFloat(),
                if (p.length() > 5 && !p.isNull(5)) p.getDouble(5).toFloat() else null)
        }

        fun fromJson(o: JSONObject, withPoints: Boolean): Workout {
            val pts = if (withPoints) pointsFromJson(o.optJSONArray("points")) else emptyList()
            val raw = if (withPoints) pointsFromJson(o.optJSONArray("raw")) else emptyList()
            val stepSamples = if (!withPoints) emptyList() else o.optJSONArray("stepSamples")?.let { a ->
                (0 until a.length()).map { a.getJSONArray(it).let { s -> StepSample(s.getLong(0), s.getLong(1)) } }
            } ?: emptyList()
            val distSamples = if (!withPoints) emptyList() else o.optJSONArray("distSamples")?.let { a ->
                (0 until a.length()).map { a.getJSONArray(it).let { s -> s.getLong(0) to s.getDouble(1) } }
            } ?: emptyList()
            val pauses = o.optJSONArray("pauses")?.let { a ->
                (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getLong(0) to p.getLong(1) } }
            } ?: emptyList()
            return Workout(
                id = o.getString("id"),
                activity = ActivityType.valueOf(o.getString("activity")),
                startTime = o.getLong("start"),
                endTime = o.getLong("end"),
                activeSec = o.getLong("activeSec"),
                distanceM = o.getDouble("distanceM"),
                steps = o.optLong("steps"),
                manualEntry = o.optBoolean("manual"),
                points = pts,
                rawPoints = raw,
                stepSamples = stepSamples,
                distanceSamples = distSamples,
                strideM = o.optDouble("strideM", 0.0),
                gpsOnlyM = o.optDouble("gpsOnlyM", 0.0),
                splits = splitsFromJson(o.optJSONArray("splits")),
                laps = splitsFromJson(o.optJSONArray("laps")),
                pauses = pauses,
                healthConnectVersion = o.optLong("hcVersion"),
                intervals = o.optJSONArray("intervals")?.let { IntervalPlan(it.getInt(0), it.getInt(1)) },
            )
        }
    }
}
