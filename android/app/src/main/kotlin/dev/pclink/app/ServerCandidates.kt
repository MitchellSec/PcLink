package dev.pclink.app

import dev.pclink.core.model.DeviceDto

/**
 * Where the PC's own server may answer (0.9.9): the saved address first, then the PC's Tailscale address, then its LAN
 * addresses, all on the PC Link port. Only for a server running on a PC (`http://<IPv4>:18080`); a public server keeps
 * its one address. Pure, so it is unit-tested.
 */
fun serverCandidates(saved: String?, devices: List<DeviceDto>): List<String> {
    val port = ConnectionCode.SERVER_PORT
    val personal = saved == null || Regex("""^http://\d{1,3}(\.\d{1,3}){3}:$port/?$""").matches(saved)
    if (!personal) return listOfNotNull(saved)
    val ipv4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    val hosts = devices.flatMap { listOfNotNull(it.tailscale?.ip, it.tailscaleIp) + it.addresses }.filter { ipv4.matches(it) }
    return (listOfNotNull(saved?.trimEnd('/')) + hosts.map { "http://$it:$port" }).distinct()
}
