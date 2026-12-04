export const LOCALES = ['en', 'pt-BR'] as const;
export type Locale = (typeof LOCALES)[number];

const en = {
  meta: {
    title: 'PC Link: your Windows PC, from your Android phone',
    description:
      'App to see, control and look after your own Windows PCs from Android. Peer-to-peer, self-hostable, free to run.',
  },
  common: {
    skipToContent: 'Skip to content',
    github: 'Source code on GitHub',
    githubShort: 'GitHub',
    language: 'Language',
    theme: 'Theme',
    themeLight: 'Light',
    themeDark: 'Dark',
    themeSystem: 'System',
    switchToDark: 'Switch to dark theme',
    switchToLight: 'Switch to light theme',
    menu: 'Menu',
    closeMenu: 'Close menu',
    mainNav: 'Main',
    downloadAndroid: 'Download for Android',
    downloadWindows: 'Get the code',
    learnMore: 'Read the docs',
    home: 'PC Link home',
  },
  nav: {
    features: 'Features',
    downloads: 'Get the code',
    docs: 'Docs',
    about: 'About',
    privacy: 'Privacy',
  },
  footer: {
    tagline: 'MIT license. Built for your own PCs only.',
    project: 'Project',
    legal: 'Legal',
    license: 'MIT license',
    roadmap: 'Roadmap',
    issues: 'Report an issue',
    noTracking: 'This website uses no cookies and no analytics.',
  },
  home: {
    eyebrow: 'Remote access for your own PCs',
    connectEyebrow: 'How it works',
    whatEyebrow: 'Capabilities',
    principlesEyebrow: 'Principles',
    title: 'Your Windows PC, one tap away on Android.',
    lead:
      'See the screen, move files, check temperatures, put it to sleep, or stream a game. PC Link connects your phone straight to your own PC, with nothing hidden from whoever sits in front of it.',
    facts: ['MIT license', 'Peer-to-peer first', 'Self-hostable backend', 'English and Português'],
    status:
      'PC Link is in active development and shared as source code: build it and run your own personal server on your PC.',
    connectTitle: 'From pairing to the first frame',
    connectLead: 'Three steps, the same on Wi-Fi at home or on mobile data across town.',
    steps: [
      {
        title: 'Pair once',
        body: 'The Windows app shows a QR code, an 8-character code and a fingerprint. Scan it, compare the fingerprint, choose what the phone may do.',
      },
      {
        title: 'Pick a route',
        body: 'Direct peer-to-peer when the network allows it, your own TURN relay when it does not, or Tailscale for a private network with no open ports.',
      },
      {
        title: 'Connect',
        body: 'Video, audio and input travel encrypted (DTLS-SRTP) between the two devices. The PC shows a tray indicator for as long as the session lasts.',
      },
    ],
    whatTitle: 'What you can do from the phone',
    whatItems: [
      { title: 'Remote desktop', body: 'Hardware-encoded H.264, audio, multi-monitor, touch or touchpad input.' },
      { title: 'Live monitoring', body: 'CPU, GPU, RAM, storage and network. Sensors that are not exposed show as Unavailable.' },
      { title: 'Gamer mode', body: 'Landscape streaming with on-screen controls or a Bluetooth gamepad.' },
      { title: 'Files and clipboard', body: 'Chunked transfers with SHA-256 checks and resume.' },
      { title: 'Power', body: 'Sleep, restart, shut down, and Wake-on-LAN through another PC on the same network.' },
      { title: 'Media and apps', body: 'Playback keys, volume, app launch and process list.' },
    ],
    seeAll: 'All features',
    principlesTitle: 'Rules the code follows',
    principles: [
      { title: 'Your devices only', body: 'Explicit pairing with a fingerprint check. The PC owner can pause remote access at any time.' },
      { title: 'Always visible', body: 'A tray indicator with a stop button is on screen during every session. No hidden capture.' },
      { title: 'Honest numbers', body: 'Telemetry is real or marked Unavailable. Nothing is estimated to fill a gap.' },
      { title: 'Free to run', body: 'No paid service is required. Run the backend on a free VM, a Raspberry Pi, or the PC itself.' },
    ],
    ctaTitle: 'Build it and run it on your own PC',
    ctaBody: 'The step-by-step guide takes you from the source code to live hardware monitoring on your phone, with a server that only you can use.',
    ctaButton: 'See the steps',
  },
  demo: {
    label: 'Conceptual demo, not a real screenshot',
    caption:
      'Illustration of the planned Android dashboard next to a Windows PC. Values are simulated.',
    deviceName: 'Desk PC',
    online: 'Online',
    direct: 'Direct P2P',
    cpu: 'CPU',
    gpuTemp: 'GPU temp',
    ram: 'RAM',
    disk: 'Disk C:',
    cpuHistory: 'CPU, last 60 s',
    actions: { desktop: 'Desktop', files: 'Files', power: 'Power' },
    sessionTray: 'Session active',
  },
  features: {
    title: 'Features',
    lead:
      'Everything PC Link is built to do, and the limits it keeps. Status for each area is tracked on the public roadmap.',
    roadmapNote: 'In development. Check the roadmap for what is already working.',
    sections: [
      {
        id: 'remote-control',
        title: 'Remote control',
        body: 'A real remote desktop, tuned for a phone screen.',
        points: [
          'Screen capture through DXGI / Windows Graphics Capture, encoded in H.264 with Intel Quick Sync, NVENC, AMF or software fallback.',
          'System audio via WASAPI loopback, sent as Opus.',
          'Direct-touch or touchpad mode, on-screen keyboard, shortcuts, multi-monitor switching.',
          'Adaptive quality modes: balanced, quality, performance.',
        ],
      },
      {
        id: 'monitoring',
        title: 'Monitoring',
        body: 'Know what the PC is doing before you connect.',
        points: [
          'CPU and GPU load and temperature, RAM, storage, network throughput, uptime.',
          'Live samples every 2 seconds while you watch, one stored snapshot every 5 minutes, kept for 7 days.',
          'If Windows or the hardware does not expose a sensor, the app says Unavailable instead of guessing.',
        ],
      },
      {
        id: 'gamer-mode',
        title: 'Gamer mode',
        body: 'Stream a PC game to the phone in landscape.',
        points: [
          'Performance-first stream with an optional FPS and latency overlay.',
          'On-screen sticks, D-pad, face buttons, bumpers and triggers, with per-game layout profiles.',
          'Bluetooth controllers mapped automatically; gamepad state sent at up to 120 Hz on an unreliable channel to avoid lag.',
          'No anti-cheat circumvention. Games with kernel anti-cheat may refuse virtual input.',
        ],
      },
      {
        id: 'files',
        title: 'File transfer',
        body: 'Move files both ways without a cloud drive in the middle.',
        points: [
          'Browse, upload, download, rename and delete within folders you allow.',
          '256 KiB chunks, SHA-256 verification per file, resume from the last offset.',
          'Transfers run as your Windows user, so normal file permissions apply.',
        ],
      },
      {
        id: 'security',
        title: 'Security',
        body: 'Designed so that a stolen phone or a leaked token does as little as possible.',
        points: [
          'Per-device permissions (monitor, control, files, clipboard, processes, power, media, screenshot, gamepad), checked by the backend and again by the PC.',
          'Each PC holds its own ECDSA P-256 key, protected by Windows DPAPI.',
          'Short-lived access tokens; refresh tokens rotate on every use and a reused one revokes the session.',
          'No arbitrary command execution, no UAC bypass, no keylogging, no hidden persistence.',
        ],
      },
      {
        id: 'internet',
        title: 'Access over the internet',
        body: 'Works away from home without exposing the PC.',
        points: [
          'WebRTC with STUN for direct peer-to-peer connections when NAT allows it.',
          'Self-hosted coturn relay with credentials that expire after one hour, for strict networks.',
          'Tailscale mode keeps all traffic inside your tailnet and opens no ports.',
          'The backend relays signaling only. Video, audio and files never pass through it.',
        ],
      },
    ],
  },
  downloads: {
    title: 'Get the code',
    lead: 'PC Link is shared as source code. You build it yourself and run your own personal server on your PC: no account with anyone else, nothing to pay.',
    prereqTitle: 'What you need',
    prereqs: [
      'A Windows 10 or 11 PC (x64): it runs the server and is the PC you will monitor.',
      'To build the Windows installer: .NET 10 SDK, JDK 21 and Inno Setup 6.',
      'To build the Android app: JDK 21 and the Android SDK (Android Studio installs it). Android 8.0 or later on the phone.',
    ],
    noRepo: 'The repository link will appear here once the source is public.',
    steps: [
      { title: 'Get the code', body: 'Clone the repository (or download it as a ZIP from GitHub).' },
      {
        title: 'Build and install on the PC',
        body: 'In PowerShell, from the repository folder. Then run the installer from windows\\Installer\\Output and tick "Start PC Link with Windows" if you want it to open by itself every time you sign in.',
        code: './scripts/build-installer.ps1',
      },
      {
        title: 'Build the Android app',
        body: 'The APK ends up in android/app/build/outputs/apk/debug. Copy it to the phone and open it, or install it over USB with adb.',
        code: 'cd android\n./gradlew assembleDebug\nadb install app/build/outputs/apk/debug/app-debug.apk',
      },
      {
        title: 'Connect and pair',
        body: 'Open PC Link on the PC: its window shows the server address and a pairing code. In the app, type the address, create your account, tap Pair a PC, type the code and compare the fingerprint. The first account created is the only one that can sign in: the server is yours alone.',
      },
      {
        title: 'Use it away from home',
        body: 'On the same Wi-Fi it works right away. On any other network, install Tailscale on the PC and on the phone (same account) and use the PC’s 100.x.y.z address.',
      },
    ],
    closeNote: 'The PC Link window is the indicator that it is running. Closing it stops the agent and the server; a PC that is off or asleep shows as offline.',
    guide: 'Read the full installation guide',
    tailscale: 'Tailscale guide',
  },
  docs: {
    title: 'Documentation',
    lead: 'Install, pair, connect from anywhere, and fix what goes wrong.',
    topics: 'Topics',
    pages: {
      installation: 'Installation',
      pairing: 'Pairing',
      'webrtc-turn': 'WebRTC and TURN',
      tailscale: 'Tailscale',
      'wake-on-lan': 'Wake-on-LAN',
      'gamer-mode': 'Gamer mode',
      faq: 'FAQ',
      troubleshooting: 'Troubleshooting',
      'self-hosting': 'Self-hosting the backend',
    },
    notFound: 'This page does not exist. Pick a topic from the list.',
    edit: 'Edit this page on GitHub',
  },
  about: {
    title: 'About PC Link',
    lead:
      'PC Link is a community project that turns an Android phone or tablet into a remote for the Windows PCs you own.',
    projectTitle: 'The project',
    projectBody: [
      'It is made of four parts in one repository: a Spring Boot backend for accounts, pairing and signaling; a Windows agent and desktop app written in .NET; an Android app in Kotlin and Jetpack Compose; and this website.',
      'Reference hardware is deliberately modest: a Core i5 with 16 GB of RAM and Intel integrated graphics. If it runs well there, it runs well on most PCs.',
    ],
    licenseTitle: 'License',
    licenseBody:
      'All code is released under the MIT license. You may use, copy, modify and distribute it, including commercially, as long as the copyright notice is kept.',
    licenseLink: 'Read the license',
    contributeTitle: 'Contributing',
    contributeBody: [
      'Issues and pull requests are welcome. Start with the roadmap and the open issues, and read ARCHITECTURE.md and SECURITY.md before touching the protocol or permissions.',
      'Every user-facing string goes through translation files, in English and Brazilian Portuguese.',
      'Security problems should be reported privately through GitHub security advisories, not in public issues.',
    ],
    contributeLink: 'Open issues',
    sourceTitle: 'Source code',
    sourceBody: 'Everything, including this website, lives in one repository.',
    sourceLink: 'View the repository',
    notTitle: 'What PC Link is not',
    notBody:
      'It is not a tool for accessing computers you do not own or are not authorized to use, and it will not add unattended access without the owner choosing it during pairing.',
  },
  privacy: {
    title: 'Privacy policy',
    updated: 'Last updated: 3 December 2026',
    lead:
      'PC Link is designed to know as little as possible. This page describes what the backend stores and what it never stores. If you self-host the backend, you are the one holding this data.',
    sections: [
      {
        title: 'Who runs the backend',
        paragraphs: [
          'PC Link needs a backend server for accounts, pairing and connection setup. You can run your own (the recommended setup), or use one run by someone you trust. Whoever operates the server is responsible for the data on it.',
        ],
      },
      {
        title: 'What the backend stores',
        list: [
          'Account: e-mail address and a password hash (Argon2id). Never the password itself.',
          'Sessions: hashed refresh tokens per signed-in phone, so you can list and revoke them.',
          'Devices: the name, Windows version, hardware summary, public key and network MAC addresses of each paired PC.',
          'Permissions: what each phone is allowed to do on each PC.',
          'Telemetry: one snapshot of hardware metrics every 5 minutes, deleted after 7 days. Live metrics are passed through and not saved.',
          'Audit log: security events such as sign-ins, pairings, sessions and commands, deleted after 90 days.',
          'Push token: a Firebase Cloud Messaging token, only if you enable notifications on Android.',
        ],
      },
      {
        title: 'What is never stored',
        list: [
          'Screen contents, screenshots or video.',
          'Audio.',
          'Files you transfer.',
          'Clipboard contents.',
          'Keystrokes.',
        ],
        paragraphs: [
          'Remote sessions travel directly between your phone and your PC, or through a TURN relay that forwards encrypted packets it cannot read. The backend only relays the messages that set up the connection.',
        ],
      },
      {
        title: 'Third parties',
        paragraphs: [
          'Firebase Cloud Messaging (Google) delivers notifications if you turn them on. Tailscale is only involved if you install and choose it yourself; PC Link never sees your Tailscale credentials.',
          'This website is static. It loads fonts from Google Fonts. It sets no cookies and runs no analytics. Your theme and language choices are kept in your browser’s local storage.',
        ],
      },
      {
        title: 'Your control',
        paragraphs: [
          'You can unpair a PC, revoke a phone session, or delete your account from the apps, which removes the related records. On the PC you can pause remote access at any time.',
        ],
      },
      {
        title: 'Contact',
        paragraphs: ['Questions about this policy can be raised as an issue in the GitHub repository.'],
      },
    ],
  },
  notFound: {
    title: 'Page not found',
    body: 'The address may be mistyped, or the page has moved.',
    back: 'Back to the home page',
  },
};

export type Dictionary = typeof en;

const ptBR: Dictionary = {
  meta: {
    title: 'PC Link: seu PC com Windows, no seu celular Android',
    description:
      'App para ver, controlar e cuidar dos seus próprios PCs com Windows pelo Android. Ponto a ponto, auto-hospedável e gratuito.',
  },
  common: {
    skipToContent: 'Pular para o conteúdo',
    github: 'Código-fonte no GitHub',
    githubShort: 'GitHub',
    language: 'Idioma',
    theme: 'Tema',
    themeLight: 'Claro',
    themeDark: 'Escuro',
    themeSystem: 'Sistema',
    switchToDark: 'Mudar para o tema escuro',
    switchToLight: 'Mudar para o tema claro',
    menu: 'Menu',
    closeMenu: 'Fechar menu',
    mainNav: 'Principal',
    downloadAndroid: 'Baixar para Android',
    downloadWindows: 'Pegue o código',
    learnMore: 'Ler a documentação',
    home: 'Página inicial do PC Link',
  },
  nav: {
    features: 'Recursos',
    downloads: 'Código',
    docs: 'Documentação',
    about: 'Sobre',
    privacy: 'Privacidade',
  },
  footer: {
    tagline: 'Licença MIT. Feito apenas para os seus próprios PCs.',
    project: 'Projeto',
    legal: 'Legal',
    license: 'Licença MIT',
    roadmap: 'Roadmap',
    issues: 'Relatar um problema',
    noTracking: 'Este site não usa cookies nem ferramentas de análise.',
  },
  home: {
    eyebrow: 'Acesso remoto aos seus próprios PCs',
    connectEyebrow: 'Como funciona',
    whatEyebrow: 'Recursos',
    principlesEyebrow: 'Princípios',
    title: 'Seu PC com Windows, a um toque no Android.',
    lead:
      'Veja a tela, mova arquivos, confira temperaturas, coloque para dormir ou jogue pelo streaming. O PC Link liga o celular direto ao seu PC, sem esconder nada de quem está na frente dele.',
    facts: ['Licença MIT', 'Ponto a ponto primeiro', 'Backend auto-hospedável', 'Português e inglês'],
    status:
      'O PC Link está em desenvolvimento ativo e é distribuído como código-fonte: compile e rode o seu servidor pessoal no seu PC.',
    connectTitle: 'Do pareamento ao primeiro quadro',
    connectLead: 'Três passos, iguais no Wi-Fi de casa ou nos dados móveis do outro lado da cidade.',
    steps: [
      {
        title: 'Pareie uma vez',
        body: 'O app do Windows mostra um QR code, um código de 8 caracteres e uma impressão digital. Escaneie, compare a impressão digital e escolha o que o celular pode fazer.',
      },
      {
        title: 'Escolha a rota',
        body: 'Ponto a ponto direto quando a rede permite, seu próprio relay TURN quando não permite, ou Tailscale para uma rede privada sem portas abertas.',
      },
      {
        title: 'Conecte',
        body: 'Vídeo, áudio e comandos trafegam criptografados (DTLS-SRTP) entre os dois aparelhos. O PC mostra um indicador na bandeja enquanto a sessão durar.',
      },
    ],
    whatTitle: 'O que dá para fazer pelo celular',
    whatItems: [
      { title: 'Área de trabalho remota', body: 'H.264 por hardware, áudio, vários monitores, toque direto ou touchpad.' },
      { title: 'Monitoramento ao vivo', body: 'CPU, GPU, RAM, armazenamento e rede. Sensores não expostos aparecem como Indisponível.' },
      { title: 'Modo gamer', body: 'Streaming em paisagem com controles na tela ou gamepad Bluetooth.' },
      { title: 'Arquivos e área de transferência', body: 'Transferências em blocos com verificação SHA-256 e retomada.' },
      { title: 'Energia', body: 'Suspender, reiniciar, desligar e Wake-on-LAN por outro PC na mesma rede.' },
      { title: 'Mídia e apps', body: 'Teclas de mídia, volume, abrir apps e lista de processos.' },
    ],
    seeAll: 'Todos os recursos',
    principlesTitle: 'Regras que o código segue',
    principles: [
      { title: 'Só os seus aparelhos', body: 'Pareamento explícito com verificação de impressão digital. O dono do PC pode pausar o acesso remoto a qualquer momento.' },
      { title: 'Sempre visível', body: 'Um indicador na bandeja com botão de parar fica na tela durante toda sessão. Nenhuma captura oculta.' },
      { title: 'Números honestos', body: 'A telemetria é real ou marcada como Indisponível. Nada é estimado para preencher lacunas.' },
      { title: 'Gratuito para usar', body: 'Nenhum serviço pago é necessário. Rode o backend numa VM gratuita, num Raspberry Pi ou no próprio PC.' },
    ],
    ctaTitle: 'Compile e rode no seu próprio PC',
    ctaBody: 'O passo a passo leva do código-fonte ao monitoramento ao vivo do hardware no celular, com um servidor que só você usa.',
    ctaButton: 'Ver o passo a passo',
  },
  demo: {
    label: 'Demonstração conceitual, não é uma captura real',
    caption:
      'Ilustração do painel Android planejado ao lado de um PC com Windows. Os valores são simulados.',
    deviceName: 'PC da mesa',
    online: 'Online',
    direct: 'P2P direto',
    cpu: 'CPU',
    gpuTemp: 'Temp. GPU',
    ram: 'RAM',
    disk: 'Disco C:',
    cpuHistory: 'CPU, últimos 60 s',
    actions: { desktop: 'Tela', files: 'Arquivos', power: 'Energia' },
    sessionTray: 'Sessão ativa',
  },
  features: {
    title: 'Recursos',
    lead:
      'Tudo o que o PC Link foi feito para fazer, e os limites que ele respeita. O status de cada área fica no roadmap público.',
    roadmapNote: 'Em desenvolvimento. Veja no roadmap o que já funciona.',
    sections: [
      {
        id: 'remote-control',
        title: 'Controle remoto',
        body: 'Uma área de trabalho remota de verdade, ajustada para a tela do celular.',
        points: [
          'Captura via DXGI / Windows Graphics Capture, codificada em H.264 com Intel Quick Sync, NVENC, AMF ou software.',
          'Áudio do sistema via WASAPI loopback, enviado em Opus.',
          'Modo toque direto ou touchpad, teclado na tela, atalhos e troca de monitor.',
          'Modos de qualidade adaptativa: equilibrado, qualidade, desempenho.',
        ],
      },
      {
        id: 'monitoring',
        title: 'Monitoramento',
        body: 'Saiba o que o PC está fazendo antes de conectar.',
        points: [
          'Uso e temperatura de CPU e GPU, RAM, armazenamento, tráfego de rede e tempo ligado.',
          'Amostras a cada 2 segundos enquanto você acompanha, um registro a cada 5 minutos, guardado por 7 dias.',
          'Se o Windows ou o hardware não expõe um sensor, o app mostra Indisponível em vez de chutar.',
        ],
      },
      {
        id: 'gamer-mode',
        title: 'Modo gamer',
        body: 'Jogue no celular, em paisagem, o que roda no PC.',
        points: [
          'Streaming com prioridade para desempenho e sobreposição opcional de FPS e latência.',
          'Analógicos, D-pad, botões de ação, bumpers e gatilhos na tela, com perfis de layout por jogo.',
          'Controles Bluetooth mapeados automaticamente; estado do gamepad enviado a até 120 Hz num canal sem retransmissão para evitar atraso.',
          'Sem burlar anti-cheat. Jogos com anti-cheat em kernel podem recusar entrada virtual.',
        ],
      },
      {
        id: 'files',
        title: 'Transferência de arquivos',
        body: 'Mova arquivos nos dois sentidos sem nuvem no meio.',
        points: [
          'Navegue, envie, baixe, renomeie e apague dentro das pastas que você liberar.',
          'Blocos de 256 KiB, verificação SHA-256 por arquivo, retomada a partir do último ponto.',
          'As transferências rodam como o seu usuário do Windows, então as permissões normais valem.',
        ],
      },
      {
        id: 'security',
        title: 'Segurança',
        body: 'Pensado para que um celular roubado ou um token vazado consiga fazer o mínimo possível.',
        points: [
          'Permissões por aparelho (monitorar, controlar, arquivos, área de transferência, processos, energia, mídia, captura, gamepad), checadas no backend e de novo no PC.',
          'Cada PC tem a própria chave ECDSA P-256, protegida pelo DPAPI do Windows.',
          'Tokens de acesso de curta duração; tokens de renovação trocam a cada uso e um reutilizado revoga a sessão.',
          'Sem execução de comandos arbitrários, sem burlar o UAC, sem keylogger, sem persistência oculta.',
        ],
      },
      {
        id: 'internet',
        title: 'Acesso pela internet',
        body: 'Funciona longe de casa sem expor o PC.',
        points: [
          'WebRTC com STUN para conexões ponto a ponto diretas quando o NAT permite.',
          'Relay coturn auto-hospedado com credenciais que expiram em uma hora, para redes restritas.',
          'O modo Tailscale mantém todo o tráfego dentro da sua tailnet e não abre portas.',
          'O backend só repassa a sinalização. Vídeo, áudio e arquivos nunca passam por ele.',
        ],
      },
    ],
  },
  downloads: {
    title: 'Pegue o código',
    lead: 'O PC Link é distribuído como código-fonte. Você mesmo compila e roda o seu servidor pessoal no seu PC: sem conta em serviço de terceiros, sem pagar nada.',
    prereqTitle: 'O que você precisa',
    prereqs: [
      'Um PC com Windows 10 ou 11 (x64): ele roda o servidor e é o PC que você vai monitorar.',
      'Para compilar o instalador do Windows: .NET 10 SDK, JDK 21 e Inno Setup 6.',
      'Para compilar o app Android: JDK 21 e o Android SDK (o Android Studio instala). Android 8.0 ou superior no celular.',
    ],
    noRepo: 'O link do repositório aparece aqui quando o código estiver público.',
    steps: [
      { title: 'Pegue o código', body: 'Clone o repositório (ou baixe como ZIP no GitHub).' },
      {
        title: 'Compile e instale no PC',
        body: 'No PowerShell, na pasta do repositório. Depois rode o instalador em windows\\Installer\\Output e marque "Iniciar o PC Link junto com o Windows" se quiser que ele abra sozinho sempre que você entrar no Windows.',
        code: './scripts/build-installer.ps1',
      },
      {
        title: 'Compile o app Android',
        body: 'O APK fica em android/app/build/outputs/apk/debug. Copie para o celular e abra, ou instale pelo USB com o adb.',
        code: 'cd android\n./gradlew assembleDebug\nadb install app/build/outputs/apk/debug/app-debug.apk',
      },
      {
        title: 'Conecte e pareie',
        body: 'Abra o PC Link no PC: a janela mostra o endereço do servidor e um código de pareamento. No app, digite o endereço, crie sua conta, toque em Parear um PC, digite o código e confira a impressão digital. Só a primeira conta criada consegue entrar: o servidor é só seu.',
      },
      {
        title: 'Use fora de casa',
        body: 'No mesmo Wi-Fi funciona na hora. Em qualquer outra rede, instale o Tailscale no PC e no celular (mesma conta) e use o endereço 100.x.y.z do PC.',
      },
    ],
    closeNote: 'A janela do PC Link indica que ele está rodando. Fechar a janela para o agente e o servidor; com o PC desligado ou suspenso, ele aparece como offline.',
    guide: 'Ler o guia de instalação completo',
    tailscale: 'Guia do Tailscale',
  },
  docs: {
    title: 'Documentação',
    lead: 'Instale, pareie, conecte de qualquer lugar e resolva o que der errado.',
    topics: 'Tópicos',
    pages: {
      installation: 'Instalação',
      pairing: 'Pareamento',
      'webrtc-turn': 'WebRTC e TURN',
      tailscale: 'Tailscale',
      'wake-on-lan': 'Wake-on-LAN',
      'gamer-mode': 'Modo gamer',
      faq: 'Perguntas frequentes',
      troubleshooting: 'Solução de problemas',
      'self-hosting': 'Hospedar o backend',
    },
    notFound: 'Esta página não existe. Escolha um tópico da lista.',
    edit: 'Editar esta página no GitHub',
  },
  about: {
    title: 'Sobre o PC Link',
    lead:
      'O PC Link é um projeto comunitário que transforma um celular ou tablet Android em um controle remoto para os PCs com Windows que são seus.',
    projectTitle: 'O projeto',
    projectBody: [
      'São quatro partes num único repositório: um backend Spring Boot para contas, pareamento e sinalização; um agente e app de desktop para Windows em .NET; um app Android em Kotlin e Jetpack Compose; e este site.',
      'O hardware de referência é modesto de propósito: um Core i5 com 16 GB de RAM e gráficos Intel integrados. Se roda bem nele, roda bem na maioria dos PCs.',
    ],
    licenseTitle: 'Licença',
    licenseBody:
      'Todo o código é publicado sob a licença MIT. Você pode usar, copiar, modificar e distribuir, inclusive comercialmente, desde que mantenha o aviso de copyright.',
    licenseLink: 'Ler a licença',
    contributeTitle: 'Como contribuir',
    contributeBody: [
      'Issues e pull requests são bem-vindos. Comece pelo roadmap e pelas issues abertas, e leia ARCHITECTURE.md e SECURITY.md antes de mexer no protocolo ou nas permissões.',
      'Todo texto visível passa por arquivos de tradução, em inglês e português do Brasil.',
      'Problemas de segurança devem ser relatados de forma privada pelos security advisories do GitHub, não em issues públicas.',
    ],
    contributeLink: 'Issues abertas',
    sourceTitle: 'Código-fonte',
    sourceBody: 'Tudo, inclusive este site, fica em um único repositório.',
    sourceLink: 'Ver o repositório',
    notTitle: 'O que o PC Link não é',
    notBody:
      'Não é uma ferramenta para acessar computadores que não são seus ou que você não tem autorização para usar, e não ativa acesso sem supervisão sem que o dono escolha isso no pareamento.',
  },
  privacy: {
    title: 'Política de privacidade',
    updated: 'Última atualização: 3 de dezembro de 2026',
    lead:
      'O PC Link foi pensado para saber o mínimo possível. Esta página descreve o que o backend guarda e o que ele nunca guarda. Se você hospeda o próprio backend, é você quem guarda esses dados.',
    sections: [
      {
        title: 'Quem opera o backend',
        paragraphs: [
          'O PC Link precisa de um servidor para contas, pareamento e preparação das conexões. Você pode rodar o seu (o recomendado) ou usar um mantido por alguém de confiança. Quem opera o servidor é responsável pelos dados nele.',
        ],
      },
      {
        title: 'O que o backend guarda',
        list: [
          'Conta: endereço de e-mail e um hash da senha (Argon2id). Nunca a senha em si.',
          'Sessões: tokens de renovação em hash para cada celular conectado, para você listar e revogar.',
          'Aparelhos: nome, versão do Windows, resumo do hardware, chave pública e endereços MAC de rede de cada PC pareado.',
          'Permissões: o que cada celular pode fazer em cada PC.',
          'Telemetria: um registro das métricas de hardware a cada 5 minutos, apagado após 7 dias. Métricas ao vivo são repassadas e não são salvas.',
          'Log de auditoria: eventos de segurança como logins, pareamentos, sessões e comandos, apagados após 90 dias.',
          'Token de push: um token do Firebase Cloud Messaging, só se você ativar as notificações no Android.',
        ],
      },
      {
        title: 'O que nunca é guardado',
        list: [
          'Conteúdo da tela, capturas ou vídeo.',
          'Áudio.',
          'Arquivos transferidos.',
          'Conteúdo da área de transferência.',
          'Teclas digitadas.',
        ],
        paragraphs: [
          'As sessões remotas vão direto entre o celular e o PC, ou passam por um relay TURN que só encaminha pacotes criptografados que ele não consegue ler. O backend só repassa as mensagens que preparam a conexão.',
        ],
      },
      {
        title: 'Terceiros',
        paragraphs: [
          'O Firebase Cloud Messaging (Google) entrega notificações se você ativá-las. O Tailscale só participa se você mesmo instalar e escolher; o PC Link nunca vê suas credenciais do Tailscale.',
          'Este site é estático. Ele carrega fontes do Google Fonts. Não define cookies nem roda ferramentas de análise. Suas escolhas de tema e idioma ficam no armazenamento local do navegador.',
        ],
      },
      {
        title: 'Seu controle',
        paragraphs: [
          'Você pode desparear um PC, revogar a sessão de um celular ou apagar sua conta pelos apps, o que remove os registros relacionados. No PC, você pode pausar o acesso remoto a qualquer momento.',
        ],
      },
      {
        title: 'Contato',
        paragraphs: ['Dúvidas sobre esta política podem ser abertas como issue no repositório do GitHub.'],
      },
    ],
  },
  notFound: {
    title: 'Página não encontrada',
    body: 'O endereço pode estar errado, ou a página mudou de lugar.',
    back: 'Voltar para a página inicial',
  },
};

export const dictionaries: Record<Locale, Dictionary> = { en, 'pt-BR': ptBR };

export function format(template: string, values: Record<string, string>): string {
  return template.replace(/\{(\w+)\}/g, (_, key: string) => values[key] ?? `{${key}}`);
}
