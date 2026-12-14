package com.freecyber.ion

import kotlin.math.abs

/**
 * Debounced moving/stopped state for the live chip. A balancing wheel jitters around 0-2 km/h while the rider
 * stands on it, so a single threshold would flip the chip (and on some system UIs re-open the capsule) every
 * second. Movement needs [startKmh] held for [startMs]; a stop needs speed under [stopKmh] for [stopMs].
 */
class LiveMotion(
    private val startKmh: Double = START_KMH,
    private val startMs: Long = START_MS,
    private val stopKmh: Double = STOP_KMH,
    private val stopMs: Long = STOP_MS,
) {
    companion object {
        const val START_KMH = 3.0
        const val START_MS = 1_500L
        const val STOP_KMH = 1.5
        const val STOP_MS = 8_000L
    }

    var moving = false
        private set
    private var pendingSince: Long? = null

    /** Feeds one speed sample taken at [now] (monotonic ms). Invalid samples neither confirm nor cancel a change. */
    fun update(speed: Double?, now: Long): Boolean {
        val kmh = speed?.takeIf { it.isFinite() }?.let(::abs) ?: return moving
        val crossing = if (moving) kmh < stopKmh else kmh >= startKmh
        if (!crossing) {
            pendingSince = null
            return moving
        }
        val since = pendingSince ?: now.also { pendingSince = it }
        if (now - since >= if (moving) stopMs else startMs) {
            moving = !moving
            pendingSince = null
        }
        return moving
    }

    fun reset() {
        moving = false
        pendingSince = null
    }
}
