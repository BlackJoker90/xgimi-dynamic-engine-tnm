import { lauf, warte, schluss } from './lauf.mjs';
const t = id => `document.getElementById('${id}').textContent`;
const wo = `(()=>{const e=document.activeElement;return (e.id||e.className||e.tagName)+':'+(e.textContent||e.name||'').trim().slice(0,24)})()`;
await Promise.all([
lauf('tastatur', async h => {
  await h.post('/api/dynamics', { on: true }); await h.post('/api/config', { laserCalibration: h.KAL }); const g = await h.seite();
  const weg = []; for (let i = 0; i < 6; i++) { await g.taste('Tab', 'Tab', 9); weg.push(await g.js(wo)); } console.log('     Tab-Weg:', weg.join(' > '));
  await g.js(`$('schalter').focus()`); await g.taste(' ', 'Space', 32, ' '); h.ok('Leertaste schaltet aus', await h.bis(g, `${t('lage')}==='Dynamik ist aus' && ${t('bestaetigt')}==='Vom Projektor bestätigt'`) >= 0);
  await g.taste('Enter', 'Enter', 13, '\r'); h.ok('Eingabetaste schaltet an', await h.bis(g, `${t('lage')}==='Dynamik ist an' && ${t('bestaetigt')}==='Vom Projektor bestätigt'`) >= 0);
  await g.bild(h.ordner + 'tastatur-fokus.png', false);
  await g.js(`location.hash='einstellungen'`); await warte(300); await g.js(`document.querySelector('#regler [tabindex="0"]').focus()`); await g.taste('ArrowLeft', 'ArrowLeft', 37); await warte(400);
  h.ok('Pfeiltaste wählt', (await (await fetch(h.B + '/api/status')).json()).settings.sdrDimmingFloor === 50 && (await g.js(wo)).includes('Mittel'), await g.js(wo));
  await g.taste('Tab', 'Tab', 9); h.ok('Tab verlässt die Auswahl', (await g.js(wo)).includes('Ruhig') || (await g.js(wo)).includes('Normal'), await g.js(wo));
  await g.js(`$('weg').focus()`); await g.taste('Enter', 'Enter', 13, '\r'); await warte(300); h.ok('Dialog hat den Fokus', await g.js(`dialog.contains(document.activeElement)`));
  for (let i = 0; i < 7; i++) { await g.taste('Tab', 'Tab', 9); } h.ok('Fokus bleibt im Dialog', await g.js(`dialog.contains(document.activeElement) || document.activeElement === document.body`), await g.js(wo));
  await g.taste('Escape', 'Escape', 27); await warte(200); h.ok('Esc schließt, Fokus zurück', await g.js(`!dialog.open && document.activeElement.id === 'weg'`), await g.js(wo)); h.ok('App läuft weiter', (await h.tele()).running);
}),
lauf('ruhig', async h => {
  await h.rig('scene=keller'); const g = await h.seite('/', { ruhig: true }); await g.js(`$('schalter').click()`); h.ok('schaltet ohne Bewegung', await h.bis(g, `${t('lage')}==='Dynamik ist an' && ${t('bestaetigt')}==='Vom Projektor bestätigt'`) >= 0);
  await warte(150); h.ok('keine Animation läuft', await g.js(`document.getAnimations().filter(a => a.playState==='running').length`) === 0, await g.js(`document.getAnimations().filter(a => a.playState==='running').map(a=>a.animationName||a.transitionProperty).join()`));
  await g.js(`location.hash='einstellungen'`); await warte(300); await g.js(`document.querySelectorAll('#regler .umschalter')[2].children[0].click()`); h.ok('Bild spielt nicht ab', await g.js(`document.querySelectorAll('.bild .licht')[1].getAnimations().filter(a=>!(a instanceof CSSTransition)).length`) === 0);
}),
lauf('bewegung', async h => {
  await h.post('/api/config', { laserCalibration: h.KAL }); await h.rig('scene=keller'); const g = await h.seite(); await h.post('/api/dynamics', { on: true }); await warte(2500);
  await g.js(`window.bilder=[]; let l=performance.now(); (function f(n){bilder.push(n-l); l=n; requestAnimationFrame(f)})(l); $('schalter').click()`); await warte(1500);
  const b = await g.js(`bilder.slice(2)`); b.sort((x, y) => x - y); console.log(`     Umschalten: ${b.length} Bilder, Median ${b[b.length >> 1].toFixed(1)} ms, längstes ${b.at(-1).toFixed(1)} ms`); h.ok('ruckelfrei', b.at(-1) < 60, b.at(-1));
}),
]);
await schluss();
