import { readFileSync } from 'node:fs';
import { lauf, warte, schluss } from './lauf.mjs';
const t = id => `document.getElementById('${id}').textContent`, klick = id => `document.getElementById('${id}').click()`;
await Promise.all([
lauf('steuern', async h => {
  await h.post('/api/config', { laserCalibration: h.KAL }); await h.rig('scene=keller');
  const g = await h.seite(), m = await h.handy();
  h.ok('ruht am Anfang', await g.js(t('lage')) === 'App ruht', await g.js(t('lage'))); await h.bild(g, '1-ruht');
  await g.js(klick('schalter')); let ms = await h.bis(g, `${t('bestaetigt')}==='Vom Projektor bestätigt' && ${t('lage')}==='Dynamik ist an'`);
  h.ok(`An bestätigt nach ${ms} ms`, ms >= 0);
  await warte(2500); await h.bild(g, '2-an'); await h.bild(m, '2-an-390'); await h.bild(m, '2-an-390-erst', false);
  h.ok('Restlicht niedrig', parseFloat((await g.js(t('licht'))).replace(',', '.')) < 45, await g.js(t('licht')));
  await g.js(klick('schalter')); ms = await h.bis(g, `${t('bestaetigt')}==='Vom Projektor bestätigt' && ${t('lage')}==='Dynamik ist aus'`);
  h.ok(`Aus bestätigt nach ${ms} ms`, ms >= 0); await h.bis(g, `${t('licht')}==='100\\u00a0%'`, 1500);
  h.ok('Aus zeigt 100 %', await g.js(t('licht')) === '100\u00a0%', await g.js(t('licht')));
  await h.bild(g, '3-aus'); await h.bild(m, '3-aus-390');
  h.ok('zweites Gerät folgt', await m.js(t('lage')) === 'Dynamik ist aus');
  for (let i = 0; i < 9; i++) { await g.js(klick('schalter')); await warte(40); }
  await h.bis(g, `${t('bestaetigt')}==='Vom Projektor bestätigt'`); const x = await h.tele();
  h.ok('9 schnelle Tipper enden bei An', x.mode === 'dynamics' && await g.js(t('lage')) === 'Dynamik ist an', x.mode);
  await h.rig('scene=schwarz'); await h.bis(g, `${t('licht')}==='0\\u00a0%'`, 5000); await h.bild(g, '4-schwarz'); 
  h.ok('Schwarzbild zeigt Laser aus', (await g.js(t('w-laser'))) === 'aus', await g.js(t('w-laser')));
}),
lauf('regler', async h => {
  await h.post('/api/dynamics', { on: true }); await h.rig('scene=keller'); const g = await h.seite('/#einstellungen'), m = await h.handy('/#einstellungen');
  await h.bild(g, '1-frisch'); await h.bild(m, '1-frisch-390');
  h.ok('Empfohlen-Knopf ruht', await g.js(`$('empfohlen').disabled`));
  await g.js(`document.querySelectorAll('#regler .umschalter')[0].children[0].click()`); await warte(300);
  await g.js(`document.querySelectorAll('#regler .umschalter')[2].children[0].click()`); await warte(300);
  await g.js(`document.querySelectorAll('.kippe')[0].click()`); await warte(300);
  await g.js(`document.querySelectorAll('.kippe')[1].click()`); await warte(300);
  await g.js(`document.querySelectorAll('.kippe')[2].click()`); await warte(500);
  const s = (await (await fetch(h.B + '/api/status')).json()).settings;
  h.ok('Werte kommen an', s.sdrDimmingFloor === 100 && s.dimSpeed === 0 && s.fftbEnabled === false && s.subtitleMaskPct === 0 && s.hudEnabled === true, JSON.stringify([s.sdrDimmingFloor, s.dimSpeed, s.fftbEnabled, s.subtitleMaskPct, s.hudEnabled]));
  await h.bild(g, '2-anders');
  await g.js(klick('empfohlen')); await warte(500); const r = (await (await fetch(h.B + '/api/status')).json()).settings;
  h.ok('Empfohlen stellt zurück', r.sdrDimmingFloor === 25 && r.dimSpeed === 1 && r.fftbEnabled === true && r.subtitleMaskPct === 14 && r.hudEnabled === false);
  h.ok('Iris und Rest unberührt', Object.keys(s).filter(k => s[k] !== r[k] && typeof s[k] !== 'object').sort().join() === 'dimSpeed,fftbEnabled,hudEnabled,sdrDimmingFloor,subtitleMaskPct', Object.keys(s).filter(k => s[k] !== r[k]).join());
  await h.post('/api/config', { sdrDimmingFloor: 60 }); await warte(900); await h.bild(g, '3-eigener');
  await g.js(`$('neue-pin').value='12'; document.querySelector('#pinform .knopf').click()`); await warte(200); h.ok('kurze PIN abgelehnt', (await g.js(t('neue-pin-fehler'))).includes('4 bis 8'));
  await g.js(`$('neue-pin').value='4711'; document.querySelector('#pinform .knopf').click()`); await warte(900);
  h.ok('PIN an', (await g.js(t('pin-lage'))).startsWith('Diese Seite fragt'), await g.js(t('pin-lage')));
  await h.bis(m, `!$('anmeldung').hidden`); await h.bild(m, '4-pin-390', false);
  await m.js(`$('pin').value='1234'; document.querySelector('#anmeldung .knopf').click()`); await warte(500); h.ok('falsche PIN', (await m.js(t('pin-fehler'))).includes('stimmt nicht'), await m.js(t('pin-fehler')));
  await m.js(`$('pin').value='4711'; document.querySelector('#anmeldung .knopf').click()`); await warte(700); h.ok('richtige PIN', await m.js(`$('anmeldung').hidden && !$('v-einstellungen').hidden`));
}),
lauf('kalibrieren', async h => {
  await h.rig('scene=grau50'); const g = await h.seite('/messen'), m = await h.handy('/messen');
  h.ok('/messen öffnet Kalibrieren', await g.js('ansicht') === 'kalibrieren'); await h.bild(g, '1-ruht');
  await h.post('/api/dynamics', { on: true }); await warte(1200); await h.bild(g, '2-bereit'); await h.bild(m, '2-bereit-390');
  await g.js(`document.querySelectorAll('.stufe .knopf')[2].click()`); let ms = await h.bis(g, `document.querySelectorAll('.stufe .stand')[2].textContent==='liegt an'`);
  const x = await h.tele(); h.ok(`Stufe 100 liegt an nach ${ms} ms`, ms >= 0 && x.laser === 100, x.laser); await h.bild(g, '3-misst'); await h.bild(m, '3-misst-390');
  await g.js(`document.querySelectorAll('.stufe .knopf')[0].click()`); ms = await h.bis(g, `document.querySelectorAll('.stufe .stand')[0].textContent==='liegt an'`); h.ok('Stufe 300 liegt an', ms >= 0 && (await h.tele()).laser === 300);
  await g.js(`(()=>{const e=document.querySelector('.stufe input');const d=new DataTransfer();d.setData('text','0.3127\\t0.3290\\t20');e.dispatchEvent(new ClipboardEvent('paste',{clipboardData:d,bubbles:true,cancelable:true}))})()`);
  h.ok('Einfügen verteilt', await g.js(`[...document.querySelectorAll('.stufe')[0].querySelectorAll('input')].map(i=>i.value).join('|')`) === '0,3127|0,3290|20');
  await g.js(klick('kal-speichern')); await warte(200); h.ok('eine Stufe reicht nicht', (await g.js(t('kal-fehler'))).includes('mindestens zwei'));
  const zeilen = [['0,3130','0,3270','14,4'],['0,3150','0,9230','8,2'],['0,3190','0,3150','4,9'],['0,3260','0,3040','3,1']];
  await g.js(`${JSON.stringify(zeilen)}.forEach((z,i)=>document.querySelectorAll('.stufe')[i+1].querySelectorAll('input').forEach((e,j)=>e.value=z[j]))`);
  await g.js(klick('kal-speichern')); await warte(500); const f = await g.js(`document.querySelector('[data-stufe="100"] .fehler').textContent`); h.ok('falscher Wert an der richtigen Stufe', /Farbart/.test(f) && await g.js(`document.activeElement.closest('.stufe')?.dataset.stufe`) === '100', f); await h.bild(g, '4-fehler');
  await g.js(`document.querySelectorAll('.stufe')[2].querySelectorAll('input')[1].value='0,3230'`); await g.js(klick('kal-speichern')); await warte(1200);
  h.ok('gespeichert und aktiv', (await h.tele()).calibrationState === 'active' && !(await g.js(`$('ergebnis').hidden`)), (await h.tele()).calibrationState + await g.js(t('kal-fehler')));
  await g.js(`document.querySelector('[data-komp="1"]').click()`); await warte(600); await g.js(`document.querySelectorAll('.stufe .knopf')[4].click()`); ms = await h.bis(g, `document.querySelectorAll('.stufe .stand')[4].textContent==='liegt an'`);
  const y = await h.tele(); h.ok('korrigiert messen', ms >= 0 && y.laser === 25 && y.measure.compensated === true, JSON.stringify([ms, y.laser, y.measure, await g.js(t('kal-fehler'))])); await h.bild(g, '5-gespeichert'); await h.bild(m, '5-gespeichert-390');
  await g.js(klick('messende')); await warte(700); h.ok('Messung beendet', (await h.tele()).mode === 'dynamics');
  await g.js(klick('kal-loeschen')); await warte(400); await h.bild(g, '6-loeschen', false);
}),
lauf('entfernen', async h => {
  await h.rig('dble=1&scene=keller&slow=1'); await h.post('/api/dynamics', { on: true }); await h.post('/api/config', { laserCalibration: h.KAL }); await warte(1500);
  const g = await h.seite('/#einstellungen'), m = await h.handy('/#einstellungen');
  await m.js(klick('weg')); await warte(500); await h.bild(m, '1-frage-390', false); await g.js(klick('weg')); await warte(500); await h.bild(g, '1-frage', false);
  await g.js(`[...document.querySelectorAll('#d-knoepfe button')].at(-1).click()`); h.ok('Behalten schließt', !(await g.js(`dialog.open`)) && (await h.tele()).running);
  await m.js(`document.querySelector('#d-knoepfe .voll').click()`); await warte(60); await h.bild(m, '2-laeuft-390', false);
  const ms = await h.bis(m, `${t('d-titel')}==='Jetzt am Projektor bestätigen'`, 15000); h.ok(`zurückgestellt nach ${ms} ms`, ms >= 0, await m.js(t('d-titel'))); await h.bild(m, '3-fertig-390', false);
  const x = await h.tele(); h.ok('App ruht danach, DBLE wieder an', x.mode === 'off' && (await m.js(t('d-text'))).includes('Steht wieder auf „an“'), await m.js(t('d-text')));
  h.server.kill('SIGKILL'); await h.bis(m, `${t('d-titel')}==='Die App antwortet nicht mehr'`, 12000); await h.bild(m, '4-weg-390', false); h.ok('merkt, dass die App weg ist', await m.js(t('d-titel')) === 'Die App antwortet nicht mehr', await m.js(t('d-titel')));
}),
lauf('haengt', async h => {
  await h.rig('dble=1&scene=keller'); await h.post('/api/dynamics', { on: true }); await warte(1500); await h.rig('ignoreDble=1');
  const m = await h.handy('/#einstellungen'); await m.js(klick('weg')); await warte(300); await m.js(`document.querySelector('#d-knoepfe .voll').click()`);
  const ms = await h.bis(m, `${t('d-titel')}==='Noch nicht alles zurückgestellt'`, 20000); h.ok(`Fehler benannt nach ${ms} ms`, ms >= 0, await m.js(t('d-titel'))); await h.bild(m, '1-unvollstaendig-390', false);
  await h.rig('ignoreDble=0'); await m.js(`document.querySelector('#d-knoepfe button').click()`); h.ok('zweiter Versuch klappt', await h.bis(m, `${t('d-titel')}==='Jetzt am Projektor bestätigen'`, 15000) >= 0, await m.js(t('d-titel')));
}),
...[1440, 900, 768, 390, 320].flatMap(breite => ['de', 'en'].map(sprache => lauf('breite' + breite + sprache, async h => {
  await h.post('/api/dynamics', { on: true }); await h.post('/api/config', { hudEnabled: true, laserCalibration: h.KAL }); await warte(500); const g = await h.seite('/', { breite, hoehe: 900, sprache });
  for (const v of ['steuern', 'einstellungen', 'kalibrieren']) {
    await g.js(`location.hash='${v}'`); await warte(350); if (v === 'kalibrieren') { await g.js(`document.querySelector('.stufe .knopf').click()`); await warte(900); }
    const eng = await g.js(`[...document.querySelectorAll('.knopf')].filter(e => e.offsetParent && (e.scrollWidth > e.clientWidth || e.offsetHeight > 50)).map(e => e.textContent).join()`); h.ok(v + ': kein Knopf bricht um', !eng, eng);
    const ungleich = await g.js(`[...document.querySelectorAll('.knoepfe, #stufen, #v-kalibrieren > .schritt')].filter(k => new Set([...k.querySelectorAll('.knopf')].filter(e => e.offsetParent).map(e => e.offsetWidth)).size > 1).length`); h.ok(v + ': Knöpfe einer Gruppe gleich breit', !ungleich);
    h.ok(v + ': passt in die Breite', await g.js(`document.documentElement.scrollWidth`) <= breite);
    h.ok(v + ': Kopfzeile ohne Überlappung', await g.js(`document.querySelector('.name span').getBoundingClientRect().right + 8 <= Math.min(...['.sprache', ...(innerWidth > 899 ? ['nav'] : [])].map(q => document.querySelector(q).getBoundingClientRect().left))`));
  }
}))),
lauf('zurueck', async h => {
  await h.rig('dble=1&scene=keller&slow=1'); await h.post('/api/dynamics', { on: true }); await warte(1500); await h.rig('ignoreDble=1'); const g = await h.seite('/#einstellungen');
  await g.js(klick('weg')); await warte(300); await g.js(`document.querySelector('#d-knoepfe .voll').click()`); for (let i = 0; i < 3; i++) await g.taste('Escape', 'Escape', 27);
  h.ok('Esc versteckt kein schlechtes Ergebnis', await h.bis(g, `dialog.open && ${t('d-titel')}==='Noch nicht alles zurückgestellt'`, 15000) >= 0, await g.js(`dialog.open + ${t('d-titel')}`));
  await h.rig('ignoreDble=0'); await g.js(`document.querySelector('#d-knoepfe button').click()`); await h.bis(g, `${t('d-titel')}==='Jetzt am Projektor bestätigen'`, 15000); await h.post('/api/dynamics', { on: true });
  h.ok('merkt, dass jemand sie wieder einschaltet', await h.bis(g, `${t('d-titel')}==='Die App läuft wieder'`) >= 0, await g.js(t('d-titel'))); await h.bild(g, '1-wieder-an', false);
  h.ok('Knöpfe im Dialog brechen nicht um', await g.js(`[...document.querySelectorAll('#d-knoepfe .knopf')].every(e => e.offsetHeight <= 50)`));
  await g.js(`document.querySelector('#d-knoepfe button').click()`); h.ok('und stellt noch einmal zurück', await h.bis(g, `${t('d-titel')}==='Jetzt am Projektor bestätigen'`, 15000) >= 0 && !(await h.tele()).running);
  await g.js(`dialog.close()`); await h.post('/api/pin', { enabled: true, pin: '4711' }); await h.bis(g, `!$('anmeldung').hidden`); await g.js(`$('pin').value='4711'; document.querySelector('#anmeldung .knopf').click()`); await h.bis(g, `$('anmeldung').hidden`);
  await g.js(`fahreHerunter(true)`); h.ok('mit PIN klappt das Entfernen', await h.bis(g, `${t('d-titel')}==='Jetzt am Projektor bestätigen'`, 15000) >= 0, await g.js(t('d-titel')));
  await g.js(`fetch('/api/logout', { method: 'POST' })`); await warte(5500); h.ok('eine abgelaufene Anmeldung gilt nicht als entfernt', await g.js(t('d-titel')) === 'Jetzt am Projektor bestätigen', await g.js(t('d-titel')));
}),
lauf('hdr', async h => {
  await h.rig('scene=keller&hdr=1&dble=1'); await h.post('/api/dynamics', { on: true }); const g = await h.seite('/#einstellungen'); await warte(1500);
  h.ok('Regler sagen, dass sie für SDR gelten', (await g.js(t('satz-sdrDimmingFloor'))).includes('Das gilt für SDR'), await g.js(t('satz-sdrDimmingFloor')));
  await h.rig('hdr=0'); await h.bis(g, `!tele.hdr`); await g.js(klick('beenden')); await h.bis(g, `${t('d-titel')}==='Noch nicht alles zurückgestellt'`, 15000);
  h.ok('nennt HDR statt eines Bildmodus', (await g.js(t('d-text'))).includes('Für HDR war „an“ eingestellt'), await g.js(t('d-text'))); await h.bild(g, '1-hdr-fehlt', false);
  await h.rig('hdr=1'); await g.js(`document.querySelector('#d-knoepfe button').click()`); h.ok('mit HDR klappt es', await h.bis(g, `${t('d-titel')}==='Alles zurückgestellt'`, 15000) >= 0, await g.js(t('d-text')));
}),
lauf('entwurf', async h => {
  const alle = `[...document.querySelectorAll('#stufen input, #grund input')].map(e => e.value).join('|')`, g = await h.seite('/messen');
  await g.js(`(()=>{const s=(q,v)=>{const e=document.querySelector(q);e.value=v;e.dispatchEvent(new Event('input',{bubbles:true}))};s('[data-stufe="300"] [name="x"]','0,3127');s('[data-stufe="100"] [name="Y"]','8,2');s('#grund [name="rot0"]','');s('#grund [name="gamma"]','2,3')})()`);
  const vor = await g.js(alle); await g.js(`location.reload()`); await warte(1200); const nach = await g.js(alle); h.ok('Neuladen verschiebt nichts', vor === nach && vor.startsWith('0,3127||'), vor + ' / ' + nach);
  await g.js(`document.querySelector('.sprache [lang="en"]').click()`); await warte(1200); h.ok('auch nicht der Sprachwechsel', await g.js(alle) === vor.replaceAll(',', '.'), await g.js(alle));
}),
lauf('grenze', async h => {
  await h.post('/api/dynamics', { on: true }); await h.post('/api/config', { laserCalibration: h.KAL.replace(/^25 .*\n/m, '') }); await h.rig('scene=grau50'); await warte(600); const g = await h.seite('/messen');
  const stand = s => `document.querySelector('[data-stufe="${s}"] .stand').textContent`; await g.js(`document.querySelector('[data-stufe="25"] .knopf').click()`); await h.bis(g, `${stand(25)}==='liegt an'`);
  await g.js(`document.querySelector('[data-komp="1"]').click()`); h.ok('Prüfen geht zur tiefsten gemessenen Stufe', await h.bis(g, `${stand(50)}==='liegt an'`) >= 0, await g.js(stand(50)));
  h.ok('Stufe ohne Messung ist gesperrt und erklärt', await g.js(`document.querySelector('[data-stufe="25"] .knopf').disabled`) && (await g.js(t('komp-text'))).startsWith('Unter Stufe 50 hast du nichts gemessen'), await g.js(t('komp-text'))); await h.bild(g, '1-pruefen');
  await g.js(klick('messende')); await g.js(`location.hash='einstellungen'`); await warte(700); h.ok('Regler nennt die Grenze', (await g.js(t('satz-sdrDimmingFloor'))).includes('reicht nur bis Stufe 50'), await g.js(t('satz-sdrDimmingFloor')));
}),
lauf('beenden', async h => {
  await h.rig('scene=film'); await h.post('/api/dynamics', { on: true }); await warte(900); const g = await h.seite('/#einstellungen'); await g.js(klick('beenden'));
  h.ok('beendet', await h.bis(g, `${t('d-titel')}==='Alles zurückgestellt'`, 9000) >= 0); await h.bild(g, '1-fertig', false); h.ok('Motor aus', (await h.tele()).mode === 'off');
  await g.js(`document.querySelector('#d-knoepfe button').click(); location.hash='steuern'`); await warte(500); await g.js(klick('schalter')); h.ok('Schalter holt sie zurück', await h.bis(g, `${t('lage')}==='Dynamik ist an' && ${t('bestaetigt')}==='Vom Projektor bestätigt'`) >= 0);
}),
lauf('stoerung', async h => {
  await h.post('/api/dynamics', { on: true }); const m = await h.handy();
  await h.rig('blocked=1&hdr=1'); await warte(2500); await h.bild(m, '1-hdcp-hdr-390'); h.ok('HDCP und HDR gemeldet', await m.js(`$('hinweise').dataset.stand`) === 'aufnahme,hdr', await m.js(`$('hinweise').dataset.stand`));
  await h.rig('blocked=0&hdr=0'); await h.post('/api/config', { bypass: true }); await warte(1500); await h.bild(m, '2-xgimi-390'); h.ok('XGIMI-Modus gemeldet', (await m.js(`$('hinweise').dataset.stand`)).startsWith('xgimi'));
  h.ok('weder An noch Aus markiert', await m.js(`$('schalter').hasAttribute('data-weder')`));
  await m.js(klick('schalter')); h.ok('Schalter beendet ihn', await h.bis(m, `${t('lage')}==='Dynamik ist an' && ${t('bestaetigt')}==='Vom Projektor bestätigt'`) >= 0);
  await h.post('/api/measure', { laser: 100, compensated: false }); await warte(900); await h.bild(m, '3-messung-390');
  await m.js(klick('schalter')); await warte(900); console.log('     Messung + Schalter:', (await h.tele()).mode, await m.js(t('lage')), await m.js(t('bestaetigt')));
  await h.post('/api/measure', { off: true }); await h.post('/api/config', { hudEnabled: true }); await warte(700);
  await m.js(`window.echt = fetch; window.fetch = () => Promise.reject(new Error('weg')); document.querySelector('#hinweise .knopf').click()`); await warte(100); h.ok('ein Hinweisknopf, der nicht greift, sagt es', (await m.js(t('bestaetigt'))).includes('antwortet nicht'), await m.js(t('bestaetigt'))); await m.js(`window.fetch = echt; abfragen()`); await h.post('/api/config', { hudEnabled: false });
  await h.rig('dead=1'); await m.js(klick('schalter')); await warte(9000); h.ok('fehlende Dienste gemeldet, nicht als Kopierschutz', await m.js(`$('hinweise').dataset.stand`) === 'dienste', await m.js(`$('hinweise').dataset.stand`)); h.ok('ohne Laser kein Wert', await m.js(`${t('w-laser')} + ${t('licht')}`) === '––', await m.js(`${t('w-laser')} + ${t('licht')}`)); await h.bild(m, '4-tot-390'); console.log('     HAL tot:', JSON.stringify(await h.tele()).slice(0, 60), await m.js(t('lage')), '|', await m.js(t('bestaetigt')), '|', await m.js(`$('hinweise').dataset.stand`));
  h.server.kill('SIGKILL'); await warte(2500); await h.bild(m, '5-offline-390', false); h.ok('Offline gemeldet', (await m.js(`$('leitung').hidden ? '' : $('leitung').textContent`)).includes('antwortet nicht') && await m.js(`$('schalter').disabled`));
}),
lauf('sprache', async h => {
  const lies = f => readFileSync(new URL('../../' + f, import.meta.url), 'utf8'), js = lies('web/ui/app.js'), html = lies('web/ui/index.html'), woerter = lies('web/ui/language.js');
  const liste = (s, r) => [...s.matchAll(r)].map(m => m[1]), en = liste(woerter, /^  '((?:[^'\\]|\\.)*)':/gm).map(k => k.replace('\\u00a0', '&nbsp;')), gesagt = liste(js, /\btr\('((?:[^'\\]|\\.)*)'/g);
  const ohne = gesagt.filter(k => !en.includes(k)), unbenutzt = en.filter(k => !gesagt.includes(k) && !html.includes(k) && !['on'].includes(k));
  h.ok('jeder Text hat eine deutsche Fassung', !ohne.length, ohne.join(' | ')); h.ok('keine deutsche Fassung ist übrig', !unbenutzt.length, unbenutzt.join(' | '));
  const g = await h.seite('/', { breite: 1100, sprache: 'en' }), m = await h.handy('/', { sprache: 'en' });
  const deutsch = async wo => { const r = await g.js(`(()=>{const w=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT),r=[];while(w.nextNode()){const n=w.currentNode;if(!n.parentElement.closest('script,noscript'))r.push(n.data)}
    document.querySelectorAll('[aria-label],[placeholder]').forEach(e=>e.closest('.sprache > *')||r.push(e.getAttribute('aria-label')||'',e.getAttribute('placeholder')||''));
    return r.filter(t=>/[äöüßÄÖÜ„]|\\b(der|das|den|dem|ist|und|nicht|wird|dein|Stufe|Laserstufe|aus|mit|auf|ein|eine|von|bei|Rot|Blau|Licht)\\b/.test(t)||/\\d\\u00a0%|\\d,\\d/.test(t))})()`); h.ok(wo + ' ohne deutschen Rest', !r.length, r.join(' | ')); };
  const reiter = async v => { await g.js(`location.hash='${v}'`); await warte(400); };
  await deutsch('Ruht'); await g.js(klick('schalter')); await h.bis(g, `${t('bestaetigt')}==='Confirmed by the projector'`); await warte(600); await deutsch('An'); await h.bild(g, '1-control'); await h.bild(m, '1-control-390');
  await h.rig('blocked=1&hdr=1'); await warte(2200); await deutsch('Gestört'); await h.rig('blocked=0&hdr=0'); await h.post('/api/config', { bypass: true }); await warte(1500); await deutsch('XGIMI-Modus'); await h.post('/api/config', { bypass: false }); await h.post('/api/dynamics', { on: true });
  await reiter('einstellungen'); await deutsch('Einstellungen'); await h.bild(g, '2-settings');
  for (const q of ['.umschalter button:first-child', '.umschalter button:last-child', '.kippe']) { await g.js(`document.querySelectorAll('#regler ${q}').forEach(k => k.click())`); await warte(700); await deutsch('Einstellungen verändert'); }
  await g.js(`$('neue-pin').value='12'; document.querySelector('#pinform .knopf').click()`); await deutsch('PIN'); await g.js(klick('empfohlen'));
  await reiter('kalibrieren'); await deutsch('Kalibrieren'); await g.js(klick('kal-speichern')); await deutsch('Zu wenig Stufen');
  await g.js(`document.querySelectorAll('.stufe').forEach((s,i)=>s.querySelectorAll('input').forEach((e,j)=>e.value=[['0.3127','0.3290','20'],['0.3130','0.3270','14.4'],['0.3150','0.9230','8.2'],['0.3190','0.3150','4.9'],['0.3260','0.3040','3.1']][i][j]))`);
  await g.js(klick('kal-speichern')); await warte(500); await deutsch('Falscher Wert'); const f = await g.js(`document.querySelector('[data-stufe="100"] .fehler').textContent`); h.ok('Meldung der App ist übersetzt', f === 'x and y are not a valid chromaticity.', f);
  await g.js(`document.querySelectorAll('.stufe')[2].querySelectorAll('input')[1].value='0.3230'`); await g.js(klick('kal-speichern')); await warte(1300); h.ok('Dezimalpunkt gespeichert', (await h.tele()).calibrationState === 'active');
  await deutsch('Kalibriert'); await g.js(`document.querySelector('[data-komp="1"]').click(); document.querySelectorAll('.stufe .knopf')[1].click()`); await warte(900); await deutsch('Prüfen'); await h.bild(g, '3-calibrate'); await g.js(klick('messende'));
  await h.rig('ignoreDble=1&dble=1'); await warte(500); await reiter('einstellungen'); await g.js(klick('weg')); await warte(300); await deutsch('Frage'); await g.js(`document.querySelector('#d-knoepfe .voll').click()`); await h.bis(g, `!!document.querySelector('#d-knoepfe button')`, 20000); await deutsch('Bericht');
  await m.js(`document.querySelector('.sprache [lang="de"]').click()`); await warte(1200); h.ok('Umschalter stellt auf Deutsch', (await m.js(`document.querySelector('nav').innerText`)).startsWith('Steuern') && await m.js(`document.documentElement.lang`) === 'de'); await h.bild(m, '4-deutsch-390', false);
  await m.js(`document.querySelector('.sprache [lang="en"]').click()`); await warte(1200); h.ok('und zurück auf Englisch', (await m.js(`document.querySelector('nav').innerText`)).startsWith('Control') && await m.js(`getComputedStyle(document.documentElement).visibility`) === 'visible');
}),
]);
await schluss();
