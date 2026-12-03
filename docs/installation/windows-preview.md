# Windows developer preview / Preview para desenvolvedores do Windows

> **Preview.** This build contains only the Windows agent. It pairs with a PC Link backend and sends real
> hardware telemetry (CPU, GPU, RAM, disks, network). There is no desktop app, tray icon or remote desktop yet,
> and the Android app is not released, so pairing is confirmed through the backend API.
>
> **Preview.** Esta versão traz apenas o agente do Windows. Ele pareia com um backend do PC Link e envia
> telemetria real do hardware. Ainda não há app de desktop, ícone na bandeja nem área de trabalho remota, e o
> app Android não foi lançado, então o pareamento é confirmado pela API do backend.

## 1. Run a backend / Rode um backend
There is no public PC Link backend. Run your own: see **Self-hosting the backend** in these docs, or, for a
quick test on the same PC, build and start it in development mode (needs Java 21):

```powershell
cd backend
./mvnw -q package -DskipTests
java -jar target/pclink-backend-*.jar --spring.profiles.active=dev
```

The `dev` profile uses an embedded database, listens on `http://localhost:8080` and does not require e-mail
verification. Never expose it to the internet.

Não existe backend público. Hospede o seu (veja **Hospedar o backend**) ou, para um teste no mesmo PC, use o
perfil `dev` acima (Java 21). Ele usa banco embutido, escuta em `http://localhost:8080` e não pede verificação
de e-mail. Nunca o exponha na internet.

## 2. Download and verify / Baixe e confira
Download `PCLink-Windows-<version>.zip` from the Downloads page and compare its hash with the one shown there:

```powershell
Get-FileHash .\PCLink-Windows-*.zip -Algorithm SHA256
```

The build is not code-signed yet, so Windows may warn about it. Only continue if the hash matches.
A versão ainda não é assinada digitalmente; continue só se o hash conferir.

## 3. Install the agent / Instale o agente
Unzip, open **PowerShell as administrator** in the extracted folder and run:

```powershell
Set-ExecutionPolicy -Scope Process Bypass
.\install-service.ps1 -BackendUrl https://your-backend.example.com
```

`-BackendUrl` must be HTTPS, except `http://localhost:...` for a backend on the same PC. The script copies the
agent to `%ProgramFiles%\PCLink\Agent`, writes `%ProgramData%\PCLink\agent.json` and starts the
**PC Link Agent** service. To try it without installing anything, see `README.txt` inside the zip.

Remove it at any time / Remova quando quiser:

```powershell
.\uninstall-service.ps1            # keeps configuration and device key
.\uninstall-service.ps1 -RemoveData
```

## 4. Pair / Pareie
The agent writes a pairing code (8 characters) and the PC fingerprint to `%ProgramData%\PCLink\logs`.
The code is valid for 5 minutes; a new one is issued when it expires. With an account on your backend:

```powershell
$api = 'http://localhost:8080/api/v1'
Invoke-RestMethod "$api/auth/register" -Method Post -ContentType application/json `
  -Body '{"email":"you@example.com","password":"a long passphrase","displayName":"You","locale":"en"}'
$tok = Invoke-RestMethod "$api/auth/login" -Method Post -ContentType application/json `
  -Body '{"email":"you@example.com","password":"a long passphrase","deviceName":"PowerShell","platform":"ANDROID"}'
$h = @{ Authorization = "Bearer $($tok.accessToken)" }
# Check that hostname and fingerprint match what the PC shows before confirming:
Invoke-RestMethod "$api/pairing/preview" -Method Post -Headers $h -ContentType application/json -Body '{"code":"ABCD2345"}'
Invoke-RestMethod "$api/pairing/confirm" -Method Post -Headers $h -ContentType application/json `
  -Body '{"code":"ABCD2345","name":"Desk PC","permissions":["MONITOR"],"unattendedAccess":false}'
Invoke-RestMethod "$api/devices" -Headers $h   # online: true
```

Compare the fingerprint before confirming: if it differs from the one in the PC log, do not confirm.
Confira o fingerprint antes de confirmar: se for diferente do registrado no PC, não confirme.

Removing the PC from the account (`DELETE /devices/{id}`) makes the agent delete its key and start pairing again.
