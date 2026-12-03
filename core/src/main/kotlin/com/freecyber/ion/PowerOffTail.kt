package com.freecyber.ion

import kotlin.math.abs

/** Session-local evidence only: a fresh voltage collapse at rest is not a power-off until the link drops. */
class PowerOffTail {
    private var referenceVoltage = 0.0
    private var referenceAt: Long? = null
    private var collapseAt: Long? = null

    fun sample(voltage: Double, speed: Double, at: Long) {
        if (!voltage.isFinite() || voltage < 0 || !speed.isFinite()) {
            reset()
            return
        }
        val reference = referenceAt
        if (reference != null && at - reference in 0..MAX_TAIL_MS && abs(speed) < TripRecorder.MOVING_KMH &&
            voltage < referenceVoltage * TripRecorder.COLLAPSE_RATIO) {
            collapseAt = at
        } else {
            referenceVoltage = voltage
            referenceAt = at.takeIf { voltage > 0 }
            collapseAt = null
        }
    }

    fun isRecent(at: Long): Boolean = collapseAt?.let { at - it in 0..MAX_TAIL_MS } == true

    fun reset() {
        referenceAt = null
        collapseAt = null
    }

    private companion object {
        // Allow the three missed telemetry polls (including spacing) before the controller reports link loss.
        const val MAX_TAIL_MS = 6_000L
    }
}
