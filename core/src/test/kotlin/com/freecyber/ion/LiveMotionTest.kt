package com.freecyber.ion

import org.junit.Assert.*
import org.junit.Test

class LiveMotionTest {
    @Test fun startNeedsSustainedSpeedAndStopNeedsSustainedRest() {
        val motion = LiveMotion()
        assertFalse(motion.update(5.0, 0))
        assertFalse(motion.update(5.0, 1_000))
        assertTrue(motion.update(-5.0, 1_500))
        assertTrue(motion.update(1.0, 2_000))
        assertTrue(motion.update(2.0, 5_000)) // Above the stop threshold: the pending stop is cancelled.
        assertTrue(motion.update(0.0, 6_000))
        assertTrue(motion.update(0.0, 13_999))
        assertFalse(motion.update(0.0, 14_000))
    }

    @Test fun jitterBetweenThresholdsNeverStartsARide() {
        val motion = LiveMotion()
        var t = 0L
        repeat(100) { assertFalse(motion.update(if (it % 2 == 0) 2.9 else 3.2, t)); t += 1_000 }
    }

    @Test fun invalidSamplesKeepStateAndResetStops() {
        val motion = LiveMotion()
        motion.update(10.0, 0); motion.update(10.0, 2_000)
        assertTrue(motion.update(Double.NaN, 3_000))
        assertTrue(motion.update(null, 60_000))
        motion.reset()
        assertFalse(motion.moving)
    }
}
