// drive.mjs <old.apk> <new.apk> <next.apk>: what the owner does with the app, on the virtual TV. Called by verify.sh tv drive.
import { execFileSync } from 'node:child_process';
import { chrome, wait } from '../../../../simulator/page/chrome.mjs';
const [OLD, NEW, NEXT] = process.argv.slice(2), { SDK_TV, TV, TV_PAGE, OUT } = process.env;
const APP = 'com.xgimi.dynamicengine', B = `http://127.0.0.1:${TV_PAGE}`;
const adb = (...a) => { try { return execFileSync(SDK_TV + '/platform-tools/adb', ['-s', 'emulator-' + TV, ...a], { encoding: 'utf8', timeout: 60000, env: { ...process.env, HOME: SDK_TV + '/home' }, stdio: ['ignore', 'pipe', 'pipe'] }).replaceAll('\r', '').trim(); } catch (e) { return 'failed: ' + (e.stderr || e.message).trim(); } };
const sh = command => adb('shell', command);
const get = path => fetch(B + path, { signal: AbortSignal.timeout(2500) }).then(r => r.json());
const post = (path, x) => fetch(B + path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(x) }).then(r => r.json());
async function until(what, ms = 20000) { const start = Date.now(); while (Date.now() - start < ms) { try { if (await what()) return true; } catch { /* nobody answers while versions change */ } await wait(200); } return false; }
let failed = 0; const ok = (what, good, more = '') => { if (!good) failed++; console.log((good ? 'ok   ' : 'FAIL ') + what + (more === '' ? '' : ': ' + more)); };
const version = () => get('/api/auth').then(x => x.version), dims = () => get('/api/telemetry').then(t => t.running && t.written && t.vssOpen && t.mode === 'dynamics');
const forward = () => adb('forward', 'tcp:' + TV_PAGE, 'tcp:8787'), open = () => sh(`am start -W -n ${APP}/.MainActivity`), versionOf = v => until(async () => await version() === v, 30000);
const now = async () => { try { const t = await get('/api/telemetry'); return `${await version()}, ${t.mode}, ${t.blanked ? 'black picture, laser off' : 'laser ' + t.laser}, error '${t.lastError}'`; } catch { return 'no answer'; } };
/** Follows the light over ms: the largest step between two pictures, of the light and of a grey in the picture. */
async function follow(ms) {
  const rows = new Map(); for (const end = Date.now() + ms; Date.now() < end; await wait(30)) { try { const t = await get('/api/telemetry'); rows.set(t.ts, t); } catch { /* counted by the length */ } }
  const seen = [...rows.values()].sort((a, b) => a.ts - b.ts).filter(t => !t.blanked && t.maxRgb > 2 && t.lightPct > 0), step = f => { let most = 0; for (let i = 1; i < seen.length; i++) if (seen[i].ts - seen[i - 1].ts < 250) most = Math.max(most, Math.abs(Math.log(f(seen[i]) / f(seen[i - 1])))); return 100 * most; };
  return { pictures: seen.length, light: step(t => t.lightPct), grey: step(t => t.lightPct * t.gain), black: [...rows.values()].filter(t => t.blanked).length, from: Math.min(...seen.map(t => t.laser)), to: Math.max(...seen.map(t => t.laser)) };
}

forward(); [OLD, NEW, NEXT].forEach((f, i) => adb('push', f, `/data/local/tmp/v${i}.apk`)); sh('settings put global verifier_verify_adb_installs 0');
// 1. The version from before is dimming, this one comes over it
sh(`pm uninstall ${APP}`); sh('rm -f /sdcard/Download/*.apk*'); console.log('     before:', sh('pm install /data/local/tmp/v0.apk')); open(); await until(version);
await post('/api/config', { enabled: true, sdrDimmingFloor: 50 }); ok('the version from before dims', await until(dims, 30000), await now());
const before = await version(), installed = sh('pm install -r /data/local/tmp/v1.apk'); ok('this version installs over it', installed === 'Success', installed);
await wait(1500); const mine = sh(`dumpsys package ${APP}`).match(/versionName=(\S+)/)?.[1];
ok('it comes back and dims without being opened', await versionOf(mine) && await until(dims, 30000), await now()); ok('and keeps the settings', (await get('/api/status')).settings.sdrDimmingFloor === 50);
// 2. It starts, and stays
const one = open(); await wait(4000); const pid = sh(`pidof ${APP}`); await wait(3000); ok('opened by hand it stays open', !!pid && pid === sh(`pidof ${APP}`) && /Status: ok/.test(one), 'process ' + pid);
adb('exec-out', 'true'); sh('screencap -p /sdcard/v.png'); adb('pull', '/sdcard/v.png', OUT + '/tv-start-screen.png'); sh('rm -f /sdcard/v.png');
sh('input keyevent 19 19 19 19 19 19 22 23'); // the remote: up to the top, right to the button, OK
ok('its button ends the engine on the projector', await until(() => get('/api/telemetry').then(t => !t.running && t.mode === 'off'), 8000), await now());
sh('input keyevent 23'); ok('and starts it again', await until(dims, 15000), await now());
// 3. The light, for one round of its six scenes (VSSCapture.java), one of them black
const l = await follow(25000); ok('the light has no steps', l.pictures > 150 && l.black > 5 && l.light < 5 && l.grey < 3, `${l.pictures} pictures, laser ${l.from} to ${l.to}, largest step ${l.light.toFixed(1)}% of the light and ${l.grey.toFixed(1)}% of grey, ${l.black} pictures black`);
// 4. The next version over the page. The app is not in front and may not open windows, so the file goes to Download, as on the projector
sh('input keyevent KEYCODE_HOME'); await wait(1500);
const c = await chrome(); let exit = 1;
try {
  const g = await c.page(B + '/', { language: 'en' }), title = `document.getElementById('d-title').textContent`, sees = (x, ms) => until(() => g.js(x), ms);
  await g.js(`document.querySelector('nav a[href="#settings"]').click()`); await wait(700);
  ok('the update button is on the first screen of the settings', await g.js(`(b => { const r = b.getBoundingClientRect(); return scrollY === 0 && r.top >= 0 && r.bottom <= innerHeight && b.contains(document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2)); })(document.getElementById('update'))`)); await g.picture(OUT + '/page-1-settings.png', false);
  const { root } = await g.c('DOM.getDocument'), { nodeId } = await g.c('DOM.querySelector', { nodeId: root.nodeId, selector: '#update-file' }); await g.c('DOM.setFileInputFiles', { nodeId, files: [NEXT] });
  ok('the page names the version in the file', await sees(`${title} === 'Install version 9.9.9?'`), await g.js(title)); await g.picture(OUT + '/page-2-question.png', false);
  await g.js(`document.querySelector('#d-buttons button').click()`); ok('it says what to do on the projector', await sees(`${title} === 'Now confirm on the projector' && document.querySelectorAll('#d-text li').length === 3`, 30000), await g.js(`document.getElementById('d-text').textContent`)); await g.picture(OUT + '/page-3-confirm.png', false);
  const file = sh('ls /sdcard/Download/*.apk*'); ok('the file is in Download', /^\/sdcard\/Download\/XgimiDynamicEngine\.apk1$/.test(file), file);
  sh(`cp ${file} /data/local/tmp/d.apk`); const done = sh('pm install -r /data/local/tmp/d.apk'); ok('it installs from there', done === 'Success', done); // stands in for the projector's file manager
  ok('the page notices the new version', await sees(`${title} === 'Version 9.9.9 is running'`, 40000), await g.js(title)); await g.picture(OUT + '/page-4-running.png', false);
  await g.js(`document.querySelector('#d-buttons button').click()`); ok('and is then the page of that version', await sees(`document.readyState === 'complete' && document.getElementById('installed').textContent === '9.9.9'`));
  ok('it dims again, with the same settings', await until(dims, 30000) && (await get('/api/status')).settings.sdrDimmingFloor === 50, await now()); exit = 0;
} catch (e) { ok('runs through', false, e.stack); } finally { c.end(); }
// 5. The TV restarts
adb('reboot'); await wait(6000); await until(() => sh('getprop sys.boot_completed') === '1', 90000); forward();
ok('after a restart of the TV it dims without being opened', await until(dims, 60000), await now());
let log = []; try { log = (await get('/api/status')).run.log.map(x => x[1]); } catch { /* told above */ } const bad = log.filter(x => /crash|not readable/i.test(x)); ok('its log knows no crash', log.length > 0 && !bad.length, bad.join(' | ') || log.length + ' entries');
sh(`pm uninstall ${APP}`); sh('rm -f /sdcard/Download/*.apk* /data/local/tmp/*.apk');
console.log(`     from ${before} to ${mine} to 9.9.9`); console.log(failed ? failed + ' FAILED' : 'all ok'); setTimeout(() => process.exit(failed || exit ? 1 : 0), 400);
