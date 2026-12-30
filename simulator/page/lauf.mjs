// Startet je Prüfung einen eigenen Simulator und ein Fenster. Aufruf über simulator/run.sh page.
import { spawn } from 'node:child_process';
import { chrome, warte } from './chrome.mjs';
const WURZEL = new URL('../../', import.meta.url).pathname, O = WURZEL + 'build/page/';   // Bilder
const KAL = `gamma 2.21\nrot 0.7215 0.2788\ngruen 0.1125 0.8253\nblau 0.1365 0.0462\n300 0.3127 0.3290 20\n200 0.3130 0.3270 14.4\n100 0.3150 0.3230 8.2\n50 0.3190 0.3150 4.9\n25 0.3260 0.3040 3.1\n`;
const wahl = process.argv.slice(2);
const c = await chrome(); const server = [];
let port = +process.env.SIM_PORT, schlecht = 0;
async function lauf(name, fn) {
  if (wahl.length && !wahl.includes(name)) return;
  const p = port += 2, B = `http://127.0.0.1:${p}`;
  const s = spawn(process.env.SIM_JAVA, ['-Dport=' + p, '-cp', process.env.SIM_CP, 'com.xgimi.dynamicengine.Desktop', 'serve'], { cwd: WURZEL, stdio: 'ignore' });
  server.push(s);
  for (let i = 0; i < 40; i++) { try { await fetch(B + '/api/telemetry'); await fetch(`http://127.0.0.1:${p + 1}/?`); break; } catch { await warte(150); } }
  const seiten = [];
  const h = {
    B, server: s, ordner: O, rig: q => fetch(`http://127.0.0.1:${p + 1}/?${q}`), 
    post: (pfad, x) => fetch(B + pfad, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(x) }).then(r => r.json()),
    tele: () => fetch(B + '/api/telemetry').then(r => r.json()),
    seite: async (pfad = '/', o = {}) => { const x = await c.seite(B + pfad, o); if (await x.js('document.hidden')) throw new Error('Fenster ist verdeckt'); seiten.push(x); return x; },
    handy: (pfad = '/', o = {}) => h.seite(pfad, { breite: 390, hoehe: 844, skala: 2, mobil: true, ...o }),
    ok: (was, gut, mehr = '') => { if (!gut) schlecht++; console.log((gut ? 'ok   ' : 'FEHL ') + name + ': ' + was + (gut ? '' : '  ' + mehr)); },
    bild: (x, n, ganz) => x.bild(O + name + '-' + n + '.png', ganz),
    bis: async (x, ausdruck, ms = 6000) => { const t = Date.now(); while (Date.now() - t < ms) { if (await x.js(ausdruck)) return Date.now() - t; await warte(40); } return -1; },
    KAL };
  try { await fn(h); } catch (e) { h.ok('läuft durch', false, e.stack); }
  for (const x of seiten) if (!s.killed) h.ok('keine leere Leiste', await x.js(`$('leitung').hidden || $('leitung').textContent !== ''`));
  for (const x of seiten) h.ok('keine Fehler in der Konsole', !x.fehler.filter(f => !/ERR_CONNECTION|Failed to load resource/.test(f)).length, JSON.stringify(x.fehler));
}
export { lauf, warte };
export async function schluss() { for (const s of server) s.kill('SIGKILL'); c.ende(); console.log(schlecht ? schlecht + ' FEHLER' : 'alles ok'); setTimeout(() => process.exit(schlecht ? 1 : 0), 400); }
