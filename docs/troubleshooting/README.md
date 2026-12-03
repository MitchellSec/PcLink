# Troubleshooting / Solução de problemas

| Symptom | Likely cause | Fix |
|---|---|---|
| PC shows **offline** | Agent service stopped or cannot reach the backend | `services.msc` → "PC Link Agent" running? Check `%ProgramData%\PCLink\logs`. Verify `backendUrl` in `%ProgramData%\PCLink\agent.json` and that HTTPS works from the PC. |
| Pairing code "invalid" | Expired (5 min), already used, or 5 wrong attempts | Generate a new code on the PC. |
| Fingerprints differ between phone and PC | Possible interception or wrong PC | **Do not confirm.** Cancel and retry on a trusted network. |
| "Session rejected: remote access paused" | PC owner paused access in the tray | Resume from the tray menu on the PC. |
| "Unattended access not allowed" | Permission not granted at pairing | Android → Devices → PC → Permissions. |
| Connects on Wi-Fi, not on mobile data | Symmetric NAT, no TURN | Configure TURN (see free deployment guide) or use Tailscale. |
| Indicator shows **Relay** | TURN in use (direct path failed) | Expected behind strict NATs; quality depends on the TURN server bandwidth. |
| Black screen during UAC prompt / lock screen | Secure Desktop is protected by Windows | By design PC Link cannot see or control it; finish at the PC. |
| Keys don't reach an elevated (admin) app | UIPI: a non-elevated process cannot inject into elevated windows | By design; run the target app non-elevated. |
| Temperatures show "Unavailable" | Sensor not exposed or driver blocked | Normal on many laptops/VMs; PC Link never invents values. |
| No sound | Audio disabled in session or no default output device | Toggle audio in the control toolbar; check Windows default playback device. |
| Wake-on-LAN unavailable | No relay PC online on the same LAN, or BIOS/NIC settings | See [wake-on-lan.md](../tutorials/wake-on-lan.md). |
| Windows SmartScreen warning on install | Installer not code-signed (no certificate) | "More info" → "Run anyway" after verifying the SHA-256 from the release page. |
| Android "App not installed" on update | Different signing key than the installed APK | Uninstall the old build (debug vs release keys differ). |
