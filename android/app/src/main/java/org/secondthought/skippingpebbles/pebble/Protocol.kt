package org.secondthought.skippingpebbles.pebble

import java.util.UUID

/** Must match watchapp/package.json (uuid + messageKeys order, base 10000). */
object Protocol {
    val WATCHAPP_UUID: UUID = UUID.fromString("12e75440-dd4d-47c3-bbbb-22e608dfa829")

    const val KEY_CMD = 10000u
    const val KEY_ACTIVITY = 10001u
    const val KEY_STEPS = 10002u
    const val KEY_STATE = 10003u
    const val KEY_ELAPSED = 10004u
    const val KEY_DIST = 10005u
    const val KEY_PACE = 10006u
    const val KEY_AVG_PACE = 10007u
    const val KEY_LAP_TIME = 10008u
    const val KEY_UNITS = 10009u
    const val KEY_FLAGS = 10010u
    const val KEY_PHONE_STEPS = 10011u
    /** W→P with START: 1 = run/walk intervals. P→W: 1 if the current workout has intervals. */
    const val KEY_INTERVALS = 10012u
    /** P→W: run/walk seconds — the current workout's, or Settings' when there is none (the watch caches them). */
    const val KEY_INTERVAL_RUN = 10013u
    const val KEY_INTERVAL_WALK = 10014u

    const val CMD_START = 1
    const val CMD_PAUSE = 2
    const val CMD_RESUME = 3
    const val CMD_STOP_SAVE = 4
    const val CMD_STOP_DISCARD = 5
    const val CMD_LAP = 6
    const val CMD_HELLO = 7
    /** Switch units; KEY_UNITS carries the new value (0 mi, 1 km). */
    const val CMD_UNITS = 8
}
