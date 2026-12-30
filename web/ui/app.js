'use strict';
/* Oberfläche der Dynamic Engine. Liest den Zustand laufend vom Projektor und zeigt nur, was er meldet. */

const $ = id => document.getElementById(id);
const NB = '\u00a0';
const SVG = 'http://www.w3.org/2000/svg';
const zahl = (v, stellen = 0) => v.toLocaleString(DEUTSCH ? 'de-DE' : 'en-GB', { minimumFractionDigits: stellen, maximumFractionDigits: stellen });
const prozent = (v, stellen = v > 0 && v < 9.95 ? 1 : 0) => zahl(v, stellen) + (DEUTSCH ? NB : '') + '%';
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
    if (!antwort.ok) throw new Fehler(daten.error ? sagMeldung(daten.error) : sag('Fehler {0}', antwort.status), antwort.status);
    return daten;
  } catch (e) {
    if (e instanceof Fehler) throw e;
    throw new Fehler(sag('Der Projektor antwortet nicht.'), 0);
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
  text($('leitung'), sag('Der Projektor antwortet nicht. Ist er an und im selben WLAN?'));
  $('leitung').hidden = false;
  $('schalter').disabled = true;
  $('schalter').setAttribute('data-weder', '');
  text($('lage'), sag('Keine Verbindung'));
  text($('lage-text'), sag('Ich versuche es weiter.'));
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
    text($('pin-fehler'), f.status === 401 ? sag('Diese PIN stimmt nicht.')
      : f.status === 429 ? sag('Zu viele Versuche. Warte eine Minute.') : f.message);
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
    wechselFehler = sag('Der Projektor hat den Wechsel nicht bestätigt. Versuch es noch einmal.');
  }
}

const LAGEN = {
  dynamics: [sag('Dynamik ist an'), sag('Der Laser folgt dem Bild. In dunklen Szenen sinkt Schwarz, die Bildkurve gleicht den Rest aus.')],
  reference: [sag('Dynamik ist aus'), sag('Voller Laser, keine Korrektur: So sieht dein Bild ohne Dynamik aus. XGIMIs DBLE bleibt dabei aus.')],
  stock: [sag('XGIMI-Modus läuft'), sag('DBLE und Tone Mapping von XGIMI sind über die Expertenseite eingeschaltet.')],
  measure: [sag('Messung läuft'), sag('Der Laser steht fest. Tippe auf Aus oder An, wenn du fertig bist.')],
  start: [sag('Startet'), sag('Die App verbindet sich mit Laser und Bildkurve.')],
  off: [sag('App ruht'), sag('Der Projektor läuft wie ohne App. Schalte ein, dann kannst du vergleichen.')],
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
      wartet: [el('span', { class: 'warte' }), sag('Wechsel läuft')],
      offen: [el('span', { class: 'warte' }), sag('Warte auf Bestätigung vom Projektor')],
      ok: [zeichen('i-haken', 'haken'), sag('Vom Projektor bestätigt')],
      '': [],
    }[stand]);
  }
  $('tipp').hidden = !tele.remoteKey;
  zeichneHinweise();
  zeichneWirkung(jetzt, bereit() && tele.lightPct >= 0 ? tele.lightPct : null);
}

const greiftNicht = () => sag('Deine Kalibrierung greift gerade nicht: {0}.', sagMeldung(tele.calibrationState.replace(/^inaktiv: /, '')));

/** Für Knöpfe in den Hinweisen: Klappt es nicht, steht der Grund unter dem Schalter. */
async function versuche(tun) {
  try { await tun(); } catch (e) { wechselFehler = e.message; zeichneSteuern(); }
}

/* Hinweise: nur was den Vergleich gerade verfälscht, das Wichtigste zuerst, höchstens zwei. */
const HINWEISE = [
  { id: 'absturz', wann: () => !ziel && werte.enabled && !tele.running && tele.lastError,
    titel: sag('Die App hat sich verschluckt'), text: () => sag('Der Projektor läuft mit seinem normalen Bild weiter. Meldung: {0}', tele.lastError),
    knopf: sag('Neu starten'), tun: () => schalte(true) },
  { id: 'messung', wann: () => tele.mode === 'measure',
    titel: sag('Der Laser ist zum Messen festgehalten'), text: () => sag('Er steht auf Stufe {0}.', tele.measure ? tele.measure.laser : tele.laser),
    knopf: sag('Messung beenden'), tun: () => versuche(async () => { await api('/api/measure', { off: true }); abfragen(); }) },
  { id: 'dienste', wann: () => laeuft() && !(tele.halDisplayReady && tele.halLutReady),
    titel: sag('Laser und Bildkurve antworten nicht'), text: () => sag('Die App versucht es laufend weiter. Bleibt das so, starte den Projektor neu.') },
  { id: 'xgimi', wann: () => tele.mode === 'stock',
    titel: sag('So lässt sich nicht neutral vergleichen'), text: () => sag('XGIMIs DBLE verschiebt bei diesem Projektor die Farbe.'),
    knopf: sag('XGIMI-Modus beenden'), tun: () => schalte(true) },
  { id: 'aufnahme', wann: () => laeuft() && bereit() && !tele.vssOpen,
    titel: sag('Kein Zugriff auf das Bild'), text: () => sag('Oft ist es der Kopierschutz der Quelle. Der Laser bleibt so lange auf voller Stärke, An und Aus sehen gleich aus.') },
  { id: 'dble', wann: () => laeuft() && (tele.nativeDble === 1 || tele.nativeDble === 3),
    titel: sag('XGIMIs DBLE ist noch an'), text: () => sag('Schalte es im Bildmenü des Projektors aus. Sonst arbeiten zwei Dynamiken gegeneinander.') },
  { id: 'hdr', wann: () => laeuft() && tele.hdr,
    titel: sag('Es liegt HDR an'), text: () => sag('Deine Kalibrierung gilt für SDR. Die Farbe kann sich hier mit dem Laser verschieben.') },
  { id: 'status', wann: () => laeuft() && werte.hudEnabled,
    titel: sag('Die Statuszeile steht im Bild'), text: () => sag('Beim Vergleichen stört sie.'),
    knopf: sag('Ausblenden'), tun: () => versuche(() => stelle({ hudEnabled: false })) },
  { id: 'kalibrierung', wann: () => laeuft() && bereit() && !tele.hdr && tele.calibrationState !== 'aktiv',
    titel: sag('Farbe noch nicht kalibriert'), text: () => werte.laserCalibration.trim()
      ? greiftNicht()
      : sag('Mit weniger Laser kann sich die Farbe verschieben. Miss den Laser einmal ein, dann gleicht die App das aus.'),
    knopf: sag('Zur Kalibrierung'), tun: () => { location.hash = 'kalibrieren'; } },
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
    ? (jetzt === 'stock' ? sag('Unbekannt, solange DBLE den Laser steuert') : tele.running ? sag('Unbekannt, solange der Laser nicht antwortet') : sag('Wird angezeigt, sobald die App läuft'))
    : tele.blanked ? sag('Laser aus, das ganze Bild ist schwarz')
    : tele.lightMeasured ? sag('aus deiner Kalibrierung') : sag('geschätzt aus der Laserstufe'));
  text($('w-laser'), bereit() ? (tele.blanked ? sag('aus') : sag('{0} von {1}', tele.laser, tele.ceil)) : '–');
  text($('w-spitze'), tele.running && tele.vssOpen ? prozent(tele.maxRgb / 2.55, 0) : '–');
  text($('w-kal'), !bereit() ? '–' : tele.calibrationState !== 'aktiv' ? (werte.laserCalibration.trim() ? sag('inaktiv') : sag('fehlt')) : tele.mode === 'dynamics' ? sag('aktiv') : sag('bereit'));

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
const nurSdr = () => tele.hdr ? ' ' + sag('Das gilt für SDR. Gerade liegt HDR an, dafür zählen die Werte der Expertenseite.') : '';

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
  { feld: 'sdrDimmingFloor', titel: sag('Tiefstes Schwarz'), wahl: [[100, sag('Sanft')], [50, sag('Mittel')], [25, sag('Tief')]], empfohlen: 25,
    unter: v => { const r = restlicht(v); return r === null ? sag('Stufe {0}', v) : sag('{0} Licht', prozent(r)); },
    text: v => ({
      100: sag('Der Laser dimmt nur wenig. Schwarz wird etwas dunkler, die Farbe wandert am wenigsten.'),
      50: sag('Der Laser darf in dunklen Szenen deutlich herunter.'),
      25: sag('Der Laser darf in dunklen Szenen ganz weit herunter. Das gibt das dunkelste Schwarz.'),
    }[v] || sag('Auf der Expertenseite auf Stufe {0} gestellt.', v))
      + (restlicht(v) !== null && !tele.lightMeasured ? ' ' + sag('Die Prozente sind geschätzt, bis du kalibriert hast.') : '')
      + (tele.calibrationState === 'aktiv' && tabelle()[0][0] > v ? ' ' + sag('Deine Kalibrierung reicht nur bis Stufe {0}, tiefer geht der Laser nicht.', tabelle()[0][0]) : '') + nurSdr(),
    bild: { bauen() { const b = svg('svg', FRAME); baueTreppe(b, 160, 90, 14, 8); return b; },
      zeigen(b, v) { const r = restlicht(v); faerbeTreppe(b, (r ?? v / 3) / 100); } } },
  { feld: 'brightenSpeed', titel: sag('Heller werden'), wahl: [[0, sag('Ruhig')], [1, sag('Normal')], [2, sag('Schnell')]], empfohlen: 1,
    unter: v => zahl([1.4, 1, .6][v], 1) + NB + 's',
    text: v => [sag('Nach einem Schnitt auf eine helle Szene kommt das Licht weich nach. Kurz fehlt Helligkeit.'),
      sag('Nach einem Schnitt auf eine helle Szene ist das Licht nach etwa einer Sekunde da.'),
      sag('Helle Szenen haben fast sofort ihr volles Licht. Der Sprung fällt eher auf.')][v],
    bild: bildTempo(() => [svg('g', { class: 'licht' },
      flaeche(0, 11, 160, 68, '#9a9a9a'), flaeche(26, 32, 34, 47, '#4e4e4e'), flaeche(92, 22, 44, 30, '#ededed'))], .3, 1, [1.4, 1, .6]) },
  { feld: 'dimSpeed', titel: sag('Dunkler werden'), wahl: [[0, sag('Ruhig')], [1, sag('Normal')], [2, sag('Schnell')]], empfohlen: 1,
    unter: v => zahl([4.3, 1, .7][v], 1) + NB + 's',
    text: v => [sag('In dunklen Szenen sinkt Schwarz langsam. Das Pumpen ist am schwersten zu sehen.'),
      sag('In dunklen Szenen sinkt Schwarz nach etwa einer Sekunde.'),
      sag('Schwarz ist fast sofort tief. Bei schnellen Wechseln fällt das Dimmen eher auf.')][v],
    bild: bildTempo(() => [svg('g', { class: 'licht' }, flaeche(0, 0, 160, 90, grau(50))),
      flaeche(104, 20, 18, 18, '#d8d8d8'), flaeche(20, 60, 74, 3, '#8a8a8a'), flaeche(32, 48, 8, 12, '#6a6a6a')], 1, .15, [4.3, 1, .7]) },
  { feld: 'fftbEnabled', titel: sag('Laser aus bei schwarzem Bild'), empfohlen: true, schalter: true,
    text: v => v ? sag('Ist das ganze Bild schwarz, geht der Laser aus. Sobald etwas zu sehen ist, ist er wieder da.')
      : sag('Auch bei ganz schwarzem Bild bleibt der Laser an. Es bleibt ein dunkles Grau.'),
    bild: { bauen() { return svg('svg', FRAME, flaeche(0, 0, 160, 90, '#000')); },
      zeigen(b, v) { b.firstChild.style.fill = v ? '#000' : grau(34); } } },
  { feld: 'subtitleMaskPct', titel: sag('Untertitel nicht mitzählen'), empfohlen: 14, schalter: true, an: 14, aus: 0,
    text: v => v ? sag('Die unteren {0} des Bildes zählen nicht mit. So heben weiße Untertitel den Laser nicht an.', prozent(v))
      : sag('Das ganze Bild zählt. Jeder weiße Untertitel macht den Laser heller, Schwarz wird dabei grauer.'),
    bild: { bauen() { return svg('svg', FRAME, flaeche(0, 0, 160, 90, grau(20)), flaeche(0, 11, 160, 68, '#2b2b2b'), flaeche(40, 28, 30, 51, '#3d3d3d'),
        flaeche(48, 81, 64, 4, '#f7f7f6'), svg('g', { class: 'maske' }, svg('path', { d: 'M0 77H160', stroke: '#f7f7f6', 'stroke-width': 1, 'stroke-dasharray': '4 3' }))); },
      zeigen(b, v) { b.querySelector('.maske').style.opacity = v ? 1 : 0; b.firstChild.style.fill = grau(v ? 12 : 40); } } },
  { feld: 'hudEnabled', titel: sag('Statuszeile im Bild'), empfohlen: false, schalter: true,
    text: v => v ? sag('Oben auf der Leinwand stehen Messwerte. Zum Vergleichen und Messen besser aus.')
      : sag('Auf der Leinwand steht nichts von der App.'),
    bild: { bauen() { return svg('svg', FRAME, flaeche(0, 0, 160, 90, grau(12)), flaeche(0, 11, 160, 68, '#6c6c6c'), flaeche(26, 32, 34, 47, '#4e4e4e'),
        svg('g', { class: 'zeile' }, flaeche(8, 5, 26, 3, '#f7f7f6'), flaeche(38, 5, 40, 3, '#b4b5b6'), flaeche(82, 5, 22, 3, '#b4b5b6'))); },
      zeigen(b, v) { b.querySelector('.zeile').style.opacity = v ? 1 : 0; } } },
  { feld: 'sdrDimmingStrength', titel: sag('Wie stark dimmen'), wahl: [[0, sag('Wenig')], [1, sag('Normal')], [2, sag('Viel')]], empfohlen: 1, wann: () => tele.calibrationState !== 'aktiv',
    unter: () => '', text: () => sag('Wie weit der Laser schon in halbdunklen Szenen heruntergeht. Mit aktiver Kalibrierung entscheidet die Messung, dann entfällt dieser Regler.') + nurSdr(),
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
    text(r.meldung, sag('Nicht gespeichert. {0}', e.message));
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
      text(r.bedienung.firstChild, an ? sag('An') : sag('Aus'));
    } else {
      markiere(r.bedienung, r.wahl.findIndex(w => w[0] === v));
      r.wahl.forEach(([w], i) => text(r.bedienung.children[i].lastChild, r.unter(w)));
    }
    text(r.notiz, v === r.empfohlen ? '' : sag('Empfohlen: {0}', r.schalter ? (r.empfohlen ? sag('An') : sag('Aus')) : r.wahl.find(w => w[0] === r.empfohlen)[1]));
    const bildwert = v + '|' + (r.feld === 'sdrDimmingFloor' ? restlicht(v) : '');
    if (r.bildwert !== bildwert) {
      r.bild.zeigen(r.svg, v, vonHand && r.bildwert !== undefined);
      r.bildwert = bildwert;
    }
  }
  const anders = REGLER.filter(r => !r.zeile.hidden && werte[r.feld] !== r.empfohlen).length;
  $('empfohlen').disabled = !anders;
  text($('empfohlen-lage'), anders ? sag('Stellt die Regler oben zurück. Deine Kalibrierung und die PIN bleiben.') : sag('Alle Regler stehen auf den empfohlenen Werten.'));
  const mitPin = werte.webUiPinEnabled;
  text($('pin-lage'), mitPin ? sag('Diese Seite fragt nach deiner PIN.') : sag('Ohne PIN kann jeder in deinem WLAN diese Seite öffnen und umschalten.'));
  $('pin-aus').hidden = !mitPin;
  text(document.querySelector('#pinform .knopf'), mitPin ? sag('PIN ändern') : sag('PIN einschalten'));
}

$('empfohlen').addEventListener('click', async () => {
  text($('empfohlen-fehler'), '');
  try { await stelle(Object.fromEntries(REGLER.map(r => [r.feld, r.empfohlen]))); }
  catch (e) { text($('empfohlen-fehler'), sag('Nicht gespeichert. {0}', e.message)); }
});

$('pinform').addEventListener('submit', async e => {
  e.preventDefault();
  const feld = $('neue-pin'), gueltig = /^[0-9]{4,8}$/.test(feld.value);
  feld.setAttribute('aria-invalid', !gueltig);
  text($('neue-pin-fehler'), gueltig ? '' : sag('Die PIN braucht 4 bis 8 Ziffern.'));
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
  gate: [sag('Laserausgang'), sag('Schalte den Projektor aus und wieder ein.')],
  laser: [sag('Laserstärke'), sag('Bewege einmal den Helligkeitsregler am Projektor.')],
  lut: [sag('Bildkurve'), sag('Starte den Projektor neu. Die Kurve steht nur im Arbeitsspeicher und ist danach weg.')],
  dble: [sag('DBLE von XGIMI'), wert => sag('Stelle DBLE im Bildmenü des Projektors selbst auf „{0}“.', sag(wert))],
  tone: [sag('Tone Mapping von XGIMI'), wert => sag('Stelle Dynamic Tone Mapping im Bildmenü des Projektors selbst auf „{0}“.', sag(wert))],
  engine: [sag('App'), sagMeldung],
};
/** Was nur zurückgeht, während dieses Signal oder dieser Bildmodus läuft. */
function anderswo(detail) {
  const [wo, wert] = detail.split(' ');
  return wo === 'HDR' ? sag('Für HDR war „{0}“ eingestellt. Spiel kurz einen HDR-Film ab und tippe dabei hier auf „Noch einmal versuchen“.', sag(wert))
    : wo === 'SDR' ? sag('Für SDR war „{0}“ eingestellt. Gib kurz ein SDR-Bild aus und tippe dabei hier auf „Noch einmal versuchen“.', sag(wert))
    : sag('In einem anderen Bildmodus (intern {0}) war „{1}“ eingestellt. Wähle ihn am Projektor und tippe hier auf „Noch einmal versuchen“.', wo, sag(wert));
}
function punkt(schritt) {
  const [name, hilfe] = TEILE[schritt.part] || [schritt.part, ''];
  const symbol = { wartet: () => el('span', { class: 'offen' }), laeuft: () => el('span', { class: 'warte' }),
    ok: () => zeichen('i-haken', 'haken'), unchanged: () => zeichen('i-haken', 'haken') }[schritt.state] || (() => zeichen('i-kreuz', 'kreuz'));
  const zusatz = schritt.state === 'failed' ? (typeof hilfe !== 'function' ? hilfe : schritt.detail ? hilfe(schritt.detail) : sag('Der Projektor sagt gerade nicht, welcher Bildmodus läuft. Versuch es gleich noch einmal.'))
    : schritt.state === 'other_mode' ? anderswo(schritt.detail)
    : schritt.state === 'unchanged' ? sag('War nicht verändert.') : schritt.part === 'dble' || schritt.part === 'tone' ? (schritt.detail ? sag('Steht wieder auf „{0}“.', sag(schritt.detail)) : '') : '';
  return el('li', {}, symbol(), el('span', {}, name), zusatz ? el('small', {}, zusatz) : null);
}
const warte = ms => new Promise(r => setTimeout(r, ruhig.matches ? 0 : ms));

function frageEntfernen() {
  const kopie = el('button', { class: 'knopf', type: 'button', onclick: sichereKalibrierung }, sag('Kalibrierung sichern'));
  oeffne(sag('App vom Projektor entfernen?'), [
    absatz(sag('Die App beendet sich und stellt zurück, was sie geändert hat. Danach fragt dich der Projektor auf der Leinwand, ob er sie löschen soll.')),
    absatz(werte.laserCalibration.trim() ? sag('Gelöscht werden auch deine Einstellungen und die Kalibrierung.') : sag('Gelöscht werden auch deine Einstellungen.')),
    werte.laserCalibration.trim() ? el('div', {}, kopie) : '',
  ], [knopf(sag('App entfernen'), () => fahreHerunter(true), 'loeschen voll'), schliessen(sag('Behalten'))]);
}
function sichereKalibrierung() {
  const verweis = el('a', { href: URL.createObjectURL(new Blob([werte.laserCalibration], { type: 'text/plain' })), download: sag('laser-kalibrierung.txt') });
  verweis.click();
  setTimeout(() => URL.revokeObjectURL(verweis.href), 1000);
}

async function fahreHerunter(entfernen) {
  const liste = el('ul', { class: 'punkte' }, ...['gate', 'laser', 'lut', 'dble', 'tone'].map((part, i) => punkt({ part, state: i ? 'wartet' : 'laeuft' })));
  oeffne(sag('Projektor wird zurückgestellt'), [liste], []);
  stelltZurueck = true;
  ziel = null;
  let bericht;
  try {
    bericht = await api('/api/remove', { uninstall: entfernen }, 15000);
  } catch (e) {
    stelltZurueck = false;
    oeffne(sag('Das hat nicht geklappt'), [absatz(e.message, ' ', sag('Der Projektor ist vielleicht noch nicht zurückgestellt.'))],
      [knopf(sag('Noch einmal versuchen'), () => fahreHerunter(entfernen)), schliessen(sag('Schließen'))]);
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
    text($('d-titel'), sag('Noch nicht alles zurückgestellt'));
    liste.after(absatz(sag('Die App ist noch da, damit nichts verändert zurückbleibt.')));
    $('d-knoepfe').replaceChildren(knopf(sag('Noch einmal versuchen'), () => fahreHerunter(entfernen)), schliessen(sag('Schließen')));
  } else if (!entfernen) {
    text($('d-titel'), sag('Alles zurückgestellt'));
    liste.after(absatz(sag('Die App ruht, auch nach einem Neustart. Über den Schalter holst du sie zurück.')));
    $('d-knoepfe').replaceChildren(schliessen(sag('Fertig')));
  } else {
    text($('d-titel'), sag('Jetzt am Projektor bestätigen'));
    liste.after(absatz(bericht.dialog === 'requested' ? sag('Alles ist zurückgestellt. Auf der Leinwand erscheint gleich die Frage, ob du die App deinstallieren willst.')
      : sag('Alles ist zurückgestellt. Dieser Projektor öffnet die Frage zum Deinstallieren nicht von selbst.')),
    absatz(el('strong', {}, sag('Keine Frage zu sehen?')), ' ', sag('Dann am Projektor: Einstellungen, Apps, „XGIMI Dynamic Engine“, Deinstallieren.')));
    $('d-knoepfe').replaceChildren(knopf(sag('Frage noch einmal zeigen'), () => fahreHerunter(true)), schliessen(sag('Doch behalten')));
    wartetAufWeg();
  }
}
/** Nach dem Löschen antwortet die App nicht mehr. Mehr lässt sich von hier aus nicht feststellen. */
async function wartetAufWeg() {
  for (let still = 0; dialog.open && still < 3;) {
    await new Promise(r => setTimeout(r, 1500));
    try {
      if ((await api('/api/telemetry', undefined, 2000)).running) {
        if (dialog.open) oeffne(sag('Die App läuft wieder'), [absatz(sag('Sie wurde gerade wieder eingeschaltet, vielleicht an einem anderen Gerät. Bestätige am Projektor noch nicht. Stelle ihn erst noch einmal zurück.'))],
          [knopf(sag('Zurückstellen'), () => fahreHerunter(true)), schliessen(sag('Doch behalten'))]);
        return;
      }
      still = 0;
    } catch (e) { still = e.status === 0 ? still + 1 : 0; } // Auch eine Ablehnung kommt von der App
  }
  if (!dialog.open) return;
  oeffne(sag('Die App antwortet nicht mehr'), [
    absatz(sag('Hast du am Projektor bestätigt, ist sie entfernt. Laser, Bildkurve, DBLE und Tone Mapping stehen wieder wie vor der App.')),
    absatz(el('strong', {}, sag('Noch eins:')), ' ', sag('Schalte Netzwerk-ADB am Projektor wieder aus, falls es vom Installieren noch an ist.')),
  ], [schliessen(sag('Fertig'))]);
}
$('weg').addEventListener('click', frageEntfernen);
$('beenden').addEventListener('click', () => fahreHerunter(false));

/* ---------- Kalibrieren ---------- */

const MESSSTUFEN = [200, 100, 50, 25];
const VORGABE = { gamma: '2.21', rot: ['0.7215', '0.2788'], gruen: ['0.1125', '0.8253'], blau: ['0.1365', '0.0462'] };
const ENTWURF = 'kalibrierung-entwurf';
const komma = s => String(s).trim().replace(/[.,]/, DEUTSCH ? ',' : '.');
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
    return el('div', { class: 'stufe', 'data-stufe': s, role: 'group', 'aria-label': sag('Laserstufe {0}', s) },
      el('button', { class: 'knopf', type: 'button', onclick: () => halte(+s) }, sag('Stufe {0} halten', s), el('span', { class: 'stand', 'aria-live': 'polite' })),
      feld('x', x, 'x'), feld('y', y, 'y'), feld('Y', Y, 'Y', 'cd/m²'), el('p', { class: 'fehler', role: 'alert' }));
  }));
  const g = k => f[k][0] ? f[k] : VORGABE[k].map(komma);
  const gamma = feld('gamma', f.gamma || komma(VORGABE.gamma), 'Gamma', komma(VORGABE.gamma));
  gamma.classList.add('ganz');
  $('grund').replaceChildren(...['rot', 'gruen', 'blau'].flatMap(k => {
    const name = { rot: sag('Rot'), gruen: sag('Grün'), blau: sag('Blau') }[k];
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
    i === 0 ? sag('voller Laser') : i === zeilen.length - 1 ? sag('am tiefsten gedimmt') : '')));
  text($('drift-art'), gemessen ? sag('Dasselbe graue Testbild auf jeder Stufe. Aus deiner Messung, der Farbstich ist doppelt so stark gezeichnet.')
    : sag('Dasselbe graue Testbild auf jeder Stufe. Das ist ein Beispiel, keine Messung.'));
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
  { gut: sag('Die App läuft'), schlecht: sag('Die App ruht'), ok: () => tele.running, knopf: sag('Einschalten'), tun: async () => { await schalte(true); text($('kal-fehler'), wechselFehler); } },
  { gut: sag('SDR-Signal liegt an'), schlecht: sag('Es liegt HDR an. Gib vom Zuspieler SDR aus'), ok: () => tele.running && !tele.hdr },
  { gut: sag('XGIMIs DBLE ist aus'), schlecht: sag('XGIMIs DBLE ist an. Schalte es im Bildmenü des Projektors aus'), ok: () => tele.running && [0, 2].includes(tele.nativeDble) },
  { gut: sag('Keine Statuszeile im Bild'), schlecht: sag('Die Statuszeile steht im Bild'), ok: () => !werte.hudEnabled, knopf: sag('Ausblenden'), tun: () => stelle({ hudEnabled: false }).catch(e => text($('kal-fehler'), e.message)) },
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
  const aktiv = tele.calibrationState === 'aktiv', gespeichert = tabelle().length > 0;
  text($('kal-lage'), aktiv ? sag('Deine Kalibrierung ist aktiv. Sie gilt, solange am Projektor die Helligkeit für Stufe {0} eingestellt ist.', tele.ceil)
    : gespeichert && bereit() ? greiftNicht()
    : gespeichert ? sag('Eine Kalibrierung ist gespeichert. Sie greift, sobald die App läuft.')
    : sag('Hier bringst du der App bei, wie sich dein Weiß beim Dimmen verfärbt. Danach gleicht sie das aus.'));

  const testbild = tele.running && tele.vssOpen ? sag('Testbild kommt an, hellster Wert {0}', prozent(tele.maxRgb / 2.55, 0)) : null;
  const lagen = PRUEFUNGEN.map(p => ({ ok: p.ok(), satz: p.ok() ? p.gut : p.schlecht, p }));
  if (tele.running) lagen.push({ ok: !!testbild, satz: testbild || sag('Kein Zugriff auf das Bild. Zum Messen ist das egal'), p: {} });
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
    ? (ohneMessung ? sag('Unter Stufe {0} hast du nichts gemessen, dort gibt es nichts zu prüfen.', tiefste) + ' ' : '') + sag('Die App korrigiert jetzt. Halte jede Stufe und miss noch einmal: x, y und Y sollen bleiben wie bei Stufe {0}. Zeig dafür höchstens {1} Grau, sonst fehlt auf der kleinsten Stufe Reserve. Ist Y auf den kleinen Stufen zu hoch, erhöhe unten das Gamma. Ist es zu niedrig, verringere es.', tele.ceil, prozent(graugrenze()))
    : aktiv ? sag('Beim Messen korrigiert die App nicht. Ist alles gespeichert, kannst du oben auf „Prüfen“ wechseln.') : sag('Beim Messen korrigiert die App nicht. „Prüfen“ geht, sobald eine Kalibrierung aktiv ist.'));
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
      anzeige.replaceChildren(...{ '': [], wartet: [el('span', { class: 'warte' }), sag('stellt ein')], da: [zeichen('i-haken', 'haken'), sag('liegt an')] }[stand]);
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
  if (halb) return melde(sag('Hier fehlt noch ein Wert.'), [...halb.ort.closest('.stufe').querySelectorAll('input')].find(i => !i.value.trim()));
  if (stufen.length < 2) return melde(sag('Miss mindestens zwei Stufen, die oberste gehört dazu.'));
  $('kal-speichern').setAttribute('aria-busy', 'true');
  try {
    await stelle({ laserCalibration: zeilen.map(z => z.inhalt).join('\n') + '\n' });
    localStorage.removeItem(ENTWURF);
    $('ergebnis').scrollIntoView({ behavior: ruhig.matches ? 'auto' : 'smooth', block: 'start' });
  } catch (e) {
    const nr = /^Zeile (\d+): (.*)/.exec(e.message), z = nr && zeilen[nr[1] - 1];
    melde((z ? nr[2] : e.message).replace(/\.?$/, '.'), z && z.ort);
  }
  $('kal-speichern').removeAttribute('aria-busy');
});
$('kal-loeschen').addEventListener('click', () => oeffne(sag('Kalibrierung löschen?'),
  [absatz(sag('Die Messwerte sind dann weg. Ohne sie kann sich die Farbe mit dem Laser verschieben.'))],
  [knopf(sag('Kalibrierung löschen'), async () => {
    try {
      await stelle({ laserCalibration: '' });
      localStorage.removeItem(ENTWURF);
      kalGeladen = false;
      dialog.close();
      zeichneKalibrieren();
    } catch (e) { $('d-text').append(el('p', { class: 'fehler' }, e.message)); }
  }, 'loeschen voll'), schliessen(sag('Behalten'))]));

const sprachwahl = document.querySelector('.sprache');
markiere(sprachwahl, DEUTSCH ? 0 : 1);
pfeiltasten(sprachwahl);
sprachwahl.addEventListener('click', e => {
  const wahl = e.target.closest('button');
  if (!wahl || wahl.getAttribute('aria-checked') === 'true') return;
  markiere(sprachwahl, wahl.lang === 'de' ? 0 : 1);
  localStorage.setItem('sprache', wahl.lang);
  location.reload();
});

baueRegler();
zeigeAnsicht();
abfragen();
