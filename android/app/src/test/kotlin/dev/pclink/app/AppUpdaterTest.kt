package dev.pclink.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {
    private val manifestUrl = "https://pclink-gamma.vercel.app/dl/android-update.json"
    private val sha = "a".repeat(64)
    private fun m(code: Int, url: String = "https://pclink-gamma.vercel.app/dl/PCLink-Android.apk", sum: String = sha) =
        UpdateManifest(code, "0.$code.0", url, sum)

    @Test fun newerVersionOnTheSameHostIsOffered() = assertTrue(AppUpdater.isNewer(m(3), 2, manifestUrl))
    @Test fun sameOrOlderVersionIsNot() { assertFalse(AppUpdater.isNewer(m(2), 2, manifestUrl)); assertFalse(AppUpdater.isNewer(m(1), 2, manifestUrl)) }
    @Test fun apkOnAnotherHostIsRejected() = assertFalse(AppUpdater.isNewer(m(3, "https://evil.example/x.apk"), 2, manifestUrl))
    @Test fun plainHttpApkIsRejected() = assertFalse(AppUpdater.isNewer(m(3, "http://pclink-gamma.vercel.app/dl/x.apk"), 2, manifestUrl))
    @Test fun malformedChecksumIsRejected() = assertFalse(AppUpdater.isNewer(m(3, sum = "123"), 2, manifestUrl))
}
