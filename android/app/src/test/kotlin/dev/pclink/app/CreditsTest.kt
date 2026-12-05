package dev.pclink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CreditsTest {
    @Test
    fun fiveQuickTapsOpenTheCredits() {
        val s = TapStreak()
        repeat(4) { assertFalse(s.tap(1_000L + it * 300)) }
        assertTrue(s.tap(2_200))
        // The count starts over after opening.
        assertFalse(s.tap(2_400))
    }

    @Test
    fun aSlowTapStartsTheCountAgain() {
        val s = TapStreak()
        repeat(4) { s.tap(1_000L + it * 300) }
        assertFalse(s.tap(10_000))
        repeat(3) { assertFalse(s.tap(10_300L + it * 300)) }
        assertTrue(s.tap(11_200))
    }

    @Test
    fun authorName() = assertEquals("Mayck Mitchell C. Da Silva", APP_AUTHOR)
}
