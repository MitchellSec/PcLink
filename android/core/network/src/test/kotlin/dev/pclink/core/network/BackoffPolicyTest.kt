package dev.pclink.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BackoffPolicyTest {
    @Test
    fun `grows exponentially from 1s and caps at 30s without jitter`() {
        val p = BackoffPolicy(jitter = 0.0)
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L), (0..6).map(p::delayFor))
        assertEquals(30_000L, p.delayFor(1_000))
    }

    @Test
    fun `jitter stays within bounds and never exceeds max`() {
        val p = BackoffPolicy(jitter = 0.2, random = Random(42))
        repeat(500) { i ->
            val attempt = i % 10
            val d = p.delayFor(attempt)
            val nominal = minOf(1_000L shl attempt, 30_000L)
            assertTrue("attempt=$attempt d=$d", d >= (nominal * 0.8).toLong() && d <= 30_000L)
            assertTrue(d <= (nominal * 1.2).toLong())
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects invalid jitter`() { BackoffPolicy(jitter = 1.5) }
}
