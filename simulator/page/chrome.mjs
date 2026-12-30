import { spawn, spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
export const warte = ms => new Promise(r => setTimeout(r, ms));
export async function chrome() {
  const profil = mkdtempSync(join(process.env.TMPDIR || tmpdir(), 'chr-'));
  const p = spawn('/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', ['--headless=new', '--disable-gpu', '--hide-scrollbars', '--no-first-run', '--remote-debugging-port=0', '--user-data-dir=' + profil, 'about:blank'], { stdio: ['ignore', 'ignore', 'pipe'] });
  const ws = await new Promise((ok, nein) => {
    let s = ''; p.stderr.on('data', d => { s += d; const m = /ws:\/\/\S+/.exec(s); if (m) ok(m[0]); });
    p.on('exit', c => nein(new Error('Chrome beendet ' + c + '\n' + s.slice(-800)))); setTimeout(() => nein(new Error('Chrome startet nicht\n' + s.slice(-800))), 15000);
  });
  const base = 'http://' + new URL(ws).host;
  const b = new WebSocket(ws); await new Promise(r => b.onopen = r); let hn = 0; const hoffen = new Map();
  b.onmessage = e => { const m = JSON.parse(e.data); if (m.id) { hoffen.get(m.id)(m.result); hoffen.delete(m.id); } };
  const haupt = (method, params) => new Promise(ok => { hoffen.set(++hn, ok); b.send(JSON.stringify({ id: hn, method, params })); });
  return {
    async seite(url, { breite = 1440, hoehe = 900, ruhig = false, skala = 1, mobil = false, sprache = 'de' } = {}) {
      const { targetId } = await haupt('Target.createTarget', { url: 'about:blank', newWindow: true });
      const t = (await (await fetch(base + '/json')).json()).find(x => x.id === targetId);
      const s = new WebSocket(t.webSocketDebuggerUrl); await new Promise(r => s.onopen = r);
      let n = 0; const offen = new Map(), fehler = [];
      s.onmessage = e => { const m = JSON.parse(e.data);
        if (m.id) { const [ok, nein] = offen.get(m.id); offen.delete(m.id); m.error ? nein(new Error(m.error.message)) : ok(m.result); }
        else if (m.method === 'Runtime.exceptionThrown') fehler.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
        else if (m.method === 'Runtime.consoleAPICalled' && m.params.type === 'error') fehler.push(JSON.stringify(m.params.args.map(a => a.value)));
        else if (m.method === 'Log.entryAdded' && m.params.entry.level === 'error') fehler.push(m.params.entry.text + ' ' + (m.params.entry.url || '')); };
      const c = (method, params = {}) => new Promise((ok, nein) => { offen.set(++n, [ok, nein]); s.send(JSON.stringify({ id: n, method, params })); });
      await Promise.all([c('Page.enable'), c('Runtime.enable'), c('Log.enable')]);
      await c('Emulation.setDeviceMetricsOverride', { width: breite, height: hoehe, deviceScaleFactor: skala, mobile: mobil });
      await c('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: 'dark' }, { name: 'prefers-reduced-motion', value: ruhig ? 'reduce' : 'no-preference' }] });
      await c('Page.addScriptToEvaluateOnNewDocument', { source: `if (!sessionStorage.offen) { sessionStorage.offen = 1; localStorage.language = '${sprache}'; }` });
      await c('Page.navigate', { url }); await warte(900);
      const js = async (x) => { const r = await c('Runtime.evaluate', { expression: x, awaitPromise: true, returnByValue: true, userGesture: true }); if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text); return r.result.value; };
      return { c, js, fehler,
        async bild(datei, ganz = true) {
          const h = ganz ? Math.min(6000, await js('document.documentElement.scrollHeight')) : hoehe;
          await c('Emulation.setDeviceMetricsOverride', { width: breite, height: Math.max(h, hoehe), deviceScaleFactor: skala, mobile: mobil }); await warte(120);
          const r = await c('Page.captureScreenshot', { format: 'png' }); writeFileSync(datei, Buffer.from(r.data, 'base64'));
          await c('Emulation.setDeviceMetricsOverride', { width: breite, height: hoehe, deviceScaleFactor: skala, mobile: mobil }); return datei; },
        async taste(key, code = key, vk = 0, text) { const p = { key, code, windowsVirtualKeyCode: vk, ...(text ? { text } : {}) }; await c('Input.dispatchKeyEvent', { type: 'keyDown', ...p }); await c('Input.dispatchKeyEvent', { type: 'keyUp', ...p }); },
        zu: () => c('Page.close').catch(() => {}) };
    },
    ende() { p.kill('SIGKILL'); setTimeout(() => rmSync(profil, { recursive: true, force: true }), 200); },
  };
}
