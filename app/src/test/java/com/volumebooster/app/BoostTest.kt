package com.volumebooster.app

import org.junit.Assert.assertEquals
import org.junit.Test

class BoostTest {
    @Test fun percentMapsToGain() {
        assertEquals(0, percentToMillibels(100))
        assertEquals(602, percentToMillibels(200))
        assertEquals(954, percentToMillibels(300))
        assertEquals(2000, percentToMillibels(1000))
    }

    @Test fun gainIsClamped() {
        assertEquals(0, percentToMillibels(0))
        assertEquals(2000, percentToMillibels(5000))
    }
}
