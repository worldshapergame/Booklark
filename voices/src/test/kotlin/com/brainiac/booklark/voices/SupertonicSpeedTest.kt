package com.brainiac.booklark.voices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which steps are taken, from how fast the device turned out to be. */
class SupertonicSpeedTest {
    @Test fun fastDevicesTakeEveryStep() {
        val s = SupertonicSpeed(withEight = 3.0, withFour = 5.5)
        assertTrue(s.usable)
        assertEquals(8, s.steps(1f))
        assertEquals(8, s.steps(2f))
        // reading at 3x needs speech made 3.75 times faster than it lasts: fewer steps then
        assertEquals(4, s.steps(3f))
    }

    @Test fun slowerDevicesTakeFewer() {
        val s = SupertonicSpeed(withEight = 1.1, withFour = 2.0)
        assertTrue(s.usable)
        assertEquals(4, s.steps(1f))
        // slower than normal is no harder than normal
        assertEquals(4, s.steps(0.5f))
    }

    @Test fun tooSlowIsSaid() {
        assertFalse(SupertonicSpeed(withEight = 0.5, withFour = 1.0).usable)
    }
}
