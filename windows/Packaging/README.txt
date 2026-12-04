PC Link for Windows - developer preview
=======================================

This is an early build of the PC Link agent only. There is no desktop app, tray icon or
installer yet, and remote desktop sessions are not implemented. What works today:
pairing with a PC Link backend and sending real hardware telemetry (CPU, GPU, RAM, disks, network).

The agent needs a PC Link backend that YOU run (see the documentation on the website).
There is no public backend.

Try it in a console (no installation)
-------------------------------------
  1. Open PowerShell in this folder.
  2. $env:PCLINK_DATA_DIR = "$env:TEMP\pclink"
  3. Create $env:PCLINK_DATA_DIR\agent.json with: { "backendUrl": "https://your-backend.example.com" }
  4. .\Agent\PCLink.Agent.exe
  The pairing code and fingerprint are printed in the log. Stop with Ctrl+C.

Install as a service
--------------------
  Elevated PowerShell in this folder:
    Set-ExecutionPolicy -Scope Process Bypass
    .\install-service.ps1 -BackendUrl https://your-backend.example.com
  Remove with:
    .\uninstall-service.ps1            (keeps configuration and device key)
    .\uninstall-service.ps1 -RemoveData

Verify the download
-------------------
  Get-FileHash .\PCLink-Windows-*.zip -Algorithm SHA256
  Compare with SHA256SUMS.txt on the Downloads page.

-----------------------------------------------------------------------
PC Link para Windows - preview para desenvolvedores

Esta e uma versao inicial apenas do agente. Ainda nao ha app de desktop, icone na bandeja,
instalador nem sessao de area de trabalho remota. Hoje funciona: parear com um backend do
PC Link e enviar telemetria real de hardware.

O agente precisa de um backend do PC Link hospedado por VOCE (veja a documentacao no site).
Nao existe backend publico.

Testar no console: siga os passos 1-4 acima.
Instalar como servico (PowerShell como administrador):
    Set-ExecutionPolicy -Scope Process Bypass
    .\install-service.ps1 -BackendUrl https://seu-backend.exemplo.com
Remover: .\uninstall-service.ps1  (ou -RemoveData para apagar configuracao e chave)
