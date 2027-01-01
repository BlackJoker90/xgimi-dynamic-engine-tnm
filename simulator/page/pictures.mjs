// Draws the pictures of the README from the real page, once per language, into docs/images. Called by simulator/run.sh pictures.
import { mkdirSync, readFileSync } from 'node:fs';
import { run, wait, finish } from './run.mjs';
const DOCS = new URL('../../docs/images/', import.meta.url).pathname;
const TEXTS = {
  en: { headline: 'Laser dimming for a calibrated picture', device: 'For the XGIMI Titan Noir Max', off: 'Off', full: 'full laser', on: 'On', follows: 'laser follows the picture' },
  de: { headline: 'Laser-Dimmung für ein kalibriertes Bild', device: 'Für den XGIMI Titan Noir Max', off: 'Aus', full: 'voller Laser', on: 'An', follows: 'Laser folgt dem Bild' },
};
const STYLE = `html,body{background:transparent;padding:0} body{width:max-content}
.phone{padding:9px;border:1px solid #4a4b4d;border-radius:46px;background:#000} .phone img{display:block;width:100%;border-radius:36px}
.window{overflow:hidden;width:1120px;border:1px solid #4a4b4d;border-radius:14px;background:var(--ground)} .window img{display:block;width:100%}
.pair{display:flex;gap:36px} .pair .phone{width:420px}
.banner{position:relative;width:1280px;height:640px;overflow:hidden;background:var(--ground)} .banner.round{border-radius:18px}
.banner header{position:absolute;top:60px;left:64px;display:flex;align-items:center;gap:16px;font-size:26px;font-weight:650;letter-spacing:-.015em} .banner .mark{width:44px;height:44px}
.banner h1{position:absolute;top:150px;left:64px;width:720px;font-size:70px;line-height:1.04;letter-spacing:-.035em;text-wrap:balance} .banner>p{position:absolute;top:322px;left:64px;font-size:25px;color:var(--ink-2)}
.banner .phone{position:absolute;top:52px;right:72px;width:348px}
.strip{position:absolute;left:0;right:0;height:92px;display:grid;grid-template-columns:repeat(21,1fr)} .strip.first{bottom:92px} .strip.second{bottom:0}
.strip p{position:absolute;inset:0 auto 0 64px;display:flex;align-items:center;gap:13px;font-size:25px;white-space:nowrap} .strip b{font-weight:650} .strip span{color:var(--ink-2)}
.strip u{width:22px;height:22px;border-radius:50%} .strip.first u{border:3px solid var(--before)} .strip.second u{background:var(--accent)}`;
/** Grey steps as on the page: the less light is left, the darker the black end. */
const strip = (name, light, bold, more) => { const floor = 6 + 44 * Math.sqrt(light);
  return `<div class="strip ${name}">${Array.from({ length: 21 }, (_, i) => { const g = Math.round(Math.hypot(floor, 238 * Math.max(0, i - 8) / 12)); return `<i style="background:rgb(${g} ${g} ${g})"></i>`; }).join('')}<p><u></u><b>${bold}</b><span>${more}</span></p></div>`; };

await Promise.all(Object.entries(TEXTS).map(([language, w]) => run('pictures-' + language, async h => {
  mkdirSync(DOCS + language, { recursive: true });
  await h.post('/api/config', { laserCalibration: h.CAL + '3 0.3280 0.3000 6.4\n' }); await h.rig('scene=night&dble=1'); await h.post('/api/dynamics', { on: true });
  const phone = await h.phone('/', { width: 430, height: 899, language, calm: true }), desk = await h.page('/#calibrate', { width: 1120, height: 728, scale: 2, language, calm: true });
  const shot = async (x, name) => 'data:image/png;base64,' + readFileSync(await x.picture(`${h.folder}raw-${language}-${name}.png`, false)).toString('base64');
  await wait(6000); const on = await shot(phone, 'on');
  await h.post('/api/dynamics', { on: false }); await wait(1500); const off = await shot(phone, 'off'); await h.post('/api/dynamics', { on: true });
  await desk.js(`scrollTo(0, 0)`); await wait(300); const calibrate = await shot(desk, 'calibrate');
  await desk.js(`location.hash = 'settings'`); await wait(600); const settings = await shot(desk, 'settings');
  await phone.js(`location.hash = 'settings'`); await wait(500); await phone.js(`document.getElementById('remove').click()`); await wait(400); const question = await shot(phone, 'question');
  await phone.js(`document.querySelector('#d-buttons .solid').click()`); await h.until(phone, `document.querySelectorAll('#d-buttons button').length === 2`, 15000); await wait(300); const done = await shot(phone, 'done');

  const sheet = await h.page('/api/discover', { width: 1400, height: 1000, scale: 2, calm: true });
  const draw = async (file, body) => {
    await sheet.js(`(async () => { document.documentElement.innerHTML = ${JSON.stringify(`<head><link rel="stylesheet" href="/ui/app.css"><style>${STYLE}</style></head><body>${body}</body>`)};
      await new Promise(r => document.querySelector('link').onload = r); await document.fonts.load('650 20px "DM Sans"'); await Promise.all([...document.images].map(i => i.decode())); })()`);
    const box = await sheet.js(`(() => { const r = document.body.firstElementChild.getBoundingClientRect(); return { x: r.x, y: r.y, width: r.width, height: r.height, scale: 1 }; })()`);
    await sheet.clip(DOCS + file, box);
  };
  const banner = shape => `<div class="banner ${shape}"><header><span class="mark"></span>Dynamic Engine</header><h1>${w.headline}</h1><p>${w.device}</p>${strip('first', 1, w.off, w.full)}${strip('second', .36, w.on, w.follows)}<div class="phone"><img src="${on}"></div></div>`;
  await draw(language + '/banner.png', banner('round')); if (language === 'en') await draw('social-preview.png', banner(''));
  await draw(language + '/compare.png', `<div class="pair"><div class="phone"><img src="${off}"></div><div class="phone"><img src="${on}"></div></div>`);
  await draw(language + '/calibrate.png', `<div class="window"><img src="${calibrate}"></div>`);
  await draw(language + '/settings.png', `<div class="window" style="height:664px"><img src="${settings}"></div>`);
  await draw(language + '/remove.png', `<div class="pair"><div class="phone"><img src="${question}"></div><div class="phone"><img src="${done}"></div></div>`);
})));
await finish();
