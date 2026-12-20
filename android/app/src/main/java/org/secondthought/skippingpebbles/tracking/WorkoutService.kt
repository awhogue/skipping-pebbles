package org.secondthought.skippingpebbles.tracking

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.launch
import org.secondthought.skippingpebbles.MainActivity
import org.secondthought.skippingpebbles.R
import org.secondthought.skippingpebbles.data.Format
import org.secondthought.skippingpebbles.data.TrackPoint
import org.secondthought.skippingpebbles.data.Workout

/**
 * Foreground service that keeps the process alive during a workout, owns the
 * GPS subscription, and shows the persistent stats notification.
 */
class WorkoutService : LifecycleService() {
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private var locationOn = false
    private var collecting = false

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            for (l in result.locations) {
                WorkoutController.onLocation(
                    TrackPoint(l.time, l.latitude, l.longitude,
                        if (l.hasAltitude()) l.altitude else null,
                        if (l.hasAccuracy()) l.accuracy else 99f,
                        if (l.hasSpeed()) l.speed else null)
                )
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        WorkoutController.init(this)
        createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_TOGGLE_PAUSE -> { WorkoutController.togglePause(); return START_NOT_STICKY }
            ACTION_STOP -> { WorkoutController.stop(save = true); return START_NOT_STICKY }
        }
        if (!WorkoutController.isActive) {
            stopSelf()
            return START_NOT_STICKY
        }
        val indoor = WorkoutController.currentActivity()?.indoor == true
        val wantLocation = !indoor && hasLocationPermission()
        var type = 0
        if (wantLocation) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if (hasActivityRecognition()) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
        if (type == 0) type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(WorkoutController.snapshot.value), type)
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed", e)
        }
        if (wantLocation) startLocation()
        if (!collecting) lifecycleScope.launch {
            collecting = true
            WorkoutController.snapshot.collect { s ->
                if (s != null) getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(s))
            }
        }
        return START_NOT_STICKY
    }

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasActivityRecognition() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (locationOn) return
        locationOn = true
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000)
            .setMinUpdateIntervalMillis(1000)
            .setWaitForAccurateLocation(false)
            .build()
        fused.requestLocationUpdates(req, locationCallback, Looper.getMainLooper())
    }

    override fun onDestroy() {
        if (locationOn) fused.removeLocationUpdates(locationCallback)
        super.onDestroy()
    }

    private fun buildNotification(s: Snapshot?): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(this, CHANNEL_WORKOUT)
            .setSmallIcon(R.drawable.ic_stat_workout)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
        if (s == null) return b.setContentTitle("Starting workout…").build()
        val u = s.units
        val name = org.secondthought.skippingpebbles.data.activityTitle(s.activity, s.intervals)
        val phase = s.interval?.let { "  ·  ${if (it.run) "Run" else "Walk"} ${Format.duration(it.remainingSec.toLong())}" } ?: ""
        val title = if (s.state == WorkoutState.PAUSED) "$name · Paused" else name + phase
        val text = "${Format.duration(s.activeSec)}  ·  ${Format.pace(s.avgPaceSecPerUnit)} /${u.label}  ·  ${Format.distance(s.distanceM, u)} ${u.label}"
        b.setContentTitle(title).setContentText(text)
        b.addAction(0, if (s.state == WorkoutState.PAUSED) "Resume" else "Pause", servicePending(ACTION_TOGGLE_PAUSE, 1))
        b.addAction(0, "Stop & save", servicePending(ACTION_STOP, 2))
        return b.build()
    }

    private fun servicePending(action: String, code: Int) = PendingIntent.getService(
        this, code, Intent(this, WorkoutService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    companion object {
        private const val TAG = "WorkoutService"
        const val CHANNEL_WORKOUT = "workout"
        const val CHANNEL_ALERTS = "alerts"
        const val NOTIF_ID = 1
        const val NOTIF_SAVED = 2
        const val ACTION_TOGGLE_PAUSE = "toggle_pause"
        const val ACTION_STOP = "stop"
        const val EXTRA_WORKOUT_ID = "workout_id"
        const val EXTRA_PROMPT_CORRECTION = "prompt_correction"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, WorkoutService::class.java))
            } catch (e: Exception) {
                // Background start not allowed (battery optimization on). The
                // workout still tracks while the listener service is bound,
                // but GPS may be throttled. Prompt the user.
                Log.e(TAG, "Could not start foreground service", e)
                notifyOpenApp(context)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WorkoutService::class.java))
        }

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_WORKOUT, "Active workout", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ALERTS, "Workout alerts", NotificationManager.IMPORTANCE_DEFAULT))
        }

        private fun notifyOpenApp(context: Context) {
            createChannels(context)
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_stat_workout)
                .setContentTitle("Open Skipping Pebbles to track GPS")
                .setContentText("Android blocked background start. Disable battery optimization in Settings to fix.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            runCatching { context.getSystemService(NotificationManager::class.java).notify(3, n) }
        }

        /**
         * After a workout is saved: a quiet notification with its stats that stays until
         * tapped, swiped away, or the next workout starts. Tapping opens the workout (and
         * clears the notification); for a treadmill workout, with the prompt to enter the
         * treadmill's distance.
         */
        fun notifyWorkoutSaved(context: Context, w: Workout) {
            createChannels(context)
            val intent = Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_WORKOUT_ID, w.id)
                .putExtra(EXTRA_PROMPT_CORRECTION, w.activity.indoor)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pi = PendingIntent.getActivity(context, 10, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val u = org.secondthought.skippingpebbles.data.Settings(context).units
            val stats = "${Format.distance(w.distanceM, u)} ${u.label}  ·  ${Format.duration(w.activeSec)}  ·  " +
                "${Format.pace(w.avgPaceSecPerUnit(u))} /${u.label}"
            val detail = if (w.activity.indoor) "$stats\nTap to enter the treadmill's distance." else
                stats + (if (w.steps > 0) "\n${w.steps} steps" else "")
            val n = NotificationCompat.Builder(context, CHANNEL_WORKOUT)
                .setSmallIcon(R.drawable.ic_stat_workout)
                .setContentTitle("${org.secondthought.skippingpebbles.data.activityTitle(w.activity, w.intervals)} saved")
                .setContentText(stats)
                .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
                .setCategory(NotificationCompat.CATEGORY_WORKOUT)
                .setWhen(w.endTime)
                .setShowWhen(true)
                .setSilent(true)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            runCatching { context.getSystemService(NotificationManager::class.java).notify(NOTIF_SAVED, n) }
        }

        fun cancelWorkoutSaved(context: Context) {
            context.getSystemService(NotificationManager::class.java).cancel(NOTIF_SAVED)
        }
    }
}
