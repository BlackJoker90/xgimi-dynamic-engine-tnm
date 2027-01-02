'use strict';
/* The page of the Dynamic Engine. It keeps reading the state from the projector and shows only what that reports. */

const $ = id => document.getElementById(id);
const NB = '\u00a0';
const SVG = 'http://www.w3.org/2000/svg';
const number = (v, digits = 0) => v.toLocaleString(GERMAN ? 'de-DE' : 'en-GB', { minimumFractionDigits: digits, maximumFractionDigits: digits });
const percent = (v, digits = v > 0 && v < 9.95 ? 1 : 0) => number(v, digits) + (GERMAN ? NB : '') + '%';
const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');

function el(name, props = {}, ...children) {
  const e = document.createElement(name);
  for (const [k, v] of Object.entries(props)) {
    if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
    else if (v === true) e.setAttribute(k, '');
    else if (v !== false && v != null) e.setAttribute(k, v);
  }
  e.append(...children.filter(k => k != null));
  return e;
}
function svg(name, props = {}, ...children) {
  const e = document.createElementNS(SVG, name);
  for (const [k, v] of Object.entries(props)) e.setAttribute(k, v);
  e.append(...children);
  return e;
}
const icon = (id, className) => {
  const s = svg('svg', { class: className, 'aria-hidden': 'true' }, svg('use', { href: '#' + id }));
  return s;
};
/** Sets a text only when it changes: otherwise a screen reader would read it out again at every poll. */
function text(e, value) { if (e.textContent !== value) e.textContent = value; }

/* ---------- Connection ---------- */

let tele = null;             // latest telemetry
let settings = null;         // saved settings
let settingsRevision = -1;   // revision that `settings` belongs to
let run = null;              // since when the app has been running, how it last ended, and its log
let lookahead = null;        // loaded film lookahead library & active lock
let failures = 0;            // failed polls in a row
let timer = 0;

class ApiError extends Error {
  constructor(message, status) { super(message); this.status = status; }
}

async function api(path, content, timeout = 5000) {
  const controller = new AbortController();
  const time = setTimeout(() => controller.abort(), timeout);
  try {
    const response = await fetch(path, content === undefined ? { signal: controller.signal } : {
      method: 'POST', signal: controller.signal,
      headers: { 'Content-Type': content instanceof Blob ? 'application/octet-stream' : 'application/json' },
      body: content instanceof Blob ? content : JSON.stringify(content),
    });
    const data = await response.json().catch(() => ({}));
    if (response.status === 401) showSignIn(true);
    if (!response.ok) throw new ApiError(data.error ? trMessage(data.error) : tr('Error {0}', response.status), response.status);
    return data;
  } catch (e) {
    if (e instanceof ApiError) throw e;
    throw new ApiError(tr('The projector is not answering.'), 0);
  } finally {
    clearTimeout(time);
  }
}

async function poll() {
  clearTimeout(timer);
  if (document.hidden) return;
  let fresh = false;
  try {
    const t = await api('/api/telemetry');
    if (!settings || t.configRevision !== settingsRevision || t.since !== run.since) {
      const s = await api('/api/status');
      settings = s.settings;
      run = s.run;
      settingsRevision = t.configRevision;
      showVersion(s.version);
    }
    failures = 0;
    tele = t;
    fresh = true;
  } catch (e) {
    if (e.status !== 401 && ++failures >= 2) offline();
  }
  clearTimeout(timer);
  timer = setTimeout(poll, $('sign-in').hidden ? (view === 'control' ? 250 : 600) : 3000);
  if (fresh) {
    showSignIn(false);
    draw();
    if (view === 'settings' && !lookahead) loadLookahead();
  }
}
document.addEventListener('visibilitychange', poll);

function offline() {
  text($('offline'), tr('The projector is not answering. Is it on and in the same Wi-Fi?'));
  $('offline').hidden = false;
  $('switch').disabled = true;
  $('switch').setAttribute('data-neither', '');
  text($('state'), tr('No connection'));
  text($('state-text'), tr('I will keep trying.'));
  for (const id of ['notices', 'confirmation']) { $(id).replaceChildren(); $(id).dataset.state = ''; }
  if (tele) drawEffect('off', null);
}

function showSignIn(needed) {
  if ($('sign-in').hidden === !needed) return;
  $('sign-in').hidden = !needed;
  document.body.classList.toggle('locked', needed);
  showView();
  if (needed) $('pin').focus();
}
$('sign-in').addEventListener('submit', async e => {
  e.preventDefault();
  text($('pin-error'), '');
  try {
    await api('/api/login', { pin: $('pin').value });
    $('pin').value = '';
    poll();
  } catch (f) {
    text($('pin-error'), f.status === 401 ? tr('That PIN is not correct.')
      : f.status === 429 ? tr('Too many attempts. Wait a minute.') : f.message);
    $('pin').select();
  }
});

/* ---------- Views ---------- */

const VIEWS = ['control', 'settings', 'calibrate'];
let view = 'control';

function showView() {
  const wanted = location.hash.slice(1) || (location.pathname === '/calibrate' ? 'calibrate' : 'control');
  view = VIEWS.includes(wanted) ? wanted : 'control';
  VIEWS.forEach((name, i) => {
    $('v-' + name).hidden = name !== view || !$('sign-in').hidden;
    const link = document.querySelector(`nav a[href="#${name}"]`);
    if (name === view) { link.setAttribute('aria-current', 'page'); link.parentElement.style.setProperty('--i', i); }
    else link.removeAttribute('aria-current');
  });
}
addEventListener('hashchange', () => {
  showView();
  scrollTo(0, 0);
  if (view === 'settings') loadLookahead();
  if (tele && settings) draw();
  poll();
});

function draw() {
  $('offline').hidden = true;
  drawControl();
  drawSettings();
  drawLookahead();
  drawHistory();
  drawCalibrate();
}

/* ---------- Control: the switch ---------- */

let target = null;     // { on, revision, since } until the projector has confirmed the switch
let sending = false;
let switchError = '';
let errorAt = '';    // state in which the error happened; once that changes, the message is out of date

const isOnOrOff = () => tele.mode === 'dynamics' || tele.mode === 'reference';
/** The app is running and reaches the laser. Before that it knows neither level nor ceiling. */
const ready = () => tele.running && tele.halDisplayReady;

async function switchTo(on) {
  target = { on, revision: null, since: performance.now() };
  switchError = '';
  drawControl();
  if (sending) return;  // The running loop sends the latest request afterwards
  sending = true;
  while (target && target.revision === null) {
    const request = target;
    try {
      request.revision = (await api('/api/dynamics', { on: request.on })).revision;
    } catch (e) {
      if (target === request) { target = null; switchError = e.message; }
    }
  }
  sending = false;
  poll();
}
$('switch').addEventListener('click', e => {
  const button = $('switch'), middle = button.getBoundingClientRect().left + button.offsetWidth / 2;
  // When neither On nor Off is active, the tapped half counts. Otherwise every tap switches over, without looking.
  if (button.hasAttribute('data-neither') && e.detail) switchTo(e.clientX > middle);
  else switchTo(button.getAttribute('aria-checked') !== 'true');
});

function checkTarget() {
  const state = tele.mode + tele.written;
  if (!switchError) errorAt = state;
  else if (errorAt !== state) switchError = '';
  if (!target || target.revision === null) return;
  if (tele.revision >= target.revision && tele.mode === (target.on ? 'dynamics' : 'reference') && tele.written) target = null;
  else if (performance.now() - target.since > 8000) {
    target = null;
    switchError = tr('The projector did not confirm the switch. Try again.');
  }
}

const STATE_TEXTS = {
  dynamics: [tr('Dynamic dimming is on'), tr('The laser follows the picture. Dark scenes get a deeper black, and the picture curve makes up for the rest.')],
  reference: [tr('Dynamic dimming is off'), tr('Full laser, no correction: this is your picture without dimming. XGIMI’s DBLE stays off.')],
  stock: [tr('XGIMI mode is running'), tr('XGIMI’s DBLE and tone mapping were switched on from the expert page.')],
  measure: [tr('Measuring'), tr('The laser is held in place. Tap Off or On when you are done.')],
  start: [tr('Starting'), tr('The app is connecting to the laser and the picture curve.')],
  off: [tr('App is idle'), tr('The projector runs as it does without the app. Switch on to compare.')],
};

function currentState() {
  if (target) return target.on ? (tele.running ? 'dynamics' : 'start') : 'reference';
  return tele.mode !== 'off' ? tele.mode : settings.enabled && !tele.lastError ? 'start' : 'off';
}

function drawControl() {
  if (!tele || !settings) return;
  checkTarget();
  const current = currentState();
  const on = target ? target.on : tele.mode === 'dynamics';
  text($('state'), STATE_TEXTS[current][0]);
  text($('state-text'), STATE_TEXTS[current][1]);
  $('switch').disabled = false;
  $('switch').setAttribute('aria-checked', on);
  $('switch').toggleAttribute('data-neither', current === 'stock' || current === 'measure');
  const row = $('confirmation');
  const state = switchError ? 'error' : target || current === 'start' ? 'waiting' : !isOnOrOff() ? '' : tele.written ? 'ok' : 'open';
  if (row.dataset.state !== state + switchError) {
    row.dataset.state = state + switchError;
    row.replaceChildren(...{
      error: [icon('i-cross', 'cross'), el('span', { class: 'error' }, switchError)],
      waiting: [el('span', { class: 'waiting' }), tr('Switching')],
      open: [el('span', { class: 'waiting' }), tr('Waiting for the projector to confirm')],
      ok: [icon('i-check', 'check'), tr('Confirmed by the projector')],
      '': [],
    }[state]);
  }
  $('tip').hidden = tele.kept && !tele.remoteKey;
  if ($('tip').dataset.kept !== String(tele.kept)) {
    $('tip').dataset.kept = tele.kept;
    $('tip').className = tele.kept ? 'tip' : 'tip notice';
    $('tip').replaceChildren(...tele.kept ? [tr('The remote works too: press Mute twice quickly.')]
      : [el('strong', {}, tr('The app does not stay on yet')), el('span', {}, tr('The projector closes it soon after you leave it. Its start screen there says how to keep it on.')),
        el('a', { href: 'https://github.com/BlackJoker90/xgimi-dynamic-engine-tnm/blob/main/' + (GERMAN ? 'README.de.md#installieren' : 'README.md#install'), rel: 'noreferrer' }, tr('Open the instructions'))]);
  }
  drawNotices();
  drawLookaheadCard();
  drawEffect(current, ready() && tele.lightPct >= 0 ? tele.lightPct : null);
}

const clockText = s => {
  const sec = Math.max(0, Math.floor(s || 0));
  const h = Math.floor(sec / 3600), m = Math.floor((sec % 3600) / 60), r = sec % 60;
  const pad = v => String(v).padStart(2, '0');
  return h > 0 ? `${h}:${pad(m)}:${pad(r)}` : `${m}:${pad(r)}`;
};

function drawLookaheadCard() {
  const card = $('lookahead-card');
  const active = tele.mode === 'dynamics' && tele.lookaheadFilm;
  card.hidden = !active;
  if (!active) return;
  const paused = Boolean(tele.lookaheadPaused);
  if (paused) card.dataset.paused = '1'; else delete card.dataset.paused;
  const badge = $('lookahead-badge');
  const bKey = paused ? 'paused' : 'active';
  if (badge.dataset.state !== bKey) {
    badge.dataset.state = bKey;
    badge.replaceChildren(
      icon(paused ? 'i-pause' : 'i-check', paused ? 'i' : 'check'),
      el('span', {}, paused ? tr('Paused') : tr('Film lookahead active'))
    );
  }
  text($('lookahead-title'), tele.lookaheadFilm);
  text($('lookahead-time'), tele.lookaheadDurationSec > 0
    ? `${clockText(tele.lookaheadPosSec)} / ${clockText(tele.lookaheadDurationSec)}`
    : clockText(tele.lookaheadPosSec));
  const pLink = $('lookahead-poster-link');
  const nasBase = ((settings && settings.lookaheadNasUrl) || '').replace(/\/+$/, '');
  if (pLink) {
    if (nasBase) {
      pLink.href = nasBase + '/posters?q=' + encodeURIComponent(tele.lookaheadFilm);
      text(pLink, tr('Change poster'));
      pLink.hidden = false;
    } else {
      pLink.hidden = true;
    }
  }
  const img = $('lookahead-cover');
  if (tele.lookaheadHasCover) {
    const key = tele.lookaheadFilm;
    if (img.dataset.film !== key) {
      img.dataset.film = key;
      img.src = '/api/lookahead/cover?name=' + encodeURIComponent(key);
    }
    img.hidden = false;
  } else {
    img.hidden = true;
    img.dataset.film = '';
  }
}

const notApplied = () => tr('Your calibration does not apply right now: {0}.', trMessage(tele.calibrationState.replace(/^not active: /, '')));

/** For buttons in the notices: if the action fails, the reason appears below the switch. */
async function attempt(action) {
  try { await action(); } catch (e) { switchError = e.message; drawControl(); }
}

/* Notices: only what distorts the comparison right now, the most important first, two at most. */
const NOTICES = [
  { id: 'ended', when: () => run.end && localStorage.getItem('end-seen') !== String(run.end.time),
    title: tr('The app had been closed'), text: () => lastEnd() + (run.end.crash && !settings.enabled ? ' ' + tr('Dimming stays off until you switch it on.') : ''),
    button: tr('Show details'), action: showHistory },
  { id: 'crash', when: () => !target && settings.enabled && !tele.running && tele.lastError,
    title: tr('The app ran into a problem'), text: () => tr('The projector carries on with its normal picture. Message: {0}', tele.lastError),
    button: tr('Restart'), action: () => switchTo(true) },
  { id: 'measuring', when: () => tele.mode === 'measure',
    title: tr('The laser is held for measuring'), text: () => tr('It is at level {0}.', tele.measure ? tele.measure.laser : tele.laser),
    button: tr('Stop measuring'), action: () => attempt(async () => { await api('/api/measure', { off: true }); poll(); }) },
  { id: 'services', when: () => isOnOrOff() && !(tele.halDisplayReady && tele.halLutReady),
    title: tr('Laser and picture curve do not answer'), text: () => tr('The app keeps trying. If this goes on, restart the projector.') },
  { id: 'xgimi', when: () => tele.mode === 'stock',
    title: tr('This is not a neutral comparison'), text: () => tr('XGIMI’s DBLE shifts the colour on this projector.'),
    button: tr('Leave XGIMI mode'), action: () => switchTo(true) },
  { id: 'capture', when: () => tele.mode === 'dynamics' && ready() && !tele.vssOpen,
    title: tr('No access to the picture'), text: () => tr('Often it is the copy protection of the source. Until then the laser stays at full power, and On and Off look the same. The app asks again less and less often. Switch off and on to try at once.') },
  { id: 'dble', when: () => isOnOrOff() && (tele.nativeDble === 1 || tele.nativeDble === 3),
    title: tr('XGIMI’s DBLE is still on'), text: () => tr('Switch it off in the projector’s picture menu. Otherwise two kinds of dimming work against each other.') },
  { id: 'hdr', when: () => isOnOrOff() && tele.hdr,
    title: tr('The signal is HDR'), text: () => tr('Your calibration is for SDR. With HDR the laser stays at full power.') },
  { id: 'status', when: () => isOnOrOff() && settings.hudEnabled,
    title: tr('The status line is in the picture'), text: () => tr('It gets in the way when you compare.'),
    button: tr('Hide'), action: () => attempt(() => save({ hudEnabled: false })) },
  { id: 'calibration', when: () => isOnOrOff() && ready() && !tele.hdr && tele.calibrationState !== 'active',
    title: tr('Dimming is much more precise with a calibration'), text: () => !settings.sdrLutCompensationEnabled
      ? notApplied() + ' ' + tr('Until then the laser stays at full power.')
      : settings.laserCalibration.trim() ? notApplied() + ' ' + tr('Until then the app estimates the light from the currents of your laser.')
      : tr('Right now the app estimates the light of each level from the currents of your laser. That comes close, but it is not measured: grey can turn out slightly too bright or too dark, and white can shift in colour. Measure the laser once with a probe, then it fits your projector.'),
    button: tr('Go to calibration'), action: () => { location.hash = 'calibrate'; } },
];

function drawNotices() {
  const open = NOTICES.filter(h => h.when()).slice(0, 2);
  const box = $('notices');
  const key = open.map(h => h.id).join();
  if (box.dataset.state !== key) {
    box.dataset.state = key;
    box.replaceChildren(...open.map(h => el('div', { class: 'notice' },
      el('strong', {}, h.title), el('p'),
      h.button ? el('button', { class: 'button', type: 'button', onclick: h.action }, h.button) : null)));
  }
  open.forEach((h, i) => text(box.children[i].querySelector('p'), h.text()));
}

/* ---------- When the app was gone ---------- */

const moment = (ms, seconds) => new Date(ms).toLocaleString(GERMAN ? 'de-DE' : 'en-GB',
  { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', second: seconds ? '2-digit' : undefined });
const lastEnd = () => `${moment(run.end.time)}. ${trMessage(run.end.text)}`;

function showHistory() {
  localStorage.setItem('end-seen', run.end.time);
  $('history').open = true;
  addEventListener('hashchange', () => $('t-history').scrollIntoView(), { once: true }); // after the view has changed
  location.hash = 'settings';
}

// Between two starts the log only changes on the projector, so it is read when someone looks at it
$('history').addEventListener('toggle', async () => {
  if (!$('history').open) return;
  try { run = (await api('/api/status')).run; drawHistory(); } catch { /* the next poll reports it */ }
});

function drawHistory() {
  text($('history-state'), tr('The app has been running since {0}.', moment(run.since)) + ' '
    + (run.end ? tr('Last time it was closed: {0}', lastEnd()) : tr('No unexpected end is known.')) + ' '
    + (tele.kept ? tr('It stays on, also when you leave it.') : tr('It does not stay on yet: its start screen on the projector says how to keep it on.')));
  const key = run.log.length + ' ' + (run.log[0] || '');
  if ($('log').dataset.key === key) return;
  $('log').dataset.key = key;
  $('log').replaceChildren(...run.log.map(([ms, line]) => el('li', {}, `${moment(ms, true)}  ${line}`)));
}

/* ---------- Control: the effect ---------- */

const STEPS = 21;
const grey = v => { const g = Math.round(Math.max(0, Math.min(255, v))); return `rgb(${g} ${g} ${g})`; };
/** Light left, 0..1, as a visible grey. True to scale it would be black on a phone, so it is drawn much brighter. */
const blackGrey = light => light <= 0 ? 0 : 6 + 44 * Math.sqrt(light);

function buildSteps(e, width, height, bar, steps) {
  e.append(svg('rect', { width, height, class: 'black' }));
  for (let i = 0; i < steps; i++) {
    e.append(svg('rect', { x: i * width / steps, y: bar, width: width / steps + .5, height: height - 2 * bar }));
  }
}
function paintSteps(e, light) {
  const floor = blackGrey(light);
  const [background, ...steps] = e.querySelectorAll('rect');
  background.style.fill = grey(floor);
  steps.forEach((r, i) => { r.style.fill = grey(Math.hypot(floor, 238 * i / (steps.length - 1))); });
}
buildSteps($('steps'), 420, 236, 30, STEPS);

let shown = null;   // number on the page right now
let counting = 0;
function countTo(next) {
  cancelAnimationFrame(counting);
  if (next === null) { shown = null; text($('light'), '–'); return; }
  const from = shown === null || reducedMotion.matches ? next : shown, start = performance.now();
  const step = current => {
    const q = Math.min(1, (current - start) / 240);
    shown = from + (next - from) * (1 - (1 - q) ** 3);
    text($('light'), percent(shown));
    if (q < 1) counting = requestAnimationFrame(step);
  };
  step(from === next ? start + 240 : start);
}

const trace = [];
let lightTarget;

function drawEffect(current, light) {
  if (light !== lightTarget) {
    lightTarget = light;
    countTo(light);
    paintSteps($('steps'), light === null ? 1 : light / 100);
    document.querySelector('.scale').classList.toggle('empty', light === null);
    if (light !== null) document.querySelector('.scale').style.setProperty('--x', light / 100);
  }
  const laSuffix = tele.mode === 'dynamics' && tele.lookaheadFilm ? ' · ' + tr('Lookahead: {0}', tele.lookaheadFilm) : '';
  text($('light-source'), light === null
    ? (current === 'stock' ? tr('Unknown while DBLE controls the laser') : tele.running ? tr('Unknown while the laser does not answer') : tr('Shown as soon as the app is running'))
    : tele.blanked ? tr('Laser off, the whole picture is black')
    : (tele.lightMeasured ? tr('from your calibration') : tr('estimated from the laser level')) + laSuffix);
  text($('reading-laser'), ready() ? (tele.blanked ? tr('off') : tr('{0} of {1}', tele.laser, tele.ceil)) : '–');
  text($('reading-peak'), tele.running && tele.vssOpen ? percent(tele.maxRgb / 2.55, 0) : '–');
  text($('reading-colour'), !ready() ? '–' : tele.calibrationState !== 'active' ? (settings.laserCalibration.trim() ? tr('not active') : tr('missing')) : tele.mode === 'dynamics' ? tr('active') : tr('standby'));

  const now = performance.now();
  trace.push({ time: now, light, off: tele.mode !== 'dynamics' });
  while (trace.length > 2 && trace[1].time < now - 60000) trace.shift();
  const x = p => Math.max(0, 600 - (now - p.time) / 100), y = p => 95 - .94 * p.light;
  let path = '', open = false;
  const areas = [];
  trace.forEach((p, i) => {
    const end = i + 1 < trace.length ? x(trace[i + 1]) : 600;
    if (p.light === null) { open = false; return; }
    path += `${open ? 'V' + y(p).toFixed(1) : 'M' + x(p).toFixed(1) + ' ' + y(p).toFixed(1)}H${end.toFixed(1)}`;
    open = true;
    if (!p.off) return;
    const last = areas[areas.length - 1];
    if (last && last.to >= x(p) - .01) last.to = end;
    else areas.push({ from: x(p), to: end });
  });
  $('trace').replaceChildren(
    ...areas.map(f => svg('rect', { x: f.from.toFixed(1), y: 0, width: (f.to - f.from).toFixed(1), height: 96 })),
    svg('path', { d: path }));
}

/* ---------- Settings ---------- */

const table = () => settings.laserCalibrationTable;   // [level, R %, G %, B %, light %]
/** Light left in percent at this lowest laser level, or null as long as the app does not report it. */
const lightLeft = level => tele.floorLight[level] ?? null;
const sdrOnly = () => tele.hdr ? ' ' + tr('The signal is HDR right now, so the laser stays at full power.') : '';

const FRAME = { viewBox: '0 0 160 90', 'aria-hidden': 'true' };
const rect = (x, y, width, height, fill) => svg('rect', { x, y, width: width, height: height, style: 'fill:' + fill });

const CONTROLS = [
  { field: 'sdrDimmingFloor', title: tr('Deepest black'), options: [[100, tr('Gentle')], [50, tr('Medium')], [25, tr('Deep')], [3, tr('Max')]], recommended: 25,
    below: v => { const r = lightLeft(v); return r === null ? tr('Level {0}', v) : tr('{0} light', percent(r)); },
    text: v => ({
      100: tr('The laser dims only a little. Black gets slightly darker.'),
      50: tr('The laser may dim clearly in dark scenes.'),
      25: tr('The laser may dim far down in dark scenes for a deep black.'),
      3: tr('The laser may dim to its lowest hardware level in dark scenes. This gives the deepest black.'),
    }[v] || tr('Set to level {0} on the expert page.', v))
      + (lightLeft(v) !== null && !tele.lightMeasured ? ' ' + tr('The percentages are estimates until you have calibrated.') : '')
      + (tele.calibrationState === 'active' && table()[0][0] > v ? ' ' + tr('Your calibration only goes down to level {0}, so the laser goes no lower.', table()[0][0]) : '') + sdrOnly(),
    picture: { build() { const b = svg('svg', FRAME); buildSteps(b, 160, 90, 14, 8); return b; },
      show(b, v) { const r = lightLeft(v); paintSteps(b, (r ?? v / 3) / 100); } } },
  { field: 'fftbEnabled', title: tr('Laser off on a black picture'), recommended: true, toggle: true,
    text: v => v ? tr('When the whole picture is black, the laser switches off. As soon as there is something to see, it is back.')
      : tr('The laser stays on even when the whole picture is black. A dark grey remains.'),
    picture: { build() { return svg('svg', FRAME, rect(0, 0, 160, 90, '#000')); },
      show(b, v) { b.firstChild.style.fill = v ? '#000' : grey(34); } } },
  { field: 'subtitleMaskPct', title: tr('Leave out subtitles'), recommended: 14, toggle: true, on: 14, off: 0,
    text: v => v ? tr('The bottom {0} of the picture does not count. White subtitles then do not raise the laser.', percent(v))
      : tr('The whole picture counts. Every white subtitle raises the laser, and black turns greyer.'),
    picture: { build() { return svg('svg', FRAME, rect(0, 0, 160, 90, grey(20)), rect(0, 11, 160, 68, '#2b2b2b'), rect(40, 28, 30, 51, '#3d3d3d'),
        rect(48, 81, 64, 4, '#f7f7f6'), svg('g', { class: 'mask' }, svg('path', { d: 'M0 77H160', stroke: '#f7f7f6', 'stroke-width': 1, 'stroke-dasharray': '4 3' }))); },
      show(b, v) { b.querySelector('.mask').style.opacity = v ? 1 : 0; b.firstChild.style.fill = grey(v ? 12 : 40); } } },
  { field: 'hudEnabled', title: tr('Status line in the picture'), recommended: false, toggle: true,
    text: v => v ? tr('Readings are shown at the top of the screen. Better off when you compare or measure.')
      : tr('The app shows nothing on the screen.'),
    picture: { build() { return svg('svg', FRAME, rect(0, 0, 160, 90, grey(12)), rect(0, 11, 160, 68, '#6c6c6c'), rect(26, 32, 34, 47, '#4e4e4e'),
        svg('g', { class: 'line' }, rect(8, 5, 26, 3, '#f7f7f6'), rect(38, 5, 40, 3, '#b4b5b6'), rect(82, 5, 22, 3, '#b4b5b6'))); },
      show(b, v) { b.querySelector('.line').style.opacity = v ? 1 : 0; } } },
];

function buildControls() {
  $('controls').append(...CONTROLS.map(r => {
    r.message = el('p', { class: 'error', role: 'alert' });
    r.sentence = el('p', { id: 'text-' + r.field });
    r.svg = r.picture.build();
    r.svg.classList.add('picture');
    const title = 'title-' + r.field;
    if (r.toggle) {
      r.control = el('button', { class: 'toggle', type: 'button', role: 'switch', 'aria-labelledby': title, 'aria-describedby': 'text-' + r.field,
        onclick: () => choose(r, r.control.getAttribute('aria-checked') === 'true' ? r.off ?? false : r.on ?? true) }, el('span'), el('i'));
    } else {
      r.control = el('div', { class: 'segmented', role: 'radiogroup', 'aria-labelledby': title, 'aria-describedby': 'text-' + r.field },
        ...r.options.map(([v, name]) => el('button', { type: 'button', role: 'radio', onclick: () => choose(r, v) }, name, el('small'))));
      r.control.style.setProperty('--n', r.options.length);
      arrowKeys(r.control);
    }
    r.row = el('div', { class: 'row' }, el('div', {}, el('h2', { id: title }, r.title), r.sentence), r.svg, el('div', { class: 'input' }, r.control, r.note = el('p', { class: 'quiet' })), r.message);
    return r.row;
  }));
}

/** The arrow keys move within a choice, Tab leaves it. */
function arrowKeys(group) {
  group.addEventListener('keydown', e => {
    const direction = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[e.key];
    if (!direction) return;
    e.preventDefault();
    const buttons = [...group.children].filter(k => !k.disabled);
    const next = buttons[(buttons.indexOf(document.activeElement) + direction + buttons.length) % buttons.length];
    next.focus();
    next.click();
  });
}
function mark(group, index) {
  group.classList.toggle('custom', index < 0);
  if (index >= 0) group.style.setProperty('--i', index);
  [...group.children].forEach((k, i) => {
    k.setAttribute('aria-checked', i === index);
    k.tabIndex = i === Math.max(0, index) ? 0 : -1;
  });
}

async function save(changes) {
  const s = await api('/api/config', changes);
  settings = s.settings;
  draw();
}

async function choose(r, value) {
  const before = settings[r.field];
  text(r.message, '');
  settings = { ...settings, [r.field]: value };
  drawSettings();
  try {
    await save({ [r.field]: value });
  } catch (e) {
    settings = { ...settings, [r.field]: before };
    drawSettings();
    text(r.message, tr('Not saved. {0}', e.message));
  }
}

function drawSettings() {
  if (!tele || !settings) return;
  for (const r of CONTROLS) {
    const v = settings[r.field];
    text(r.sentence, r.text(v));
    if (r.toggle) {
      const on = !!v;
      r.control.setAttribute('aria-checked', on);
      text(r.control.firstChild, on ? tr('On') : tr('Off'));
    } else {
      mark(r.control, r.options.findIndex(w => w[0] === v));
      r.options.forEach(([w], i) => text(r.control.children[i].lastChild, r.below(w)));
    }
    text(r.note, v === r.recommended ? '' : tr('Recommended: {0}', r.toggle ? (r.recommended ? tr('On') : tr('Off')) : r.options.find(w => w[0] === r.recommended)[1]));
    const pictureValue = v + '|' + (r.field === 'sdrDimmingFloor' ? lightLeft(v) : '');
    if (r.pictureValue !== pictureValue) {
      r.picture.show(r.svg, v);
      r.pictureValue = pictureValue;
    }
  }
  const different = CONTROLS.filter(r => settings[r.field] !== r.recommended).length;
  $('recommended').disabled = !different;
  text($('recommended-state'), different ? tr('Resets the controls above. Your calibration and the PIN stay.') : tr('All controls are at their recommended values.'));
  const hasPin = settings.webUiPinEnabled;
  text($('pin-state'), hasPin ? tr('This page asks for your PIN.') : tr('Without a PIN, anyone in your Wi-Fi can open this page and switch things.'));
  $('pin-off').hidden = !hasPin;
  text(document.querySelector('#pin-form .button'), hasPin ? tr('Change PIN') : tr('Turn PIN on'));
}

$('recommended').addEventListener('click', async () => {
  text($('recommended-error'), '');
  try { await save(Object.fromEntries(CONTROLS.map(r => [r.field, r.recommended]))); }
  catch (e) { text($('recommended-error'), tr('Not saved. {0}', e.message)); }
});

$('pin-form').addEventListener('submit', async e => {
  e.preventDefault();
  const field = $('new-pin'), valid = /^[0-9]{4,8}$/.test(field.value);
  field.setAttribute('aria-invalid', !valid);
  text($('new-pin-error'), valid ? '' : tr('The PIN needs 4 to 8 digits.'));
  if (!valid) { field.focus(); return; }
  await setPin({ enabled: true, pin: field.value });
  field.value = '';
});
$('pin-off').addEventListener('click', () => setPin({ enabled: false }));
async function setPin(content) {
  try { settings = (await api('/api/pin', content)).settings; draw(); }
  catch (e) { text($('new-pin-error'), e.message); }
}

/* ---------- Film lookahead (NAS) ---------- */

async function loadLookahead() {
  try {
    lookahead = await api('/api/lookahead');
    drawLookahead();
  } catch { /* next visit or action retries */ }
}

function drawLookahead() {
  const nasInput = $('nas-url');
  if (settings) {
    const saved = settings.lookaheadNasUrl || '';
    if (nasInput.dataset.synced !== saved && document.activeElement !== nasInput) {
      nasInput.value = saved;
      nasInput.dataset.synced = saved;
    }
  }
  if (!lookahead) return;
  const films = lookahead.films || [];
  const activeName = (tele && tele.lookaheadFilm) || (lookahead.locked ? lookahead.filmName : '');
  const savedUrl = (settings && settings.lookaheadNasUrl) || '';
  const base = films.length
    ? tr('Saved film maps: {0}.', films.length)
    : tr('With a pre-scanned film map from your NAS, the laser glides ahead of bright cuts with deeper black and steadier grey.');
  text($('lookahead-state'), activeName ? base + ' ' + tr('Active right now: {0}.', activeName) : base);

  const badge = $('nas-status');
  const postersBtn = $('nas-posters-link');
  if (postersBtn) {
    const nasBase = savedUrl.replace(/\/+$/, '');
    if (nasBase) {
      postersBtn.href = nasBase + '/posters';
      text(postersBtn, tr('Manage posters'));
      postersBtn.hidden = false;
    } else {
      postersBtn.hidden = true;
    }
  }
  if (!savedUrl) {
    badge.hidden = true;
    badge.dataset.key = '';
  } else {
    const raw = lookahead.nasStatus || '';
    let state = 'checking';
    let label = tr('Checking NAS connection…');
    if (raw.startsWith('OK')) {
      state = 'ok';
      const m = raw.match(/\((\d+)\s+films?\)/);
      label = m ? tr('NAS connected · {0} films', m[1]) : tr('NAS connected');
    } else if (raw && raw !== 'connecting...') {
      state = 'error';
      label = tr('NAS not reachable: {0}', raw.replace(/^Error:\s*/, ''));
    }
    const bKey = `${state}|${label}`;
    badge.hidden = false;
    if (badge.dataset.key !== bKey) {
      badge.dataset.key = bKey;
      badge.dataset.state = state;
      badge.replaceChildren(...(state === 'ok' ? [icon('i-check', 'check'), label] : [label]));
    }
  }
  const list = $('lookahead-list');
  list.hidden = films.length === 0;
  const key = films.map(f => `${f.name}:${f.durationSec}:${f.recorded}:${f.hasCover}`).join('|');
  if (list.dataset.key === key) return;
  list.dataset.key = key;
  list.replaceChildren(...films.map(f => {
    const mins = Math.max(1, Math.round(f.durationSec / 60));
    const meta = `${mins} min` + (f.recorded ? ` · ${tr('recorded')}` : '');
    const thumb = f.hasCover ? el('img', { class: 'lookahead-thumb', src: '/api/lookahead/cover?name=' + encodeURIComponent(f.name), alt: '' }) : null;
    return el('li', {},
      thumb,
      el('div', {}, el('strong', {}, f.name), el('span', { class: 'quiet' }, meta)),
      el('button', { class: 'button lookahead-del', type: 'button', onclick: () => removeLookahead(f.name) }, tr('Remove')));
  }));
}

$('nas-form').addEventListener('submit', async e => {
  e.preventDefault();
  text($('lookahead-error'), '');
  const nextUrl = $('nas-url').value.trim();
  try {
    await save({ lookaheadNasUrl: nextUrl });
    $('nas-url').dataset.synced = nextUrl;
    await loadLookahead();
    setTimeout(loadLookahead, 1200);
  } catch (err) {
    text($('lookahead-error'), err.message);
  }
});

async function removeLookahead(name) {
  text($('lookahead-error'), '');
  try {
    lookahead = await api('/api/lookahead/delete', { name });
    drawLookahead();
  } catch (e) {
    text($('lookahead-error'), e.message);
  }
}

$('lookahead-upload').addEventListener('click', () => $('lookahead-file').click());
$('lookahead-file').addEventListener('change', async () => {
  const file = $('lookahead-file').files[0];
  $('lookahead-file').value = '';
  if (!file) return;
  text($('lookahead-error'), '');
  try {
    const resp = await fetch('/api/lookahead', {
      method: 'POST',
      headers: { 'Content-Type': 'application/octet-stream', 'X-Film-Name': file.name },
      body: file,
    });
    const data = await resp.json().catch(() => ({}));
    if (resp.status === 401) showSignIn(true);
    if (!resp.ok) throw new ApiError(data.error ? trMessage(data.error) : tr('Error {0}', resp.status), resp.status);
    lookahead = data;
    drawLookahead();
  } catch (e) {
    text($('lookahead-error'), e.message || tr('The projector is not answering.'));
  }
});

/* ---------- Stop and remove ---------- */

const dialog = $('dialog');
let restoring = false;
dialog.addEventListener('cancel', e => { if (restoring) e.preventDefault(); });
function openDialog(title, content, buttons) {
  text($('d-title'), title);
  $('d-text').replaceChildren(...content);
  $('d-buttons').replaceChildren(...buttons);
  if (!dialog.open) dialog.showModal();
  $('d-title').focus();
}
const button = (name, action, className = '') => el('button', { class: 'button ' + className, type: 'button', onclick: action }, name);
const closeButton = name => button(name, () => dialog.close());
const paragraph = (...content) => el('p', {}, ...content);

const PARTS = {
  gate: [tr('Laser output'), tr('Switch the projector off and on again.')],
  laser: [tr('Laser power'), tr('Move the brightness slider on the projector once.')],
  lut: [tr('Picture curve'), tr('Restart the projector. The curve is only in memory and is gone after that.')],
  dble: [tr('XGIMI’s DBLE'), value => tr('Set DBLE to “{0}” yourself in the projector’s picture menu.', tr(value))],
  tone: [tr('XGIMI’s tone mapping'), value => tr('Set Dynamic Tone Mapping to “{0}” yourself in the projector’s picture menu.', tr(value))],
  engine: [tr('App'), trMessage],
};
/** What can only be put back while this signal or picture mode is active. */
function elsewhere(detail) {
  const [where, value] = detail.split(' ');
  return where === 'HDR' ? tr('For HDR it was set to “{0}”. Play an HDR film for a moment and tap “Try again” here while it runs.', tr(value))
    : where === 'SDR' ? tr('For SDR it was set to “{0}”. Show an SDR picture for a moment and tap “Try again” here while it runs.', tr(value))
    : tr('In another picture mode (internal {0}) it was set to “{1}”. Select that mode on the projector and tap “Try again” here.', where, tr(value));
}
function item(step) {
  const [name, help] = PARTS[step.part] || [step.part, ''];
  const symbol = { waiting: () => el('span', { class: 'open' }), running: () => el('span', { class: 'waiting' }),
    ok: () => icon('i-check', 'check'), unchanged: () => icon('i-check', 'check') }[step.state] || (() => icon('i-cross', 'cross'));
  const extra = step.state === 'failed' ? (typeof help !== 'function' ? help : step.detail ? help(step.detail) : tr('The projector does not say which picture mode is active right now. Try again in a moment.'))
    : step.state === 'other_mode' ? elsewhere(step.detail)
    : step.state === 'unchanged' ? tr('It was not changed.') : step.part === 'dble' || step.part === 'tone' ? (step.detail ? tr('Back to “{0}”.', tr(step.detail)) : '') : '';
  return el('li', {}, symbol(), el('span', {}, name), extra ? el('small', {}, extra) : null);
}
const wait = ms => new Promise(r => setTimeout(r, reducedMotion.matches ? 0 : ms));

function askRemove() {
  const copy = el('button', { class: 'button', type: 'button', onclick: saveCopy }, tr('Save a copy of the calibration'));
  openDialog(tr('Remove the app from the projector?'), [
    paragraph(tr('The app stops and puts back what it changed. Then the projector asks you on the screen whether to delete it.')),
    paragraph(settings.laserCalibration.trim() ? tr('Your settings and the calibration are deleted too.') : tr('Your settings are deleted too.')),
    settings.laserCalibration.trim() ? el('div', {}, copy) : '',
  ], [button(tr('Remove the app'), () => shutDown(true), 'danger solid'), closeButton(tr('Keep it'))]);
}
function saveCopy() {
  const link = el('a', { href: URL.createObjectURL(new Blob([settings.laserCalibration], { type: 'text/plain' })), download: tr('laser-calibration.txt') });
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}

async function shutDown(uninstall) {
  const list = el('ul', { class: 'items' }, ...['gate', 'laser', 'lut', 'dble', 'tone'].map((part, i) => item({ part, state: i ? 'waiting' : 'running' })));
  openDialog(tr('Putting the projector back'), [list], []);
  restoring = true;
  target = null;
  let report;
  try {
    report = await api('/api/remove', { uninstall: uninstall }, 15000);
  } catch (e) {
    restoring = false;
    openDialog(tr('That did not work'), [paragraph(e.message, ' ', tr('The projector may not be back to its own settings yet.'))],
      [button(tr('Try again'), () => shutDown(uninstall)), closeButton(tr('Close'))]);
    return;
  }
  for (let i = 0; i < report.steps.length; i++) {
    const row = item(report.steps[i]);
    if (list.children[i]) list.children[i].replaceWith(row); else list.append(row);
    await wait(150);
  }
  while (list.children.length > report.steps.length) list.lastChild.remove();
  restoring = false;
  if (!dialog.open) dialog.showModal(); // Pressing Esc twice closes it all the same, but the result has to be seen
  if (!report.complete) {
    text($('d-title'), tr('Not everything is back yet'));
    list.after(paragraph(tr('The app is still there so that nothing stays changed.')));
    $('d-buttons').replaceChildren(button(tr('Try again'), () => shutDown(uninstall)), closeButton(tr('Close')));
  } else if (!uninstall) {
    text($('d-title'), tr('Everything is back'));
    list.after(paragraph(tr('The app is idle, also after a restart. The switch brings it back.')));
    $('d-buttons').replaceChildren(closeButton(tr('Done')));
  } else {
    text($('d-title'), tr('Now confirm on the projector'));
    list.after(paragraph(report.dialog === 'requested' ? tr('Everything is back. The screen will now ask whether you want to uninstall the app.')
      : tr('Everything is back. This projector does not open the uninstall question by itself.')),
    paragraph(el('strong', {}, tr('No question on the screen?')), ' ', tr('Then on the projector: Settings, Apps, “XGIMI Dynamic Engine”, Uninstall.')));
    $('d-buttons').replaceChildren(button(tr('Show the question again'), () => shutDown(true)), closeButton(tr('Keep it after all')));
    waitUntilGone();
  }
}
/** Once deleted, the app no longer answers. Nothing more can be found out from here. */
async function waitUntilGone() {
  for (let silent = 0; dialog.open && silent < 3;) {
    await new Promise(r => setTimeout(r, 1500));
    try {
      if ((await api('/api/telemetry', undefined, 2000)).running) {
        if (dialog.open) openDialog(tr('The app is running again'), [paragraph(tr('It was just switched on again, maybe on another device. Do not confirm on the projector yet. Put it back once more first.'))],
          [button(tr('Put it back'), () => shutDown(true)), closeButton(tr('Keep it after all'))]);
        return;
      }
      silent = 0;
    } catch (e) { silent = e.status === 0 ? silent + 1 : 0; } // A refusal comes from the app too
  }
  if (!dialog.open) return;
  openDialog(tr('The app no longer answers'), [
    paragraph(tr('If you confirmed on the projector, it is removed. Laser, picture curve, DBLE and tone mapping are as they were before the app.')),
    paragraph(el('strong', {}, tr('One more thing:')), ' ', tr('Turn network ADB off again on the projector if it is still on from installing.')),
  ], [closeButton(tr('Done'))]);
}
$('remove').addEventListener('click', askRemove);
$('stop').addEventListener('click', () => shutDown(false));

/* ---------- Update ---------- */

let version = '';   // the one this page belongs to
let running = '';   // the one that answers
/** Another version brings its own page. An open dialog is read to the end first. */
function showVersion(now) {
  running = now;
  version ||= now;
  for (const id of ['version', 'installed']) text($(id), version);
  if (!dialog.open) followVersion();
}
function followVersion() { if (running !== version) location.reload(); }
dialog.addEventListener('close', followVersion);
const updateFailed = why => openDialog(tr('The update did not work'), [paragraph(why), paragraph(tr('Version {0} keeps running.', version))], [closeButton(tr('Close'))]);

$('update').addEventListener('click', () => $('update-file').click());
$('update-file').addEventListener('change', async () => {
  const file = $('update-file').files[0];
  $('update-file').value = ''; // so that the same file can be chosen again
  if (!file) return;
  openDialog(tr('Sending the file to the projector'), [paragraph(file.name)], []);
  restoring = true;
  let next;
  try { next = (await api('/api/update', file, 60000)).version; } catch (e) { return updateFailed(e.message); } finally { restoring = false; }
  openDialog(tr('Install version {0}?', next), [
    paragraph(tr('Version {0} is running now. Your settings and the calibration stay.', version)),
    paragraph(tr('The app ends for a few seconds and then carries on by itself.')),
  ], [button(tr('Install'), () => install(next), 'primary'), closeButton(tr('Not now'))]);
});

async function install(next) {
  openDialog(tr('Installing version {0}', next), [paragraph(tr('This takes a few seconds. Leave the projector on.'))], []);
  restoring = true;
  try {
    await api('/api/install', {}, 20000);
  } catch (e) {
    if (e.status) { restoring = false; return updateFailed(e.message); } // Without an answer it may well be on its way
  }
  let shown = '';
  for (const end = Date.now() + 120000; shown ? dialog.open : Date.now() < end;) {
    await new Promise(r => setTimeout(r, 1000));
    try {
      if ((await api('/api/auth', undefined, 2000)).version === next) {
        restoring = false;
        running = next;
        return openDialog(tr('Version {0} is running', next), [paragraph(tr('Your settings and the calibration are still there.'))], [closeButton(tr('Done'))]);
      }
      const { state, reason } = (await api('/api/status', undefined, 2000)).update;
      if (state === 'failed') { restoring = false; return updateFailed(trMessage(reason)); }
      if (ON_PROJECTOR[state] && shown !== state) {
        shown = state;
        restoring = false;
        openDialog(tr('Now confirm on the projector'), ON_PROJECTOR[state](), [closeButton(tr('Close'))]);
      }
    } catch { /* While the versions change, nobody answers */ }
  }
  if (shown) return; // Closed. The page still notices the new version
  restoring = false;
  openDialog(tr('No news from the projector'), [paragraph(tr('Look at the screen: maybe it asks something. If the app no longer runs, open it once on the projector.'))], [closeButton(tr('Close'))]);
}
/** What is left to do with the remote, depending on what the projector lets the app do. */
const ON_PROJECTOR = {
  question: () => [
    paragraph(tr('The screen asks whether to install the update. Choose “Update” there with the remote.')),
    paragraph(tr('If it first asks about unknown apps, allow them for “XGIMI Dynamic Engine”. That is only needed once.')),
  ],
  saved: () => [
    paragraph(tr('The file is on the projector now, no stick needed. This projector only installs it from its own file manager:')),
    el('ol', { class: 'procedure' }, ...[tr('Open the file manager on the projector.'), tr('Go to the internal storage, then to the folder “Download”.'), tr('Open “XgimiDynamicEngine.apk1” and confirm.')].map(step => el('li', {}, step))),
  ],
};

/* ---------- Calibrate ---------- */

const LEVELS = [200, 100, 50, 25, 3];
const DEFAULTS = { gamma: '2.21', red: ['0.7215', '0.2788'], green: ['0.1125', '0.8253'], blue: ['0.1365', '0.0462'] };
const DRAFT = 'calibration-draft';
const decimal = s => String(s).trim().replace(/[.,]/, GERMAN ? ',' : '.');
let hold = null;          // { level, since }: requested level
let corrected = false;
let calLoaded = false;
let calCeiling = 0;       // ceiling the rows were built for
/** Level at full laser. An idle app does not know the brightness set on the projector: then that of the calibration, else the usual one. */
const ceiling = () => ready() ? tele.ceil : table().at(-1)?.[0] ?? 300;

/** Colour names in the texts of earlier versions */
const OLD_NAMES = { rot: 'red', gruen: 'green', grün: 'green', blau: 'blue' };
function fieldsFromText(content) {
  const f = { gamma: '', red: ['', ''], green: ['', ''], blue: ['', ''], levels: {} };
  for (const raw of content.split(/\r?\n/)) {
    const t = raw.replace(/#.*/, '').trim().split(/\s+/);
    const name = OLD_NAMES[t[0].toLowerCase()] || t[0].toLowerCase();
    if (name === 'gamma') f.gamma = decimal(t[1]);
    else if (name in f && Array.isArray(f[name])) f[name] = [decimal(t[1]), decimal(t[2])];
    else if (t.length === 4) f.levels[t[0]] = t.slice(1).map(decimal);
  }
  return f;
}
/** Unfinished entries per field, so that a reload neither moves nor loses anything: { gamma, red0, …, '100 x', … } */
function readDraft() {
  try { return JSON.parse(localStorage.getItem(DRAFT)) || {}; } catch { return {}; }
}
const fieldName = e => (e.closest('.level') ? e.closest('.level').dataset.level + ' ' : '') + e.name;
const field = (name, value, label, example) => el('label', {}, el('span', {}, label),
  el('input', { class: 'field', name, value: value || null, placeholder: example, inputmode: 'decimal', autocomplete: 'off', spellcheck: 'false', enterkeyhint: 'next' }));

function buildCalibrate() {
  const f = fieldsFromText(settings.laserCalibration), draft = readDraft();
  calCeiling = ceiling();
  const top = String(calCeiling);
  const levels = [top, ...LEVELS.filter(s => s < top).map(String)];
  const begun = Object.keys(draft).filter(k => k.includes(' ') && draft[k]).map(k => k.split(' ')[0]);
  for (const s of [...Object.keys(f.levels), ...begun]) if (!levels.includes(s) && +s < top) levels.push(s);
  levels.sort((a, b) => b - a);
  $('levels').replaceChildren(...levels.map(s => {
    const [x, y, Y] = f.levels[s] || [];
    return el('div', { class: 'level', 'data-level': s, role: 'group', 'aria-label': tr('Laser level {0}', s) },
      el('button', { class: 'button', type: 'button', onclick: () => holdLevel(+s) }, tr('Hold level {0}', s), el('span', { class: 'status', 'aria-live': 'polite' })),
      field('x', x, 'x'), field('y', y, 'y'), field('Y', Y, 'Y', 'cd/m²'), el('p', { class: 'error', role: 'alert' }));
  }));
  const g = k => f[k][0] ? f[k] : DEFAULTS[k].map(decimal);
  const gamma = field('gamma', f.gamma || decimal(DEFAULTS.gamma), 'Gamma', decimal(DEFAULTS.gamma));
  gamma.classList.add('full');
  $('base').replaceChildren(...['red', 'green', 'blue'].flatMap(k => {
    const name = { red: tr('Red'), green: tr('Green'), blue: tr('Blue') }[k];
    return [field(k + '0', g(k)[0], name + ' x'), field(k + '1', g(k)[1], name + ' y')];
  }), gamma, el('p', { class: 'error', role: 'alert' }));
  document.querySelectorAll('#levels input, #base input').forEach(e => { if (fieldName(e) in draft) e.value = decimal(draft[fieldName(e)]); });
}

/** Two rows of the same grey test pattern: only dimmed, and with calibration. The tint is doubled, else it would hardly show here. */
const EXAMPLE = [[300, 100, 100, 100, 100], [200, 72, 71.5, 72, 72], [100, 42, 40, 41, 41], [50, 27, 24, 25.5, 25], [25, 18, 15, 17, 16]];
function drawDrift() {
  const measured = table().length > 0, rows = measured ? [...table()].reverse() : EXAMPLE;
  const colour = ([, r, g, b, light]) => {
    const v = 190 * (light / 100) ** (1 / 2.2);
    return `rgb(${[r, g, b].map(c => Math.round(Math.max(0, Math.min(255, v * (1 + 2 * (c / light - 1)))))).join(' ')})`;
  };
  $('drift-without').replaceChildren(...rows.map(z => el('i', { style: 'background:' + colour(z) })));
  $('drift-with').replaceChildren(...rows.map(() => el('i', { style: 'background:rgb(190 190 190)' })));
  $('drift-levels').replaceChildren(...rows.map((z, i) => el('span', {}, el('b', { class: 'digits' }, String(z[0])),
    i === 0 ? tr('full laser') : i === rows.length - 1 ? tr('dimmed the most') : '')));
  text($('drift-source'), measured ? tr('The same grey test pattern at each level. From your measurement, with the tint drawn twice as strong.')
    : tr('The same grey test pattern at each level. This is an example, not a measurement.'));
}

function asRows() {
  const w = (e, n) => e.querySelector(`[name="${n}"]`).value.trim();
  const base = $('base');
  const rows = [{ content: `gamma ${w(base, 'gamma')}`, at: base.querySelector('[name="gamma"]') }];
  for (const k of ['red', 'green', 'blue']) rows.push({ content: `${k} ${w(base, k + 0)} ${w(base, k + 1)}`, at: base.querySelector(`[name="${k}0"]`) });
  for (const s of $('levels').children) {
    const parts = ['x', 'y', 'Y'].map(n => w(s, n));
    if (parts.some(Boolean)) rows.push({ content: `${s.dataset.level} ${parts.join(' ')}`, at: s.querySelector('input'), complete: parts.every(Boolean), level: s.dataset.level });
  }
  return rows;
}

$('v-calibrate').addEventListener('input', e => {
  if (e.target.name) {
    e.target.removeAttribute('aria-invalid');
    const fields = [...document.querySelectorAll('#levels input, #base input')];
    localStorage.setItem(DRAFT, JSON.stringify(Object.fromEntries(fields.map(e => [fieldName(e), e.value]))));
  }
});
$('v-calibrate').addEventListener('paste', e => {
  const parts = e.clipboardData.getData('text').trim().split(/[\s;]+/).filter(t => /^[0-9.,]+$/.test(t));
  const fields = [...e.target.closest('.level, .base')?.querySelectorAll('input') || []];
  const from = fields.indexOf(e.target);
  if (parts.length < 2 || from < 0) return;
  e.preventDefault();
  parts.slice(0, fields.length - from).forEach((t, i) => { fields[from + i].value = decimal(t); });
  e.target.dispatchEvent(new Event('input', { bubbles: true }));
});

async function holdLevel(level) {
  if (corrected) level = Math.max(level, table()[0][0]); // Nothing is measured below that, so nothing can be corrected
  hold = { level, since: performance.now() };
  text($('cal-error'), '');
  drawCalibrate();
  try {
    await api('/api/measure', { laser: level >= tele.ceil ? 1000 : level, compensated: corrected });
  } catch (e) {
    hold = null;
    text($('cal-error'), e.message);
  }
  poll();
}
async function send(path, content) {
  try { await api(path, content); } catch (e) { text($('cal-error'), e.message); }
  poll();
}
$('measure-stop').addEventListener('click', () => { hold = null; send('/api/measure', { off: true }); });
document.querySelectorAll('[data-corrected]').forEach(k => k.addEventListener('click', () => {
  corrected = k.dataset.corrected === '1';
  if (tele.mode === 'measure') holdLevel(hold ? hold.level : tele.measure.laser); else drawCalibrate();
}));
arrowKeys(document.querySelector('.step .segmented'));

const CHECKS = [
  { good: tr('The app is running'), bad: tr('The app is idle'), ok: () => tele.running, button: tr('Switch on'), action: async () => { await switchTo(true); text($('cal-error'), switchError); } },
  { good: tr('The signal is SDR'), bad: tr('The signal is HDR. Set the source to SDR'), ok: () => tele.running && !tele.hdr },
  { good: tr('XGIMI’s DBLE is off'), bad: tr('XGIMI’s DBLE is on. Switch it off in the projector’s picture menu'), ok: () => tele.running && [0, 2].includes(tele.nativeDble) },
  { good: tr('No status line in the picture'), bad: tr('The status line is in the picture'), ok: () => !settings.hudEnabled, button: tr('Hide'), action: () => save({ hudEnabled: false }).catch(e => text($('cal-error'), e.message)) },
];

/** Brightest grey the correction can hold down to the lowest level without clipping. */
function greyLimit() {
  const gamma = +fieldsFromText(settings.laserCalibration).gamma.replace(',', '.');
  return Math.floor(98.5 * Math.min(...table()[0].slice(1, 4).map(v => v / 100)) ** (1 / gamma) / 5) * 5;
}

function drawCalibrate() {
  if (!tele || !settings || view !== 'calibrate') return;
  if (!calLoaded || (ceiling() !== calCeiling && !$('levels').contains(document.activeElement))) {
    buildCalibrate();
    calLoaded = true;
  }
  const active = tele.calibrationState === 'active', saved = table().length > 0;
  text($('cal-state'), active ? tr('Your calibration is active. It applies as long as the brightness on the projector is set for level {0}.', tele.ceil)
    : saved && ready() ? notApplied()
    : saved ? tr('A calibration is saved. It applies as soon as the app is running.')
    : tr('Here you teach the app how much light your laser gives at each level and how white changes colour. Until then it estimates the light from the currents of your laser, which is less precise.'));

  const checks = CHECKS.map(p => ({ ok: p.ok(), sentence: p.ok() ? p.good : p.bad, p }));
  const key = checks.map(l => l.ok + l.p.button).join();
  const list = $('checklist');
  if (list.dataset.key !== key) {
    list.dataset.key = key;
    list.replaceChildren(...checks.map(l => el('li', {}, l.ok ? icon('i-check', 'check') : el('span', { class: 'open' }), el('span'),
      !l.ok && l.p.button ? el('button', { class: 'button', type: 'button', onclick: l.p.action }, l.p.button) : null)));
  }
  checks.forEach((l, i) => text(list.children[i].children[1], l.sentence));

  const switcher = document.querySelector('.step .segmented');
  switcher.children[1].disabled = !active;
  if (!active) corrected = false;
  mark(switcher, corrected ? 1 : 0);
  $('procedure').hidden = corrected;
  $('levels').toggleAttribute('data-checking', corrected);
  const lowest = corrected ? table()[0][0] : 0, unmeasured = [...$('levels').children].some(s => +s.dataset.level < lowest);
  text($('correction-text'), corrected
    ? (unmeasured ? tr('You measured nothing below level {0}, so there is nothing to check there.', lowest) + ' ' : '') + tr('The app is correcting now. Hold each level and measure again: x, y and Y should stay as they are at level {0}. Show no more than {1} grey for this, otherwise the lowest level runs out of headroom. If Y is too high at the low levels, raise the gamma below. If it is too low, reduce it.', tele.ceil, percent(greyLimit()))
    : active ? tr('The app does not correct while you measure. Once everything is saved, you can switch to “Check” above.') : tr('The app does not correct while you measure. “Check” is available once a calibration is active.'));
  text($('cal-ceiling'), String(ceiling()));

  const measuring = tele.mode === 'measure';
  if (hold && !measuring && performance.now() - hold.since > 3000) hold = null;
  const applied = measuring && tele.written ? tele.measure.laser : null;
  $('measure-stop').hidden = !measuring && !hold;
  for (const s of $('levels').children) {
    const level = +s.dataset.level, wanted = hold ? hold.level === level : measuring && tele.measure.laser === level;
    const settled = wanted && applied === level && tele.measure.compensated === corrected;
    const state = !wanted ? '' : settled ? 'settled' : 'waiting';
    s.toggleAttribute('data-on', wanted);
    s.querySelector('.button').disabled = !ready() || level < lowest;
    const display = s.querySelector('.status');
    if (display.dataset.state !== state) {
      display.dataset.state = state;
      display.replaceChildren(...{ '': [], waiting: [el('span', { class: 'waiting' }), tr('setting')], settled: [icon('i-check', 'check'), tr('ready')] }[state]);
    }
  }

  $('cal-delete').hidden = !saved;
  $('result').hidden = !saved;
  const t = JSON.stringify(table());
  if ($('result').dataset.t !== t) {
    $('result').dataset.t = t;
    drawDrift();
    const deviation = (c, light) => { const d = (c / light - 1) * 100; return (d > .05 ? '+' : d < -.05 ? '\u2212' : '±') + percent(Math.abs(d), 1); };
    $('result-rows').replaceChildren(...[...table()].reverse().map(([level, r, g, b, light]) =>
      el('tr', {}, ...[String(level), percent(light), deviation(r, light), deviation(g, light), deviation(b, light)].map(v => el('td', {}, v)))));
  }
}

$('cal-save').addEventListener('click', async () => {
  const rows = asRows(), levels = rows.filter(z => z.level);
  document.querySelectorAll('#v-calibrate [aria-invalid]').forEach(e => e.removeAttribute('aria-invalid'));
  document.querySelectorAll('#v-calibrate .error').forEach(e => text(e, ''));
  const report = (sentence, at) => {
    text(at ? at.closest('.level, .base').querySelector('.error') : $('cal-error'), sentence);
    if (at) {
      at.closest('details')?.setAttribute('open', '');
      at.setAttribute('aria-invalid', 'true');
      at.focus();
    }
  };
  const partial = levels.find(z => !z.complete);
  if (partial) return report(tr('A value is missing here.'), [...partial.at.closest('.level').querySelectorAll('input')].find(i => !i.value.trim()));
  if (levels.length < 2) return report(tr('Measure at least two levels, including the top one.'));
  $('cal-save').setAttribute('aria-busy', 'true');
  try {
    await save({ laserCalibration: rows.map(z => z.content).join('\n') + '\n' });
    localStorage.removeItem(DRAFT);
    $('result').scrollIntoView({ behavior: reducedMotion.matches ? 'auto' : 'smooth', block: 'start' });
  } catch (e) {
    const nr = /^(?:Line|Zeile) (\d+): (.*)/.exec(e.message), z = nr && rows[nr[1] - 1];
    report((z ? nr[2] : e.message).replace(/\.?$/, '.'), z && z.at);
  }
  $('cal-save').removeAttribute('aria-busy');
});
$('cal-delete').addEventListener('click', () => openDialog(tr('Delete the calibration?'),
  [paragraph(tr('The readings are then gone. The app then estimates the light from the currents of your laser: grey can shift slightly, and white can change colour.'))],
  [button(tr('Delete calibration'), async () => {
    try {
      await save({ laserCalibration: '' });
      localStorage.removeItem(DRAFT);
      calLoaded = false;
      dialog.close();
      drawCalibrate();
    } catch (e) { $('d-text').append(el('p', { class: 'error' }, e.message)); }
  }, 'danger solid'), closeButton(tr('Keep it'))]));

const languageSwitch = document.querySelector('.language');
mark(languageSwitch, GERMAN ? 0 : 1);
arrowKeys(languageSwitch);
languageSwitch.addEventListener('click', e => {
  const choice = e.target.closest('button');
  if (!choice || choice.getAttribute('aria-checked') === 'true') return;
  mark(languageSwitch, choice.lang === 'de' ? 0 : 1);
  localStorage.setItem('language', choice.lang);
  location.reload();
});

buildControls();
showView();
poll();
