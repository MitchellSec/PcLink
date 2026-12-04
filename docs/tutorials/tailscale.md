# Connecting through Tailscale / Conexão via Tailscale

Use Tailscale to reach your PC Link server from any network (mobile data, work, another house) without opening
ports on your router. PC Link never embeds Tailscale credentials: you install Tailscale and sign in yourself, and
PC Link only uses the private network that already exists.

Use o Tailscale para alcançar o seu servidor PC Link de qualquer rede sem abrir portas no roteador. O PC Link nunca
guarda credenciais do Tailscale: você instala e entra; o PC Link só usa a rede privada que já existe.

## Setup / Configuração
1. **PC:** install Tailscale from https://tailscale.com/download and sign in. The PC gets a `100.x.y.z` address.
2. **Phone:** install Tailscale from Google Play, sign in **with the same account**, and turn the VPN on.
3. Open (or reopen) the PC Link window on the PC. Besides the Wi-Fi code it now shows a second connection code marked
   `(any network, with Tailscale)`.
4. In the PC Link app, type **that** code. It works on Wi-Fi too, so you can keep using it everywhere. Already
   connected with the Wi-Fi code? Sign out in the app and connect again with the Tailscale code.

1. **PC:** instale o Tailscale e entre na sua conta. O PC ganha um endereço `100.x.y.z`.
2. **Celular:** instale o Tailscale pela Google Play, entre **com a mesma conta** e ligue a VPN.
3. Abra (ou reabra) a janela do PC Link no PC: ela passa a mostrar um segundo código marcado
   `(qualquer rede, com Tailscale)`.
4. No app, digite **esse** código. Ele funciona no Wi-Fi também. Já conectou com o código do Wi-Fi? Saia da conta no
   app e conecte de novo com o código do Tailscale.

## How it works / Como funciona
The phone talks to the server on your PC through Tailscale's encrypted WireGuard tunnel, so the plain-HTTP traffic of
the personal server never crosses the internet in the clear. Nothing is opened to the internet.
O celular fala com o servidor no seu PC pelo túnel WireGuard criptografado do Tailscale; nada fica exposto na internet.

## Troubleshooting / Problemas
* The window shows no Tailscale code: Tailscale is not running or not signed in on the PC (`tailscale status`).
  Reopen the PC Link window after fixing it. / A janela não mostra o código do Tailscale: confira o Tailscale no PC.
* Works on Wi-Fi but not on mobile data: check that the Tailscale VPN is on in Android and not paused by battery
  optimization. / Funciona no Wi-Fi mas não nos dados móveis: confira se a VPN do Tailscale está ligada no celular.
* The PC shows offline: the notebook is off, asleep, or the PC Link window was closed.
  / O PC aparece offline: o notebook está desligado, suspenso ou a janela do PC Link foi fechada.
* Tailscale ACLs: a personal tailnet allows everything by default. If you changed the ACLs, allow TCP 18080 from the
  phone to the PC.
