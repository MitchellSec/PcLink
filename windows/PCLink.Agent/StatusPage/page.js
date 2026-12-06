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
    footer: 'O PC Link roda em segundo plano. O ícone dele fica na bandeja do Windows, perto do relógio: clique para abrir esta página, ou clique com o botão direito para parar. Fechar esta página não desliga nada.',
    phones: 'Celulares conectados',
    watching: 'Vendo este PC agora',
    online: 'Online agora',
    seen: (t) => `Visto ${t}`,
    ago: { now: 'agora', min: (n) => `há ${n} min`, h: (n) => `há ${n} h`, d: (n) => `há ${n} d` },
    tabConnect: 'Conectar',
    tabPhone: 'Celular',
    phoneEyebrow: 'Tela do celular',
    phoneIdleTitle: 'Veja o celular aqui',
    phoneIdleLead: 'No app PC Link, abra este PC e toque em Mostrar o celular no PC. A tela do celular aparece aqui. O PC só vê, não controla o celular.',
    phoneLiveLead: 'A tela do celular aparece aqui enquanto ele compartilhar. O PC só vê, não controla o celular.',
    phoneWaiting: 'Esperando a primeira imagem…',
    fullscreen: 'Tela cheia',
    stop: 'Parar',
    phonePrivacy: 'A imagem passa pelo seu servidor PC Link e não é gravada em lugar nenhum.',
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
    footer: 'PC Link runs in the background. Its icon is in the Windows notification area, next to the clock: click it to open this page, or right-click it to stop. Closing this page turns nothing off.',
    phones: 'Connected phones',
    watching: 'Watching this PC now',
    online: 'Online now',
    seen: (t) => `Seen ${t}`,
    ago: { now: 'just now', min: (n) => `${n} min ago`, h: (n) => `${n} h ago`, d: (n) => `${n} d ago` },
    tabConnect: 'Connect',
    tabPhone: 'Phone',
    phoneEyebrow: 'Phone screen',
    phoneIdleTitle: 'See your phone here',
    phoneIdleLead: 'In the PC Link app, open this PC and tap Show phone on PC. The phone’s screen shows up here. The PC only sees it; it does not control the phone.',
    phoneLiveLead: 'The phone’s screen shows here while it shares. The PC only sees it; it does not control the phone.',
    phoneWaiting: 'Waiting for the first picture…',
    fullscreen: 'Full screen',
    stop: 'Stop',
    phonePrivacy: 'The picture goes through your PC Link server and is not recorded anywhere.',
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

function ago(iso) {
  const m = Math.floor((Date.now() + clockSkew - Date.parse(iso)) / 60000);
  if (m < 1) return t.ago.now;
  if (m < 60) return t.ago.min(m);
  if (m < 48 * 60) return t.ago.h(Math.floor(m / 60));
  return t.ago.d(Math.floor(m / 1440));
}

function renderPhones(phones) {
  const card = $('phones-card');
  if (!phones || phones.length === 0) { card.hidden = true; return; }
  card.hidden = false;
  const list = $('phones');
  list.replaceChildren();
  for (const p of phones) {
    const li = document.createElement('li');
    li.className = 'phone';
    li.dataset.online = String(p.online);
    li.dataset.watching = String(p.watching);
    const dot = document.createElement('span'); dot.className = 'dot';
    const name = document.createElement('span'); name.className = 'phone-name'; name.textContent = p.name;
    const meta = document.createElement('span'); meta.className = 'phone-meta';
    meta.textContent = p.watching ? t.watching : p.online ? t.online : t.seen(ago(p.lastActiveAt));
    li.append(dot, name, meta);
    list.append(li);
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
    renderPhones(null);
    $('empty').hidden = false; $('empty').className = 'empty warn'; $('empty').textContent = t.stopped;
    $('timer').hidden = true;
    return;
  }
  $('title').textContent = state.paired ? t.titlePaired : t.titleNew;
  $('lead').textContent = state.paired ? t.leadPaired : t.leadNew;
  setStatus(state.paired || state.state !== 'PAIRING' ? state.state : 'PAIRING');
  renderCodes(state.codes);
  renderPhones(state.phones);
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
  renderPhoneScreen(state.phoneScreen);
  tick();
}

// ---------- Phone tab (0.11.0): the phone's screen, view only ----------
let tab = 'connect';
let phoneActive = false;
let phoneSeq = 0;
let phoneUrl = null;
let phoneLoop = false;
let fpsTimes = [];       // arrival times of the last second's frames

function showTab(name) {
  tab = name;
  for (const n of ['connect', 'phone']) {
    $('tab-' + n).hidden = n !== name;
    $('tab-btn-' + n).setAttribute('aria-selected', String(n === name));
  }
}

function renderPhoneScreen(ps) {
  const active = !!(ps && ps.active);
  if (active && !phoneActive) { phoneSeq = 0; showTab('phone'); }
  phoneActive = active;
  $('phone-live').hidden = !active;
  $('phone-title').textContent = active ? ps.phoneName : t.phoneIdleTitle;
  $('phone-lead').textContent = active ? (ps.seq > 0 ? t.phoneLiveLead : t.phoneWaiting) : t.phoneIdleLead;
  $('screen-card').hidden = !active;
  if (!active) { fpsTimes = []; $('phone-fps').hidden = true; }
  if (!active && phoneUrl) { URL.revokeObjectURL(phoneUrl); phoneUrl = null; $('phone-img').removeAttribute('src'); $('phone-img').hidden = true; }
  if (active && !phoneLoop) pullPhone();
}

async function pullPhone() {
  phoneLoop = true;
  try {
    while (phoneActive) {
      let res;
      try { res = await fetch('phone/frame?after=' + phoneSeq, { cache: 'no-store' }); } catch { await new Promise((r) => setTimeout(r, 1000)); continue; }
      if (res.status !== 200) { if (res.status !== 204) await new Promise((r) => setTimeout(r, 1000)); continue; }
      phoneSeq = Number(res.headers.get('X-Frame-Seq')) || phoneSeq + 1;
      const blob = await res.blob();
      if (!phoneActive) break;
      const url = URL.createObjectURL(blob);
      const img = $('phone-img');
      img.src = url;
      img.hidden = false;
      if (phoneUrl) URL.revokeObjectURL(phoneUrl);
      phoneUrl = url;
      const now = performance.now();
      fpsTimes.push(now);
      while (fpsTimes.length && now - fpsTimes[0] > 1000) fpsTimes.shift();
      $('phone-fps').hidden = false;
      $('phone-fps').textContent = fpsTimes.length + ' FPS';
      $('phone-lead').textContent = t.phoneLiveLead;
    }
  } finally {
    phoneLoop = false;
  }
}

$('tab-btn-connect').addEventListener('click', () => showTab('connect'));
$('tab-btn-phone').addEventListener('click', () => showTab('phone'));
$('phone-stop').addEventListener('click', async () => {
  try { await fetch('phone/stop', { method: 'POST', cache: 'no-store' }); } catch { /* the next poll shows the state */ }
  poll();
});
$('phone-full').addEventListener('click', () => { $('screen').requestFullscreen?.().catch(() => {}); });
$('screen').addEventListener('dblclick', () => {
  if (document.fullscreenElement) document.exitFullscreen(); else $('screen').requestFullscreen?.().catch(() => {});
});

async function poll() {
  try {
    const res = await fetch('state', { cache: 'no-store' });
    if (!res.ok) throw new Error(String(res.status));
    render(await res.json());
  } catch {
    render(null);
    renderPhoneScreen(null);
  }
}

applyStaticText();
$('title').textContent = t.titleNew;
$('lead').textContent = t.leadNew;
poll();
setInterval(poll, 2000);
setInterval(tick, 1000);
