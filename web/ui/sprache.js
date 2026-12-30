'use strict';
/* Sprache der Seite. Deutsch steht direkt in index.html und app.js, hier stehen die englischen Fassungen dazu.
   Jedes Gerät merkt sich seine Wahl selbst, ohne Wahl gilt die Sprache des Browsers. Ein Wechsel lädt die Seite neu. */
const DEUTSCH = (localStorage.getItem('sprache') || navigator.language.slice(0, 2).toLowerCase()) === 'de';

const EN = {
  /* Kopf, Anmeldung, Fuß */
  'Ansichten': 'Views',
  'Sprache': 'Language',
  'Steuern': 'Control',
  'Einstellungen': 'Settings',
  'Kalibrieren': 'Calibrate',
  'PIN eingeben': 'Enter PIN',
  'Diese Seite ist mit einer PIN geschützt.': 'This page is protected by a PIN.',
  'Anmelden': 'Sign in',
  'Diese PIN stimmt nicht.': 'That PIN is not correct.',
  'Zu viele Versuche. Warte eine Minute.': 'Too many attempts. Wait a minute.',
  'Eigene Fassung': 'Private build',
  ', nach': ', based on',
  'von lawguyman (MIT)': 'by lawguyman (MIT)',
  'Expertenseite (englisch, mit HDR)': 'Expert page (with HDR)',
  'Fehler {0}': 'Error {0}',
  'Der Projektor antwortet nicht.': 'The projector is not answering.',
  'Der Projektor antwortet nicht. Ist er an und im selben WLAN?': 'The projector is not answering. Is it on and in the same Wi-Fi?',
  'Keine Verbindung': 'No connection',
  'Ich versuche es weiter.': 'I will keep trying.',

  /* Steuern */
  'Verbinde mit dem Projektor': 'Connecting to the projector',
  'Einen Moment.': 'One moment.',
  'Dynamik': 'Dynamic dimming',
  'Aus': 'Off',
  'voller Laser': 'full laser',
  'An': 'On',
  'Laser folgt dem Bild': 'laser follows the picture',
  'Auf der Fernbedienung geht es auch: zweimal schnell die Stummtaste.': 'The remote works too: press Mute twice quickly.',
  'Dynamik ist an': 'Dynamic dimming is on',
  'Der Laser folgt dem Bild. In dunklen Szenen sinkt Schwarz, die Bildkurve gleicht den Rest aus.':
    'The laser follows the picture. Dark scenes get a deeper black, and the picture curve makes up for the rest.',
  'Dynamik ist aus': 'Dynamic dimming is off',
  'Voller Laser, keine Korrektur: So sieht dein Bild ohne Dynamik aus. XGIMIs DBLE bleibt dabei aus.':
    'Full laser, no correction: this is your picture without dimming. XGIMI’s DBLE stays off.',
  'XGIMI-Modus läuft': 'XGIMI mode is running',
  'DBLE und Tone Mapping von XGIMI sind über die Expertenseite eingeschaltet.': 'XGIMI’s DBLE and tone mapping were switched on from the expert page.',
  'Messung läuft': 'Measuring',
  'Der Laser steht fest. Tippe auf Aus oder An, wenn du fertig bist.': 'The laser is held in place. Tap Off or On when you are done.',
  'Startet': 'Starting',
  'Die App verbindet sich mit Laser und Bildkurve.': 'The app is connecting to the laser and the picture curve.',
  'App ruht': 'The app is idle',
  'Der Projektor läuft wie ohne App. Schalte ein, dann kannst du vergleichen.': 'The projector runs as it does without the app. Switch on to compare.',
  'Wechsel läuft': 'Switching',
  'Warte auf Bestätigung vom Projektor': 'Waiting for the projector to confirm',
  'Vom Projektor bestätigt': 'Confirmed by the projector',
  'Der Projektor hat den Wechsel nicht bestätigt. Versuch es noch einmal.': 'The projector did not confirm the switch. Try again.',

  'Die App hat sich verschluckt': 'The app ran into a problem',
  'Der Projektor läuft mit seinem normalen Bild weiter. Meldung: {0}': 'The projector carries on with its normal picture. Message: {0}',
  'Neu starten': 'Restart',
  'Der Laser ist zum Messen festgehalten': 'The laser is held for measuring',
  'Er steht auf Stufe {0}.': 'It is at level {0}.',
  'Messung beenden': 'Stop measuring',
  'So lässt sich nicht neutral vergleichen': 'This is not a neutral comparison',
  'XGIMIs DBLE verschiebt bei diesem Projektor die Farbe.': 'XGIMI’s DBLE shifts the colour on this projector.',
  'XGIMI-Modus beenden': 'Leave XGIMI mode',
  'Laser und Bildkurve antworten nicht': 'Laser and picture curve do not answer',
  'Die App versucht es laufend weiter. Bleibt das so, starte den Projektor neu.': 'The app keeps trying. If this goes on, restart the projector.',
  'Kein Zugriff auf das Bild': 'No access to the picture',
  'Oft ist es der Kopierschutz der Quelle. Der Laser bleibt so lange auf voller Stärke, An und Aus sehen gleich aus.':
    'Often it is the copy protection of the source. Until then the laser stays at full power, and On and Off look the same.',
  'XGIMIs DBLE ist noch an': 'XGIMI’s DBLE is still on',
  'Schalte es im Bildmenü des Projektors aus. Sonst arbeiten zwei Dynamiken gegeneinander.':
    'Switch it off in the projector’s picture menu. Otherwise two kinds of dimming work against each other.',
  'Es liegt HDR an': 'The signal is HDR',
  'Deine Kalibrierung gilt für SDR. Die Farbe kann sich hier mit dem Laser verschieben.': 'Your calibration is for SDR. Here the colour can shift with the laser.',
  'Die Statuszeile steht im Bild': 'The status line is in the picture',
  'Beim Vergleichen stört sie.': 'It gets in the way when you compare.',
  'Ausblenden': 'Hide',
  'Farbe noch nicht kalibriert': 'Colour not calibrated yet',
  'Mit weniger Laser kann sich die Farbe verschieben. Miss den Laser einmal ein, dann gleicht die App das aus.':
    'With less laser the colour can shift. Measure the laser once and the app corrects it.',
  'Zur Kalibrierung': 'Go to calibration',

  'Restlicht in Schwarz': 'Light left in black',
  'Schema: Graustufen mit schwarzen Balken. Je weniger Restlicht, desto dunkler die schwarzen Stufen.':
    'Diagram: grey steps with black bars. The less light is left, the darker the black steps.',
  'Schema, kein Livebild. Schwarz ist stark aufgehellt gezeichnet, damit du den Unterschied hier siehst.':
    'A diagram, not a live picture. Black is drawn much too bright so that you can see the difference here.',
  'kein Licht': 'no light',
  'ohne Dynamik': 'without dimming',
  'Laserstufe': 'Laser level',
  'Hellste Stelle im Bild': 'Brightest spot',
  'Farbkorrektur': 'Colour correction',
  'Restlicht in der letzten Minute': 'Light left in black, last minute',
  'Verlauf des Restlichts in der letzten Minute': 'Light left in black over the last minute',
  '100\u00a0%': '100%',
  '0\u00a0%': '0%',
  'vor 60 s': '60 s ago',
  'Dynamik aus': 'dimming off',
  'jetzt': 'now',
  'Unbekannt, solange der Laser nicht antwortet': 'Unknown while the laser does not answer',
  'Unbekannt, solange DBLE den Laser steuert': 'Unknown while DBLE controls the laser',
  'Wird angezeigt, sobald die App läuft': 'Shown as soon as the app is running',
  'Laser aus, das ganze Bild ist schwarz': 'Laser off, the whole picture is black',
  'aus deiner Kalibrierung': 'from your calibration',
  'geschätzt aus der Laserstufe': 'estimated from the laser level',
  '{0} von {1}': '{0} of {1}',
  'aus': 'off',
  'an': 'on',
  'fehlt': 'missing',
  'inaktiv': 'not active',
  'aktiv': 'active',
  'bereit': 'ready',

  /* Einstellungen */
  'Jede Änderung wirkt sofort. Die Zeiten gelten nach einem harten Schnitt und sind am Rechner nachgestellt.':
    'Every change takes effect at once. The times are for a hard cut and were simulated on a computer.',
  'Tiefstes Schwarz': 'Deepest black',
  'Sanft': 'Gentle',
  'Mittel': 'Medium',
  'Tief': 'Deep',
  'Stufe {0}': 'Level {0}',
  '{0} Licht': '{0} light',
  'Der Laser dimmt nur wenig. Schwarz wird etwas dunkler, die Farbe wandert am wenigsten.': 'The laser dims only a little. Black gets slightly darker, and the colour moves the least.',
  'Der Laser darf in dunklen Szenen deutlich herunter.': 'The laser may dim clearly in dark scenes.',
  'Der Laser darf in dunklen Szenen ganz weit herunter. Das gibt das dunkelste Schwarz.': 'The laser may dim all the way in dark scenes. This gives the darkest black.',
  'Auf der Expertenseite auf Stufe {0} gestellt.': 'Set to level {0} on the expert page.',
  'Die Prozente sind geschätzt, bis du kalibriert hast.': 'The percentages are estimates until you have calibrated.',
  'Deine Kalibrierung reicht nur bis Stufe {0}, tiefer geht der Laser nicht.': 'Your calibration only goes down to level {0}, so the laser goes no lower.',
  'Das gilt für SDR. Gerade liegt HDR an, dafür zählen die Werte der Expertenseite.': 'This applies to SDR. The signal is HDR right now, which uses the values on the expert page.',
  'Heller werden': 'Getting brighter',
  'Dunkler werden': 'Getting darker',
  'Ruhig': 'Calm',
  'Normal': 'Normal',
  'Schnell': 'Fast',
  'Nach einem Schnitt auf eine helle Szene kommt das Licht weich nach. Kurz fehlt Helligkeit.': 'After a cut to a bright scene the light follows softly. For a moment the picture is too dark.',
  'Nach einem Schnitt auf eine helle Szene ist das Licht nach etwa einer Sekunde da.': 'After a cut to a bright scene the light is there in about a second.',
  'Helle Szenen haben fast sofort ihr volles Licht. Der Sprung fällt eher auf.': 'Bright scenes get their full light almost at once. The jump is easier to notice.',
  'In dunklen Szenen sinkt Schwarz langsam. Das Pumpen ist am schwersten zu sehen.': 'In dark scenes black sinks slowly. Pumping is hardest to see.',
  'In dunklen Szenen sinkt Schwarz nach etwa einer Sekunde.': 'In dark scenes black sinks within about a second.',
  'Schwarz ist fast sofort tief. Bei schnellen Wechseln fällt das Dimmen eher auf.': 'Black is deep almost at once. With quick changes the dimming is easier to notice.',
  'Laser aus bei schwarzem Bild': 'Laser off on a black picture',
  'Ist das ganze Bild schwarz, geht der Laser aus. Sobald etwas zu sehen ist, ist er wieder da.': 'When the whole picture is black, the laser switches off. As soon as there is something to see, it is back.',
  'Auch bei ganz schwarzem Bild bleibt der Laser an. Es bleibt ein dunkles Grau.': 'The laser stays on even when the whole picture is black. A dark grey remains.',
  'Untertitel nicht mitzählen': 'Leave out subtitles',
  'Die unteren {0} des Bildes zählen nicht mit. So heben weiße Untertitel den Laser nicht an.': 'The bottom {0} of the picture does not count. White subtitles then do not raise the laser.',
  'Das ganze Bild zählt. Jeder weiße Untertitel macht den Laser heller, Schwarz wird dabei grauer.': 'The whole picture counts. Every white subtitle raises the laser, and black turns greyer.',
  'Statuszeile im Bild': 'Status line in the picture',
  'Oben auf der Leinwand stehen Messwerte. Zum Vergleichen und Messen besser aus.': 'Readings are shown at the top of the screen. Better off when you compare or measure.',
  'Auf der Leinwand steht nichts von der App.': 'The app shows nothing on the screen.',
  'Wie stark dimmen': 'How much to dim',
  'Wenig': 'Little',
  'Viel': 'A lot',
  'Wie weit der Laser schon in halbdunklen Szenen heruntergeht. Mit aktiver Kalibrierung entscheidet die Messung, dann entfällt dieser Regler.':
    'How far the laser dims in half-dark scenes. With an active calibration the measurement decides, and this control disappears.',
  'Empfohlen: {0}': 'Recommended: {0}',
  'Nicht gespeichert. {0}': 'Not saved. {0}',
  'Zurück auf Empfohlen': 'Back to recommended',
  'Empfohlene Werte einstellen': 'Use recommended values',
  'Stellt die Regler oben zurück. Deine Kalibrierung und die PIN bleiben.': 'Resets the controls above. Your calibration and the PIN stay.',
  'Alle Regler stehen auf den empfohlenen Werten.': 'All controls are at their recommended values.',
  'Ohne PIN kann jeder in deinem WLAN diese Seite öffnen und umschalten.': 'Without a PIN, anyone in your Wi-Fi can open this page and switch things.',
  'Diese Seite fragt nach deiner PIN.': 'This page asks for your PIN.',
  'Neue PIN, 4 bis 8 Ziffern': 'New PIN, 4 to 8 digits',
  '4 bis 8 Ziffern': '4 to 8 digits',
  'PIN einschalten': 'Turn PIN on',
  'PIN ausschalten': 'Turn PIN off',
  'PIN ändern': 'Change PIN',
  'Die PIN braucht 4 bis 8 Ziffern.': 'The PIN needs 4 to 8 digits.',

  /* Beenden und Entfernen */
  'App beenden oder entfernen': 'Stop or remove the app',
  'Beides stellt zuerst den Projektor zurück: Laser, Bildkurve, DBLE und Tone Mapping stehen danach wie vor der App. Du siehst für jeden Punkt, ob es geklappt hat. Nur Iris und Dolby Vision bleiben so, wie du sie auf der Expertenseite gestellt hast.':
    'Both put the projector back first: laser, picture curve, DBLE and tone mapping are then as they were before the app. You see for each part whether it worked. Only the iris and Dolby Vision stay as you set them on the expert page.',
  'App beenden': 'Stop the app',
  'App entfernen': 'Remove the app',
  'Wichtig: Entferne die App hier und nicht direkt in den Android-Einstellungen. Dort bekommt sie keine Gelegenheit, DBLE und Tone Mapping zurückzustellen.':
    'Important: remove the app here, not directly in the Android settings. There it gets no chance to put DBLE and tone mapping back.',
  'Laserausgang': 'Laser output',
  'Schalte den Projektor aus und wieder ein.': 'Switch the projector off and on again.',
  'Laserstärke': 'Laser power',
  'Bewege einmal den Helligkeitsregler am Projektor.': 'Move the brightness slider on the projector once.',
  'Bildkurve': 'Picture curve',
  'Starte den Projektor neu. Die Kurve steht nur im Arbeitsspeicher und ist danach weg.': 'Restart the projector. The curve is only in memory and is gone after that.',
  'DBLE von XGIMI': 'XGIMI’s DBLE',
  'Stelle DBLE im Bildmenü des Projektors selbst auf „{0}“.': 'Set DBLE to “{0}” yourself in the projector’s picture menu.',
  'Tone Mapping von XGIMI': 'XGIMI’s tone mapping',
  'Stelle Dynamic Tone Mapping im Bildmenü des Projektors selbst auf „{0}“.': 'Set Dynamic Tone Mapping to “{0}” yourself in the projector’s picture menu.',
  'App': 'App',
  'In einem anderen Bildmodus (intern {0}) war „{1}“ eingestellt. Wähle ihn am Projektor und tippe hier auf „Noch einmal versuchen“.':
    'In another picture mode (internal {0}) it was set to “{1}”. Select that mode on the projector and tap “Try again” here.',
  'Für HDR war „{0}“ eingestellt. Spiel kurz einen HDR-Film ab und tippe dabei hier auf „Noch einmal versuchen“.':
    'For HDR it was set to “{0}”. Play an HDR film for a moment and tap “Try again” here while it runs.',
  'Für SDR war „{0}“ eingestellt. Gib kurz ein SDR-Bild aus und tippe dabei hier auf „Noch einmal versuchen“.':
    'For SDR it was set to “{0}”. Show an SDR picture for a moment and tap “Try again” here while it runs.',
  'Der Projektor sagt gerade nicht, welcher Bildmodus läuft. Versuch es gleich noch einmal.':
    'The projector does not say which picture mode is active right now. Try again in a moment.',
  'War nicht verändert.': 'It was not changed.',
  'Steht wieder auf „{0}“.': 'Back to “{0}”.',
  'Kalibrierung sichern': 'Save a copy of the calibration',
  'laser-kalibrierung.txt': 'laser-calibration.txt',
  'App vom Projektor entfernen?': 'Remove the app from the projector?',
  'Die App beendet sich und stellt zurück, was sie geändert hat. Danach fragt dich der Projektor auf der Leinwand, ob er sie löschen soll.':
    'The app stops and puts back what it changed. Then the projector asks you on the screen whether to delete it.',
  'Gelöscht werden auch deine Einstellungen.': 'Your settings are deleted too.',
  'Gelöscht werden auch deine Einstellungen und die Kalibrierung.': 'Your settings and the calibration are deleted too.',
  'Behalten': 'Keep it',
  'Projektor wird zurückgestellt': 'Putting the projector back',
  'Das hat nicht geklappt': 'That did not work',
  'Der Projektor ist vielleicht noch nicht zurückgestellt.': 'The projector may not be back to its own settings yet.',
  'Noch einmal versuchen': 'Try again',
  'Schließen': 'Close',
  'Noch nicht alles zurückgestellt': 'Not everything is back yet',
  'Die App ist noch da, damit nichts verändert zurückbleibt.': 'The app is still there so that nothing stays changed.',
  'Alles zurückgestellt': 'Everything is back',
  'Die App ruht, auch nach einem Neustart. Über den Schalter holst du sie zurück.': 'The app is idle, also after a restart. The switch brings it back.',
  'Fertig': 'Done',
  'Jetzt am Projektor bestätigen': 'Now confirm on the projector',
  'Alles ist zurückgestellt. Auf der Leinwand erscheint gleich die Frage, ob du die App deinstallieren willst.':
    'Everything is back. The screen will now ask whether you want to uninstall the app.',
  'Alles ist zurückgestellt. Dieser Projektor öffnet die Frage zum Deinstallieren nicht von selbst.':
    'Everything is back. This projector does not open the uninstall question by itself.',
  'Keine Frage zu sehen?': 'No question on the screen?',
  'Dann am Projektor: Einstellungen, Apps, „XGIMI Dynamic Engine“, Deinstallieren.': 'Then on the projector: Settings, Apps, “XGIMI Dynamic Engine”, Uninstall.',
  'Frage noch einmal zeigen': 'Show the question again',
  'Doch behalten': 'Keep it after all',
  'Die App antwortet nicht mehr': 'The app no longer answers',
  'Hast du am Projektor bestätigt, ist sie entfernt. Laser, Bildkurve, DBLE und Tone Mapping stehen wieder wie vor der App.':
    'If you confirmed on the projector, it is removed. Laser, picture curve, DBLE and tone mapping are as they were before the app.',
  'Die App läuft wieder': 'The app is running again',
  'Sie wurde gerade wieder eingeschaltet, vielleicht an einem anderen Gerät. Bestätige am Projektor noch nicht. Stelle ihn erst noch einmal zurück.':
    'It was just switched on again, maybe on another device. Do not confirm on the projector yet. Put it back once more first.',
  'Zurückstellen': 'Put it back',
  'Noch eins:': 'One more thing:',
  'Schalte Netzwerk-ADB am Projektor wieder aus, falls es vom Installieren noch an ist.': 'Turn network ADB off again on the projector if it is still on from installing.',

  /* Kalibrieren */
  'Was die Stufen bedeuten': 'What the levels mean',
  'Die Stufe sagt, wie stark der Laser leuchtet. Mit der Helligkeit, die am Projektor eingestellt ist, bedeutet Stufe': 'The level says how strongly the laser shines. At the brightness set on the projector, level',
  'volle Kraft. In dunklen Szenen fährt die App auf kleinere Stufen herunter, damit Schwarz dunkler wird.': 'means full power. In dark scenes the app goes down to lower levels so that black gets darker.',
  'Dabei verschiebt sich auch die Farbe von Weiß. Deshalb misst du Weiß auf jeder dieser Stufen einmal. Die App stellt Rot, Grün und Blau danach so nach, dass das Bild bleibt wie bei vollem Laser. Zwischen den Stufen rechnet sie selbst.':
    'This also shifts the colour of white. That is why you measure white once at each of these levels. The app then adjusts red, green and blue so that the picture stays as it is at full laser. Between the levels it works out the values itself.',
  'Nur der Laser gedimmt': 'Laser dimmed, nothing else',
  'Mit deiner Kalibrierung': 'With your calibration',
  'am tiefsten gedimmt': 'dimmed the most',
  'Dasselbe graue Testbild auf jeder Stufe. Aus deiner Messung, der Farbstich ist doppelt so stark gezeichnet.':
    'The same grey test pattern at each level. From your measurement, with the tint drawn twice as strong.',
  'Dasselbe graue Testbild auf jeder Stufe. Das ist ein Beispiel, keine Messung.': 'The same grey test pattern at each level. This is an example, not a measurement.',
  'Vorbereiten': 'Get ready',
  'Sonde auf die Leinwand richten und ein graues Testbild zeigen, etwa 30\u00a0%. Bis du fertig bist, änderst du am Zuspieler und an der LUT nichts.':
    'Point the probe at the screen and show a grey test pattern, about 30%. Change nothing on the source or the LUT until you are done.',
  'Die App läuft': 'The app is running',
  'Einschalten': 'Switch on',
  'SDR-Signal liegt an': 'The signal is SDR',
  'Es liegt HDR an. Gib vom Zuspieler SDR aus': 'The signal is HDR. Set the source to SDR',
  'XGIMIs DBLE ist aus': 'XGIMI’s DBLE is off',
  'XGIMIs DBLE ist an. Schalte es im Bildmenü des Projektors aus': 'XGIMI’s DBLE is on. Switch it off in the projector’s picture menu',
  'Keine Statuszeile im Bild': 'No status line in the picture',
  'Testbild kommt an, hellster Wert {0}': 'Test pattern received, brightest value {0}',
  'Kein Zugriff auf das Bild. Zum Messen ist das egal': 'No access to the picture. That does not matter for measuring',
  'Die App ruht': 'The app is idle',
  'Weiß auf jeder Stufe messen': 'Measure white at each level',
  'Kalibrieren oder prüfen': 'Calibrate or check',
  'Prüfen': 'Check',
  'Tippe auf „Stufe halten“. Der Laser bleibt dann stehen, egal was im Bild passiert.': 'Tap “Hold level”. The laser then stays put, whatever happens in the picture.',
  'Warte, bis im Knopf „liegt an“ steht, und miss.': 'Wait until the button says “ready”, then measure.',
  'Trage x, y und Y ein oder füge alle drei auf einmal ein. Dann kommt die nächste Stufe.': 'Enter x, y and Y, or paste all three at once. Then go on to the next level.',
  'Laserstufe {0}': 'Laser level {0}',
  'Stufe {0} halten': 'Hold level {0}',
  'stellt ein': 'setting',
  'liegt an': 'ready',
  'Deine Kalibrierung ist aktiv. Sie gilt, solange am Projektor die Helligkeit für Stufe {0} eingestellt ist.':
    'Your calibration is active. It applies as long as the brightness on the projector is set for level {0}.',
  'Deine Kalibrierung greift gerade nicht: {0}.': 'Your calibration does not apply right now: {0}.',
  'Eine Kalibrierung ist gespeichert. Sie greift, sobald die App läuft.': 'A calibration is saved. It applies as soon as the app is running.',
  'Hier bringst du der App bei, wie sich dein Weiß beim Dimmen verfärbt. Danach gleicht sie das aus.': 'Here you teach the app how your white changes colour when the laser dims. After that it corrects it.',
  'Die App korrigiert jetzt. Halte jede Stufe und miss noch einmal: x, y und Y sollen bleiben wie bei Stufe {0}. Zeig dafür höchstens {1} Grau, sonst fehlt auf der kleinsten Stufe Reserve. Ist Y auf den kleinen Stufen zu hoch, erhöhe unten das Gamma. Ist es zu niedrig, verringere es.':
    'The app is correcting now. Hold each level and measure again: x, y and Y should stay as they are at level {0}. Show no more than {1} grey for this, otherwise the lowest level runs out of headroom. If Y is too high at the low levels, raise the gamma below. If it is too low, reduce it.',
  'Unter Stufe {0} hast du nichts gemessen, dort gibt es nichts zu prüfen.': 'You measured nothing below level {0}, so there is nothing to check there.',
  'Beim Messen korrigiert die App nicht. Ist alles gespeichert, kannst du oben auf „Prüfen“ wechseln.': 'The app does not correct while you measure. Once everything is saved, you can switch to “Check” above.',
  'Beim Messen korrigiert die App nicht. „Prüfen“ geht, sobald eine Kalibrierung aktiv ist.': 'The app does not correct while you measure. “Check” is available once a calibration is active.',
  'Gamma und Grundfarben': 'Gamma and primaries',
  'vorausgefüllt': 'already filled in',
  'Daraus berechnet die App die Korrektur. Es sind die Werte des Projektors selbst, ohne LUT, gemessen an einem Titan Noir Max am 14. Dezember 2026. Meist änderst du hier nichts. Für ein anderes Gerät miss sie neu.':
    'The app works out the correction from these. They are the projector’s own values without a LUT, measured on a Titan Noir Max on 14 December 2026. Usually you change nothing here. For another unit, measure them again.',
  'Rot': 'Red',
  'Grün': 'Green',
  'Blau': 'Blue',
  'Kalibrierung speichern': 'Save calibration',
  'Kalibrierung löschen': 'Delete calibration',
  'Kalibrierung löschen?': 'Delete the calibration?',
  'Die Messwerte sind dann weg. Ohne sie kann sich die Farbe mit dem Laser verschieben.': 'The readings are then gone. Without them the colour can shift with the laser.',
  'Hier fehlt noch ein Wert.': 'A value is missing here.',
  'Miss mindestens zwei Stufen, die oberste gehört dazu.': 'Measure at least two levels, including the top one.',
  'Deine Messung': 'Your measurement',
  '„Licht“ ist die Luminanz gegenüber vollem Laser. Rot, Grün und Blau zeigen, wie weit Weiß ohne Korrektur daneben läge. Genau das gleicht die App aus.':
    '“Light” is the luminance compared with full laser. Red, green and blue show how far off white would be without correction. That is exactly what the app corrects.',
  'Stufe': 'Level',
  'Licht': 'Light',
};

/* Meldungen der App auf dem Projektor. Sie kommen auf Deutsch an, $1 und $2 sind Werte daraus. */
const EN_MELDUNGEN = [
  ['keine Kalibrierung gespeichert', 'no calibration is saved'],
  ['gespeicherter Text ist ungültig', 'the saved text is not valid'],
  ['Signal ist nicht SDR', 'the signal is not SDR'],
  ['Referenz (.+) passt nicht zur Laser-Obergrenze (.+)', 'it was measured for level $1, but full laser is now level $2'],
  ['SDR-LUT-Kompensation ist ausgeschaltet', 'SDR LUT compensation is switched off'],
  ['Der Motor ist aus\\. Erst die Engine einschalten\\.', 'The app is idle. Switch it on first.'],
  ['Der Projektor hat nicht rechtzeitig geantwortet\\.', 'The projector did not answer in time.'],
  ['erwartet: gamma <Wert>', 'the gamma value is missing'],
  ['erwartet: (.+)', 'expected: $1'],
  ['(.+) steht doppelt da', '$1 appears twice'],
  ['gamma muss zwischen 1,6 und 3,0 liegen', 'gamma must be between 1.6 and 3.0'],
  ['die Laserstufe muss eine ganze Zahl von 3 bis 1000 sein', 'the laser level must be a whole number from 3 to 1000'],
  ['Y muss größer als 0 sein', 'Y must be greater than 0'],
  ['Die Zeile (.+) fehlt', 'The line $1 is missing'],
  ['Mindestens zwei Laserstufen sind nötig', 'At least two laser levels are needed'],
  ['rot, gruen und blau liegen auf einer Linie', 'red, green and blue lie on one line'],
  ['Zwei der Farben rot, gruen und blau sind vertauscht', 'Two of the colours red, green and blue are swapped'],
  ['Rot-Anteil ist nicht größer als 0', 'the red part is not greater than 0'],
  ['Grün-Anteil ist nicht größer als 0', 'the green part is not greater than 0'],
  ['Blau-Anteil ist nicht größer als 0', 'the blue part is not greater than 0'],
  ['Rot-Licht steigt nicht mit der Laserstufe', 'red light does not rise with the laser level'],
  ['Grün-Licht steigt nicht mit der Laserstufe', 'green light does not rise with the laser level'],
  ['Blau-Licht steigt nicht mit der Laserstufe', 'blue light does not rise with the laser level'],
  ['viel zu wenig Licht für diese Laserstufe', 'far too little light for this laser level'],
  ['keine Zahl: (.*)', 'not a number: $1'],
  ['x und y sind keine gültige Farbart', 'x and y are not a valid chromaticity'],
].map(([de, en]) => [new RegExp('^' + de + '$'), en]);

/** Der Text in der Sprache der Seite. {0}, {1} ersetzt er durch die Werte. */
function sag(de, ...werte) {
  let satz = de;
  if (!DEUTSCH) {
    satz = EN[de];
    if (satz === undefined) { console.error('Ohne englische Fassung: ' + de); satz = de; }
  }
  return satz.replace(/\{(\d)\}/g, (_, i) => werte[i]);
}

/** Eine Meldung der App in der Sprache der Seite. Eine Zeilennummer davor bleibt, wie sie ist. */
function sagMeldung(de) {
  if (DEUTSCH) return de;
  const [, vorn, satz] = /^(Zeile \d+: |Kalibrierung inaktiv: )?([^]*)$/.exec(de);
  const treffer = EN_MELDUNGEN.find(([muster]) => muster.test(satz));
  return (!vorn ? '' : vorn.startsWith('Zeile') ? vorn : 'Calibration not active: ') + (treffer ? satz.replace(...treffer) : satz);
}

if (!DEUTSCH) {
  // Bis die festen Texte übersetzt sind, bleibt die Seite verborgen. Sonst blitzt kurz Deutsch auf.
  const wurzel = document.documentElement;
  wurzel.lang = 'en';
  wurzel.style.visibility = 'hidden';
  addEventListener('DOMContentLoaded', () => {
    const uebersetze = roh => roh.replace(roh.trim(), de => EN[de] ?? de);
    const texte = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    while (texte.nextNode()) texte.currentNode.data = uebersetze(texte.currentNode.data);
    for (const name of ['aria-label', 'placeholder']) {
      document.querySelectorAll(`[${name}]`).forEach(e => e.setAttribute(name, uebersetze(e.getAttribute(name))));
    }
    wurzel.style.visibility = '';
  });
}
