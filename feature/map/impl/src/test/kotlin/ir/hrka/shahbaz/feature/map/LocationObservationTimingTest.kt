package ir.hrka.shahbaz.feature.map

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationObservationTimingTest {
    @Test
    fun `callbacks cannot revive cached duplicate regressing or future locations`() {
        val now = 5_000_000_000L
        assertTrue(isUsableLocationObservation(now - 100_000_000L, now, now - 200_000_000L))
        assertFalse(isUsableLocationObservation(now - 2_000_000_000L, now, null))
        assertFalse(isUsableLocationObservation(now, now, now))
        assertFalse(isUsableLocationObservation(now - 1L, now, now))
        assertFalse(isUsableLocationObservation(now + 1L, now, null))
        assertFalse(isUsableLocationObservation(0L, now, null))
    }
}
