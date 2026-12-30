// Starts a simulator and a window of its own for every check. Called by simulator/run.sh page.
import { spawn } from 'node:child_process';
import { chrome, wait } from './chrome.mjs';
const ROOT = new URL('../../', import.meta.url).pathname, OUT = ROOT + 'build/page/';   // pictures
const CAL = `gamma 2.21\nred 0.7215 0.2788\ngreen 0.1125 0.8253\nblue 0.1365 0.0462\n300 0.3127 0.3290 20\n200 0.3130 0.3270 15.4\n100 0.3150 0.3230 10.8\n50 0.3190 0.3150 8.4\n25 0.3260 0.3040 7.2\n`;
const chosen = process.argv.slice(2);
const c = await chrome(); const servers = [];
let port = +process.env.SIM_PORT, failed = 0;
async function run(name, fn) {
  if (chosen.length && !chosen.includes(name)) return;
  const p = port += 2, B = `http://127.0.0.1:${p}`;
  const s = spawn(process.env.SIM_JAVA, ['-Dport=' + p, '-cp', process.env.SIM_CP, 'com.xgimi.dynamicengine.Desktop', 'serve'], { cwd: ROOT, stdio: 'ignore' });
  servers.push(s);
  for (let i = 0; i < 40; i++) { try { await fetch(B + '/api/telemetry'); await fetch(`http://127.0.0.1:${p + 1}/?`); break; } catch { await wait(150); } }
  const pages = [];
  const h = {
    B, server: s, folder: OUT, rig: q => fetch(`http://127.0.0.1:${p + 1}/?${q}`),
    post: (path, x) => fetch(B + path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(x) }).then(r => r.json()),
    tele: () => fetch(B + '/api/telemetry').then(r => r.json()),
    settings: () => fetch(B + '/api/status').then(r => r.json()).then(s => s.settings),
    page: async (path = '/', o = {}) => { const x = await c.page(B + path, o); if (await x.js('document.hidden')) throw new Error('window is covered'); pages.push(x); return x; },
    phone: (path = '/', o = {}) => h.page(path, { width: 390, height: 844, scale: 2, mobile: true, ...o }),
    ok: (what, good, more = '') => { if (!good) failed++; console.log((good ? 'ok   ' : 'FAIL ') + name + ': ' + what + (good ? '' : '  ' + more)); },
    picture: (x, n, whole) => x.picture(OUT + name + '-' + n + '.png', whole),
    // A page that loads again has nothing to ask yet: that is a no, not an error
    until: async (x, expression, ms = 6000) => { const t = Date.now(); let error; while (Date.now() - t < ms) { try { error = 0; if (await x.js(expression)) return Date.now() - t; } catch (e) { error = e; } await wait(40); } if (error) console.log('     ' + error.message); return -1; },
    CAL };
  try { await fn(h); } catch (e) { h.ok('runs through', false, e.stack); }
  for (const x of pages) if (!s.killed) h.ok('no empty bar', await x.js(`(b => !b || b.hidden || b.textContent !== '')(document.getElementById('offline'))`));
  for (const x of pages) h.ok('no errors in the console', !x.errors.filter(f => !/ERR_CONNECTION|Failed to load resource/.test(f)).length, JSON.stringify(x.errors));
}
export { run, wait };
export async function finish() { for (const s of servers) s.kill('SIGKILL'); c.end(); console.log(failed ? failed + ' FAILED' : 'all ok'); setTimeout(() => process.exit(failed ? 1 : 0), 400); }
