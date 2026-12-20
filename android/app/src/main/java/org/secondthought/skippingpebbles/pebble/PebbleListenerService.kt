package org.secondthought.skippingpebbles.pebble

import android.util.Log
import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.secondthought.skippingpebbles.data.ActivityType
import org.secondthought.skippingpebbles.tracking.WorkoutController
import java.util.UUID

/** Bound by the Pebble app while our watchapp is open; receives AppMessages. */
class PebbleListenerService : BasePebbleListenerService() {

    override fun onCreate() {
        super.onCreate()
        WorkoutController.init(this)
    }

    override suspend fun onMessageReceived(
        watchappUUID: UUID,
        data: Map<UInt, PebbleDictionaryItem>,
        watch: WatchIdentifier,
    ): ReceiveResult {
        if (watchappUUID != Protocol.WATCHAPP_UUID) return ReceiveResult.Nack
        val cmd = data[Protocol.KEY_CMD]?.asLong()?.toInt()
        val activity = data[Protocol.KEY_ACTIVITY]?.asLong()?.toInt()
        val steps = data[Protocol.KEY_STEPS]?.asLong()
        Log.d(TAG, "from watch: cmd=$cmd activity=$activity steps=$steps")
        withContext(Dispatchers.Main) {
            // Steps first so a STOP includes the final count.
            if (steps != null) WorkoutController.onWatchSteps(steps)
            when (cmd) {
                Protocol.CMD_START -> WorkoutController.start(
                    ActivityType.fromIndex(activity ?: 0), fromWatch = true,
                    intervals = data[Protocol.KEY_INTERVALS]?.asLong() == 1L,
                )
                Protocol.CMD_PAUSE -> WorkoutController.pause()
                Protocol.CMD_RESUME -> WorkoutController.resume()
                Protocol.CMD_STOP_SAVE -> WorkoutController.stop(save = true)
                Protocol.CMD_STOP_DISCARD -> WorkoutController.stop(save = false)
                Protocol.CMD_LAP -> WorkoutController.lap()
                Protocol.CMD_HELLO -> WorkoutController.onWatchHello()
                Protocol.CMD_UNITS -> data[Protocol.KEY_UNITS]?.asLong()?.toInt()?.let {
                    WorkoutController.setUnits(org.secondthought.skippingpebbles.data.Units.entries.getOrElse(it) { org.secondthought.skippingpebbles.data.Units.MILES })
                }
            }
        }
        return ReceiveResult.Ack
    }

    override fun onAppOpened(watchappUUID: UUID, watch: WatchIdentifier) {
        Log.d(TAG, "watchapp opened")
    }

    override fun onAppClosed(watchappUUID: UUID, watch: WatchIdentifier) {
        Log.d(TAG, "watchapp closed")
    }

    companion object {
        private const val TAG = "PebbleListener"
    }
}

private fun PebbleDictionaryItem.asLong(): Long? = when (val v = value) {
    is UByte -> v.toLong()
    is UShort -> v.toLong()
    is UInt -> v.toLong()
    is Byte -> v.toLong()
    is Short -> v.toLong()
    is Int -> v.toLong()
    is Long -> v
    else -> null
}
