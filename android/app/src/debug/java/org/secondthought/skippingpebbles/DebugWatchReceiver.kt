package org.secondthought.skippingpebbles

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.pebble.Protocol
import org.secondthought.skippingpebbles.tracking.WorkoutController

/**
 * Debug builds only. Simulates a command from the watch, e.g.
 *   adb shell am broadcast -a org.secondthought.skippingpebbles.DEBUG_WATCH \
 *       -p org.secondthought.skippingpebbles --ei cmd 4
 * cmd values are Protocol.CMD_* (1 start, 2 pause, 3 resume, 4 stop+save,
 * 5 discard, 6 lap); --ei activity N picks the activity for start.
 * --el steps N simulates the watch reporting N steps for this workout.
 */
class DebugWatchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WorkoutController.init(context)
        if (intent.hasExtra("steps")) WorkoutController.onWatchSteps(intent.getLongExtra("steps", 0))
        when (intent.getIntExtra("cmd", 0)) {
            Protocol.CMD_START -> WorkoutController.start(ActivityType.fromIndex(intent.getIntExtra("activity", 0)), fromWatch = true)
            Protocol.CMD_PAUSE -> WorkoutController.pause()
            Protocol.CMD_RESUME -> WorkoutController.resume()
            Protocol.CMD_STOP_SAVE -> WorkoutController.stop(save = true)
            Protocol.CMD_STOP_DISCARD -> WorkoutController.stop(save = false)
            Protocol.CMD_LAP -> WorkoutController.lap()
        }
    }
}
