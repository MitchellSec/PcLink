package dev.pclink.app

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 0.11.1: the VPN switch on the PC list stays hidden once hidden, until Perfil turns it back on. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class VpnSwitchStoreTest {
    @Test
    fun hiddenStaysHiddenUntilTurnedBackOn() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertTrue(VpnSwitchStore(context).shown.value)          // shown by default
        VpnSwitchStore(context).set(false)
        assertFalse(VpnSwitchStore(context).shown.value)         // remembered: the app opened again
        VpnSwitchStore(context).set(true)
        assertTrue(VpnSwitchStore(context).shown.value)
    }
}
