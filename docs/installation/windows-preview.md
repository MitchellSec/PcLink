# Windows developer preview / Preview para desenvolvedores do Windows

> **Preview.** The installer brings the Windows agent and its own local server. The agent pairs with that server
> and sends real hardware telemetry (CPU, GPU, RAM, disks, network) to the PC Link Android app. There is no
> desktop app, tray icon or remote desktop yet.
>
> **Preview.** O instalador traz o agente do Windows e o próprio servidor local. O agente pareia com esse servidor
> e envia telemetria real do hardware para o app Android do PC Link. Ainda não há app de desktop, ícone na bandeja
> nem área de trabalho remota.

## 1. Download and verify / Baixe e confira
Download `PCLink-Setup-<version>.exe` from the Downloads page and compare its hash with the one shown there:

```powershell
Get-FileHash .\PCLink-Setup-*.exe -Algorithm SHA256
```

The installer is not code-signed yet, so Windows SmartScreen may warn about it. Only continue if the hash matches.
O instalador ainda não é assinado digitalmente; o SmartScreen pode avisar. Continue só se o hash conferir.

## 2. Install / Instale
Run the installer. It installs for the current user only (no administrator rights, no Windows service) into
`%LOCALAPPDATA%\Programs\PC Link`, with Java and .NET included. Open **PC Link** from the Start menu.

The PC Link window starts the local server (`http://localhost:18080`, `dev` profile, embedded database, a random
secret per install) and the agent. **The window is the indicator that PC Link is running: close it to stop.**
Data and logs live in `%LOCALAPPDATA%\PCLink`. Uninstall from Windows Settings → Apps.

Rode o instalador. Ele instala só para o usuário atual (sem administrador, sem serviço do Windows), com Java e
.NET incluídos. Abra **PC Link** no menu Iniciar. A janela inicia o servidor local e o agente; **ela indica que o
PC Link está rodando: feche-a para parar.** Dados e logs ficam em `%LOCALAPPDATA%\PCLink`. Desinstale em
Configurações → Aplicativos.

The local server listens on your network so a phone on the same Wi-Fi can reach it, over plain HTTP. Use it only
on a network you trust. / O servidor local escuta na rede, sem HTTPS: use só em uma rede de confiança.

## 3. Pair with the Android app / Pareie com o app Android
1. On the phone (same Wi-Fi as the PC), download `PCLink-Android-<version>.apk` from the Downloads page, open it and
   allow installs from that source when Android asks. Android 8.0 or later.
2. Open PC Link on the phone and type the server address shown in the PC Link window (`http://<PC IP>:18080`).
3. Create your account, tap **Pair a PC** and type the 8-character code from the PC window (valid for 5 minutes;
   a new one appears when it expires).
4. **Compare the fingerprint** on the phone with the one in the PC window. Confirm only if they match.
   The dashboard then shows live CPU, RAM, GPU, temperatures and disk, updated every 2 s.

No celular (mesmo Wi-Fi do PC), baixe o APK na página de Downloads e instale. Abra o PC Link, digite o endereço do
servidor mostrado na janela do PC Link, crie sua conta, toque em **Parear um PC** e digite o código de 8 caracteres.
**Confira o fingerprint** no celular com o da janela do PC antes de confirmar.

If the phone cannot reach the server, check that both are on the same network and that Windows Firewall allows
PC Link (Windows asks the first time the server starts). / Se o celular não alcançar o servidor, confira a rede e se
o Firewall do Windows permite o PC Link (o Windows pergunta na primeira vez que o servidor inicia).

### Without the app (API) / Sem o app (API)
The same pairing can be done from PowerShell on the PC:

```powershell
$api = 'http://localhost:18080/api/v1'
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

Compare the fingerprint before confirming: if it differs from the one in the PC Link window, do not confirm.
Confira o fingerprint antes de confirmar: se for diferente do mostrado na janela do PC Link, não confirme.

Removing the PC from the account (`DELETE /devices/{id}`) makes the agent delete its key and start pairing again.

## Own server / Servidor próprio
To run the server elsewhere instead (for example on an always-on machine), see **Self-hosting the backend** in
these docs. / Para hospedar o servidor em outro lugar, veja **Hospedar o backend**.
