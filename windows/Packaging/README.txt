PC Link for Windows - developer preview
=======================================

PC Link lets you follow this PC from your Android phone: live CPU, GPU, RAM, temperatures and disks.
This preview has no remote desktop, file transfer or power controls yet.

How it works
  * "PC Link" (Start menu / desktop) runs this PC's own PC Link server and the agent in one window.
    With "Start with Windows" chosen during setup, the window opens minimized when you sign in.
  * The window shows the server address and a pairing code. On the phone, open the PC Link app, type the
    address, create your account, tap "Pair a PC", type the code and check that the fingerprint matches.
  * Personal server: only the first account created on it (yours) can sign in.
  * Same Wi-Fi: use the http://192.168.x.x:18080 address. Any other network: install Tailscale on the PC and
    on the phone (same account) and use the http://100.x.y.z:18080 address.
  * The window is the indicator that PC Link is running. Closing it stops the agent and the server.

Data and logs: %LOCALAPPDATA%\PCLink. Uninstall from Windows Settings > Apps.

-----------------------------------------------------------------------------------------------------

PC Link para Windows - preview para desenvolvedores
===================================================

O PC Link permite acompanhar este PC pelo celular Android: CPU, GPU, memoria, temperaturas e discos ao vivo.
Esta versao ainda nao tem area de trabalho remota, transferencia de arquivos nem controles de energia.

Como funciona
  * O "PC Link" (menu Iniciar / area de trabalho) roda o servidor do PC Link neste PC e o agente, numa janela.
    Com "Iniciar com o Windows" marcado na instalacao, a janela abre minimizada quando voce entra no Windows.
  * A janela mostra o endereco do servidor e um codigo de pareamento. No celular, abra o app PC Link, digite o
    endereco, crie sua conta, toque em "Parear um PC", digite o codigo e confira a impressao digital.
  * Servidor pessoal: so a primeira conta criada nele (a sua) consegue entrar.
  * Mesmo Wi-Fi: use o endereco http://192.168.x.x:18080. Qualquer outra rede: instale o Tailscale no PC e no
    celular (mesma conta) e use o endereco http://100.x.y.z:18080.
  * A janela indica que o PC Link esta rodando. Fechar a janela para o agente e o servidor.

Dados e logs: %LOCALAPPDATA%\PCLink. Desinstale em Configuracoes > Aplicativos.
