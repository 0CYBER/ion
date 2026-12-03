package com.freecyber.ion

import org.junit.Assert.*
import org.junit.Test

class PowerOffEvidenceTest {
    @Test fun stationaryCollapseRemainsEvidenceThroughTheLostLinkWindow() {
        val tail = PowerOffTail()
        tail.sample(92.0, 0.0, 0L)
        tail.sample(60.0, -0.9, 500L)
        tail.sample(25.0, 0.0, 1_000L)
        assertTrue(tail.isRecent(6_900L))
        assertFalse(tail.isRecent(7_001L))
    }

    @Test fun ridingOrRecoveredVoltageInvalidatesTheTail() {
        val tail = PowerOffTail()
        tail.sample(90.0, 0.0, 0L)
        tail.sample(60.0, 1.0, 400L)
        assertFalse(tail.isRecent(500L))
        tail.sample(90.0, 0.0, 600L)
        tail.sample(60.0, 0.0, 1_000L)
        tail.sample(90.0, 0.0, 1_500L)
        assertFalse(tail.isRecent(2_000L))
    }

    @Test fun aNewLinkAndAnOldBaselineDoNotProduceEvidence() {
        val tail = PowerOffTail()
        tail.sample(90.0, 0.0, 0L)
        tail.sample(50.0, 0.0, 6_001L)
        assertFalse(tail.isRecent(6_001L))
        tail.sample(0.0, 0.0, 6_100L)
        assertTrue(tail.isRecent(6_100L))
        tail.reset()
        tail.sample(0.0, 0.0, 6_200L)
        assertFalse(tail.isRecent(6_200L))
    }
}
