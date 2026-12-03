package dev.pclink.core.network

import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/** Exponential backoff 1 s → 30 s with ±[jitter] randomization (pclink-android skill). */
class BackoffPolicy(
    private val baseMillis: Long = 1_000,
    private val maxMillis: Long = 30_000,
    private val jitter: Double = 0.2,
    private val random: Random = Random.Default,
) {
    init {
        require(baseMillis > 0 && maxMillis >= baseMillis) { "invalid bounds" }
        require(jitter in 0.0..1.0) { "jitter must be within 0..1" }
    }

    fun delayFor(attempt: Int): Long {
        val exp = baseMillis * 2.0.pow(attempt.coerceIn(0, 30))
        val capped = min(exp, maxMillis.toDouble())
        val factor = if (jitter == 0.0) 1.0 else 1.0 + random.nextDouble(-jitter, jitter)
        return (capped * factor).toLong().coerceIn(baseMillis / 2, maxMillis)
    }
}
