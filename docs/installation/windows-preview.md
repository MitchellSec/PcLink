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

Tick **Start PC Link with Windows** if you want it to open by itself (minimized) every time you sign in. It is a
"PC Link" entry in your user's Run key: you can turn it off in Task Manager → Startup apps, and uninstalling removes it.

O script compila o agente, o servidor e um Java reduzido e gera o instalador em `windows/Installer/Output`. Rode-o:
ele instala só para o seu usuário, sem administrador. Marque **Iniciar o PC Link junto com o Windows** para ele
abrir sozinho (minimizado) quando você entrar no Windows. Aparece como "PC Link" em Gerenciador de Tarefas →
Aplicativos de inicialização (dá para desligar lá), e a desinstalação remove.

### The PC Link window / A janela do PC Link
Opening **PC Link** starts the server (`http://<PC IP>:18080`, embedded database, a random secret per install) and
the agent, and opens the **PC Link page** (a local page in its own window) with the **connection code**
(`XXXXX-XXXXX-XXXXX`) and the fingerprint. The code carries the PC's address and a one-time code, so the phone needs
nothing else. At Windows sign-in PC Link starts without the page; click the PC Link icon to open it again.
**The window is the indicator that PC Link is running: closing it stops the agent and the server.** When the
notebook is off or asleep, the phone shows the PC as offline; it comes back when you turn it on and sign in.
Data and logs live in `%LOCALAPPDATA%\PCLink`. Uninstall from Windows Settings → Apps.

A janela inicia o servidor e o agente e abre a **página do PC Link** com o **código de conexão**
(`XXXXX-XXXXX-XXXXX`), que já leva o endereço do PC e um código de uso único. Ao ligar o PC, ele inicia sem abrir a
página; clique no ícone PC Link para abri-la.
**Ela indica que o PC Link está rodando: fechar a janela para o agente e o servidor.** Com o notebook desligado ou
suspenso, o celular mostra o PC como offline; ele volta quando você liga e entra no Windows.

The first time the server starts, Windows Firewall asks whether to allow it: allow it on **private** networks (your
home Wi-Fi). The server speaks plain HTTP, so use it on networks you trust, or through Tailscale.
Na primeira vez, o Firewall do Windows pergunta se pode liberar: permita em redes **privadas**.

## 3. Install the Android app / Instale o app Android
Download **PCLink-Android.apk** from the website's Download page on the phone and open it, allowing installs from
that source when Android asks. Or build it yourself:

Baixe o **PCLink-Android.apk** na página Baixar do site, pelo celular, e abra (permita instalar dessa fonte quando o
Android pedir). Ou compile você mesmo:

```powershell
cd android
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

## 4. Connect with the code / Conecte com o código
1. Open PC Link on the phone and type the **connection code** shown in the PC window (dashes and case don't matter).
2. **Compare the fingerprint** on the phone with the one in the PC window. Tap **Connect** only if they match.
3. That's it: no address, no account, no password. The first phone that connects becomes the server's owner; the
   server refuses everyone else. The dashboard shows live CPU, RAM, GPU, temperatures and disks, updated every 2 s.

Each code works once and for 10 minutes; a new one appears by itself in the PC window. To connect again later (for
example after signing out), type the code the window is showing at that moment.

1. Abra o PC Link no celular e digite o **código de conexão** da janela do PC (traços e maiúsculas tanto faz).
2. **Confira a impressão digital** com a da janela do PC e toque em **Conectar** só se forem iguais.
3. Pronto: sem endereço, sem conta, sem senha. O primeiro celular que conecta vira o dono do servidor; ele recusa
   qualquer outra pessoa. Cada código vale uma vez e por 10 minutos; um novo aparece sozinho na janela.

## 5. Away from home / Fora de casa
On the same Wi-Fi it works right away. From any other network (mobile data, work, another house), install
[Tailscale](https://tailscale.com) on the PC and on the phone, signed in to the same account. The PC Link window then
also shows a code marked **(any network, with Tailscale)**: use that one. See the **Tailscale** guide in these docs.

No mesmo Wi-Fi funciona na hora. De qualquer outra rede, instale o Tailscale no PC e no celular, na mesma conta, e use
o código marcado **(qualquer rede, com Tailscale)** que a janela do PC Link passa a mostrar.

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
