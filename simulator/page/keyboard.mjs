import { run, wait, finish } from './run.mjs';
const t = id => `document.getElementById('${id}').textContent`;
const focused = `(()=>{const e=document.activeElement;return (e.id||e.className||e.tagName)+':'+(e.textContent||e.name||'').trim().slice(0,24)})()`;
const confirmed = state => `${t('state')}==='Dynamic dimming is ${state}' && ${t('confirmation')}==='Confirmed by the projector'`;
await Promise.all([
run('keyboard', async h => {
  await h.post('/api/dynamics', { on: true }); await h.post('/api/config', { laserCalibration: h.CAL }); const g = await h.page();
  const way = []; for (let i = 0; i < 6; i++) { await g.key('Tab', 'Tab', 9); way.push(await g.js(focused)); } console.log('     Tab order:', way.join(' > '));
  await h.until(g, confirmed('on')); await g.js(`$('switch').focus()`); await g.key(' ', 'Space', 32, ' '); h.ok('Space switches off', await h.until(g, confirmed('off')) >= 0);
  await g.key('Enter', 'Enter', 13, '\r'); h.ok('Enter switches on', await h.until(g, confirmed('on')) >= 0);
  await g.picture(h.folder + 'keyboard-focus.png', false);
  await g.js(`location.hash='settings'`); await wait(300); await g.js(`document.querySelector('#controls [tabindex="0"]').focus()`); await g.key('ArrowLeft', 'ArrowLeft', 37); await wait(400);
  h.ok('an arrow key chooses', (await h.settings()).sdrDimmingFloor === 50 && (await g.js(focused)).includes('Medium'), await g.js(focused));
  await g.key('Tab', 'Tab', 9); h.ok('Tab leaves the choice', /Calm|Normal/.test(await g.js(focused)), await g.js(focused));
  await g.js(`$('remove').focus()`); await g.key('Enter', 'Enter', 13, '\r'); await wait(300); h.ok('the dialog has the focus', await g.js(`dialog.contains(document.activeElement)`));
  for (let i = 0; i < 7; i++) { await g.key('Tab', 'Tab', 9); } h.ok('the focus stays in the dialog', await g.js(`dialog.contains(document.activeElement) || document.activeElement === document.body`), await g.js(focused));
  await g.key('Escape', 'Escape', 27); await wait(200); h.ok('Esc closes it, focus returns', await g.js(`!dialog.open && document.activeElement.id === 'remove'`), await g.js(focused)); h.ok('the app keeps running', (await h.tele()).running);
}),
run('calm', async h => {
  await h.rig('scene=cellar'); const g = await h.page('/', { calm: true }); await g.js(`$('switch').click()`); h.ok('switches without motion', await h.until(g, confirmed('on')) >= 0);
  await wait(150); h.ok('no animation runs', await g.js(`document.getAnimations().filter(a => a.playState==='running').length`) === 0, await g.js(`document.getAnimations().filter(a => a.playState==='running').map(a=>a.animationName||a.transitionProperty).join()`));
  await g.js(`location.hash='settings'`); await wait(300); await g.js(`document.querySelectorAll('#controls .segmented')[2].children[0].click()`); h.ok('the small picture does not play', await g.js(`document.querySelectorAll('.picture .light')[1].getAnimations().filter(a=>!(a instanceof CSSTransition)).length`) === 0);
}),
run('motion', async h => {
  await h.post('/api/config', { laserCalibration: h.CAL }); await h.rig('scene=cellar'); const g = await h.page(); await h.post('/api/dynamics', { on: true }); await wait(2500);
  await g.js(`window.frames_=[]; let l=performance.now(); (function f(n){frames_.push(n-l); l=n; requestAnimationFrame(f)})(l); $('switch').click()`); await wait(1500);
  const b = await g.js(`frames_.slice(2)`); b.sort((x, y) => x - y); console.log(`     Switching: ${b.length} frames, median ${b[b.length >> 1].toFixed(1)} ms, longest ${b.at(-1).toFixed(1)} ms`); h.ok('runs smoothly', b.at(-1) < 60, b.at(-1));
}),
]);
await finish();
