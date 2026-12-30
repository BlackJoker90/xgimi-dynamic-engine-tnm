import { readFileSync } from 'node:fs';
import { run, wait, finish } from './run.mjs';
const t = id => `document.getElementById('${id}').textContent`, click = id => `document.getElementById('${id}').click()`;
const CONFIRMED = `${t('confirmation')}==='Confirmed by the projector'`, isOn = `${t('state')}==='Dynamic dimming is on'`, isOff = `${t('state')}==='Dynamic dimming is off'`;
const heading = text => `${t('d-title')}===${JSON.stringify(text)}`, NOT_ALL = heading('Not everything is back yet'), CONFIRM = heading('Now confirm on the projector');
const holdButton = i => `document.querySelectorAll('.level .button')[${i}].click()`, held = i => `document.querySelectorAll('.level .status')[${i}].textContent==='ready'`;
const removeButton = `document.querySelector('#d-buttons .solid').click()`, firstButton = `document.querySelector('#d-buttons button').click()`;
/** Enters the readings of all levels; the third one is wrong on purpose. */
const enterReadings = decimal => `[['0.3127','0.3290','20'],['0.3130','0.3270','14.4'],['0.3150','0.9230','8.2'],['0.3190','0.3150','4.9'],['0.3260','0.3040','3.1']].forEach((r,i)=>document.querySelectorAll('.level')[i].querySelectorAll('input').forEach((e,j)=>e.value=r[j].replace('.','${decimal}')))`;
const correctReading = decimal => `document.querySelectorAll('.level')[2].querySelectorAll('input')[1].value='0${decimal}3230'`;
const chooseFile = content => `{ const d = new DataTransfer(); d.items.add(new File([${JSON.stringify(content)}], 'XgimiDynamicEngine.apk1')); $('update-file').files = d.files; $('update-file').dispatchEvent(new Event('change')); }`;
const enterPin = pin => `$('pin').value='${pin}'; document.querySelector('#sign-in .button').click()`;
await Promise.all([
run('control', async h => {
  await h.post('/api/config', { laserCalibration: h.CAL }); await h.rig('scene=cellar');
  const g = await h.page(), m = await h.phone();
  h.ok('idle at the start', await g.js(t('state')) === 'App is idle', await g.js(t('state'))); await h.picture(g, '1-idle');
  await g.js(click('switch')); let ms = await h.until(g, `${CONFIRMED} && ${isOn}`);
  h.ok(`On confirmed after ${ms} ms`, ms >= 0);
  await wait(2500); await h.picture(g, '2-on'); await h.picture(m, '2-on-390'); await h.picture(m, '2-on-390-first', false);
  h.ok('little light left', parseFloat(await g.js(t('light'))) < 45, await g.js(t('light')));
  await g.js(click('switch')); ms = await h.until(g, `${CONFIRMED} && ${isOff}`);
  h.ok(`Off confirmed after ${ms} ms`, ms >= 0); await h.until(g, `${t('light')}==='100%'`, 1500);
  h.ok('Off shows 100%', await g.js(t('light')) === '100%', await g.js(t('light')));
  await h.picture(g, '3-off'); await h.picture(m, '3-off-390');
  h.ok('a second device follows', await m.js(isOff));
  for (let i = 0; i < 9; i++) { await g.js(click('switch')); await wait(40); }
  await h.until(g, CONFIRMED); const x = await h.tele();
  h.ok('9 quick taps end at On', x.mode === 'dynamics' && await g.js(isOn), x.mode);
  await h.rig('scene=black'); await h.until(g, `${t('light')}==='0%'`, 5000); await h.picture(g, '4-black');
  h.ok('a black picture shows the laser as off', (await g.js(t('reading-laser'))) === 'off', await g.js(t('reading-laser')));
}),
run('settings', async h => {
  await h.post('/api/dynamics', { on: true }); await h.rig('scene=cellar'); const g = await h.page('/#settings'), m = await h.phone('/#settings');
  await h.picture(g, '1-fresh'); await h.picture(m, '1-fresh-390');
  h.ok('the recommended button rests', await g.js(`$('recommended').disabled`));
  for (const [q, i] of [['.segmented', '0].children[0'], ['.toggle', 0], ['.toggle', 1], ['.toggle', 2]]) { await g.js(`document.querySelectorAll('#controls ${q}')[${i}].click()`); await wait(300); }
  await wait(200); const s = await h.settings();
  h.ok('the values arrive', s.sdrDimmingFloor === 100 && s.fftbEnabled === false && s.subtitleMaskPct === 0 && s.hudEnabled === true, JSON.stringify([s.sdrDimmingFloor, s.fftbEnabled, s.subtitleMaskPct, s.hudEnabled]));
  await h.picture(g, '2-changed');
  await g.js(click('recommended')); await wait(500); const r = await h.settings();
  h.ok('recommended puts them back', r.sdrDimmingFloor === 25 && r.fftbEnabled === true && r.subtitleMaskPct === 14 && r.hudEnabled === false);
  const touched = Object.keys(s).filter(k => s[k] !== r[k] && typeof s[k] !== 'object').sort().join(); h.ok('iris and the rest stay untouched', touched === 'fftbEnabled,hudEnabled,sdrDimmingFloor,subtitleMaskPct', touched);
  await h.post('/api/config', { sdrDimmingFloor: 60 }); await wait(900); await h.picture(g, '3-custom');
  await g.js(`$('new-pin').value='12'; document.querySelector('#pin-form .button').click()`); await wait(200); h.ok('a short PIN is refused', (await g.js(t('new-pin-error'))).includes('4 to 8'));
  await g.js(`$('new-pin').value='4711'; document.querySelector('#pin-form .button').click()`); await wait(900);
  h.ok('PIN on', (await g.js(t('pin-state'))).startsWith('This page asks'), await g.js(t('pin-state')));
  await h.until(m, `!$('sign-in').hidden`); await h.picture(m, '4-pin-390', false);
  await m.js(enterPin('1234')); await wait(500); h.ok('wrong PIN', (await m.js(t('pin-error'))).includes('not correct'), await m.js(t('pin-error')));
  await m.js(enterPin('4711')); await wait(700); h.ok('right PIN', await m.js(`$('sign-in').hidden && !$('v-settings').hidden`));
}),
run('calibrate', async h => {
  await h.rig('scene=grey50'); const g = await h.page('/calibrate'), m = await h.phone('/calibrate');
  h.ok('/calibrate opens the view', await g.js('view') === 'calibrate'); await h.picture(g, '1-idle');
  await h.post('/api/dynamics', { on: true }); await wait(1200); await h.picture(g, '2-ready'); await h.picture(m, '2-ready-390');
  await g.js(holdButton(2)); let ms = await h.until(g, held(2));
  const x = await h.tele(); h.ok(`level 100 held after ${ms} ms`, ms >= 0 && x.laser === 100, x.laser); await h.picture(g, '3-measuring'); await h.picture(m, '3-measuring-390');
  await g.js(holdButton(0)); ms = await h.until(g, held(0)); h.ok('level 300 held', ms >= 0 && (await h.tele()).laser === 300);
  await g.js(`(()=>{const e=document.querySelector('.level input');const d=new DataTransfer();d.setData('text','0,3127\\t0,3290\\t20');e.dispatchEvent(new ClipboardEvent('paste',{clipboardData:d,bubbles:true,cancelable:true}))})()`);
  h.ok('pasting fills all three', await g.js(`[...document.querySelectorAll('.level')[0].querySelectorAll('input')].map(i=>i.value).join('|')`) === '0.3127|0.3290|20');
  await g.js(click('cal-save')); await wait(200); h.ok('one level is not enough', (await g.js(t('cal-error'))).includes('at least two'));
  await g.js(enterReadings('.')); await g.js(click('cal-save')); await wait(500);
  const f = await g.js(`document.querySelector('[data-level="100"] .error').textContent`); h.ok('a wrong value is named at its level', f === 'x and y are not a valid chromaticity.' && await g.js(`document.activeElement.closest('.level')?.dataset.level`) === '100', f); await h.picture(g, '4-error');
  await g.js(correctReading('.')); await g.js(click('cal-save')); await wait(1200);
  h.ok('saved and active', (await h.tele()).calibrationState === 'active' && !(await g.js(`$('result').hidden`)), (await h.tele()).calibrationState + await g.js(t('cal-error')));
  await g.js(`document.querySelector('[data-corrected="1"]').click()`); await wait(600); await g.js(holdButton(4)); ms = await h.until(g, held(4));
  const y = await h.tele(); h.ok('measures with correction', ms >= 0 && y.laser === 25 && y.measure.compensated === true, JSON.stringify([ms, y.laser, y.measure, await g.js(t('cal-error'))])); await h.picture(g, '5-saved'); await h.picture(m, '5-saved-390');
  await g.js(click('measure-stop')); await wait(700); h.ok('measuring stopped', (await h.tele()).mode === 'dynamics');
  await g.js(click('cal-delete')); await wait(400); await h.picture(g, '6-delete', false);
}),
run('remove', async h => {
  await h.rig('dble=1&scene=cellar&slow=1'); await h.post('/api/dynamics', { on: true }); await h.post('/api/config', { laserCalibration: h.CAL }); await wait(1500);
  const g = await h.page('/#settings'), m = await h.phone('/#settings');
  await m.js(click('remove')); await wait(500); await h.picture(m, '1-question-390', false); await g.js(click('remove')); await wait(500); await h.picture(g, '1-question', false);
  await g.js(`[...document.querySelectorAll('#d-buttons button')].at(-1).click()`); h.ok('Keep it closes the dialog', !(await g.js(`dialog.open`)) && (await h.tele()).running);
  await m.js(removeButton); await wait(60); await h.picture(m, '2-running-390', false);
  const ms = await h.until(m, CONFIRM, 15000); h.ok(`put back after ${ms} ms`, ms >= 0, await m.js(t('d-title'))); await h.picture(m, '3-done-390', false);
  const x = await h.tele(); h.ok('then the app is idle and DBLE on again', x.mode === 'off' && (await m.js(t('d-text'))).includes('Back to “on”'), await m.js(t('d-text')));
  h.server.kill('SIGKILL'); const GONE = heading('The app no longer answers'); await h.until(m, GONE, 12000); await h.picture(m, '4-gone-390', false); h.ok('notices that the app is gone', await m.js(GONE), await m.js(t('d-title')));
}),
run('stuck', async h => {
  await h.rig('dble=1&scene=cellar'); await h.post('/api/dynamics', { on: true }); await wait(1500); await h.rig('ignoreDble=1');
  const m = await h.phone('/#settings'); await m.js(click('remove')); await wait(300); await m.js(removeButton);
  const ms = await h.until(m, NOT_ALL, 20000); h.ok(`failure named after ${ms} ms`, ms >= 0, await m.js(t('d-title'))); await h.picture(m, '1-incomplete-390', false);
  await h.rig('ignoreDble=0'); await m.js(firstButton); h.ok('the second try works', await h.until(m, CONFIRM, 15000) >= 0, await m.js(t('d-title')));
}),
...[1440, 900, 768, 390, 320].flatMap(width => ['de', 'en'].map(language => run('width' + width + language, async h => {
  await h.post('/api/dynamics', { on: true }); await h.post('/api/config', { hudEnabled: true, laserCalibration: h.CAL }); await wait(500); const g = await h.page('/', { width, height: 900, language });
  for (const v of ['control', 'settings', 'calibrate']) {
    await g.js(`location.hash='${v}'`); await wait(350); if (v === 'calibrate') { await g.js(holdButton(0)); await wait(900); }
    const tight = await g.js(`[...document.querySelectorAll('.button')].filter(e => e.offsetParent && (e.scrollWidth > e.clientWidth || e.offsetHeight > 50)).map(e => e.textContent).join()`); h.ok(v + ': no button wraps', !tight, tight);
    const uneven = await g.js(`[...document.querySelectorAll('.buttons, #levels, #v-calibrate > .step')].filter(k => new Set([...k.querySelectorAll('.button')].filter(e => e.offsetParent).map(e => e.offsetWidth)).size > 1).length`); h.ok(v + ': buttons of a group are equally wide', !uneven);
    h.ok(v + ': fits the width', await g.js(`document.documentElement.scrollWidth`) <= width);
    h.ok(v + ': header without overlap', await g.js(`document.querySelector('.name span').getBoundingClientRect().right + 8 <= Math.min(...['.language', ...(innerWidth > 899 ? ['nav'] : [])].map(q => document.querySelector(q).getBoundingClientRect().left))`));
  }
}))),
run('restore', async h => {
  await h.rig('dble=1&scene=cellar&slow=1'); await h.post('/api/dynamics', { on: true }); await wait(1500); await h.rig('ignoreDble=1'); const g = await h.page('/#settings');
  await g.js(click('remove')); await wait(300); await g.js(removeButton); for (let i = 0; i < 3; i++) await g.key('Escape', 'Escape', 27);
  h.ok('Esc does not hide a bad result', await h.until(g, `dialog.open && ${NOT_ALL}`, 15000) >= 0, await g.js(`dialog.open + ${t('d-title')}`));
  await h.rig('ignoreDble=0'); await g.js(firstButton); await h.until(g, CONFIRM, 15000); await h.post('/api/dynamics', { on: true });
  h.ok('notices that someone switches it on again', await h.until(g, heading('The app is running again')) >= 0, await g.js(t('d-title'))); await h.picture(g, '1-on-again', false);
  h.ok('buttons in the dialog do not wrap', await g.js(`[...document.querySelectorAll('#d-buttons .button')].every(e => e.offsetHeight <= 50)`));
  await g.js(firstButton); h.ok('and puts it back once more', await h.until(g, CONFIRM, 15000) >= 0 && !(await h.tele()).running);
  await g.js(`dialog.close()`); await h.post('/api/pin', { enabled: true, pin: '4711' }); await h.until(g, `!$('sign-in').hidden`); await g.js(enterPin('4711')); await h.until(g, `$('sign-in').hidden`);
  await g.js(`shutDown(true)`); h.ok('removing works with a PIN', await h.until(g, CONFIRM, 15000) >= 0, await g.js(t('d-title')));
  await g.js(`fetch('/api/logout', { method: 'POST' })`); await wait(5500); h.ok('an expired login does not count as removed', await g.js(CONFIRM), await g.js(t('d-title')));
}),
run('hdr', async h => {
  await h.rig('scene=cellar&hdr=1&dble=1'); await h.post('/api/dynamics', { on: true }); const g = await h.page('/#settings'); await wait(1500);
  h.ok('the control says that the laser stays full with HDR', (await g.js(t('text-sdrDimmingFloor'))).includes('so the laser stays at full power'), await g.js(t('text-sdrDimmingFloor')));
  await h.rig('hdr=0'); await h.until(g, `!tele.hdr`); await g.js(click('stop')); await h.until(g, NOT_ALL, 15000);
  h.ok('names HDR instead of a picture mode', (await g.js(t('d-text'))).includes('For HDR it was set to “on”'), await g.js(t('d-text'))); await h.picture(g, '1-hdr-missing', false);
  await h.rig('hdr=1'); await g.js(firstButton); h.ok('with HDR it works', await h.until(g, heading('Everything is back'), 15000) >= 0, await g.js(t('d-text')));
}),
run('draft', async h => {
  const all = `[...document.querySelectorAll('#levels input, #base input')].map(e => e.value).join('|')`, g = await h.page('/calibrate', { language: 'de' });
  await g.js(`(()=>{const s=(q,v)=>{const e=document.querySelector(q);e.value=v;e.dispatchEvent(new Event('input',{bubbles:true}))};s('[data-level="300"] [name="x"]','0,3127');s('[data-level="100"] [name="Y"]','8,2');s('#base [name="red0"]','');s('#base [name="gamma"]','2,3')})()`);
  const before = await g.js(all); await g.js(`location.reload()`); await wait(1200); const after = await g.js(all); h.ok('a reload moves nothing', before === after && before.startsWith('0,3127||'), before + ' / ' + after);
  await g.js(`document.querySelector('.language [lang="en"]').click()`); await wait(1200); h.ok('nor does a change of language', await g.js(all) === before.replaceAll(',', '.'), await g.js(all));
}),
run('limit', async h => {
  await h.post('/api/dynamics', { on: true }); await h.post('/api/config', { laserCalibration: h.CAL.replace(/^25 .*\n/m, '') }); await h.rig('scene=grey50'); await wait(600); const g = await h.page('/calibrate');
  const status = s => `document.querySelector('[data-level="${s}"] .status').textContent`; await g.js(`document.querySelector('[data-level="25"] .button').click()`); await h.until(g, `${status(25)}==='ready'`);
  await g.js(`document.querySelector('[data-corrected="1"]').click()`); h.ok('Check goes to the lowest measured level', await h.until(g, `${status(50)}==='ready'`) >= 0, await g.js(status(50)));
  h.ok('a level without a reading is locked and explained', await g.js(`document.querySelector('[data-level="25"] .button').disabled`) && (await g.js(t('correction-text'))).startsWith('You measured nothing below level 50'), await g.js(t('correction-text'))); await h.picture(g, '1-check');
  await g.js(click('measure-stop')); await g.js(`location.hash='settings'`); await wait(700); h.ok('the control names the limit', (await g.js(t('text-sdrDimmingFloor'))).includes('only goes down to level 50'), await g.js(t('text-sdrDimmingFloor')));
}),
run('oldtext', async h => {
  const old = h.CAL.replace('red ', 'rot ').replace('green ', 'grün ').replace('blue ', 'blau '); await h.post('/api/config', { laserCalibration: old }); await h.post('/api/dynamics', { on: true }); await wait(900); const g = await h.page('/calibrate');
  h.ok('a calibration with the German colour names still counts', (await h.tele()).calibrationState === 'active' && await g.js(`['red0','green0','blue1'].map(n => $('base').querySelector('[name="'+n+'"]').value).join()`) === '0.7215,0.1125,0.0462');
  await g.js(click('cal-save')); await wait(900); h.ok('saving writes the English ones', (await h.settings()).laserCalibration === h.CAL, (await h.settings()).laserCalibration);
}),
run('update', async h => {
  const installed = (await fetch(h.B + '/api/auth').then(r => r.json())).version, next = '9.9.8', runs = heading(`Version ${next} is running`), failed = heading('The update did not work');
  await h.rig('scene=cellar&dble=1'); await h.post('/api/config', { laserCalibration: h.CAL }); await h.post('/api/dynamics', { on: true });
  const g = await h.page('/#settings'), m = await h.phone('/#settings'); await wait(600);
  h.ok('the settings name the version', await g.js(t('installed')) === installed && await g.js(t('version')) === installed, await g.js(t('installed')));
  const reachable = `(b => { const r = b.getBoundingClientRect(); return scrollY === 0 && r.top >= 0 && r.bottom <= innerHeight && b.contains(document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2)); })($('update'))`;
  h.ok('the update button is on the first screen', await g.js(reachable) && await m.js(reachable)); await h.picture(g, '1-version', false); await h.picture(m, '1-version-390', false);
  await g.js(chooseFile('holiday picture')); h.ok('another file is refused with the reason', await h.until(g, failed) >= 0 && (await g.js(t('d-text'))) === `This is not an app file, or it is damaged.Version ${installed} keeps running.`, await g.js(t('d-text'))); await h.picture(g, '2-refused', false);
  await g.js(chooseFile('version ' + next)); h.ok('asks before it installs', await h.until(g, heading(`Install version ${next}?`)) >= 0 && (await h.tele()).running && (await g.js(t('d-text'))).includes(installed), await g.js(t('d-text'))); await h.picture(g, '3-question', false);
  await m.js(chooseFile('version ' + next)); await h.until(m, heading(`Install version ${next}?`)); await h.picture(m, '3-question-390', false); await m.js(`dialog.close()`);
  await h.rig('update=refuses'); await g.js(firstButton); h.ok('says why the projector refused it', await h.until(g, failed, 9000) >= 0 && (await g.js(t('d-text'))).startsWith('The file is signed with another key'), await g.js(t('d-text')));
  await h.rig('update=asks'); await m.js(chooseFile('version ' + next)); await h.until(m, heading(`Install version ${next}?`)); await m.js(firstButton); h.ok('says that the projector asks', await h.until(m, CONFIRM, 9000) >= 0 && (await m.js(t('d-text'))).includes('Choose “Update”'), await m.js(t('d-text'))); await h.picture(m, '4-asks-390', false);
  await m.js(`dialog.close()`); await h.rig('update=saves'); await m.js(chooseFile('version ' + next)); await h.until(m, heading(`Install version ${next}?`)); await m.js(firstButton); h.ok('or what to do in the file manager', await h.until(m, `${CONFIRM} && document.querySelectorAll('#d-text li').length === 3`, 9000) >= 0, await m.js(t('d-text'))); await h.picture(m, '5-saved-390', false);
  await h.rig('update=done'); h.ok('and notices the new version', await h.until(m, runs, 12000) >= 0, await m.js(t('d-title'))); await h.picture(m, '6-running-390', false);
  await g.js(`dialog.close()`); h.ok('a page left open elsewhere loads the new one', await h.until(g, `document.readyState === 'complete' && version === '${next}' && ${t('installed')} === '${next}'`, 9000) >= 0, await g.js(t('installed')));
  await m.js(firstButton); h.ok('so does this one after Done', await h.until(m, `!dialog.open && ${t('installed')} === '${next}'`, 9000) >= 0);
  h.ok('settings, calibration and dimming stay', (await h.settings()).laserCalibration.trim() === h.CAL.trim() && (await h.tele()).running);
  await h.post('/api/pin', { enabled: true, pin: '4711' }); await h.until(g, `!$('sign-in').hidden`); await g.js(enterPin('4711')); await h.until(g, `$('sign-in').hidden`);
  await h.rig('update=installs'); await g.js(chooseFile('version 9.9.9')); await h.until(g, heading('Install version 9.9.9?')); await g.js(firstButton); h.ok('works at once with a PIN too', await h.until(g, heading('Version 9.9.9 is running'), 12000) >= 0, await g.js(t('d-title')));
  await g.js(firstButton); h.ok('and asks for the PIN again after it', await h.until(g, `!$('sign-in').hidden`, 9000) >= 0);
}),
run('stop', async h => {
  await h.rig('scene=film'); await h.post('/api/dynamics', { on: true }); await wait(900); const g = await h.page('/#settings'); await g.js(click('stop'));
  h.ok('stopped', await h.until(g, heading('Everything is back'), 9000) >= 0); await h.picture(g, '1-done', false); h.ok('engine off', (await h.tele()).mode === 'off');
  await g.js(`${firstButton}; location.hash='control'`); await wait(500); await g.js(click('switch')); h.ok('the switch brings it back', await h.until(g, `${isOn} && ${CONFIRMED}`) >= 0);
}),
run('currents', async h => {
  const notices = `$('notices').dataset.state`, notice = `document.querySelector('#notices .notice').textContent`;
  await h.rig('scene=cellar'); await h.post('/api/dynamics', { on: true }); const g = await h.page(), m = await h.phone('/', { language: 'de' }); await h.until(g, 'tele.laser < 200', 12000);
  let x = await h.tele(); h.ok('without a calibration it dims all the same', x.laser < 200 && x.lightMeasured === false && await g.js(notices) === 'calibration', JSON.stringify([x.laser, await g.js(notices)]));
  h.ok('and says that a calibration is more precise', (await g.js(notice)).startsWith('Dimming is much more precise with a calibration') && (await m.js(notice)).startsWith('Mit Kalibrierung dimmt der Laser deutlich präziser'), await g.js(notice)); await h.picture(g, '1-control'); await h.picture(m, '1-control-390');
  h.ok('and that the light is an estimate', (await g.js(t('light-source'))).startsWith('estimated') && (await g.js(t('text-sdrDimmingFloor'))).includes('are estimates until'), await g.js(t('text-sdrDimmingFloor')));
  await m.js(`location.hash='calibrate'`); await wait(500); await h.picture(m, '2-calibrate-390', false); h.ok('checking needs a calibration', await m.js(`document.querySelector('[data-corrected="1"]').disabled`));
  await h.post('/api/config', { laserCalibration: h.CAL }); h.ok('with one the notice is gone', await h.until(g, `${notices} === ''`) >= 0 && (await h.tele()).lightMeasured === true, await g.js(notices));
  await h.rig('slider=5'); h.ok('one for another brightness does not count, and it says so', await h.until(g, `${notices} === 'calibration' && ${notice}.includes('full laser is now level 500') && ${notice}.includes('estimates the light')`, 5000) >= 0, await g.js(t('notices'))); await wait(2500);
  x = await h.tele(); h.ok('but it still dims', x.ceil === 500 && x.laser < 300, JSON.stringify([x.ceil, x.laser]));
  await h.post('/api/config', { sdrLutCompensationEnabled: false }); await wait(1500); x = await h.tele(); h.ok('without curves the laser stays full, and it says so', x.laser === 500 && (await g.js(notice)).includes('stays at full power'), JSON.stringify([x.laser, await g.js(notice)]));
}),
run('trouble', async h => {
  const notices = `$('notices').dataset.state`;
  await h.post('/api/dynamics', { on: true }); const m = await h.phone();
  await h.rig('blocked=1&hdr=1'); await wait(2500); await h.picture(m, '1-hdcp-hdr-390'); h.ok('HDCP and HDR reported', await m.js(notices) === 'capture,hdr', await m.js(notices));
  await h.rig('blocked=0&hdr=0'); await h.post('/api/config', { bypass: true }); await wait(1500); await h.picture(m, '2-xgimi-390'); h.ok('XGIMI mode reported', (await m.js(notices)).startsWith('xgimi'));
  h.ok('neither On nor Off marked', await m.js(`$('switch').hasAttribute('data-neither')`));
  await m.js(click('switch')); h.ok('the switch ends it', await h.until(m, `${isOn} && ${CONFIRMED}`) >= 0);
  await h.post('/api/measure', { laser: 100, compensated: false }); await wait(900); await h.picture(m, '3-measuring-390');
  await m.js(click('switch')); await wait(900); console.log('     Measuring + switch:', (await h.tele()).mode, await m.js(t('state')), await m.js(t('confirmation')));
  await h.post('/api/measure', { off: true }); await h.post('/api/config', { hudEnabled: true }); await wait(700);
  await m.js(`window.real = fetch; window.fetch = () => Promise.reject(new Error('gone')); document.querySelector('#notices .button').click()`); await wait(100); h.ok('a notice button that fails says so', (await m.js(t('confirmation'))).includes('not answering'), await m.js(t('confirmation'))); await m.js(`window.fetch = real; poll()`); await h.post('/api/config', { hudEnabled: false });
  await h.rig('dead=1'); await m.js(click('switch')); await wait(9000); h.ok('missing services reported, not as copy protection', await m.js(notices) === 'services', await m.js(notices)); h.ok('no value without a laser', await m.js(`${t('reading-laser')} + ${t('light')}`) === '––', await m.js(`${t('reading-laser')} + ${t('light')}`)); await h.picture(m, '4-dead-390'); console.log('     HAL dead:', JSON.stringify(await h.tele()).slice(0, 60), await m.js(t('state')), '|', await m.js(t('confirmation')), '|', await m.js(notices));
  h.server.kill('SIGKILL'); await wait(2500); await h.picture(m, '5-offline-390', false); h.ok('offline reported', (await m.js(`$('offline').hidden ? '' : $('offline').textContent`)).includes('not answering') && await m.js(`$('switch').disabled`));
}),
run('ended', async h => {
  await h.post('/api/dynamics', { on: true }); const g = await h.page('/', { language: 'de' }), notices = `$('notices').dataset.state`; await wait(600);
  h.ok('nothing to report without an end', !(await g.js(notices)).includes('ended'), await g.js(notices));
  h.ok('nothing to do while the app stays on', !(await g.js(t('tip'))).includes('Startbildschirm'), await g.js(t('tip')));
  await h.rig('kept=0&blocked=1&hdr=1'); h.ok('says that the app does not stay on, and what to do', await h.until(g, `!$('tip').hidden && ${t('tip')}.includes('Startbildschirm')`) >= 0, await g.js(t('tip')));
  h.ok('and takes no notice about the picture away', await h.until(g, `${notices} === 'capture,hdr'`, 5000) >= 0, await g.js(notices)); await h.picture(g, '1-not-kept', false);
  await h.rig('kept=1&blocked=0&hdr=0'); h.ok('and stops once it does', await h.until(g, `!${t('tip')}.includes('Startbildschirm')`) >= 0);
  await h.rig('end=10'); h.ok('says that the projector closed it', await h.until(g, `document.querySelector('#notices p')?.textContent.includes('von außen beendet')`) >= 0, await g.js(t('notices'))); await h.picture(g, '1-closed', false);
  await g.js(`document.querySelector('#notices .button').click()`); await wait(500); h.ok('the button leads to the log', await g.js(`view === 'settings' && $('history').open && $('log').children.length > 1 && Math.abs($('t-history').getBoundingClientRect().top) < innerHeight`)); await h.picture(g, '2-log', false);
  await g.js(`location.reload()`); await wait(900); await g.js(`location.hash='control'`); await wait(500); h.ok('read once is enough', !(await g.js(notices)).includes('ended'), await g.js(notices));
  await h.rig('end=5'); h.ok('a crash says that dimming stays off', await h.until(g, `(e => e?.includes('abgestürzt') && e.includes('bleibt aus'))(document.querySelector('#notices p')?.textContent)`) >= 0 && (await h.settings()).enabled === false, await g.js(t('notices')));
}),
run('dictionary', async h => {
  const read = f => readFileSync(new URL('../../' + f, import.meta.url), 'utf8'), js = read('web/ui/app.js'), html = read('web/ui/index.html').replaceAll('&nbsp;', '\u00a0'), words = read('web/ui/language.js'), T = `'((?:[^'\\\\]|\\\\.)*)'`;
  const list = (s, r) => [...s.matchAll(r)].map(m => m[1]), known = list(words.slice(0, words.indexOf('DE_COLOURS')), new RegExp(`^  ${T}:`, 'gm')), said = list(js, new RegExp(`\\btr\\(${T}`, 'g'));
  const fixed = list(html.slice(html.indexOf('<body>')).replace(/<noscript>.*<\/noscript>/, ''), />([^<]*[A-Za-z][^<]*)</g).map(s => s.trim()), labels = list(html, /(?:aria-label|placeholder)="([^"]*)"/g);
  const names = ['Dynamic Engine', 'XGIMI Titan Noir Max', 'PIN', 'DE', 'EN', 'Deutsch', 'English', 'XgimiDynamicEngine'];
  const missing = [...said, ...fixed, ...labels].filter(k => !known.includes(k) && !names.includes(k)), unused = known.filter(k => !said.includes(k) && !fixed.includes(k) && !labels.includes(k) && !['on', '100%', '0%'].includes(k));
  h.ok('every text has a German version', !missing.length, missing.join(' | ')); h.ok('no German version is left over', !unused.length, unused.join(' | '));
}),
...['de', 'en'].map(language => run('language-' + language, async h => {
  const de = language === 'de', g = await h.page('/', { width: 1100, language }), m = await h.phone('/', { language });
  const foreign = de ? `/\\b(the|is|are|and|not|your|laser level|level|picture|light|with|on the|of|by|from|red|green|to|it)\\b/i.test(t.replace(/tone mapping|by lawguyman|on lawguyman/gi,''))||/\\d%|\\d\\.\\d(?!\\.)/.test(t)`
    : `/[äöüßÄÖÜ„]|\\b(der|das|den|dem|ist|und|nicht|wird|dein|Stufe|Laserstufe|aus|mit|auf|ein|eine|von|bei|Rot|Blau|Licht)\\b/.test(t)||/\\d\\u00a0%|\\d,\\d/.test(t)`;
  const only = async where => { const r = await g.js(`(()=>{const w=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT),r=[];while(w.nextNode()){const n=w.currentNode;if(!n.parentElement.closest('script,noscript,#version,#installed,#log'))r.push(n.data)}
    document.querySelectorAll('[aria-label],[placeholder]').forEach(e=>e.closest('.language > *')||r.push(e.getAttribute('aria-label')||'',e.getAttribute('placeholder')||''));
    return r.map(t=>t.replace(/\\d+\\.\\d+\\.\\d+(-beta\\.\\d+)?/g,'')).filter(t=>${foreign})})()`); h.ok(where + ' in one language only', !r.length, r.join(' | ')); };
  const tab = async v => { await g.js(`location.hash='${v}'`); await wait(400); }, ok = `!!document.querySelector('#confirmation .check')`;
  await only('idle'); await g.js(click('switch')); await h.until(g, ok); await wait(600); await only('On'); await h.picture(g, '1-control'); await h.picture(m, '1-control-390');
  await h.rig('blocked=1&hdr=1'); await wait(2200); await only('trouble'); await h.rig('blocked=0&hdr=0'); await h.post('/api/config', { bypass: true }); await wait(1500); await only('XGIMI mode'); await h.post('/api/config', { bypass: false }); await h.post('/api/dynamics', { on: true });
  await tab('settings'); await only('settings'); await h.picture(g, '2-settings');
  for (const q of ['.segmented button:first-child', '.segmented button:last-child', '.toggle']) { await g.js(`document.querySelectorAll('#controls ${q}').forEach(k => k.click())`); await wait(700); await only('settings changed'); }
  await g.js(`$('new-pin').value='12'; document.querySelector('#pin-form .button').click()`); await only('PIN'); await g.js(click('recommended'));
  await tab('calibrate'); await only('calibrate'); await g.js(click('cal-save')); await only('too few levels');
  await g.js(enterReadings(de ? ',' : '.')); await g.js(click('cal-save')); await wait(500); await only('wrong value'); const f = await g.js(`document.querySelector('[data-level="100"] .error').textContent`); h.ok('a message of the app is in the language of the page', f === (de ? 'x und y sind keine gültige Farbart.' : 'x and y are not a valid chromaticity.'), f);
  await g.js(correctReading(de ? ',' : '.')); await g.js(click('cal-save')); await wait(1300); h.ok('its decimal sign is saved', (await h.tele()).calibrationState === 'active');
  await only('calibrated'); await g.js(`document.querySelector('[data-corrected="1"]').click(); ${holdButton(1)}`); await wait(900); await only('Check'); await h.picture(g, '3-calibrate'); await g.js(click('measure-stop'));
  await tab('settings'); await g.js(chooseFile('abc')); await wait(500); await only('update refused'); await g.js(chooseFile('version 9.9.8')); await wait(500); await only('update question'); await h.rig('update=saves'); await g.js(firstButton); await wait(1800); await only('update by hand'); await h.picture(g, '4-update', false); await g.js(`dialog.close()`);
  await h.rig('ignoreDble=1&dble=1'); await wait(500); await tab('settings'); await g.js(click('remove')); await wait(300); await only('question'); await g.js(removeButton); await h.until(g, `!!document.querySelector('#d-buttons button')`, 20000); await only('report');
  const start = { de: 'Steuern', en: 'Control' }, other = de ? 'en' : 'de', navigation = `document.querySelector('nav').innerText`, change = l => `document.querySelector('.language [lang="${l}"]').click()`;
  await m.js(change(other)); await wait(1200); h.ok('the switch changes the language', (await m.js(navigation)).startsWith(start[other]) && await m.js(`document.documentElement.lang`) === other); await h.picture(m, '4-changed-390', false);
  await m.js(change(language)); await wait(1200); h.ok('and changes it back', (await m.js(navigation)).startsWith(start[language]) && await m.js(`getComputedStyle(document.documentElement).visibility`) === 'visible');
})),
run('messages', async h => {
  // Every message the service can send has a German version
  const g = await h.page('/calibrate', { language: 'de' }), java = readFileSync(new URL('../../src/com/xgimi/dynamicengine/LaserCalibration.java', import.meta.url), 'utf8');
  const texts = [...java.matchAll(/(?:require\([^;]*?n, |require\([^;]*?line, |line,\s*|getValue\(\)\.line,\s*|IllegalArgumentException\(|return )((?:"[^"]*"|COLOURS\[\w+\]|\(int\) level|cal\.referenceLaser\(\)|ceilingLaser|s)(?:\s*\+\s*(?:"[^"]*"|COLOURS\[\w+\]|\(int\) level|cal\.referenceLaser\(\)|ceilingLaser|s))*)[);]/g)]
    .map(m => m[1].replace(/COLOURS\[\w+\]/g, '"red"').replace(/\(int\) level|cal\.referenceLaser\(\)|ceilingLaser/g, '"300"').replace(/\+ s$/, '+ "abc"').split(/\s*\+\s*/).map(p => JSON.parse(p)).join('')).filter(s => s && !s.startsWith('Line '));
  const same = await g.js(`${JSON.stringify(texts)}.filter(s => trMessage(s) === s)`); 
  const ends = [...readFileSync(new URL('../../src/com/xgimi/dynamicengine/RunLog.java', import.meta.url), 'utf8').matchAll(/return "([^"]+\.)"/g)].map(m => m[1]), open = await g.js(`${JSON.stringify(ends)}.filter(s => trMessage(s) === s)`);
  const updates = [...readFileSync(new URL('../../src/com/xgimi/dynamicengine/Updater.java', import.meta.url), 'utf8').matchAll(/(?:return |Exception\(|FAILED, )("[^;]+")\)?;/g)].map(m => m[1].replace(/" \+ app\.versionName \+ "/, '1.0')).map(s => JSON.parse(s)).filter(s => /^[A-Z].*\.$/.test(s)), unknown = await g.js(`${JSON.stringify(updates)}.filter(s => trMessage(s) === s)`);
  h.ok(`all ${updates.length} reasons against an update are translated`, updates.length === 11 && !unknown.length, updates.length + ': ' + unknown.join(' | '));
  h.ok(`all ${ends.length} ways to end are translated`, ends.length === 9 && !open.length, open.join(' | '));
  h.ok(`all ${texts.length} messages of the calibration are translated`, texts.length >= 22 && !same.length, texts.length + ': ' + same.join(' | '));
}),
]);
await finish();
