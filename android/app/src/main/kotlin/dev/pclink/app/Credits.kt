package dev.pclink.app

/** The person who created PC Link, shown in the hidden "Créditos" dialog. A name, so it is not translated. */
const val APP_AUTHOR = "Mayck Mitchell C. Da Silva"

/**
 * Counts taps in a row on the version label: [required] taps, each within [maxGapMillis] of the previous one, open
 * the credits. A slower tap starts the count again. Pure, so it is unit-tested.
 */
class TapStreak(private val required: Int = 5, private val maxGapMillis: Long = 1_500) {
    private var count = 0
    private var last = Long.MIN_VALUE

    /** Registers a tap at [now] (ms); true when this tap completes the streak (the count then starts over). */
    fun tap(now: Long): Boolean {
        count = if (last != Long.MIN_VALUE && now - last <= maxGapMillis) count + 1 else 1
        last = now
        if (count >= required) {
            count = 0
            last = Long.MIN_VALUE
            return true
        }
        return false
    }
}
