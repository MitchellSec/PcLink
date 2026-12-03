# CLAUDE.md — PC Link

Remote access/monitoring of Windows PCs from Android. Monorepo. **Read before working:**
[ARCHITECTURE.md](ARCHITECTURE.md), [shared/protocol/PROTOCOL.md](shared/protocol/PROTOCOL.md),
[SECURITY.md](SECURITY.md), [DESIGN.md](DESIGN.md), [ROADMAP.md](ROADMAP.md), [PROGRESS.md](PROGRESS.md).
Resume work from PROGRESS.md → "Next actions".

## Layout
`backend/` Spring Boot · `windows/` .NET 10 (Agent service, SessionHost, Desktop WinUI 3, libs, tests) ·
`android/` Kotlin/Compose · `website/` React+Vite · `shared/` protocol + JSON schemas ·
`infrastructure/` Docker/coturn · `docs/` · `.claude/agents`, `.claude/skills` (project agents & skills).

## Commands
| Area | Build | Test |
|---|---|---|
| Backend | `cd backend; ./mvnw -q package -DskipTests` | `./mvnw test` (Testcontainers tests run only when Docker is available) |
| Windows | `dotnet build windows/PCLink.sln -c Release` | `dotnet test windows/PCLink.sln` |
| Android | `cd android; ./gradlew assembleDebug` | `./gradlew testDebugUnitTest` |
| Website | `cd website; npm ci; npm run build` | `npm test` |
| Installer | `scripts/build-installer.ps1` (needs Inno Setup 6) | — |

## Non-negotiable rules
* Protocol changes: edit PROTOCOL.md first, then all clients. Never break `v1` silently.
* Permissions are enforced in the backend **and** re-checked by the Windows agent. Never trust the phone.
* No arbitrary command/script execution, no UAC/Secure Desktop bypass, no hidden capture, no keylogging,
  no hidden persistence, no Defender/AV changes. The tray indicator must be visible during sessions.
* Never fabricate telemetry: unavailable → `null` → "Unavailable".
* No secrets in git (keystores, `.env`, `google-services.json`, signing certs). Use env vars / CI secrets.
* All UI strings go through localization (`strings.xml` / `.resw` / website i18n), pt-BR + en.
* Don't declare a feature done without a test or a recorded manual verification in PROGRESS.md.
* Small, descriptive commits; update PROGRESS.md after each milestone.
