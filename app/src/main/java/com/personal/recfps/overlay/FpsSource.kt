package com.personal.recfps.overlay

import kotlin.random.Random

interface FpsSource {
    fun readFps(): Int
    fun close() {}
}

class SimulatedFpsSource(
    private var minFps: Int = 60,
    private var maxFps: Int = 90
) : FpsSource {

    private var currentFps: Double = ((minFps + maxFps) / 2.0)
    private var targetFps: Double = currentFps
    private var ticksSinceTarget = 0

    fun updateRange(newMin: Int, newMax: Int) {
        val low = minOf(newMin, newMax).coerceIn(15, 240)
        val high = maxOf(newMin, newMax).coerceIn(low, 240)
        minFps = low
        maxFps = high
        currentFps = currentFps.coerceIn(minFps.toDouble(), maxFps.toDouble())
        targetFps = pickNewTarget()
        ticksSinceTarget = 0
    }

    private fun pickNewTarget(): Double {
        return Random.nextDouble(minFps.toDouble(), maxFps.toDouble() + 0.99)
    }

    override fun readFps(): Int {
        if (minFps == maxFps) return minFps

        ticksSinceTarget++
        if (ticksSinceTarget >= 6) {
            targetFps = pickNewTarget()
            ticksSinceTarget = 0
        }

        // Smooth interpolation toward target FPS
        currentFps += (targetFps - currentFps) * 0.35
        return currentFps.toInt().coerceIn(minFps, maxFps)
    }
}
