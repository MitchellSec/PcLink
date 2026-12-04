// PC Link page: polls the agent's local state and shows the connection code. No innerHTML: text only.
'use strict';

const T = {
  pt: {
    eyebrow: 'Código de conexão',
    titleNew: 'Conecte o seu celular',
    leadNew: 'Abra o app PC Link no celular e digite o código abaixo. Sem endereço e sem senha: o primeiro celular que conectar vira o dono deste PC.',
    titlePaired: 'Este PC já tem dono',
    leadPaired: 'Para entrar de novo no celular, ou conectar outro aparelho seu, digite o código abaixo no app PC Link.',
    wifi: 'Mesma rede Wi-Fi',
    tailscale: 'Qualquer rede · Tailscale',
    copy: 'Copiar',
    copied: 'Copiado',
    validFor: (t) => `Vale por ${t} · uma única vez · um novo aparece sozinho`,
    generating: 'Gerando um código…',
    noNetwork: 'Sem rede: conecte o PC ao Wi-Fi. O código aparece aqui sozinho.',
    stopped: 'O PC Link está parado. Abra pelo ícone PC Link na área de trabalho.',
    fingerprint: 'Impressão digital deste PC',
    fingerprintHint: 'Antes de tocar em Conectar, confira se o celular mostra exatamente esta impressão digital.',
    step1: 'Instale o app PC Link no celular (página Baixar do site).',
    step2: 'Na tela inicial do app, digite o código de conexão.',
    step3: 'Confira a impressão digital e toque em Conectar.',
    footer: 'O PC Link fica ligado enquanto a janela "PC Link" (minimizada na barra de tarefas) estiver aberta. Fechar esta página não desliga nada.',
    status: { CONNECTED: 'Online', PAIRING: 'Aguardando o celular', CONNECTING: 'Conectando…', DISCONNECTED: 'Reconectando…', NOT_PAIRED: 'Aguardando o celular', ERROR: 'Servidor indisponível', OFF: 'Parado' },
  },
  en: {
    eyebrow: 'Connection code',
    titleNew: 'Connect your phone',
    leadNew: 'Open the PC Link app on your phone and type the code below. No address, no password: the first phone to connect becomes this PC’s owner.',
    titlePaired: 'This PC already has an owner',
    leadPaired: 'To sign in again on your phone, or to connect another device of yours, type the code below in the PC Link app.',
    wifi: 'Same Wi-Fi network',
    tailscale: 'Any network · Tailscale',
    copy: 'Copy',
    copied: 'Copied',
    validFor: (t) => `Valid for ${t} · once · a new one appears by itself`,
    generating: 'Generating a code…',
    noNetwork: 'No network: connect the PC to Wi-Fi. The code shows up here by itself.',
    stopped: 'PC Link is stopped. Open it from the PC Link icon on the desktop.',
    fingerprint: 'This PC’s fingerprint',
    fingerprintHint: 'Before tapping Connect, check that the phone shows exactly this fingerprint.',
    step1: 'Install the PC Link app on the phone (the website’s Download page).',
    step2: 'On the app’s first screen, type the connection code.',
    step3: 'Check the fingerprint and tap Connect.',
    footer: 'PC Link stays on while the "PC Link" window (minimized in the taskbar) is open. Closing this page turns nothing off.',
    status: { CONNECTED: 'Online', PAIRING: 'Waiting for the phone', CONNECTING: 'Connecting…', DISCONNECTED: 'Reconnecting…', NOT_PAIRED: 'Waiting for the phone', ERROR: 'Server unavailable', OFF: 'Stopped' },
  },
};

const $ = (id) => document.getElementById(id);
let t = (navigator.language || '').toLowerCase().startsWith('pt') ? T.pt : T.en;
let last = null;         // last state from the agent
let clockSkew = 0;       // agent time - page time, ms
let rendered = '';       // codes currently on screen (avoid re-rendering the copy buttons)

function applyStaticText() {
  document.documentElement.lang = t === T.pt ? 'pt-BR' : 'en';
  document.querySelectorAll('[data-i18n]').forEach((el) => { el.textContent = t[el.dataset.i18n]; });
}

function codeNode(code) {
  const span = document.createElement('span');
  span.className = 'code';
  code.split('-').forEach((part, i) => {
    if (i > 0) { const s = document.createElement('span'); s.className = 'sep'; s.textContent = '-'; span.append(s); }
    span.append(part);
  });
  return span;
}

function renderCodes(codes) {
  const key = codes.map((c) => c.code).join('|') + (t === T.pt ? 'pt' : 'en');
  if (key === rendered) return;
  rendered = key;
  const box = $('codes');
  box.replaceChildren();
  for (const c of codes) {
    const row = document.createElement('div');
    row.className = 'code-row';
    const label = document.createElement('span');
    label.className = 'code-label';
    if (c.tailscale) { label.textContent = t.tailscale; } else {
      label.append(t.wifi + ' · ');
      const ip = document.createElement('b'); ip.textContent = c.address; label.append(ip);
    }
    const line = document.createElement('div');
    line.className = 'code-line';
    const btn = document.createElement('button');
    btn.className = 'btn';
    btn.type = 'button';
    btn.textContent = t.copy;
    btn.addEventListener('click', async () => {
      try { await navigator.clipboard.writeText(c.code); } catch { return; }
      btn.textContent = t.copied; btn.classList.add('done');
      setTimeout(() => { btn.textContent = t.copy; btn.classList.remove('done'); }, 1600);
    });
    line.append(codeNode(c.code), btn);
    row.append(label, line);
    box.append(row);
  }
}

function setStatus(key) {
  const badge = $('status');
  badge.dataset.tone = key === 'CONNECTED' ? 'ok' : key === 'OFF' || key === 'ERROR' ? 'off' : 'wait';
  $('status-text').textContent = t.status[key] || key;
}

function tick() {
  if (!last || !last.expiresAt) { $('timer').hidden = true; return; }
  const now = Date.now() + clockSkew;
  const end = Date.parse(last.expiresAt);
  const left = Math.max(0, end - now);
  const total = last.paired ? 10 * 60000 : 5 * 60000;
  const s = Math.ceil(left / 1000);
  $('timer').hidden = false;
  $('timer-text').textContent = t.validFor(`${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`);
  $('bar-fill').style.transform = `scaleX(${Math.min(1, left / total)})`;
}

function render(state) {
  last = state;
  if (state) clockSkew = Date.parse(state.now) - Date.now();
  if (!state) {
    setStatus('OFF');
    renderCodes([]);
    $('empty').hidden = false; $('empty').className = 'empty warn'; $('empty').textContent = t.stopped;
    $('timer').hidden = true;
    return;
  }
  $('title').textContent = state.paired ? t.titlePaired : t.titleNew;
  $('lead').textContent = state.paired ? t.leadPaired : t.leadNew;
  setStatus(state.paired || state.state !== 'PAIRING' ? state.state : 'PAIRING');
  renderCodes(state.codes);
  const empty = $('empty');
  if (state.codes.length === 0) {
    empty.hidden = false;
    const noNet = state.expiresAt === null ? false : true;
    empty.className = noNet ? 'empty warn' : 'empty';
    empty.textContent = noNet ? t.noNetwork : t.generating;
  } else {
    empty.hidden = true;
  }
  $('fp-card').hidden = !state.fingerprint;
  $('fingerprint').textContent = state.fingerprint ? state.fingerprint.replaceAll('-', ' ') : '';
  $('hostname').textContent = state.hostname;
  tick();
}

async function poll() {
  try {
    const res = await fetch('state', { cache: 'no-store' });
    if (!res.ok) throw new Error(String(res.status));
    render(await res.json());
  } catch {
    render(null);
  }
}

applyStaticText();
$('title').textContent = t.titleNew;
$('lead').textContent = t.leadNew;
poll();
setInterval(poll, 2000);
setInterval(tick, 1000);
