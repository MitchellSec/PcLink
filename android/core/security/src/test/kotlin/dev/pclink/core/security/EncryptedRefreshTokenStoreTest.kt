package dev.pclink.core.security

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** XOR "cipher" standing in for the Keystore, which Robolectric does not provide. */
private class FakeCipher : TokenCipher {
    var failDecrypt = false
    override fun encrypt(plain: ByteArray) = plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    override fun decrypt(blob: ByteArray): ByteArray {
        if (failDecrypt) error("key invalidated")
        return encrypt(blob)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class EncryptedRefreshTokenStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `round trips and never stores plaintext`() = runTest(UnconfinedTestDispatcher()) {
        val file = tmp.newFile("t.preferences_pb").also { it.delete() }
        val ds = PreferenceDataStoreFactory.create(scope = TestScope(UnconfinedTestDispatcher(testScheduler))) { file }
        val cipher = FakeCipher()
        val store = EncryptedRefreshTokenStore(ds, cipher)
        store.write(StoredSession("secret-refresh-token", "s1", "u1"))
        assertEquals(StoredSession("secret-refresh-token", "s1", "u1"), store.read())
        assertFalse(file.readBytes().toString(Charsets.UTF_8).contains("secret-refresh-token"))

        cipher.failDecrypt = true
        assertNull(store.read())
        cipher.failDecrypt = false
        assertNull(store.read()) // cleared after failure
    }
}
