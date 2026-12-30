import { spawn } from 'node:child_process';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
export const wait = ms => new Promise(r => setTimeout(r, ms));
export async function chrome() {
  const profile = mkdtempSync(join(process.env.TMPDIR || tmpdir(), 'chr-'));
  const p = spawn('/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', ['--headless=new', '--disable-gpu', '--hide-scrollbars', '--no-first-run', '--remote-debugging-port=0', '--user-data-dir=' + profile, 'about:blank'], { stdio: ['ignore', 'ignore', 'pipe'] });
  const ws = await new Promise((ok, no) => {
    let s = ''; p.stderr.on('data', d => { s += d; const m = /ws:\/\/\S+/.exec(s); if (m) ok(m[0]); });
    p.on('exit', c => no(new Error('Chrome exited with ' + c + '\n' + s.slice(-800)))); setTimeout(() => no(new Error('Chrome does not start\n' + s.slice(-800))), 15000);
  });
  const base = 'http://' + new URL(ws).host;
  const b = new WebSocket(ws); await new Promise(r => b.onopen = r); let calls = 0; const pending = new Map();
  b.onmessage = e => { const m = JSON.parse(e.data); if (m.id) { pending.get(m.id)(m.result); pending.delete(m.id); } };
  const browser = (method, params) => new Promise(ok => { pending.set(++calls, ok); b.send(JSON.stringify({ id: calls, method, params })); });
  return {
    async page(url, { width = 1440, height = 900, calm = false, scale = 1, mobile = false, language = 'en' } = {}) {
      const { targetId } = await browser('Target.createTarget', { url: 'about:blank', newWindow: true });
      const t = (await (await fetch(base + '/json')).json()).find(x => x.id === targetId);
      const s = new WebSocket(t.webSocketDebuggerUrl); await new Promise(r => s.onopen = r);
      let n = 0; const open = new Map(), errors = [];
      s.onmessage = e => { const m = JSON.parse(e.data);
        if (m.id) { const [ok, no] = open.get(m.id); open.delete(m.id); m.error ? no(new Error(m.error.message)) : ok(m.result); }
        else if (m.method === 'Runtime.exceptionThrown') errors.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
        else if (m.method === 'Runtime.consoleAPICalled' && m.params.type === 'error') errors.push(JSON.stringify(m.params.args.map(a => a.value)));
        else if (m.method === 'Log.entryAdded' && m.params.entry.level === 'error') errors.push(m.params.entry.text + ' ' + (m.params.entry.url || '')); };
      const c = (method, params = {}) => new Promise((ok, no) => { open.set(++n, [ok, no]); s.send(JSON.stringify({ id: n, method, params })); });
      const size = h => c('Emulation.setDeviceMetricsOverride', { width, height: h, deviceScaleFactor: scale, mobile });
      await Promise.all([c('Page.enable'), c('Runtime.enable'), c('Log.enable')]);
      await size(height);
      await c('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: 'dark' }, { name: 'prefers-reduced-motion', value: calm ? 'reduce' : 'no-preference' }] });
      await c('Page.addScriptToEvaluateOnNewDocument', { source: `if (!sessionStorage.opened) { sessionStorage.opened = 1; localStorage.language = '${language}'; }` });
      await c('Page.navigate', { url }); await wait(900);
      const js = async x => { const r = await c('Runtime.evaluate', { expression: x, awaitPromise: true, returnByValue: true, userGesture: true }); if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text); return r.result.value; };
      return { c, js, errors,
        async picture(file, whole = true) {
          const h = whole ? Math.min(6000, await js('document.documentElement.scrollHeight')) : height;
          await size(Math.max(h, height)); await wait(120);
          const r = await c('Page.captureScreenshot', { format: 'png' }); writeFileSync(file, Buffer.from(r.data, 'base64'));
          await size(height); return file; },
        /** One part of the page, with what is transparent left transparent */
        async clip(file, clip) { await c('Emulation.setDefaultBackgroundColorOverride', { color: { r: 0, g: 0, b: 0, a: 0 } }); const r = await c('Page.captureScreenshot', { format: 'png', clip, captureBeyondViewport: true }); writeFileSync(file, Buffer.from(r.data, 'base64')); },
        async key(key, code = key, vk = 0, text) { const p = { key, code, windowsVirtualKeyCode: vk, ...(text ? { text } : {}) }; await c('Input.dispatchKeyEvent', { type: 'keyDown', ...p }); await c('Input.dispatchKeyEvent', { type: 'keyUp', ...p }); } };
    },
    end() { p.kill('SIGKILL'); setTimeout(() => rmSync(profile, { recursive: true, force: true }), 200); },
  };
}
