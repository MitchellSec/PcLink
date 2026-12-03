# Wake-on-LAN

A powered-off PC cannot receive anything from the internet. PC Link wakes a PC by asking **another paired
PC that is online on the same LAN** (the *relay*) to broadcast the magic packet. Without such a relay,
remote Wake-on-LAN is reported as unavailable.

## Requirements checklist
1. **Motherboard/BIOS-UEFI**: enable "Wake on LAN", "Power On By PCI-E/PCI" or similar; disable "ErP/EuP Ready"
   (it cuts standby power to the NIC).
2. **Wired Ethernet** strongly recommended. Wi-Fi wake (WoWLAN) is rarely supported from shutdown.
3. **Windows NIC settings** (Device Manager → network adapter → Properties):
   * Power Management: "Allow this device to wake the computer" + "Only allow a magic packet".
   * Advanced: "Wake on Magic Packet" = Enabled; "Energy Efficient Ethernet" may need to be disabled.
4. **Fast Startup**: some boards only wake from S5 when Windows Fast Startup is off
   (Control Panel → Power Options → Choose what the power buttons do).
5. **MAC address**: PC Link records the PC's MAC addresses at telemetry time (`DeviceDto.macAddresses`).
6. **Relay**: a second paired PC (or always-on machine running the agent) on the same broadcast domain.

## Diagnosis in the app
Android → device → Power → Wake-on-LAN shows: MAC known? relay available and online? last state of the
target (sleep vs shutdown). The PC agent cannot read BIOS WoL settings; that item is shown as "check manually".
