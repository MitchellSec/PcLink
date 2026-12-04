package dev.pclink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Same vectors as windows/PCLink.Tests/Agent/ConnectionCodeTests.cs. */
class ConnectionCodeTest {
    @Test
    fun decodesKnownVectors() {
        mapOf(
            "DW67B-Z5ABC-D2345" to "192.168.1.20",
            "AF5XX-M2ABC-D2345" to "10.0.2.2",
            "B645R-E3ABC-D2345" to "100.101.102.103",
            "E5AW8-3DABC-D2345" to "255.255.255.255",
            "AAAAA-AAABC-D2345" to "0.0.0.0",
        ).forEach { (typed, host) ->
            val c = ConnectionCode.parse(typed)!!
            assertEquals(host, c.host)
            assertEquals("ABCD2345", c.code)
        }
        assertEquals("http://192.168.1.20:18080", ConnectionCode.parse("DW67B-Z5ABC-D2345")!!.serverUrl)
    }

    @Test
    fun ignoresCaseSpacesAndDashes() {
        listOf("dw67b z5abc d2345", "DW67BZ5ABCD2345", " dw67b-z5abc-d2345 ").forEach {
            assertEquals("192.168.1.20", ConnectionCode.parse(it)!!.host)
        }
    }

    @Test
    fun rejectsMalformedCodes() {
        listOf(null, "", "DW67B-Z5ABC-D234", "DW67B-Z5ABC-D23456", "DW67B-Z5ABC-D2341", "99999-99ABC-D2345").forEach {
            assertNull(it, ConnectionCode.parse(it))
        }
    }

    @Test
    fun formatsWhileTyping() {
        assertEquals("DW67B-Z5A", ConnectionCode.format("dw67bz5a"))
        assertEquals("DW67B-Z5ABC-D2345", ConnectionCode.format("dw67b-z5abc-d2345-extra"))
    }
}
