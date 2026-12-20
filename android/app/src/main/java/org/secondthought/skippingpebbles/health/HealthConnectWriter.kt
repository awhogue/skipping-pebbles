package org.secondthought.skippingpebbles.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.data.Workout
import java.time.Instant
import java.time.ZoneId

/**
 * Writes workouts to Health Connect (which syncs to Google Fit / Fitbit).
 * Uses clientRecordId + version so re-writing an edited workout upserts.
 */
class HealthConnectWriter(private val context: Context) {

    val client: HealthConnectClient by lazy { HealthConnectClient.getOrCreate(context) }

    suspend fun hasPermissions(): Boolean {
        if (!isAvailable(context)) return false
        val granted = client.permissionController.getGrantedPermissions()
        return REQUIRED.all { it in granted }
    }

    suspend fun write(w: Workout) {
        val start = Instant.ofEpochMilli(w.startTime)
        val end = Instant.ofEpochMilli(maxOf(w.endTime, w.startTime + 1000))
        val zone = ZoneId.systemDefault().rules
        val so = zone.getOffset(start)
        val eo = zone.getOffset(end)
        val device = Device(type = Device.TYPE_WATCH, manufacturer = "Core Devices", model = "Pebble Round 2")
        fun meta(kind: String) = if (w.manualEntry) {
            Metadata.manualEntry("${w.id}-$kind", w.healthConnectVersion)
        } else {
            Metadata.activelyRecorded(device, "${w.id}-$kind", w.healthConnectVersion)
        }

        val route = w.points
            .filter { it.time in w.startTime..end.toEpochMilli() }
            .map {
                ExerciseRoute.Location(
                    time = Instant.ofEpochMilli(it.time),
                    latitude = it.lat,
                    longitude = it.lon,
                    horizontalAccuracy = Length.meters(it.accuracy.toDouble()),
                    altitude = it.alt?.let { a -> Length.meters(a) },
                )
            }

        val records = buildList {
            add(
                ExerciseSessionRecord(
                    startTime = start, startZoneOffset = so,
                    endTime = end, endZoneOffset = eo,
                    metadata = meta("session"),
                    exerciseType = exerciseType(w.activity),
                    title = org.secondthought.skippingpebbles.data.activityTitle(w.activity, w.intervals),
                    exerciseRoute = if (route.isNotEmpty()) ExerciseRoute(route) else null,
                )
            )
            if (w.distanceM > 0) add(
                DistanceRecord(
                    startTime = start, startZoneOffset = so,
                    endTime = end, endZoneOffset = eo,
                    distance = Length.meters(w.distanceM),
                    metadata = meta("distance"),
                )
            )
            if (w.steps > 0) add(
                StepsRecord(
                    startTime = start, startZoneOffset = so,
                    endTime = end, endZoneOffset = eo,
                    count = w.steps,
                    metadata = meta("steps"),
                )
            )
        }
        client.insertRecords(records)
    }

    companion object {
        val REQUIRED = setOf(
            HealthPermission.getWritePermission(ExerciseSessionRecord::class),
            HealthPermission.getWritePermission(DistanceRecord::class),
            HealthPermission.getWritePermission(StepsRecord::class),
            HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE,
        )

        fun isAvailable(context: Context) =
            HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

        fun exerciseType(a: ActivityType) = when (a) {
            ActivityType.RUN -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
            ActivityType.WALK -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
            ActivityType.BIKE -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING
            ActivityType.TREADMILL_RUN -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL
            ActivityType.TREADMILL_WALK -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
        }
    }
}
