# PC Link

Follow your own Windows PC from your Android phone: live CPU, GPU, RAM, temperatures and disks.
Remote desktop, files and power controls are on the [roadmap](ROADMAP.md).

Acompanhe o seu PC com Windows pelo celular Android: CPU, GPU, memória, temperaturas e discos ao vivo.
Área de trabalho remota, arquivos e energia estão no [roadmap](ROADMAP.md).

> **Developer preview, shared as source code.** There are no prebuilt downloads: you build the Windows installer and
> the Android app yourself, and your PC runs a **personal server** that only your account can use.
>
> **Preview para desenvolvedores, distribuído como código-fonte.** Não há downloads prontos: você compila o instalador
> do Windows e o app Android, e o seu PC roda um **servidor pessoal** que só a sua conta usa.

## Quick start / Começo rápido

You need Windows 10/11 x64, the .NET 10 SDK, JDK 21, Inno Setup 6 and, for the phone app, the Android SDK.

```powershell
git clone https://github.com/MitchellSec/PcLink.git
cd PcLink
./scripts/build-installer.ps1          # -> windows/Installer/Output/PCLink-Setup-<version>.exe
cd android; ./gradlew assembleDebug    # -> android/app/build/outputs/apk/debug/app-debug.apk
```

1. Run the installer on the PC. Tick **Start PC Link with Windows** to have it open (minimized) at every sign-in.
2. The PC Link window shows a **connection code** (`XXXXX-XXXXX-XXXXX`). Closing the window stops PC Link.
3. Install the app on the phone (the APK from the website's Download page, or your own build), type the code and
   compare the fingerprint. No address, no account: the first phone to connect becomes the owner.
4. Away from home: install [Tailscale](https://tailscale.com) on the PC and the phone and use the code marked Tailscale.

Full guide / Guia completo: [docs/installation/windows-preview.md](docs/installation/windows-preview.md) ·
Tailscale: [docs/tutorials/tailscale.md](docs/tutorials/tailscale.md) ·
Self-hosting on a server: [docs/installation/free-deployment.md](docs/installation/free-deployment.md)

## Repository / Repositório
| Folder | What |
|---|---|
| `backend/` | Spring Boot server (accounts, pairing, telemetry relay) |
| `windows/` | .NET 10 agent and installer |
| `android/` | Kotlin / Jetpack Compose app |
| `website/` | React + Vite site |
| `shared/protocol/` | Protocol and JSON schemas |
| `docs/` | Guides and tutorials |

Read [ARCHITECTURE.md](ARCHITECTURE.md), [SECURITY.md](SECURITY.md) and [shared/protocol/PROTOCOL.md](shared/protocol/PROTOCOL.md)
before contributing.

## Principles / Princípios
Your own devices only, with explicit pairing and a fingerprint check. Always visible: the PC Link window is on screen
while it runs. No hidden capture, no keylogging, no command execution. Telemetry is real or shown as Unavailable.

## License
[MIT](LICENSE)
