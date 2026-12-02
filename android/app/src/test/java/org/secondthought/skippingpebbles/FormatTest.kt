package org.secondthought.skippingpebbles

import org.junit.Assert.assertEquals
import org.junit.Test
import org.secondthought.skippingpebbles.data.Format
import org.secondthought.skippingpebbles.data.Units

class FormatTest {
    @Test fun spokenDistancePlurals() {
        val mi = Units.MILES.meters
        assertEquals("1 mile", Format.spokenDistance(mi, Units.MILES))
        assertEquals("2 miles", Format.spokenDistance(2 * mi, Units.MILES))
        assertEquals("1.50 miles", Format.spokenDistance(1.5 * mi, Units.MILES))
        assertEquals("0.25 miles", Format.spokenDistance(0.25 * mi, Units.MILES))
        assertEquals("1 kilometer", Format.spokenDistance(1000.0, Units.KM))
        assertEquals("3 kilometers", Format.spokenDistance(3000.0, Units.KM))
    }
}
