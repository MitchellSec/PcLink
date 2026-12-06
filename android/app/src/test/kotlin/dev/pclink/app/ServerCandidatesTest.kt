package dev.pclink.app

import dev.pclink.core.model.DeviceDto
import dev.pclink.core.model.TailscaleInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerCandidatesTest {
    private fun pc(addresses: List<String> = emptyList(), tailscale: String? = null) =
        DeviceDto(id = "1", name = "PC", addresses = addresses, tailscale = tailscale?.let { TailscaleInfo("RUNNING", it) })

    @Test fun savedFirstThenTailscaleThenLan() = assertEquals(
        listOf("http://192.168.0.10:18080", "http://100.75.29.34:18080", "http://10.0.0.5:18080"),
        serverCandidates("http://192.168.0.10:18080/", listOf(pc(listOf("192.168.0.10", "10.0.0.5"), "100.75.29.34"))),
    )

    @Test fun nonAddressesAreIgnored() = assertEquals(
        listOf("http://192.168.0.10:18080"),
        serverCandidates("http://192.168.0.10:18080", listOf(pc(listOf("fe80::1", "pc.local", "1.2.3.4; rm")))),
    )

    @Test fun aCustomServerIsNeverSwapped() = assertEquals(
        listOf("https://pclink.example.com"),
        serverCandidates("https://pclink.example.com", listOf(pc(listOf("192.168.0.10"), "100.1.2.3"))),
    )

    @Test fun nothingSavedStillListsThePc() = assertEquals(
        listOf("http://100.1.2.3:18080"),
        serverCandidates(null, listOf(pc(tailscale = "100.1.2.3"))),
    )
}
