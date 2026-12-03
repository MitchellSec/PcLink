package dev.pclink.core.model

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelSerializationTest {

    @Test
    fun `decodes protocol telemetry sample keeping nulls as null`() {
        val json = """
        {"deviceId":"d1","ts":"2026-12-03T12:00:00Z",
         "cpu":{"name":"Intel Core i5-1135G7","vendor":"GenuineIntel","cores":4,"threads":8,"clockMhz":2400,"usagePercent":12.5,"perCore":[10.1,14.2],"temperatureC":null},
         "gpus":[{"name":"Intel Iris Xe","vendor":"Intel","kind":"INTEGRATED","usagePercent":3.0,"dedicatedMemoryBytes":134217728,"sharedMemoryBytes":8589934592,"dedicatedUsedBytes":null,"temperatureC":null,"clockMhz":null}],
         "memory":{"totalBytes":17179869184,"usedBytes":9000000000,"availableBytes":8179869184,"usagePercent":52.4,"speedMhz":3200,"modules":[{"capacityBytes":8589934592,"speedMhz":3200,"manufacturer":"Samsung"}]},
         "disks":[{"name":"C:","label":"Windows","mediaType":"SSD","totalBytes":512000000000,"freeBytes":200000000000,"readBytesPerSec":1024,"writeBytesPerSec":2048,"temperatureC":null,"health":"OK"}],
         "network":[{"name":"Wi-Fi","ipv4":["192.168.0.10"],"up":true,"linkSpeedMbps":866,"rxBytesPerSec":1200,"txBytesPerSec":300}],
         "system":{"hostname":"DESKTOP-1","osVersion":"Windows 11 Pro 24H2 (26100)","uptimeSeconds":3600,"manufacturer":"Dell","model":"Inspiron","motherboard":"x","bios":"y","battery":null}}
        """.trimIndent()
        val s = PcLinkJson.decodeFromString(TelemetrySample.serializer(), json)
        assertEquals(12.5, s.cpu!!.usagePercent!!, 0.0001)
        assertNull(s.cpu!!.temperatureC)
        assertNull(s.gpus.first().temperatureC)
        assertNull(s.system!!.battery)
        assertEquals(200_000_000_000L, s.disks.first().freeBytes)
    }

    @Test
    fun `unknown error code maps to UNKNOWN`() {
        assertEquals(ErrorCode.TOKEN_REUSED, ErrorCode.from("TOKEN_REUSED"))
        assertEquals(ErrorCode.UNKNOWN, ErrorCode.from("SOMETHING_NEW"))
    }

    @Test
    fun `control message encodes protocol fields`() {
        val obj = ControlMessage.MouseMove(1.5f, 0.25f).toJson()
        assertEquals("mouse.move", obj["t"]!!.jsonPrimitive.content)
        assertEquals("1.0", obj["x"]!!.jsonPrimitive.content)
        val btn = ControlMessage.MouseButtonEvent(MouseButton.RIGHT, true).toJson()
        assertEquals("right", btn["button"]!!.jsonPrimitive.content)
        assertTrue(ControlMessage.KeyText("olá").encode().contains("\"text\":\"olá\""))
    }

    @Test
    fun `parses pairing qr uri`() {
        val p = PairingUri.parse("pclink://pair?code=abcd-efgh&fp=AB12-CD34")
        assertEquals("ABCDEFGH", p!!.code)
        assertEquals("AB12-CD34", p.fingerprint)
        assertNull(PairingUri.parse("https://evil.example/pair?code=ABCDEFGH"))
        assertNull(PairingUri.parse("pclink://pair?code=ABC0EFGH")) // 0 not in alphabet
        assertNull(PairingUri.normalizeCode("short"))
    }
}
