package org.secondthought.skippingpebbles.pebble

import android.content.Context
import android.util.Log
import io.rebble.pebblekit2.client.DefaultPebbleSender
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.TransmissionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.secondthought.skippingpebbles.data.IntervalPlan
import org.secondthought.skippingpebbles.tracking.Snapshot

/**
 * Sends workout state to the watch. Sends are serialized and coalesced: if a
 * newer snapshot arrives while one is in flight, only the newest is sent next.
 */
class WatchLink(context: Context) {
    private val sender = DefaultPebbleSender(context.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<Map<UInt, PebbleDictionaryItem>>(Channel.CONFLATED)

    @Volatile var lastResultOk = false
        private set

    init {
        scope.launch {
            for (msg in queue) {
                val result = withTimeoutOrNull(10_000) {
                    runCatching { sender.sendDataToPebble(Protocol.WATCHAPP_UUID, msg) }
                        .onFailure { Log.w(TAG, "send failed", it) }.getOrNull()
                }
                lastResultOk = result?.values?.any { it is TransmissionResult.Success } == true
                if (!lastResultOk) Log.d(TAG, "send result: $result")
            }
        }
    }

    /** @param configured interval durations from Settings, sent when [s] has none. */
    fun send(s: Snapshot, configured: IntervalPlan) {
        val unitM = s.units.meters
        val plan = s.intervals ?: configured
        queue.trySend(
            mapOf(
                Protocol.KEY_STATE to PebbleDictionaryItem.UInt8(s.state.wire.toUByte()),
                Protocol.KEY_ACTIVITY to PebbleDictionaryItem.UInt8(s.activity.ordinal.toUByte()),
                Protocol.KEY_ELAPSED to PebbleDictionaryItem.UInt32(s.activeSec.toUInt()),
                Protocol.KEY_DIST to PebbleDictionaryItem.UInt32((s.distanceM / unitM * 100).toLong().toUInt()),
                Protocol.KEY_PACE to PebbleDictionaryItem.UInt32(s.paceSecPerUnit.toUInt()),
                Protocol.KEY_AVG_PACE to PebbleDictionaryItem.UInt32(s.avgPaceSecPerUnit.toUInt()),
                Protocol.KEY_LAP_TIME to PebbleDictionaryItem.UInt32(s.lapSec.toUInt()),
                Protocol.KEY_UNITS to PebbleDictionaryItem.UInt8(s.units.ordinal.toUByte()),
                Protocol.KEY_FLAGS to PebbleDictionaryItem.UInt8(s.flags.toUByte()),
                Protocol.KEY_PHONE_STEPS to PebbleDictionaryItem.UInt32(s.steps.toUInt()),
                Protocol.KEY_INTERVALS to PebbleDictionaryItem.UInt8(if (s.intervals != null) 1u else 0u),
                Protocol.KEY_INTERVAL_RUN to PebbleDictionaryItem.UInt16(plan.runSec.toUShort()),
                Protocol.KEY_INTERVAL_WALK to PebbleDictionaryItem.UInt16(plan.walkSec.toUShort()),
            )
        )
    }

    /** Tell the watch nothing is in progress (reply to HELLO when idle). */
    fun sendIdle(unitsOrdinal: Int, configured: IntervalPlan) {
        queue.trySend(
            mapOf(
                Protocol.KEY_STATE to PebbleDictionaryItem.UInt8(0u),
                Protocol.KEY_UNITS to PebbleDictionaryItem.UInt8(unitsOrdinal.toUByte()),
                Protocol.KEY_INTERVAL_RUN to PebbleDictionaryItem.UInt16(configured.runSec.toUShort()),
                Protocol.KEY_INTERVAL_WALK to PebbleDictionaryItem.UInt16(configured.walkSec.toUShort()),
            )
        )
    }

    fun launchWatchapp() {
        scope.launch { runCatching { sender.startAppOnTheWatch(Protocol.WATCHAPP_UUID) } }
    }

    fun close() {
        queue.close()
        sender.close()
    }

    companion object {
        private const val TAG = "WatchLink"
    }
}
