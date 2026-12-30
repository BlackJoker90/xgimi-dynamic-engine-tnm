'use strict';
/* Oberfläche der Dynamic Engine. Liest den Zustand laufend vom Projektor und zeigt nur, was er meldet. */

const $ = id => document.getElementById(id);
const NB = '\u00a0';
const SVG = 'http://www.w3.org/2000/svg';
const zahl = (v, stellen = 0) => v.toLocaleString(GERMAN ? 'de-DE' : 'en-GB', { minimumFractionDigits: stellen, maximumFractionDigits: stellen });
const prozent = (v, stellen = v > 0 && v < 9.95 ? 1 : 0) => zahl(v, stellen) + (GERMAN ? NB : '') + '%';
const ruhig = matchMedia('(prefers-reduced-motion: reduce)');

function el(name, eigenschaften = {}, ...kinder) {
  const e = document.createElement(name);
  for (const [k, v] of Object.entries(eigenschaften)) {
    if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
    else if (v === true) e.setAttribute(k, '');
    else if (v !== false && v != null) e.setAttribute(k, v);
  }
  e.append(...kinder.filter(k => k != null));
  return e;
}
function svg(name, eigenschaften = {}, ...kinder) {
  const e = document.createElementNS(SVG, name);
  for (const [k, v] of Object.entries(eigenschaften)) e.setAttribute(k, v);
  e.append(...kinder);
  return e;
}
const zeichen = (id, klasse) => {
  const s = svg('svg', { class: klasse, 'aria-hidden': 'true' }, svg('use', { href: '#' + id }));
  return s;
};
/** Setzt Text nur, wenn er sich ändert: sonst liest ein Vorleseprogramm ihn bei jeder Abfrage neu. */
function text(e, wert) { if (e.textContent !== wert) e.textContent = wert; }

/* ---------- Verbindung ---------- */

let tele = null;       // letzte Telemetrie
let werte = null;      // gespeicherte Einstellungen
let konfig = -1;       // Stand der Einstellungen, zu dem `werte` gehört
let ausfaelle = 0;     // vergebliche Abfragen in Folge
let uhr = 0;

class Fehler extends Error {
  constructor(meldung, status) { super(meldung); this.status = status; }
}

async function api(pfad, inhalt, wartezeit = 5000) {
  const abbruch = new AbortController();
  const zeit = setTimeout(() => abbruch.abort(), wartezeit);
  try {
    const antwort = await fetch(pfad, inhalt === undefined ? { signal: abbruch.signal } : {
      method: 'POST', signal: abbruch.signal,
      headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(inhalt),
    });
    const daten = await antwort.json().catch(() => ({}));
    if (antwort.status === 401) zeigeAnmeldung(true);
    if (!antwort.ok) throw new Fehler(daten.error ? trMessage(daten.error) : tr('Error {0}', antwort.status), antwort.status);
    return daten;
  } catch (e) {
    if (e instanceof Fehler) throw e;
    throw new Fehler(tr('The projector is not answering.'), 0);
  } finally {
    clearTimeout(zeit);
  }
}

async function abfragen() {
  clearTimeout(uhr);
  if (document.hidden) return;
  let frisch = false;
  try {
    const t = await api('/api/telemetry');
    if (!werte || t.configRevision !== konfig) {
      const s = await api('/api/status');
      werte = s.settings;
      konfig = t.configRevision;
      text($('version'), s.version);
    }
    ausfaelle = 0;
    tele = t;
    frisch = true;
  } catch (e) {
    if (e.status !== 401 && ++ausfaelle >= 2) offline();
  }
  clearTimeout(uhr);
  uhr = setTimeout(abfragen, $('anmeldung').hidden ? (ansicht === 'steuern' ? 250 : 600) : 3000);
  if (frisch) {
    zeigeAnmeldung(false);
    zeichnen();
  }
}
document.addEventListener('visibilitychange', abfragen);

function offline() {
  text($('leitung'), tr('The projector is not answering. Is it on and in the same Wi-Fi?'));
  $('leitung').hidden = false;
  $('schalter').disabled = true;
  $('schalter').setAttribute('data-weder', '');
  text($('lage'), tr('No connection'));
  text($('lage-text'), tr('I will keep trying.'));
  for (const id of ['hinweise', 'bestaetigt']) { $(id).replaceChildren(); $(id).dataset.stand = ''; }
  if (tele) zeichneWirkung('off', null);
}

function zeigeAnmeldung(noetig) {
  if ($('anmeldung').hidden === !noetig) return;
  $('anmeldung').hidden = !noetig;
  document.body.classList.toggle('gesperrt', noetig);
  zeigeAnsicht();
  if (noetig) $('pin').focus();
}
$('anmeldung').addEventListener('submit', async e => {
  e.preventDefault();
  text($('pin-fehler'), '');
  try {
    await api('/api/login', { pin: $('pin').value });
    $('pin').value = '';
    abfragen();
  } catch (f) {
    text($('pin-fehler'), f.status === 401 ? tr('That PIN is not correct.')
      : f.status === 429 ? tr('Too many attempts. Wait a minute.') : f.message);
    $('pin').select();
  }
});

/* ---------- Ansichten ---------- */

const ANSICHTEN = ['steuern', 'einstellungen', 'kalibrieren'];
let ansicht = 'steuern';

function zeigeAnsicht() {
  const gewuenscht = location.hash.slice(1) || (location.pathname === '/messen' ? 'kalibrieren' : 'steuern');
  ansicht = ANSICHTEN.includes(gewuenscht) ? gewuenscht : 'steuern';
  ANSICHTEN.forEach((name, i) => {
    $('v-' + name).hidden = name !== ansicht || !$('anmeldung').hidden;
    const link = document.querySelector(`nav a[href="#${name}"]`);
    if (name === ansicht) { link.setAttribute('aria-current', 'page'); link.parentElement.style.setProperty('--i', i); }
    else link.removeAttribute('aria-current');
  });
}
addEventListener('hashchange', () => {
  zeigeAnsicht();
  scrollTo(0, 0);
  if (tele && werte) zeichnen();
  abfragen();
});

function zeichnen() {
  $('leitung').hidden = true;
  zeichneSteuern();
  zeichneEinstellungen();
  zeichneKalibrieren();
}

/* ---------- Steuern: der Schalter ---------- */

let ziel = null;       // { an, stand, seit } solange der Projektor den Wechsel noch nicht bestätigt hat
let sendet = false;
let wechselFehler = '';
let fehlerBei = '';    // Zustand, in dem der Fehler auftrat. Ändert er sich, ist die Meldung überholt.

const laeuft = () => tele.mode === 'dynamics' || tele.mode === 'reference';
/** Die App läuft und erreicht den Laser. Vorher kennt sie weder Stufe noch Obergrenze. */
const bereit = () => tele.running && tele.halDisplayReady;

async function schalte(an) {
  ziel = { an, stand: null, seit: performance.now() };
  wechselFehler = '';
  zeichneSteuern();
  if (sendet) return;  // Die laufende Schleife schickt den neuesten Wunsch hinterher
  sendet = true;
  while (ziel && ziel.stand === null) {
    const wunsch = ziel;
    try {
      wunsch.stand = (await api('/api/dynamics', { on: wunsch.an })).revision;
    } catch (e) {
      if (ziel === wunsch) { ziel = null; wechselFehler = e.message; }
    }
  }
  sendet = false;
  abfragen();
}
$('schalter').addEventListener('click', e => {
  const knopf = $('schalter'), mitte = knopf.getBoundingClientRect().left + knopf.offsetWidth / 2;
  // Ist weder An noch Aus aktiv, zählt die angetippte Hälfte. Sonst schaltet jeder Tipper um, auch ohne Hinsehen.
  if (knopf.hasAttribute('data-weder') && e.detail) schalte(e.clientX > mitte);
  else schalte(knopf.getAttribute('aria-checked') !== 'true');
});

function pruefeZiel() {
  const zustand = tele.mode + tele.written;
  if (!wechselFehler) fehlerBei = zustand;
  else if (fehlerBei !== zustand) wechselFehler = '';
  if (!ziel || ziel.stand === null) return;
  if (tele.revision >= ziel.stand && tele.mode === (ziel.an ? 'dynamics' : 'reference') && tele.written) ziel = null;
  else if (performance.now() - ziel.seit > 8000) {
    ziel = null;
    wechselFehler = tr('The projector did not confirm the switch. Try again.');
  }
}

const LAGEN = {
  dynamics: [tr('Dynamic dimming is on'), tr('The laser follows the picture. Dark scenes get a deeper black, and the picture curve makes up for the rest.')],
  reference: [tr('Dynamic dimming is off'), tr('Full laser, no correction: this is your picture without dimming. XGIMI’s DBLE stays off.')],
  stock: [tr('XGIMI mode is running'), tr('XGIMI’s DBLE and tone mapping were switched on from the expert page.')],
  measure: [tr('Measuring'), tr('The laser is held in place. Tap Off or On when you are done.')],
  start: [tr('Starting'), tr('The app is connecting to the laser and the picture curve.')],
  off: [tr('App is idle'), tr('The projector runs as it does without the app. Switch on to compare.')],
};

function lage() {
  if (ziel) return ziel.an ? (tele.running ? 'dynamics' : 'start') : 'reference';
  return tele.mode !== 'off' ? tele.mode : werte.enabled && !tele.lastError ? 'start' : 'off';
}

function zeichneSteuern() {
  if (!tele || !werte) return;
  pruefeZiel();
  const jetzt = lage();
  const an = ziel ? ziel.an : tele.mode === 'dynamics';
  text($('lage'), LAGEN[jetzt][0]);
  text($('lage-text'), LAGEN[jetzt][1]);
  $('schalter').disabled = false;
  $('schalter').setAttribute('aria-checked', an);
  $('schalter').toggleAttribute('data-weder', jetzt === 'stock' || jetzt === 'measure');
  const zeile = $('bestaetigt');
  const stand = wechselFehler ? 'fehler' : ziel || jetzt === 'start' ? 'wartet' : !laeuft() ? '' : tele.written ? 'ok' : 'offen';
  if (zeile.dataset.stand !== stand + wechselFehler) {
    zeile.dataset.stand = stand + wechselFehler;
    zeile.replaceChildren(...{
      fehler: [zeichen('i-kreuz', 'kreuz'), el('span', { class: 'fehler' }, wechselFehler)],
      wartet: [el('span', { class: 'warte' }), tr('Switching')],
      offen: [el('span', { class: 'warte' }), tr('Waiting for the projector to confirm')],
      ok: [zeichen('i-haken', 'haken'), tr('Confirmed by the projector')],
      '': [],
    }[stand]);
  }
  $('tipp').hidden = !tele.remoteKey;
  zeichneHinweise();
  zeichneWirkung(jetzt, bereit() && tele.lightPct >= 0 ? tele.lightPct : null);
}

const greiftNicht = () => tr('Your calibration does not apply right now: {0}.', trMessage(tele.calibrationState.replace(/^not active: /, '')));

/** Für Knöpfe in den Hinweisen: Klappt es nicht, steht der Grund unter dem Schalter. */
async function versuche(tun) {
  try { await tun(); } catch (e) { wechselFehler = e.message; zeichneSteuern(); }
}

/* Hinweise: nur was den Vergleich gerade verfälscht, das Wichtigste zuerst, höchstens zwei. */
const HINWEISE = [
  { id: 'absturz', wann: () => !ziel && werte.enabled && !tele.running && tele.lastError,
    titel: tr('The app ran into a problem'), text: () => tr('The projector carries on with its normal picture. Message: {0}', tele.lastError),
    knopf: tr('Restart'), tun: () => schalte(true) },
  { id: 'messung', wann: () => tele.mode === 'measure',
    titel: tr('The laser is held for measuring'), text: () => tr('It is at level {0}.', tele.measure ? tele.measure.laser : tele.laser),
    knopf: tr('Stop measuring'), tun: () => versuche(async () => { await api('/api/measure', { off: true }); abfragen(); }) },
  { id: 'dienste', wann: () => laeuft() && !(tele.halDisplayReady && tele.halLutReady),
    titel: tr('Laser and picture curve do not answer'), text: () => tr('The app keeps trying. If this goes on, restart the projector.') },
  { id: 'xgimi', wann: () => tele.mode === 'stock',
    titel: tr('This is not a neutral comparison'), text: () => tr('XGIMI’s DBLE shifts the colour on this projector.'),
    knopf: tr('Leave XGIMI mode'), tun: () => schalte(true) },
  { id: 'aufnahme', wann: () => laeuft() && bereit() && !tele.vssOpen,
    titel: tr('No access to the picture'), text: () => tr('Often it is the copy protection of the source. Until then the laser stays at full power, and On and Off look the same.') },
  { id: 'dble', wann: () => laeuft() && (tele.nativeDble === 1 || tele.nativeDble === 3),
    titel: tr('XGIMI’s DBLE is still on'), text: () => tr('Switch it off in the projector’s picture menu. Otherwise two kinds of dimming work against each other.') },
  { id: 'hdr', wann: () => laeuft() && tele.hdr,
    titel: tr('The signal is HDR'), text: () => tr('Your calibration is for SDR. Here the colour can shift with the laser.') },
  { id: 'status', wann: () => laeuft() && werte.hudEnabled,
    titel: tr('The status line is in the picture'), text: () => tr('It gets in the way when you compare.'),
    knopf: tr('Hide'), tun: () => versuche(() => stelle({ hudEnabled: false })) },
  { id: 'kalibrierung', wann: () => laeuft() && bereit() && !tele.hdr && tele.calibrationState !== 'active',
    titel: tr('Colour not calibrated yet'), text: () => werte.laserCalibration.trim()
      ? greiftNicht()
      : tr('With less laser the colour can shift. Measure the laser once and the app corrects it.'),
    knopf: tr('Go to calibration'), tun: () => { location.hash = 'kalibrieren'; } },
];

function zeichneHinweise() {
  const offen = HINWEISE.filter(h => h.wann()).slice(0, 2);
  const kasten = $('hinweise');
  const kennung = offen.map(h => h.id).join();
  if (kasten.dataset.stand !== kennung) {
    kasten.dataset.stand = kennung;
    kasten.replaceChildren(...offen.map(h => el('div', { class: 'hinweis' },
      el('strong', {}, h.titel), el('p'),
      h.knopf ? el('button', { class: 'knopf', type: 'button', onclick: h.tun }, h.knopf) : null)));
  }
  offen.forEach((h, i) => text(kasten.children[i].querySelector('p'), h.text()));
}

/* ---------- Steuern: die Wirkung ---------- */

const STUFEN = 21;
const grau = v => { const g = Math.round(Math.max(0, Math.min(255, v))); return `rgb(${g} ${g} ${g})`; };
/** Restlicht 0..1 als sichtbares Grau. Echt wäre es am Handy schwarz, deshalb stark aufgehellt. */
const schwarzGrau = licht => licht <= 0 ? 0 : 6 + 44 * Math.sqrt(licht);

function baueTreppe(e, breite, hoehe, balken, stufen) {
  e.append(svg('rect', { width: breite, height: hoehe, class: 'grund-schwarz' }));
  for (let i = 0; i < stufen; i++) {
    e.append(svg('rect', { x: i * breite / stufen, y: balken, width: breite / stufen + .5, height: hoehe - 2 * balken }));
  }
}
function faerbeTreppe(e, licht) {
  const boden = schwarzGrau(licht);
  const [grundflaeche, ...stufen] = e.querySelectorAll('rect');
  grundflaeche.style.fill = grau(boden);
  stufen.forEach((r, i) => { r.style.fill = grau(Math.hypot(boden, 238 * i / (stufen.length - 1))); });
}
baueTreppe($('treppe'), 420, 236, 30, STUFEN);

let gezeigt = null;   // Zahl, die gerade auf der Seite steht
let zaehlt = 0;
function zaehleZu(neu) {
  cancelAnimationFrame(zaehlt);
  if (neu === null) { gezeigt = null; text($('licht'), '–'); return; }
  const von = gezeigt === null || ruhig.matches ? neu : gezeigt, start = performance.now();
  const schritt = jetzt => {
    const q = Math.min(1, (jetzt - start) / 240);
    gezeigt = von + (neu - von) * (1 - (1 - q) ** 3);
    text($('licht'), prozent(gezeigt));
    if (q < 1) zaehlt = requestAnimationFrame(schritt);
  };
  schritt(von === neu ? start + 240 : start);
}

const verlauf = [];
let lichtZiel;

function zeichneWirkung(jetzt, licht) {
  if (licht !== lichtZiel) {
    lichtZiel = licht;
    zaehleZu(licht);
    faerbeTreppe($('treppe'), licht === null ? 1 : licht / 100);
    document.querySelector('.skala').classList.toggle('leer', licht === null);
    if (licht !== null) document.querySelector('.skala').style.setProperty('--x', licht / 100);
  }
  text($('licht-art'), licht === null
    ? (jetzt === 'stock' ? tr('Unknown while DBLE controls the laser') : tele.running ? tr('Unknown while the laser does not answer') : tr('Shown as soon as the app is running'))
    : tele.blanked ? tr('Laser off, the whole picture is black')
    : tele.lightMeasured ? tr('from your calibration') : tr('estimated from the laser level'));
  text($('w-laser'), bereit() ? (tele.blanked ? tr('off') : tr('{0} of {1}', tele.laser, tele.ceil)) : '–');
  text($('w-spitze'), tele.running && tele.vssOpen ? prozent(tele.maxRgb / 2.55, 0) : '–');
  text($('w-kal'), !bereit() ? '–' : tele.calibrationState !== 'active' ? (werte.laserCalibration.trim() ? tr('not active') : tr('missing')) : tele.mode === 'dynamics' ? tr('active') : tr('standby'));

  const nun = performance.now();
  verlauf.push({ zeit: nun, licht, aus: tele.mode !== 'dynamics' });
  while (verlauf.length > 2 && verlauf[1].zeit < nun - 60000) verlauf.shift();
  const x = p => Math.max(0, 600 - (nun - p.zeit) / 100), y = p => 95 - .94 * p.licht;
  let weg = '', offen = false;
  const flaechen = [];
  verlauf.forEach((p, i) => {
    const ende = i + 1 < verlauf.length ? x(verlauf[i + 1]) : 600;
    if (p.licht === null) { offen = false; return; }
    weg += `${offen ? 'V' + y(p).toFixed(1) : 'M' + x(p).toFixed(1) + ' ' + y(p).toFixed(1)}H${ende.toFixed(1)}`;
    offen = true;
    if (!p.aus) return;
    const letzte = flaechen[flaechen.length - 1];
    if (letzte && letzte.bis >= x(p) - .01) letzte.bis = ende;
    else flaechen.push({ von: x(p), bis: ende });
  });
  $('verlauf').replaceChildren(
    ...flaechen.map(f => svg('rect', { x: f.von.toFixed(1), y: 0, width: (f.bis - f.von).toFixed(1), height: 96 })),
    svg('path', { d: weg }));
}

/* ---------- Einstellungen ---------- */

const tabelle = () => werte.laserCalibrationTable;   // [Stufe, R %, G %, B %, Licht %]
/** Restlicht in Prozent bei dieser untersten Laserstufe, oder null, solange die App es nicht meldet. */
const restlicht = stufe => tele.floorLight[stufe] ?? null;
const nurSdr = () => tele.hdr ? ' ' + tr('This applies to SDR. The signal is HDR right now, which uses the values on the expert page.') : '';

const FRAME = { viewBox: '0 0 160 90', 'aria-hidden': 'true' };
const flaeche = (x, y, breite, hoehe, fill) => svg('rect', { x, y, width: breite, height: hoehe, style: 'fill:' + fill });

/** Kleines Bild, in dem das Licht nach einem Schnitt etwa in echter Dauer nachläuft. */
function bildTempo(szene, von, nach, dauern) {
  return {
    bauen: () => svg('svg', FRAME, ...szene()),
    zeigen(b, wert, geaendert) {
      const g = b.querySelector('.licht');
      g.style.opacity = nach;
      if (geaendert && !ruhig.matches) {
        g.getAnimations().forEach(a => a.cancel());
        g.animate([{ opacity: von }, { opacity: von, offset: .18 }, { opacity: nach }],
          { duration: dauern[wert] * 1220, easing: 'cubic-bezier(.3,.6,.35,1)' });
      }
    },
  };
}

const REGLER = [
  { feld: 'sdrDimmingFloor', titel: tr('Deepest black'), wahl: [[100, tr('Gentle')], [50, tr('Medium')], [25, tr('Deep')]], empfohlen: 25,
    unter: v => { const r = restlicht(v); return r === null ? tr('Level {0}', v) : tr('{0} light', prozent(r)); },
    text: v => ({
      100: tr('The laser dims only a little. Black gets slightly darker, and the colour moves the least.'),
      50: tr('The laser may dim clearly in dark scenes.'),
      25: tr('The laser may dim all the way in dark scenes. This gives the darkest black.'),
    }[v] || tr('Set to level {0} on the expert page.', v))
      + (restlicht(v) !== null && !tele.lightMeasured ? ' ' + tr('The percentages are estimates until you have calibrated.') : '')
      + (tele.calibrationState === 'active' && tabelle()[0][0] > v ? ' ' + tr('Your calibration only goes down to level {0}, so the laser goes no lower.', tabelle()[0][0]) : '') + nurSdr(),
    bild: { bauen() { const b = svg('svg', FRAME); baueTreppe(b, 160, 90, 14, 8); return b; },
      zeigen(b, v) { const r = restlicht(v); faerbeTreppe(b, (r ?? v / 3) / 100); } } },
  { feld: 'brightenSpeed', titel: tr('Getting brighter'), wahl: [[0, tr('Calm')], [1, tr('Normal')], [2, tr('Fast')]], empfohlen: 1,
    unter: v => zahl([1.4, 1, .6][v], 1) + NB + 's',
    text: v => [tr('After a cut to a bright scene the light follows softly. For a moment the picture is too dark.'),
      tr('After a cut to a bright scene the light is there in about a second.'),
      tr('Bright scenes get their full light almost at once. The jump is easier to notice.')][v],
    bild: bildTempo(() => [svg('g', { class: 'licht' },
      flaeche(0, 11, 160, 68, '#9a9a9a'), flaeche(26, 32, 34, 47, '#4e4e4e'), flaeche(92, 22, 44, 30, '#ededed'))], .3, 1, [1.4, 1, .6]) },
  { feld: 'dimSpeed', titel: tr('Getting darker'), wahl: [[0, tr('Calm')], [1, tr('Normal')], [2, tr('Fast')]], empfohlen: 1,
    unter: v => zahl([4.3, 1, .7][v], 1) + NB + 's',
    text: v => [tr('In dark scenes black sinks slowly. Pumping is hardest to see.'),
      tr('In dark scenes black sinks within about a second.'),
      tr('Black is deep almost at once. With quick changes the dimming is easier to notice.')][v],
    bild: bildTempo(() => [svg('g', { class: 'licht' }, flaeche(0, 0, 160, 90, grau(50))),
      flaeche(104, 20, 18, 18, '#d8d8d8'), flaeche(20, 60, 74, 3, '#8a8a8a'), flaeche(32, 48, 8, 12, '#6a6a6a')], 1, .15, [4.3, 1, .7]) },
  { feld: 'fftbEnabled', titel: tr('Laser off on a black picture'), empfohlen: true, schalter: true,
    text: v => v ? tr('When the whole picture is black, the laser switches off. As soon as there is something to see, it is back.')
      : tr('The laser stays on even when the whole picture is black. A dark grey remains.'),
    bild: { bauen() { return svg('svg', FRAME, flaeche(0, 0, 160, 90, '#000')); },
      zeigen(b, v) { b.firstChild.style.fill = v ? '#000' : grau(34); } } },
  { feld: 'subtitleMaskPct', titel: tr('Leave out subtitles'), empfohlen: 14, schalter: true, an: 14, aus: 0,
    text: v => v ? tr('The bottom {0} of the picture does not count. White subtitles then do not raise the laser.', prozent(v))
      : tr('The whole picture counts. Every white subtitle raises the laser, and black turns greyer.'),
    bild: { bauen() { return svg('svg', FRAME, flaeche(0, 0, 160, 90, grau(20)), flaeche(0, 11, 160, 68, '#2b2b2b'), flaeche(40, 28, 30, 51, '#3d3d3d'),
        flaeche(48, 81, 64, 4, '#f7f7f6'), svg('g', { class: 'maske' }, svg('path', { d: 'M0 77H160', stroke: '#f7f7f6', 'stroke-width': 1, 'stroke-dasharray': '4 3' }))); },
      zeigen(b, v) { b.querySelector('.maske').style.opacity = v ? 1 : 0; b.firstChild.style.fill = grau(v ? 12 : 40); } } },
  { feld: 'hudEnabled', titel: tr('Status line in the picture'), empfohlen: false, schalter: true,
    text: v => v ? tr('Readings are shown at the top of the screen. Better off when you compare or measure.')
      : tr('The app shows nothing on the screen.'),
    bild: { bauen() { return svg('svg', FRAME, flaeche(0, 0, 160, 90, grau(12)), flaeche(0, 11, 160, 68, '#6c6c6c'), flaeche(26, 32, 34, 47, '#4e4e4e'),
        svg('g', { class: 'zeile' }, flaeche(8, 5, 26, 3, '#f7f7f6'), flaeche(38, 5, 40, 3, '#b4b5b6'), flaeche(82, 5, 22, 3, '#b4b5b6'))); },
      zeigen(b, v) { b.querySelector('.zeile').style.opacity = v ? 1 : 0; } } },
  { feld: 'sdrDimmingStrength', titel: tr('How much to dim'), wahl: [[0, tr('Little')], [1, tr('Normal')], [2, tr('A lot')]], empfohlen: 1, wann: () => tele.calibrationState !== 'active',
    unter: () => '', text: () => tr('How far the laser dims in half-dark scenes. With an active calibration the measurement decides, and this control disappears.') + nurSdr(),
    bild: { bauen() { const b = svg('svg', FRAME); baueTreppe(b, 160, 90, 14, 8); return b; },
      zeigen(b, v) { faerbeTreppe(b, [.55, .35, .2][v]); } } },
];

function baueRegler() {
  $('regler').append(...REGLER.map(r => {
    r.meldung = el('p', { class: 'fehler', role: 'alert' });
    r.satz = el('p', { id: 'satz-' + r.feld });
    r.svg = r.bild.bauen();
    r.svg.classList.add('bild');
    const titel = 'titel-' + r.feld;
    if (r.schalter) {
      r.bedienung = el('button', { class: 'kippe', type: 'button', role: 'switch', 'aria-labelledby': titel, 'aria-describedby': 'satz-' + r.feld,
        onclick: () => waehle(r, r.bedienung.getAttribute('aria-checked') === 'true' ? r.aus ?? false : r.an ?? true) }, el('span'), el('i'));
    } else {
      r.bedienung = el('div', { class: 'umschalter', role: 'radiogroup', 'aria-labelledby': titel, 'aria-describedby': 'satz-' + r.feld },
        ...r.wahl.map(([v, name]) => el('button', { type: 'button', role: 'radio', onclick: () => waehle(r, v) }, name, el('small'))));
      pfeiltasten(r.bedienung);
    }
    r.zeile = el('div', { class: 'reihe' }, el('div', {}, el('h2', { id: titel }, r.titel), r.satz), r.svg, el('div', { class: 'bedien' }, r.bedienung, r.notiz = el('p', { class: 'leise' })), r.meldung);
    return r.zeile;
  }));
}

/** Pfeiltasten bewegen in einer Auswahl, Tab springt aus ihr heraus. */
function pfeiltasten(gruppe) {
  gruppe.addEventListener('keydown', e => {
    const richtung = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[e.key];
    if (!richtung) return;
    e.preventDefault();
    const knoepfe = [...gruppe.children].filter(k => !k.disabled);
    const naechster = knoepfe[(knoepfe.indexOf(document.activeElement) + richtung + knoepfe.length) % knoepfe.length];
    naechster.focus();
    naechster.click();
  });
}
function markiere(gruppe, index) {
  gruppe.classList.toggle('fremd', index < 0);
  if (index >= 0) gruppe.style.setProperty('--i', index);
  [...gruppe.children].forEach((k, i) => {
    k.setAttribute('aria-checked', i === index);
    k.tabIndex = i === Math.max(0, index) ? 0 : -1;
  });
}

async function stelle(aenderung) {
  const s = await api('/api/config', aenderung);
  werte = s.settings;
  zeichnen();
}

async function waehle(r, wert) {
  const vorher = werte[r.feld];
  text(r.meldung, '');
  werte = { ...werte, [r.feld]: wert };
  zeichneEinstellungen(true);
  try {
    await stelle({ [r.feld]: wert });
  } catch (e) {
    werte = { ...werte, [r.feld]: vorher };
    zeichneEinstellungen();
    text(r.meldung, tr('Not saved. {0}', e.message));
  }
}

function zeichneEinstellungen(vonHand) {
  if (!tele || !werte) return;
  for (const r of REGLER) {
    r.zeile.hidden = !!r.wann && !r.wann();
    const v = werte[r.feld];
    text(r.satz, r.text(v));
    if (r.schalter) {
      const an = !!v;
      r.bedienung.setAttribute('aria-checked', an);
      text(r.bedienung.firstChild, an ? tr('On') : tr('Off'));
    } else {
      markiere(r.bedienung, r.wahl.findIndex(w => w[0] === v));
      r.wahl.forEach(([w], i) => text(r.bedienung.children[i].lastChild, r.unter(w)));
    }
    text(r.notiz, v === r.empfohlen ? '' : tr('Recommended: {0}', r.schalter ? (r.empfohlen ? tr('On') : tr('Off')) : r.wahl.find(w => w[0] === r.empfohlen)[1]));
    const bildwert = v + '|' + (r.feld === 'sdrDimmingFloor' ? restlicht(v) : '');
    if (r.bildwert !== bildwert) {
      r.bild.zeigen(r.svg, v, vonHand && r.bildwert !== undefined);
      r.bildwert = bildwert;
    }
  }
  const anders = REGLER.filter(r => !r.zeile.hidden && werte[r.feld] !== r.empfohlen).length;
  $('empfohlen').disabled = !anders;
  text($('empfohlen-lage'), anders ? tr('Resets the controls above. Your calibration and the PIN stay.') : tr('All controls are at their recommended values.'));
  const mitPin = werte.webUiPinEnabled;
  text($('pin-lage'), mitPin ? tr('This page asks for your PIN.') : tr('Without a PIN, anyone in your Wi-Fi can open this page and switch things.'));
  $('pin-aus').hidden = !mitPin;
  text(document.querySelector('#pinform .knopf'), mitPin ? tr('Change PIN') : tr('Turn PIN on'));
}

$('empfohlen').addEventListener('click', async () => {
  text($('empfohlen-fehler'), '');
  try { await stelle(Object.fromEntries(REGLER.map(r => [r.feld, r.empfohlen]))); }
  catch (e) { text($('empfohlen-fehler'), tr('Not saved. {0}', e.message)); }
});

$('pinform').addEventListener('submit', async e => {
  e.preventDefault();
  const feld = $('neue-pin'), gueltig = /^[0-9]{4,8}$/.test(feld.value);
  feld.setAttribute('aria-invalid', !gueltig);
  text($('neue-pin-fehler'), gueltig ? '' : tr('The PIN needs 4 to 8 digits.'));
  if (!gueltig) { feld.focus(); return; }
  await setzePin({ enabled: true, pin: feld.value });
  feld.value = '';
});
$('pin-aus').addEventListener('click', () => setzePin({ enabled: false }));
async function setzePin(inhalt) {
  try { werte = (await api('/api/pin', inhalt)).settings; zeichnen(); }
  catch (e) { text($('neue-pin-fehler'), e.message); }
}

/* ---------- Beenden und Entfernen ---------- */

const dialog = $('dialog');
let stelltZurueck = false;
dialog.addEventListener('cancel', e => { if (stelltZurueck) e.preventDefault(); });
function oeffne(titel, inhalt, knoepfe) {
  text($('d-titel'), titel);
  $('d-text').replaceChildren(...inhalt);
  $('d-knoepfe').replaceChildren(...knoepfe);
  if (!dialog.open) dialog.showModal();
  $('d-titel').focus();
}
const knopf = (name, tun, klasse = '') => el('button', { class: 'knopf ' + klasse, type: 'button', onclick: tun }, name);
const schliessen = name => knopf(name, () => dialog.close());
const absatz = (...inhalt) => el('p', {}, ...inhalt);

const TEILE = {
  gate: [tr('Laser output'), tr('Switch the projector off and on again.')],
  laser: [tr('Laser power'), tr('Move the brightness slider on the projector once.')],
  lut: [tr('Picture curve'), tr('Restart the projector. The curve is only in memory and is gone after that.')],
  dble: [tr('XGIMI’s DBLE'), wert => tr('Set DBLE to “{0}” yourself in the projector’s picture menu.', tr(wert))],
  tone: [tr('XGIMI’s tone mapping'), wert => tr('Set Dynamic Tone Mapping to “{0}” yourself in the projector’s picture menu.', tr(wert))],
  engine: [tr('App'), trMessage],
};
/** Was nur zurückgeht, während dieses Signal oder dieser Bildmodus läuft. */
function anderswo(detail) {
  const [wo, wert] = detail.split(' ');
  return wo === 'HDR' ? tr('For HDR it was set to “{0}”. Play an HDR film for a moment and tap “Try again” here while it runs.', tr(wert))
    : wo === 'SDR' ? tr('For SDR it was set to “{0}”. Show an SDR picture for a moment and tap “Try again” here while it runs.', tr(wert))
    : tr('In another picture mode (internal {0}) it was set to “{1}”. Select that mode on the projector and tap “Try again” here.', wo, tr(wert));
}
function punkt(schritt) {
  const [name, hilfe] = TEILE[schritt.part] || [schritt.part, ''];
  const symbol = { wartet: () => el('span', { class: 'offen' }), laeuft: () => el('span', { class: 'warte' }),
    ok: () => zeichen('i-haken', 'haken'), unchanged: () => zeichen('i-haken', 'haken') }[schritt.state] || (() => zeichen('i-kreuz', 'kreuz'));
  const zusatz = schritt.state === 'failed' ? (typeof hilfe !== 'function' ? hilfe : schritt.detail ? hilfe(schritt.detail) : tr('The projector does not say which picture mode is active right now. Try again in a moment.'))
    : schritt.state === 'other_mode' ? anderswo(schritt.detail)
    : schritt.state === 'unchanged' ? tr('It was not changed.') : schritt.part === 'dble' || schritt.part === 'tone' ? (schritt.detail ? tr('Back to “{0}”.', tr(schritt.detail)) : '') : '';
  return el('li', {}, symbol(), el('span', {}, name), zusatz ? el('small', {}, zusatz) : null);
}
const warte = ms => new Promise(r => setTimeout(r, ruhig.matches ? 0 : ms));

function frageEntfernen() {
  const kopie = el('button', { class: 'knopf', type: 'button', onclick: sichereKalibrierung }, tr('Save a copy of the calibration'));
  oeffne(tr('Remove the app from the projector?'), [
    absatz(tr('The app stops and puts back what it changed. Then the projector asks you on the screen whether to delete it.')),
    absatz(werte.laserCalibration.trim() ? tr('Your settings and the calibration are deleted too.') : tr('Your settings are deleted too.')),
    werte.laserCalibration.trim() ? el('div', {}, kopie) : '',
  ], [knopf(tr('Remove the app'), () => fahreHerunter(true), 'loeschen voll'), schliessen(tr('Keep it'))]);
}
function sichereKalibrierung() {
  const verweis = el('a', { href: URL.createObjectURL(new Blob([werte.laserCalibration], { type: 'text/plain' })), download: tr('laser-calibration.txt') });
  verweis.click();
  setTimeout(() => URL.revokeObjectURL(verweis.href), 1000);
}

async function fahreHerunter(entfernen) {
  const liste = el('ul', { class: 'punkte' }, ...['gate', 'laser', 'lut', 'dble', 'tone'].map((part, i) => punkt({ part, state: i ? 'wartet' : 'laeuft' })));
  oeffne(tr('Putting the projector back'), [liste], []);
  stelltZurueck = true;
  ziel = null;
  let bericht;
  try {
    bericht = await api('/api/remove', { uninstall: entfernen }, 15000);
  } catch (e) {
    stelltZurueck = false;
    oeffne(tr('That did not work'), [absatz(e.message, ' ', tr('The projector may not be back to its own settings yet.'))],
      [knopf(tr('Try again'), () => fahreHerunter(entfernen)), schliessen(tr('Close'))]);
    return;
  }
  for (let i = 0; i < bericht.steps.length; i++) {
    const zeile = punkt(bericht.steps[i]);
    if (liste.children[i]) liste.children[i].replaceWith(zeile); else liste.append(zeile);
    await warte(150);
  }
  while (liste.children.length > bericht.steps.length) liste.lastChild.remove();
  stelltZurueck = false;
  if (!dialog.open) dialog.showModal(); // Zweimal Esc schließt ihn trotzdem, das Ergebnis soll man sehen
  if (!bericht.complete) {
    text($('d-titel'), tr('Not everything is back yet'));
    liste.after(absatz(tr('The app is still there so that nothing stays changed.')));
    $('d-knoepfe').replaceChildren(knopf(tr('Try again'), () => fahreHerunter(entfernen)), schliessen(tr('Close')));
  } else if (!entfernen) {
    text($('d-titel'), tr('Everything is back'));
    liste.after(absatz(tr('The app is idle, also after a restart. The switch brings it back.')));
    $('d-knoepfe').replaceChildren(schliessen(tr('Done')));
  } else {
    text($('d-titel'), tr('Now confirm on the projector'));
    liste.after(absatz(bericht.dialog === 'requested' ? tr('Everything is back. The screen will now ask whether you want to uninstall the app.')
      : tr('Everything is back. This projector does not open the uninstall question by itself.')),
    absatz(el('strong', {}, tr('No question on the screen?')), ' ', tr('Then on the projector: Settings, Apps, “XGIMI Dynamic Engine”, Uninstall.')));
    $('d-knoepfe').replaceChildren(knopf(tr('Show the question again'), () => fahreHerunter(true)), schliessen(tr('Keep it after all')));
    wartetAufWeg();
  }
}
/** Nach dem Löschen antwortet die App nicht mehr. Mehr lässt sich von hier aus nicht feststellen. */
async function wartetAufWeg() {
  for (let still = 0; dialog.open && still < 3;) {
    await new Promise(r => setTimeout(r, 1500));
    try {
      if ((await api('/api/telemetry', undefined, 2000)).running) {
        if (dialog.open) oeffne(tr('The app is running again'), [absatz(tr('It was just switched on again, maybe on another device. Do not confirm on the projector yet. Put it back once more first.'))],
          [knopf(tr('Put it back'), () => fahreHerunter(true)), schliessen(tr('Keep it after all'))]);
        return;
      }
      still = 0;
    } catch (e) { still = e.status === 0 ? still + 1 : 0; } // Auch eine Ablehnung kommt von der App
  }
  if (!dialog.open) return;
  oeffne(tr('The app no longer answers'), [
    absatz(tr('If you confirmed on the projector, it is removed. Laser, picture curve, DBLE and tone mapping are as they were before the app.')),
    absatz(el('strong', {}, tr('One more thing:')), ' ', tr('Turn network ADB off again on the projector if it is still on from installing.')),
  ], [schliessen(tr('Done'))]);
}
$('weg').addEventListener('click', frageEntfernen);
$('beenden').addEventListener('click', () => fahreHerunter(false));

/* ---------- Kalibrieren ---------- */

const MESSSTUFEN = [200, 100, 50, 25];
const VORGABE = { gamma: '2.21', rot: ['0.7215', '0.2788'], gruen: ['0.1125', '0.8253'], blau: ['0.1365', '0.0462'] };
const ENTWURF = 'kalibrierung-entwurf';
const komma = s => String(s).trim().replace(/[.,]/, GERMAN ? ',' : '.');
let messung = null;       // { stufe, seit }: gewünschte Stufe, 1000 steht für die Obergrenze
let korrigiert = false;
let kalGeladen = false;
let kalObergrenze = 0;    // Obergrenze, für die die Zeilen gebaut sind
/** Stufe bei vollem Laser. Ruht die App, kennt sie die Helligkeit am Projektor nicht: dann die der Kalibrierung, sonst die übliche. */
const obergrenze = () => bereit() ? tele.ceil : tabelle().at(-1)?.[0] ?? 300;

function felderAusText(inhalt) {
  const f = { gamma: '', rot: ['', ''], gruen: ['', ''], blau: ['', ''], stufen: {} };
  for (const roh of inhalt.split(/\r?\n/)) {
    const t = roh.replace(/#.*/, '').trim().split(/\s+/);
    const name = t[0].toLowerCase().replace('ü', 'ue');
    if (name === 'gamma') f.gamma = komma(t[1]);
    else if (name in f && Array.isArray(f[name])) f[name] = [komma(t[1]), komma(t[2])];
    else if (t.length === 4) f.stufen[t[0]] = t.slice(1).map(komma);
  }
  return f;
}
/** Angefangene Eingaben je Feld, damit Neuladen nichts verschiebt oder verliert: { gamma, rot0, …, '100 x', … } */
function liesEntwurf() {
  try { return JSON.parse(localStorage.getItem(ENTWURF)) || {}; } catch { return {}; }
}
const feldname = e => (e.closest('.stufe') ? e.closest('.stufe').dataset.stufe + ' ' : '') + e.name;
const feld = (name, wert, beschriftung, beispiel) => el('label', {}, el('span', {}, beschriftung),
  el('input', { class: 'feld', name, value: wert || null, placeholder: beispiel, inputmode: 'decimal', autocomplete: 'off', spellcheck: 'false', enterkeyhint: 'next' }));

function baueKalibrieren() {
  const f = felderAusText(werte.laserCalibration), entwurf = liesEntwurf();
  kalObergrenze = obergrenze();
  const oben = String(kalObergrenze);
  const stufen = [oben, ...MESSSTUFEN.filter(s => s < oben).map(String)];
  const begonnen = Object.keys(entwurf).filter(k => k.includes(' ') && entwurf[k]).map(k => k.split(' ')[0]);
  for (const s of [...Object.keys(f.stufen), ...begonnen]) if (!stufen.includes(s) && +s < oben) stufen.push(s);
  stufen.sort((a, b) => b - a);
  $('stufen').replaceChildren(...stufen.map(s => {
    const [x, y, Y] = f.stufen[s] || [];
    return el('div', { class: 'stufe', 'data-stufe': s, role: 'group', 'aria-label': tr('Laser level {0}', s) },
      el('button', { class: 'knopf', type: 'button', onclick: () => halte(+s) }, tr('Hold level {0}', s), el('span', { class: 'stand', 'aria-live': 'polite' })),
      feld('x', x, 'x'), feld('y', y, 'y'), feld('Y', Y, 'Y', 'cd/m²'), el('p', { class: 'fehler', role: 'alert' }));
  }));
  const g = k => f[k][0] ? f[k] : VORGABE[k].map(komma);
  const gamma = feld('gamma', f.gamma || komma(VORGABE.gamma), 'Gamma', komma(VORGABE.gamma));
  gamma.classList.add('ganz');
  $('grund').replaceChildren(...['rot', 'gruen', 'blau'].flatMap(k => {
    const name = { rot: tr('Red'), gruen: tr('Green'), blau: tr('Blue') }[k];
    return [feld(k + '0', g(k)[0], name + ' x'), feld(k + '1', g(k)[1], name + ' y')];
  }), gamma, el('p', { class: 'fehler', role: 'alert' }));
  document.querySelectorAll('#stufen input, #grund input').forEach(e => { if (feldname(e) in entwurf) e.value = komma(entwurf[feldname(e)]); });
}

/** Zwei Reihen desselben grauen Testbilds: nur gedimmt und mit Kalibrierung. Der Farbstich ist verdoppelt, sonst sieht man ihn hier kaum. */
const BEISPIEL = [[300, 100, 100, 100, 100], [200, 72, 71.5, 72, 72], [100, 42, 40, 41, 41], [50, 27, 24, 25.5, 25], [25, 18, 15, 17, 16]];
function zeichneDrift() {
  const gemessen = tabelle().length > 0, zeilen = gemessen ? [...tabelle()].reverse() : BEISPIEL;
  const farbe = ([, r, g, b, licht]) => {
    const v = 190 * (licht / 100) ** (1 / 2.2);
    return `rgb(${[r, g, b].map(c => Math.round(Math.max(0, Math.min(255, v * (1 + 2 * (c / licht - 1)))))).join(' ')})`;
  };
  $('drift-ohne').replaceChildren(...zeilen.map(z => el('i', { style: 'background:' + farbe(z) })));
  $('drift-mit').replaceChildren(...zeilen.map(() => el('i', { style: 'background:rgb(190 190 190)' })));
  $('drift-stufen').replaceChildren(...zeilen.map((z, i) => el('span', {}, el('b', { class: 'ziffern' }, String(z[0])),
    i === 0 ? tr('full laser') : i === zeilen.length - 1 ? tr('dimmed the most') : '')));
  text($('drift-art'), gemessen ? tr('The same grey test pattern at each level. From your measurement, with the tint drawn twice as strong.')
    : tr('The same grey test pattern at each level. This is an example, not a measurement.'));
}

function alsText() {
  const w = (e, n) => e.querySelector(`[name="${n}"]`).value.trim();
  const grund = $('grund');
  const zeilen = [{ inhalt: `gamma ${w(grund, 'gamma')}`, ort: grund.querySelector('[name="gamma"]') }];
  for (const k of ['rot', 'gruen', 'blau']) zeilen.push({ inhalt: `${k} ${w(grund, k + 0)} ${w(grund, k + 1)}`, ort: grund.querySelector(`[name="${k}0"]`) });
  for (const s of $('stufen').children) {
    const teile = ['x', 'y', 'Y'].map(n => w(s, n));
    if (teile.some(Boolean)) zeilen.push({ inhalt: `${s.dataset.stufe} ${teile.join(' ')}`, ort: s.querySelector('input'), voll: teile.every(Boolean), stufe: s.dataset.stufe });
  }
  return zeilen;
}

$('v-kalibrieren').addEventListener('input', e => {
  if (e.target.name) {
    e.target.removeAttribute('aria-invalid');
    const felder = [...document.querySelectorAll('#stufen input, #grund input')];
    localStorage.setItem(ENTWURF, JSON.stringify(Object.fromEntries(felder.map(e => [feldname(e), e.value]))));
  }
});
$('v-kalibrieren').addEventListener('paste', e => {
  const teile = e.clipboardData.getData('text').trim().split(/[\s;]+/).filter(t => /^[0-9.,]+$/.test(t));
  const felder = [...e.target.closest('.stufe, .grund')?.querySelectorAll('input') || []];
  const ab = felder.indexOf(e.target);
  if (teile.length < 2 || ab < 0) return;
  e.preventDefault();
  teile.slice(0, felder.length - ab).forEach((t, i) => { felder[ab + i].value = komma(t); });
  e.target.dispatchEvent(new Event('input', { bubbles: true }));
});

async function halte(stufe) {
  if (korrigiert) stufe = Math.max(stufe, tabelle()[0][0]); // Darunter ist nichts gemessen, was sich korrigieren ließe
  messung = { stufe, seit: performance.now() };
  text($('kal-fehler'), '');
  zeichneKalibrieren();
  try {
    await api('/api/measure', { laser: stufe >= tele.ceil ? 1000 : stufe, compensated: korrigiert });
  } catch (e) {
    messung = null;
    text($('kal-fehler'), e.message);
  }
  abfragen();
}
async function senden(pfad, inhalt) {
  try { await api(pfad, inhalt); } catch (e) { text($('kal-fehler'), e.message); }
  abfragen();
}
$('messende').addEventListener('click', () => { messung = null; senden('/api/measure', { off: true }); });
document.querySelectorAll('[data-komp]').forEach(k => k.addEventListener('click', () => {
  korrigiert = k.dataset.komp === '1';
  if (tele.mode === 'measure') halte(messung ? messung.stufe : tele.measure.laser); else zeichneKalibrieren();
}));
pfeiltasten(document.querySelector('.schritt .umschalter'));

const PRUEFUNGEN = [
  { gut: tr('The app is running'), schlecht: tr('The app is idle'), ok: () => tele.running, knopf: tr('Switch on'), tun: async () => { await schalte(true); text($('kal-fehler'), wechselFehler); } },
  { gut: tr('The signal is SDR'), schlecht: tr('The signal is HDR. Set the source to SDR'), ok: () => tele.running && !tele.hdr },
  { gut: tr('XGIMI’s DBLE is off'), schlecht: tr('XGIMI’s DBLE is on. Switch it off in the projector’s picture menu'), ok: () => tele.running && [0, 2].includes(tele.nativeDble) },
  { gut: tr('No status line in the picture'), schlecht: tr('The status line is in the picture'), ok: () => !werte.hudEnabled, knopf: tr('Hide'), tun: () => stelle({ hudEnabled: false }).catch(e => text($('kal-fehler'), e.message)) },
];

/** Hellstes Grau, das die Korrektur bis zur untersten Stufe ohne Abschneiden halten kann. */
function graugrenze() {
  const gamma = +felderAusText(werte.laserCalibration).gamma.replace(',', '.');
  return Math.floor(90 * Math.min(...tabelle()[0].slice(1, 4).map(v => v / 100)) ** (1 / gamma) / 5) * 5;
}

function zeichneKalibrieren() {
  if (!tele || !werte || ansicht !== 'kalibrieren') return;
  if (!kalGeladen || (obergrenze() !== kalObergrenze && !$('stufen').contains(document.activeElement))) {
    baueKalibrieren();
    kalGeladen = true;
  }
  const aktiv = tele.calibrationState === 'active', gespeichert = tabelle().length > 0;
  text($('kal-lage'), aktiv ? tr('Your calibration is active. It applies as long as the brightness on the projector is set for level {0}.', tele.ceil)
    : gespeichert && bereit() ? greiftNicht()
    : gespeichert ? tr('A calibration is saved. It applies as soon as the app is running.')
    : tr('Here you teach the app how your white changes colour when the laser dims. After that it corrects it.'));

  const testbild = tele.running && tele.vssOpen ? tr('Test pattern received, brightest value {0}', prozent(tele.maxRgb / 2.55, 0)) : null;
  const lagen = PRUEFUNGEN.map(p => ({ ok: p.ok(), satz: p.ok() ? p.gut : p.schlecht, p }));
  if (tele.running) lagen.push({ ok: !!testbild, satz: testbild || tr('No access to the picture. That does not matter for measuring'), p: {} });
  const kennung = lagen.map(l => l.ok + l.p.knopf).join();
  const liste = $('pruefliste');
  if (liste.dataset.kennung !== kennung) {
    liste.dataset.kennung = kennung;
    liste.replaceChildren(...lagen.map(l => el('li', {}, l.ok ? zeichen('i-haken', 'haken') : el('span', { class: 'offen' }), el('span'),
      !l.ok && l.p.knopf ? el('button', { class: 'knopf', type: 'button', onclick: l.p.tun }, l.p.knopf) : null)));
  }
  lagen.forEach((l, i) => text(liste.children[i].children[1], l.satz));

  const umschalter = document.querySelector('.schritt .umschalter');
  umschalter.children[1].disabled = !aktiv;
  if (!aktiv) korrigiert = false;
  markiere(umschalter, korrigiert ? 1 : 0);
  $('ablauf').hidden = korrigiert;
  $('stufen').toggleAttribute('data-pruefen', korrigiert);
  const tiefste = korrigiert ? tabelle()[0][0] : 0, ohneMessung = [...$('stufen').children].some(s => +s.dataset.stufe < tiefste);
  text($('komp-text'), korrigiert
    ? (ohneMessung ? tr('You measured nothing below level {0}, so there is nothing to check there.', tiefste) + ' ' : '') + tr('The app is correcting now. Hold each level and measure again: x, y and Y should stay as they are at level {0}. Show no more than {1} grey for this, otherwise the lowest level runs out of headroom. If Y is too high at the low levels, raise the gamma below. If it is too low, reduce it.', tele.ceil, prozent(graugrenze()))
    : aktiv ? tr('The app does not correct while you measure. Once everything is saved, you can switch to “Check” above.') : tr('The app does not correct while you measure. “Check” is available once a calibration is active.'));
  text($('kal-oben'), String(obergrenze()));

  const misst = tele.mode === 'measure';
  if (messung && !misst && performance.now() - messung.seit > 3000) messung = null;
  const liegtAn = misst && tele.written ? tele.measure.laser : null;
  $('messende').hidden = !misst && !messung;
  for (const s of $('stufen').children) {
    const stufe = +s.dataset.stufe, gewollt = messung ? messung.stufe === stufe : misst && tele.measure.laser === stufe;
    const da = gewollt && liegtAn === stufe && tele.measure.compensated === korrigiert;
    const stand = !gewollt ? '' : da ? 'da' : 'wartet';
    s.toggleAttribute('data-an', gewollt);
    s.querySelector('.knopf').disabled = !bereit() || stufe < tiefste;
    const anzeige = s.querySelector('.stand');
    if (anzeige.dataset.stand !== stand) {
      anzeige.dataset.stand = stand;
      anzeige.replaceChildren(...{ '': [], wartet: [el('span', { class: 'warte' }), tr('setting')], da: [zeichen('i-haken', 'haken'), tr('ready')] }[stand]);
    }
  }

  $('kal-loeschen').hidden = !gespeichert;
  $('ergebnis').hidden = !gespeichert;
  const t = JSON.stringify(tabelle());
  if ($('ergebnis').dataset.t !== t) {
    $('ergebnis').dataset.t = t;
    zeichneDrift();
    const abw = (c, licht) => { const d = (c / licht - 1) * 100; return (d > .05 ? '+' : d < -.05 ? '\u2212' : '±') + prozent(Math.abs(d), 1); };
    $('ergebnis-zeilen').replaceChildren(...[...tabelle()].reverse().map(([stufe, r, g, b, licht]) =>
      el('tr', {}, ...[String(stufe), prozent(licht), abw(r, licht), abw(g, licht), abw(b, licht)].map(v => el('td', {}, v)))));
  }
}

$('kal-speichern').addEventListener('click', async () => {
  const zeilen = alsText(), stufen = zeilen.filter(z => z.stufe);
  document.querySelectorAll('#v-kalibrieren [aria-invalid]').forEach(e => e.removeAttribute('aria-invalid'));
  document.querySelectorAll('#v-kalibrieren .fehler').forEach(e => text(e, ''));
  const melde = (satz, ort) => {
    text(ort ? ort.closest('.stufe, .grund').querySelector('.fehler') : $('kal-fehler'), satz);
    if (ort) {
      ort.closest('details')?.setAttribute('open', '');
      ort.setAttribute('aria-invalid', 'true');
      ort.focus();
    }
  };
  const halb = stufen.find(z => !z.voll);
  if (halb) return melde(tr('A value is missing here.'), [...halb.ort.closest('.stufe').querySelectorAll('input')].find(i => !i.value.trim()));
  if (stufen.length < 2) return melde(tr('Measure at least two levels, including the top one.'));
  $('kal-speichern').setAttribute('aria-busy', 'true');
  try {
    await stelle({ laserCalibration: zeilen.map(z => z.inhalt).join('\n') + '\n' });
    localStorage.removeItem(ENTWURF);
    $('ergebnis').scrollIntoView({ behavior: ruhig.matches ? 'auto' : 'smooth', block: 'start' });
  } catch (e) {
    const nr = /^(?:Line|Zeile) (\d+): (.*)/.exec(e.message), z = nr && zeilen[nr[1] - 1];
    melde((z ? nr[2] : e.message).replace(/\.?$/, '.'), z && z.ort);
  }
  $('kal-speichern').removeAttribute('aria-busy');
});
$('kal-loeschen').addEventListener('click', () => oeffne(tr('Delete the calibration?'),
  [absatz(tr('The readings are then gone. Without them the colour can shift with the laser.'))],
  [knopf(tr('Delete calibration'), async () => {
    try {
      await stelle({ laserCalibration: '' });
      localStorage.removeItem(ENTWURF);
      kalGeladen = false;
      dialog.close();
      zeichneKalibrieren();
    } catch (e) { $('d-text').append(el('p', { class: 'fehler' }, e.message)); }
  }, 'loeschen voll'), schliessen(tr('Keep it'))]));

const sprachwahl = document.querySelector('.sprache');
markiere(sprachwahl, GERMAN ? 0 : 1);
pfeiltasten(sprachwahl);
sprachwahl.addEventListener('click', e => {
  const wahl = e.target.closest('button');
  if (!wahl || wahl.getAttribute('aria-checked') === 'true') return;
  markiere(sprachwahl, wahl.lang === 'de' ? 0 : 1);
  localStorage.setItem('language', wahl.lang);
  location.reload();
});

baueRegler();
zeigeAnsicht();
abfragen();
