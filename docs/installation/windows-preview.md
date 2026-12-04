# Build and run your own PC Link / Compile e rode o seu PC Link

> **Source only.** PC Link is shared as source code. You build the Windows installer and the Android app yourself,
> and the PC runs its own **personal server**: only the first account created on it (yours) can sign in.
> Today the app shows live hardware monitoring (CPU, GPU, RAM, temperatures, disks). Remote desktop, files and
> power come in later versions.
>
> **Só código-fonte.** O PC Link é distribuído como código. Você compila o instalador do Windows e o app Android, e
> o PC roda o próprio **servidor pessoal**: só a primeira conta criada nele (a sua) consegue entrar. Hoje o app
> mostra o monitoramento ao vivo do hardware; área de trabalho remota, arquivos e energia vêm depois.

## 1. Requirements / Requisitos
- Windows 10 or 11 (x64). It runs the server and is the PC you monitor. / Windows 10 ou 11 (x64).
- Windows installer: [.NET 10 SDK](https://dotnet.microsoft.com/download), JDK 21 (for example Microsoft Build of
  OpenJDK) and [Inno Setup 6](https://jrsoftware.org/isinfo.php).
- Android app: JDK 21 and the Android SDK (Android Studio installs it). Phone with Android 8.0 or later.
- Git, or download the repository as a ZIP from GitHub. / Git, ou baixe o repositório como ZIP.

```powershell
git clone https://github.com/MitchellSec/PcLink.git
cd PcLink
```

## 2. Build and install on the PC / Compile e instale no PC
```powershell
./scripts/build-installer.ps1
```

The script builds the agent (.NET, self-contained), the server (Spring Boot) and a trimmed Java runtime, and writes
`windows/Installer/Output/PCLink-Setup-<version>.exe`. Run it. It installs for the current user only (no
administrator rights, no Windows service) into `%LOCALAPPDATA%\Programs\PC Link`.

Tick **Start PC Link with Windows** if you want it to open by itself (minimized) every time you sign in. That is a
normal shortcut in your Startup folder: you can turn it off in Task Manager → Startup apps, and uninstalling removes it.

O script compila o agente, o servidor e um Java reduzido e gera o instalador em `windows/Installer/Output`. Rode-o:
ele instala só para o seu usuário, sem administrador. Marque **Iniciar o PC Link junto com o Windows** para ele
abrir sozinho (minimizado) quando você entrar no Windows. É um atalho comum na pasta Inicializar: dá para desligar em
Gerenciador de Tarefas → Aplicativos de inicialização, e a desinstalação remove.

### The PC Link window / A janela do PC Link
Opening **PC Link** starts the server (`http://<PC IP>:18080`, embedded database, a random secret per install) and
the agent, and shows the address for the phone and an 8-character pairing code with a fingerprint.
**The window is the indicator that PC Link is running: closing it stops the agent and the server.** When the
notebook is off or asleep, the phone shows the PC as offline; it comes back when you turn it on and sign in.
Data and logs live in `%LOCALAPPDATA%\PCLink`. Uninstall from Windows Settings → Apps.

A janela inicia o servidor e o agente e mostra o endereço para o celular e o código de pareamento.
**Ela indica que o PC Link está rodando: fechar a janela para o agente e o servidor.** Com o notebook desligado ou
suspenso, o celular mostra o PC como offline; ele volta quando você liga e entra no Windows.

The first time the server starts, Windows Firewall asks whether to allow it: allow it on **private** networks (your
home Wi-Fi). The server speaks plain HTTP, so use it on networks you trust, or through Tailscale.
Na primeira vez, o Firewall do Windows pergunta se pode liberar: permita em redes **privadas**.

## 3. Build the Android app / Compile o app Android
```powershell
cd android
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

Without `adb`, copy `app-debug.apk` to the phone and open it, allowing installs from that source when Android asks.
Sem `adb`, copie o `app-debug.apk` para o celular e abra, permitindo instalar dessa fonte quando o Android pedir.

## 4. Connect and pair / Conecte e pareie
1. Open PC Link on the phone and type the server address shown in the PC window, for example
   `http://192.168.1.20:18080` (same Wi-Fi).
2. **Create your account.** It becomes the server's owner: after that the server refuses new accounts
   ("This server only accepts its owner's account").
3. Tap **Pair a PC** and type the 8-character code from the PC window (valid for 5 minutes; a new one appears when
   it expires).
4. **Compare the fingerprint** on the phone with the one in the PC window. Confirm only if they match. The
   dashboard then shows live CPU, RAM, GPU, temperatures and disks, updated every 2 s.

No celular, digite o endereço mostrado na janela do PC, **crie sua conta** (ela vira a dona do servidor; depois
disso ele recusa novas contas), toque em **Parear um PC**, digite o código e **confira a impressão digital** antes de
confirmar.

## 5. Away from home / Fora de casa
On the same Wi-Fi it works right away. From any other network (mobile data, work, another house), install
[Tailscale](https://tailscale.com) on the PC and on the phone, signed in to the same account. The PC Link window then
also shows a `http://100.x.y.z:18080` address: use that one in the app (tap **Change server** on the sign-in screen).
See the **Tailscale** guide in these docs.

No mesmo Wi-Fi funciona na hora. De qualquer outra rede, instale o Tailscale no PC e no celular, na mesma conta, e use
o endereço `http://100.x.y.z:18080` que a janela do PC Link passa a mostrar.

## Without the app (API) / Sem o app (API)
The same steps from PowerShell on the PC:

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

Removing the PC from the account (`DELETE /devices/{id}`) makes the agent delete its key and start pairing again.

## Always-on server / Servidor sempre ligado
A notebook is not on all the time. To keep the server reachable while the PC is off, host it on another machine
(see **Self-hosting the backend**) and point the agent at it. / Para ter o servidor no ar com o PC desligado,
hospede-o em outra máquina (veja **Hospedar o backend**).
