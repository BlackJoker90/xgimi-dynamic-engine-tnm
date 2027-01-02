'use strict';
/* The page is written in English, this file holds the German version.
   Every device remembers its own choice; without one the language of the browser applies. Switching reloads the page. */
const GERMAN = (localStorage.getItem('language') || navigator.language.slice(0, 2).toLowerCase()) === 'de';

const DE = {
  /* Header, sign-in, footer */
  'Views': 'Ansichten',
  'Language': 'Sprache',
  'Control': 'Steuern',
  'Settings': 'Einstellungen',
  'Calibrate': 'Kalibrieren',
  'Enter PIN': 'PIN eingeben',
  'This page is protected by a PIN.': 'Diese Seite ist mit einer PIN geschützt.',
  'Sign in': 'Anmelden',
  'That PIN is not correct.': 'Diese PIN stimmt nicht.',
  'Too many attempts. Wait a minute.': 'Zu viele Versuche. Warte eine Minute.',
  'Private build': 'Eigene Fassung',
  ', based on': ', nach',
  'by lawguyman (MIT)': 'von lawguyman (MIT)',
  'Expert page (with HDR)': 'Expertenseite (englisch, mit HDR)',
  'Error {0}': 'Fehler {0}',
  'The projector is not answering.': 'Der Projektor antwortet nicht.',
  'The projector is not answering. Is it on and in the same Wi-Fi?': 'Der Projektor antwortet nicht. Ist er an und im selben WLAN?',
  'No connection': 'Keine Verbindung',
  'I will keep trying.': 'Ich versuche es weiter.',

  /* Control */
  'Connecting to the projector': 'Verbinde mit dem Projektor',
  'One moment.': 'Einen Moment.',
  'Dynamic dimming': 'Dynamik',
  'Off': 'Aus',
  'full laser': 'voller Laser',
  'On': 'An',
  'laser follows the picture': 'Laser folgt dem Bild',
  'The remote works too: press Mute twice quickly.': 'Auf der Fernbedienung geht es auch: zweimal schnell die Stummtaste.',
  'Dynamic dimming is on': 'Dynamik ist an',
  'The laser follows the picture. Dark scenes get a deeper black, and the picture curve makes up for the rest.':
    'Der Laser folgt dem Bild. In dunklen Szenen sinkt Schwarz, die Bildkurve gleicht den Rest aus.',
  'Dynamic dimming is off': 'Dynamik ist aus',
  'Full laser, no correction: this is your picture without dimming. XGIMI’s DBLE stays off.': 'Voller Laser, keine Korrektur: So sieht dein Bild ohne Dynamik aus. XGIMIs DBLE bleibt dabei aus.',
  'XGIMI mode is running': 'XGIMI-Modus läuft',
  'XGIMI’s DBLE and tone mapping were switched on from the expert page.': 'DBLE und Tone Mapping von XGIMI sind über die Expertenseite eingeschaltet.',
  'Measuring': 'Messung läuft',
  'The laser is held in place. Tap Off or On when you are done.': 'Der Laser steht fest. Tippe auf Aus oder An, wenn du fertig bist.',
  'Starting': 'Startet',
  'The app is connecting to the laser and the picture curve.': 'Die App verbindet sich mit Laser und Bildkurve.',
  'App is idle': 'App ruht',
  'The projector runs as it does without the app. Switch on to compare.': 'Der Projektor läuft wie ohne App. Schalte ein, dann kannst du vergleichen.',
  'Switching': 'Wechsel läuft',
  'Waiting for the projector to confirm': 'Warte auf Bestätigung vom Projektor',
  'Confirmed by the projector': 'Vom Projektor bestätigt',
  'The projector did not confirm the switch. Try again.': 'Der Projektor hat den Wechsel nicht bestätigt. Versuch es noch einmal.',
  'The app ran into a problem': 'Die App hat sich verschluckt',
  'The projector carries on with its normal picture. Message: {0}': 'Der Projektor läuft mit seinem normalen Bild weiter. Meldung: {0}',
  'Restart': 'Neu starten',
  'The laser is held for measuring': 'Der Laser ist zum Messen festgehalten',
  'It is at level {0}.': 'Er steht auf Stufe {0}.',
  'Stop measuring': 'Messung beenden',
  'This is not a neutral comparison': 'So lässt sich nicht neutral vergleichen',
  'XGIMI’s DBLE shifts the colour on this projector.': 'XGIMIs DBLE verschiebt bei diesem Projektor die Farbe.',
  'Leave XGIMI mode': 'XGIMI-Modus beenden',
  'Laser and picture curve do not answer': 'Laser und Bildkurve antworten nicht',
  'The app keeps trying. If this goes on, restart the projector.': 'Die App versucht es laufend weiter. Bleibt das so, starte den Projektor neu.',
  'No access to the picture': 'Kein Zugriff auf das Bild',
  'Often it is the copy protection of the source. Until then the laser stays at full power, and On and Off look the same. The app asks again less and less often. Switch off and on to try at once.':
    'Oft ist es der Kopierschutz der Quelle. Der Laser bleibt so lange auf voller Stärke, An und Aus sehen gleich aus. Die App fragt immer seltener nach. Schalte aus und wieder an, um es sofort zu versuchen.',
  'XGIMI’s DBLE is still on': 'XGIMIs DBLE ist noch an',
  'Switch it off in the projector’s picture menu. Otherwise two kinds of dimming work against each other.':
    'Schalte es im Bildmenü des Projektors aus. Sonst arbeiten zwei Dynamiken gegeneinander.',
  'The signal is HDR': 'Es liegt HDR an',
  'Your calibration is for SDR. With HDR the laser stays at full power.': 'Deine Kalibrierung gilt für SDR. Bei HDR bleibt der Laser auf voller Leistung.',
  'The status line is in the picture': 'Die Statuszeile steht im Bild',
  'It gets in the way when you compare.': 'Beim Vergleichen stört sie.',
  'Hide': 'Ausblenden',
  'Dimming is much more precise with a calibration': 'Mit Kalibrierung dimmt der Laser deutlich präziser',
  'Until then the laser stays at full power.': 'Bis dahin bleibt der Laser auf voller Leistung.',
  'Until then the app estimates the light from the currents of your laser.': 'Bis dahin schätzt die App das Licht aus den Strömen deines Lasers.',
  'Right now the app estimates the light of each level from the currents of your laser. That comes close, but it is not measured: grey can turn out slightly too bright or too dark, and white can shift in colour. Measure the laser once with a probe, then it fits your projector.':
    'Gerade schätzt die App das Licht jeder Stufe aus den Strömen deines Lasers. Das kommt nah heran, ist aber nicht gemessen: Grau kann etwas zu hell oder zu dunkel werden und Weiß sich verfärben. Miss den Laser einmal mit einer Sonde, dann passt es zu deinem Projektor.',
  'Go to calibration': 'Zur Kalibrierung',
  'Light left in black': 'Restlicht in Schwarz',
  'Diagram: grey steps with black bars. The less light is left, the darker the black steps.': 'Schema: Graustufen mit schwarzen Balken. Je weniger Restlicht, desto dunkler die schwarzen Stufen.',
  'A diagram, not a live picture. Black is drawn much too bright so that you can see the difference here.':
    'Schema, kein Livebild. Schwarz ist stark aufgehellt gezeichnet, damit du den Unterschied hier siehst.',
  'no light': 'kein Licht',
  'without dimming': 'ohne Dynamik',
  'Laser level': 'Laserstufe',
  'The app had been closed': 'Die App war beendet',
  'Dimming stays off until you switch it on.': 'Die Dynamik bleibt aus, bis du sie wieder einschaltest.',
  'Show details': 'Details zeigen',
  'The app does not stay on yet': 'Die App bleibt noch nicht an',
  'Open the instructions': 'Anleitung öffnen',
  'The projector closes it soon after you leave it. Its start screen there says how to keep it on.': 'Der Projektor schließt sie, kurz nachdem du sie verlässt. Ihr Startbildschirm dort sagt, wie sie anbleibt.',
  'Brightest spot': 'Hellste Stelle im Bild',
  'Colour correction': 'Farbkorrektur',
  'Light left in black, last minute': 'Restlicht in der letzten Minute',
  'Light left in black over the last minute': 'Verlauf des Restlichts in der letzten Minute',
  '100%': '100\u00a0%',
  '0%': '0\u00a0%',
  '60 s ago': 'vor 60 s',
  'dimming off': 'Dynamik aus',
  'now': 'jetzt',
  'Unknown while the laser does not answer': 'Unbekannt, solange der Laser nicht antwortet',
  'Unknown while DBLE controls the laser': 'Unbekannt, solange DBLE den Laser steuert',
  'Shown as soon as the app is running': 'Wird angezeigt, sobald die App läuft',
  'Laser off, the whole picture is black': 'Laser aus, das ganze Bild ist schwarz',
  'from your calibration': 'aus deiner Kalibrierung',
  'estimated from the laser level': 'geschätzt aus der Laserstufe',
  '{0} of {1}': '{0} von {1}',
  'off': 'aus',
  'on': 'an',
  'missing': 'fehlt',
  'not active': 'inaktiv',
  'active': 'aktiv',
  'standby': 'bereit',

  /* Settings */
  'Every change takes effect at once.': 'Jede Änderung wirkt sofort.',
  'Deepest black': 'Tiefstes Schwarz',
  'Gentle': 'Sanft',
  'Medium': 'Mittel',
  'Deep': 'Tief',
  'Max': 'Max',
  'Level {0}': 'Stufe {0}',
  '{0} light': '{0} Licht',
  'The laser dims only a little. Black gets slightly darker.': 'Der Laser dimmt nur wenig. Schwarz wird etwas dunkler.',
  'The laser may dim clearly in dark scenes.': 'Der Laser darf in dunklen Szenen deutlich herunter.',
  'The laser may dim far down in dark scenes for a deep black.': 'Der Laser darf in dunklen Szenen weit herunter für ein tiefes Schwarz.',
  'The laser may dim to its lowest hardware level in dark scenes. This gives the deepest black.': 'Der Laser darf in dunklen Szenen bis auf seine tiefste Hardware-Stufe herunter. Das gibt das tiefste Schwarz.',
  'Set to level {0} on the expert page.': 'Auf der Expertenseite auf Stufe {0} gestellt.',
  'The percentages are estimates until you have calibrated.': 'Die Prozente sind geschätzt, bis du kalibriert hast.',
  'Your calibration only goes down to level {0}, so the laser goes no lower.': 'Deine Kalibrierung reicht nur bis Stufe {0}, tiefer geht der Laser nicht.',
  'The signal is HDR right now, so the laser stays at full power.': 'Gerade liegt HDR an, darum bleibt der Laser auf voller Leistung.',
  'Laser off on a black picture': 'Laser aus bei schwarzem Bild',
  'When the whole picture is black, the laser switches off. As soon as there is something to see, it is back.':
    'Ist das ganze Bild schwarz, geht der Laser aus. Sobald etwas zu sehen ist, ist er wieder da.',
  'The laser stays on even when the whole picture is black. A dark grey remains.': 'Auch bei ganz schwarzem Bild bleibt der Laser an. Es bleibt ein dunkles Grau.',
  'Leave out subtitles': 'Untertitel nicht mitzählen',
  'The bottom {0} of the picture does not count. White subtitles then do not raise the laser.': 'Die unteren {0} des Bildes zählen nicht mit. So heben weiße Untertitel den Laser nicht an.',
  'The whole picture counts. Every white subtitle raises the laser, and black turns greyer.': 'Das ganze Bild zählt. Jeder weiße Untertitel macht den Laser heller, Schwarz wird dabei grauer.',
  'Status line in the picture': 'Statuszeile im Bild',
  'Readings are shown at the top of the screen. Better off when you compare or measure.': 'Oben auf der Leinwand stehen Messwerte. Zum Vergleichen und Messen besser aus.',
  'The app shows nothing on the screen.': 'Auf der Leinwand steht nichts von der App.',
  'Recommended: {0}': 'Empfohlen: {0}',
  'Not saved. {0}': 'Nicht gespeichert. {0}',
  'Back to recommended': 'Zurück auf Empfohlen',
  'Use recommended values': 'Empfohlene Werte einstellen',
  'Resets the controls above. Your calibration and the PIN stay.': 'Stellt die Regler oben zurück. Deine Kalibrierung und die PIN bleiben.',
  'All controls are at their recommended values.': 'Alle Regler stehen auf den empfohlenen Werten.',
  'Without a PIN, anyone in your Wi-Fi can open this page and switch things.': 'Ohne PIN kann jeder in deinem WLAN diese Seite öffnen und umschalten.',
  'This page asks for your PIN.': 'Diese Seite fragt nach deiner PIN.',
  'New PIN, 4 to 8 digits': 'Neue PIN, 4 bis 8 Ziffern',
  '4 to 8 digits': '4 bis 8 Ziffern',
  'Turn PIN on': 'PIN einschalten',
  'Turn PIN off': 'PIN ausschalten',
  'Change PIN': 'PIN ändern',
  'The PIN needs 4 to 8 digits.': 'Die PIN braucht 4 bis 8 Ziffern.',
  'Film lookahead': 'Film-Vorausschau',
  'Film lookahead active': 'Film-Vorausschau aktiv',
  'Paused': 'Pausiert',
  'NAS address': 'NAS-Adresse',
  'http://nas:8788': 'http://nas:8788',
  'Save NAS': 'NAS speichern',
  'NAS connected': 'NAS verbunden',
  'NAS connected · {0} films': 'NAS verbunden · {0} Filme',
  'Checking NAS connection…': 'Prüfe NAS-Verbindung …',
  'NAS not reachable: {0}': 'NAS nicht erreichbar: {0}',
  'With a pre-scanned film map from your NAS, the laser glides ahead of bright cuts with deeper black and steadier grey.':
    'Mit einer vorab erstellten Filmkarte vom NAS gleitet der Laser vor hellen Schnitten voraus, mit tieferem Schwarz und ruhigerem Grau.',
  'Load film map': 'Filmkarte laden',
  'Manage posters': 'Poster-Auswahl öffnen',
  'Change poster': 'Poster ändern',
  'Lookahead: {0}': 'Vorausschau: {0}',
  'Saved film maps: {0}.': 'Gespeicherte Filmkarten: {0}.',
  'Active right now: {0}.': 'Gerade aktiv: {0}.',
  'recorded': 'aufgezeichnet',
  'Remove': 'Löschen',

  /* Stop and remove */
  'When the app was gone': 'Wenn die App weg war',
  'Log for troubleshooting, in English': 'Protokoll für die Fehlersuche, auf Englisch',
  'The app has been running since {0}.': 'Die App läuft seit {0}.',
  'Last time it was closed: {0}': 'Zuletzt beendet: {0}',
  'No unexpected end is known.': 'Es ist kein unerwartetes Ende bekannt.',
  'It stays on, also when you leave it.': 'Sie bleibt an, auch wenn du sie verlässt.',
  'It does not stay on yet: its start screen on the projector says how to keep it on.': 'Sie bleibt noch nicht an: Ihr Startbildschirm auf dem Projektor sagt, wie es geht.',
  'Stop or remove the app': 'App beenden oder entfernen',
  'Both put the projector back first: laser, picture curve, DBLE and tone mapping are then as they were before the app. You see for each part whether it worked. Only the iris and Dolby Vision stay as you set them on the expert page.':
    'Beides stellt zuerst den Projektor zurück: Laser, Bildkurve, DBLE und Tone Mapping stehen danach wie vor der App. Du siehst für jeden Punkt, ob es geklappt hat. Nur Iris und Dolby Vision bleiben so, wie du sie auf der Expertenseite gestellt hast.',
  'Stop the app': 'App beenden',
  'Remove the app': 'App entfernen',
  'Important: remove the app here, not directly in the Android settings. There it gets no chance to put DBLE and tone mapping back.':
    'Wichtig: Entferne die App hier und nicht direkt in den Android-Einstellungen. Dort bekommt sie keine Gelegenheit, DBLE und Tone Mapping zurückzustellen.',
  'Laser output': 'Laserausgang',
  'Switch the projector off and on again.': 'Schalte den Projektor aus und wieder ein.',
  'Laser power': 'Laserstärke',
  'Move the brightness slider on the projector once.': 'Bewege einmal den Helligkeitsregler am Projektor.',
  'Picture curve': 'Bildkurve',
  'Restart the projector. The curve is only in memory and is gone after that.': 'Starte den Projektor neu. Die Kurve steht nur im Arbeitsspeicher und ist danach weg.',
  'XGIMI’s DBLE': 'DBLE von XGIMI',
  'Set DBLE to “{0}” yourself in the projector’s picture menu.': 'Stelle DBLE im Bildmenü des Projektors selbst auf „{0}“.',
  'XGIMI’s tone mapping': 'Tone Mapping von XGIMI',
  'Set Dynamic Tone Mapping to “{0}” yourself in the projector’s picture menu.': 'Stelle Dynamic Tone Mapping im Bildmenü des Projektors selbst auf „{0}“.',
  'App': 'App',
  'In another picture mode (internal {0}) it was set to “{1}”. Select that mode on the projector and tap “Try again” here.':
    'In einem anderen Bildmodus (intern {0}) war „{1}“ eingestellt. Wähle ihn am Projektor und tippe hier auf „Noch einmal versuchen“.',
  'For HDR it was set to “{0}”. Play an HDR film for a moment and tap “Try again” here while it runs.':
    'Für HDR war „{0}“ eingestellt. Spiel kurz einen HDR-Film ab und tippe dabei hier auf „Noch einmal versuchen“.',
  'For SDR it was set to “{0}”. Show an SDR picture for a moment and tap “Try again” here while it runs.':
    'Für SDR war „{0}“ eingestellt. Gib kurz ein SDR-Bild aus und tippe dabei hier auf „Noch einmal versuchen“.',
  'The projector does not say which picture mode is active right now. Try again in a moment.': 'Der Projektor sagt gerade nicht, welcher Bildmodus läuft. Versuch es gleich noch einmal.',
  'It was not changed.': 'War nicht verändert.',
  'Back to “{0}”.': 'Steht wieder auf „{0}“.',
  'Save a copy of the calibration': 'Kalibrierung sichern',
  'laser-calibration.txt': 'laser-kalibrierung.txt',
  'Remove the app from the projector?': 'App vom Projektor entfernen?',
  'The app stops and puts back what it changed. Then the projector asks you on the screen whether to delete it.':
    'Die App beendet sich und stellt zurück, was sie geändert hat. Danach fragt dich der Projektor auf der Leinwand, ob er sie löschen soll.',
  'Your settings are deleted too.': 'Gelöscht werden auch deine Einstellungen.',
  'Your settings and the calibration are deleted too.': 'Gelöscht werden auch deine Einstellungen und die Kalibrierung.',
  'Keep it': 'Behalten',
  'Putting the projector back': 'Projektor wird zurückgestellt',
  'That did not work': 'Das hat nicht geklappt',
  'The projector may not be back to its own settings yet.': 'Der Projektor ist vielleicht noch nicht zurückgestellt.',
  'Try again': 'Noch einmal versuchen',
  'Close': 'Schließen',
  'Not everything is back yet': 'Noch nicht alles zurückgestellt',
  'The app is still there so that nothing stays changed.': 'Die App ist noch da, damit nichts verändert zurückbleibt.',
  'Everything is back': 'Alles zurückgestellt',
  'The app is idle, also after a restart. The switch brings it back.': 'Die App ruht, auch nach einem Neustart. Über den Schalter holst du sie zurück.',
  'Done': 'Fertig',
  'Now confirm on the projector': 'Jetzt am Projektor bestätigen',
  'Everything is back. The screen will now ask whether you want to uninstall the app.':
    'Alles ist zurückgestellt. Auf der Leinwand erscheint gleich die Frage, ob du die App deinstallieren willst.',
  'Everything is back. This projector does not open the uninstall question by itself.': 'Alles ist zurückgestellt. Dieser Projektor öffnet die Frage zum Deinstallieren nicht von selbst.',
  'No question on the screen?': 'Keine Frage zu sehen?',
  'Then on the projector: Settings, Apps, “XGIMI Dynamic Engine”, Uninstall.': 'Dann am Projektor: Einstellungen, Apps, „XGIMI Dynamic Engine“, Deinstallieren.',
  'Show the question again': 'Frage noch einmal zeigen',
  'Keep it after all': 'Doch behalten',
  'The app no longer answers': 'Die App antwortet nicht mehr',
  'If you confirmed on the projector, it is removed. Laser, picture curve, DBLE and tone mapping are as they were before the app.':
    'Hast du am Projektor bestätigt, ist sie entfernt. Laser, Bildkurve, DBLE und Tone Mapping stehen wieder wie vor der App.',
  'The app is running again': 'Die App läuft wieder',
  'It was just switched on again, maybe on another device. Do not confirm on the projector yet. Put it back once more first.':
    'Sie wurde gerade wieder eingeschaltet, vielleicht an einem anderen Gerät. Bestätige am Projektor noch nicht. Stelle ihn erst noch einmal zurück.',
  'Put it back': 'Zurückstellen',
  'One more thing:': 'Noch eins:',
  'Turn network ADB off again on the projector if it is still on from installing.': 'Schalte Netzwerk-ADB am Projektor wieder aus, falls es vom Installieren noch an ist.',

  /* Update */
  'Version': 'Version',
  'Choose the file of a newer version on this device. Your settings and the calibration stay.':
    'Wähle auf diesem Gerät die Datei einer neueren Version. Deine Einstellungen und die Kalibrierung bleiben.',
  'Install an update': 'Update installieren',
  'Sending the file to the projector': 'Datei wird zum Projektor geschickt',
  'Install version {0}?': 'Version {0} installieren?',
  'Version {0} is running now. Your settings and the calibration stay.': 'Jetzt läuft Version {0}. Deine Einstellungen und die Kalibrierung bleiben.',
  'The app ends for a few seconds and then carries on by itself.': 'Die App ist ein paar Sekunden weg und macht dann von selbst weiter.',
  'Install': 'Installieren',
  'Not now': 'Jetzt nicht',
  'Installing version {0}': 'Version {0} wird installiert',
  'This takes a few seconds. Leave the projector on.': 'Das dauert ein paar Sekunden. Lass den Projektor an.',
  'Version {0} is running': 'Version {0} läuft',
  'Your settings and the calibration are still there.': 'Deine Einstellungen und die Kalibrierung sind noch da.',
  'The screen asks whether to install the update. Choose “Update” there with the remote.':
    'Auf der Leinwand steht die Frage, ob das Update installiert werden soll. Wähle dort mit der Fernbedienung „Aktualisieren“.',
  'If it first asks about unknown apps, allow them for “XGIMI Dynamic Engine”. That is only needed once.':
    'Fragt er vorher nach unbekannten Apps, erlaube sie für „XGIMI Dynamic Engine“. Das ist nur einmal nötig.',
  'The file is on the projector now, no stick needed. This projector only installs it from its own file manager:':
    'Die Datei liegt jetzt auf dem Projektor, einen Stick brauchst du nicht. Dieser Projektor installiert sie nur über seinen eigenen Dateimanager:',
  'Open the file manager on the projector.': 'Öffne am Projektor den Dateimanager.',
  'Go to the internal storage, then to the folder “Download”.': 'Geh in den internen Speicher und dort in den Ordner „Download“.',
  'Open “XgimiDynamicEngine.apk1” and confirm.': 'Öffne „XgimiDynamicEngine.apk1“ und bestätige.',
  'The update did not work': 'Das Update hat nicht geklappt',
  'Version {0} keeps running.': 'Version {0} läuft weiter.',
  'No news from the projector': 'Keine Nachricht vom Projektor',
  'Look at the screen: maybe it asks something. If the app no longer runs, open it once on the projector.':
    'Sieh auf die Leinwand: Vielleicht steht dort eine Frage. Läuft die App nicht mehr, öffne sie einmal am Projektor.',

  /* Calibrate */
  'What the levels mean': 'Was die Stufen bedeuten',
  'The level says how strongly the laser shines. At the brightness set on the projector, level':
    'Die Stufe sagt, wie stark der Laser leuchtet. Mit der Helligkeit, die am Projektor eingestellt ist, bedeutet Stufe',
  'means full power. In dark scenes the app goes down to lower levels so that black gets darker.':
    'volle Kraft. In dunklen Szenen fährt die App auf kleinere Stufen herunter, damit Schwarz dunkler wird.',
  'This also shifts the colour of white. That is why you measure white once at each of these levels. The app then adjusts red, green and blue so that the picture stays as it is at full laser. Between the levels it works out the values itself.':
    'Dabei verschiebt sich auch die Farbe von Weiß. Deshalb misst du Weiß auf jeder dieser Stufen einmal. Die App stellt Rot, Grün und Blau danach so nach, dass das Bild bleibt wie bei vollem Laser. Zwischen den Stufen rechnet sie selbst.',
  'Laser dimmed, nothing else': 'Nur der Laser gedimmt',
  'With your calibration': 'Mit deiner Kalibrierung',
  'dimmed the most': 'am tiefsten gedimmt',
  'The same grey test pattern at each level. From your measurement, with the tint drawn twice as strong.':
    'Dasselbe graue Testbild auf jeder Stufe. Aus deiner Messung, der Farbstich ist doppelt so stark gezeichnet.',
  'The same grey test pattern at each level. This is an example, not a measurement.': 'Dasselbe graue Testbild auf jeder Stufe. Das ist ein Beispiel, keine Messung.',
  'Get ready': 'Vorbereiten',
  'Point the probe at the screen and show a grey test pattern, about 30%. Change nothing on the source or the LUT until you are done.':
    'Sonde auf die Leinwand richten und ein graues Testbild zeigen, etwa 30\u00a0%. Bis du fertig bist, änderst du am Zuspieler und an der LUT nichts.',
  'The app is running': 'Die App läuft',
  'Switch on': 'Einschalten',
  'The signal is SDR': 'SDR-Signal liegt an',
  'The signal is HDR. Set the source to SDR': 'Es liegt HDR an. Gib vom Zuspieler SDR aus',
  'XGIMI’s DBLE is off': 'XGIMIs DBLE ist aus',
  'XGIMI’s DBLE is on. Switch it off in the projector’s picture menu': 'XGIMIs DBLE ist an. Schalte es im Bildmenü des Projektors aus',
  'No status line in the picture': 'Keine Statuszeile im Bild',
  'The app is idle': 'Die App ruht',
  'Measure white at each level': 'Weiß auf jeder Stufe messen',
  'Calibrate or check': 'Kalibrieren oder prüfen',
  'Check': 'Prüfen',
  'Tap “Hold level”. The laser then stays put, whatever happens in the picture.': 'Tippe auf „Stufe halten“. Der Laser bleibt dann stehen, egal was im Bild passiert.',
  'Wait until the button says “ready”, then measure.': 'Warte, bis im Knopf „liegt an“ steht, und miss.',
  'Enter x, y and Y, or paste all three at once. Then go on to the next level.': 'Trage x, y und Y ein oder füge alle drei auf einmal ein. Dann kommt die nächste Stufe.',
  'Laser level {0}': 'Laserstufe {0}',
  'Hold level {0}': 'Stufe {0} halten',
  'setting': 'stellt ein',
  'ready': 'liegt an',
  'Your calibration is active. It applies as long as the brightness on the projector is set for level {0}.':
    'Deine Kalibrierung ist aktiv. Sie gilt, solange am Projektor die Helligkeit für Stufe {0} eingestellt ist.',
  'Your calibration does not apply right now: {0}.': 'Deine Kalibrierung greift gerade nicht: {0}.',
  'A calibration is saved. It applies as soon as the app is running.': 'Eine Kalibrierung ist gespeichert. Sie greift, sobald die App läuft.',
  'Here you teach the app how much light your laser gives at each level and how white changes colour. Until then it estimates the light from the currents of your laser, which is less precise.':
    'Hier bringst du der App bei, wie hell dein Laser auf jeder Stufe ist und wie sich Weiß dabei verfärbt. Bis dahin schätzt sie das Licht aus den Strömen deines Lasers, das ist ungenauer.',
  'The app is correcting now. Hold each level and measure again: x, y and Y should stay as they are at level {0}. Show no more than {1} grey for this, otherwise the lowest level runs out of headroom. If Y is too high at the low levels, raise the gamma below. If it is too low, reduce it.':
    'Die App korrigiert jetzt. Halte jede Stufe und miss noch einmal: x, y und Y sollen bleiben wie bei Stufe {0}. Zeig dafür höchstens {1} Grau, sonst fehlt auf der kleinsten Stufe Reserve. Ist Y auf den kleinen Stufen zu hoch, erhöhe unten das Gamma. Ist es zu niedrig, verringere es.',
  'You measured nothing below level {0}, so there is nothing to check there.': 'Unter Stufe {0} hast du nichts gemessen, dort gibt es nichts zu prüfen.',
  'The app does not correct while you measure. Once everything is saved, you can switch to “Check” above.':
    'Beim Messen korrigiert die App nicht. Ist alles gespeichert, kannst du oben auf „Prüfen“ wechseln.',
  'The app does not correct while you measure. “Check” is available once a calibration is active.': 'Beim Messen korrigiert die App nicht. „Prüfen“ geht, sobald eine Kalibrierung aktiv ist.',
  'Gamma and primaries': 'Gamma und Grundfarben',
  'already filled in': 'vorausgefüllt',
  'The app works out the correction from these. They are the projector’s own values without a LUT, measured on a Titan Noir Max on 14 December 2026. Usually you change nothing here. For another unit, measure them again.':
    'Daraus berechnet die App die Korrektur. Es sind die Werte des Projektors selbst, ohne LUT, gemessen an einem Titan Noir Max am 14. Dezember 2026. Meist änderst du hier nichts. Für ein anderes Gerät miss sie neu.',
  'Red': 'Rot',
  'Green': 'Grün',
  'Blue': 'Blau',
  'Save calibration': 'Kalibrierung speichern',
  'Delete calibration': 'Kalibrierung löschen',
  'Delete the calibration?': 'Kalibrierung löschen?',
  'The readings are then gone. The app then estimates the light from the currents of your laser: grey can shift slightly, and white can change colour.':
    'Die Messwerte sind dann weg. Die App schätzt das Licht danach aus den Strömen deines Lasers: Grau kann sich etwas verschieben und Weiß sich verfärben.',
  'A value is missing here.': 'Hier fehlt noch ein Wert.',
  'Measure at least two levels, including the top one.': 'Miss mindestens zwei Stufen, die oberste gehört dazu.',
  'Your measurement': 'Deine Messung',
  '“Light” is the luminance compared with full laser. Red, green and blue show how far off white would be without correction. That is exactly what the app corrects.':
    '„Licht“ ist die Luminanz gegenüber vollem Laser. Rot, Grün und Blau zeigen, wie weit Weiß ohne Korrektur daneben läge. Genau das gleicht die App aus.',
  'Level': 'Stufe',
  'Light': 'Licht',
};

/* Messages of the app on the projector. They arrive in English; $1 and $2 are values taken from them. */
const DE_COLOURS = { red: 'Rot', green: 'Grün', blue: 'Blau' };
const DE_MESSAGES = [
  ['the app is not running', 'die App läuft nicht'],
  ['no calibration is saved', 'keine Kalibrierung gespeichert'],
  ['the saved text is not valid', 'gespeicherter Text ist ungültig'],
  ['the signal is not SDR', 'Signal ist nicht SDR'],
  ['it was measured for level (.+), but full laser is now level (.+)', 'Referenz $1 passt nicht zur Laser-Obergrenze $2'],
  ['SDR LUT compensation is switched off', 'SDR-LUT-Kompensation ist ausgeschaltet'],
  ['The app is idle\\. Switch it on first\\.', 'Der Motor ist aus. Erst die Engine einschalten.'],
  ['The projector did not answer in time\\.', 'Der Projektor hat nicht rechtzeitig geantwortet.'],
  ['Unauthorized', 'Nicht angemeldet'],
  ['This is not an app file, or it is damaged\\.', 'Das ist keine App-Datei, oder sie ist beschädigt.'],
  ['This file belongs to another app\\.', 'Diese Datei gehört zu einer anderen App.'],
  ['This version is already installed\\.', 'Diese Version ist schon installiert.'],
  ['Version (.+) is older than the installed one\\.', 'Version $1 ist älter als die installierte.'],
  ['The file did not arrive completely\\.', 'Die Datei kam nicht vollständig an.'],
  ['The installation was cancelled on the projector\\.', 'Die Installation wurde am Projektor abgebrochen.'],
  ['The projector blocked the installation\\.', 'Der Projektor hat die Installation blockiert.'],
  ['The file is signed with another key than the installed app\\.', 'Die Datei ist mit einem anderen Schlüssel signiert als die installierte App.'],
  ['The projector has too little free space\\.', 'Auf dem Projektor ist zu wenig Platz frei.'],
  ['The projector refused the file\\.', 'Der Projektor hat die Datei nicht angenommen.'],
  ['The projector has a question but cannot show it\\. Open the app there and try again\\.', 'Der Projektor hat eine Rückfrage, kann sie aber nicht zeigen. Öffne dort die App und versuch es noch einmal.'],
  ['This projector does not let the app install updates\\.', 'Dieser Projektor lässt die App keine Updates installieren.'],
  ['This is not a valid film map file\\.', 'Das ist keine gültige Filmkarte.'],
  ['The film map file is damaged or incomplete\\.', 'Die Filmkarte ist beschädigt oder unvollständig.'],
  ['Could not save the film map\\.', 'Die Filmkarte konnte nicht gespeichert werden.'],
  ['Invalid NAS address\\. Use http://<ip>:8788\\.', 'Ungültige NAS-Adresse. Nutze http://<ip>:8788.'],
  ['the gamma value is missing', 'erwartet: gamma <Wert>'],
  ['gamma must be between 1\\.6 and 3\\.0', 'gamma muss zwischen 1,6 und 3,0 liegen'],
  ['expected: (\\w+) <x> <y>', 'erwartet: $1 <x> <y>'],
  ['expected: <laser level> <x> <y> <Y>', 'erwartet: <Laserstufe> <x> <y> <Y>'],
  ['the laser level must be a whole number from 3 to 1000', 'die Laserstufe muss eine ganze Zahl von 3 bis 1000 sein'],
  ['the laser level (\\d+) appears twice', 'die Laserstufe $1 steht doppelt da'],
  ['(\\w+) appears twice', '$1 steht doppelt da'],
  ['Y must be greater than 0', 'Y muss größer als 0 sein'],
  ['The line (.+) is missing', 'Die Zeile $1 fehlt'],
  ['At least two laser levels are needed', 'Mindestens zwei Laserstufen sind nötig'],
  ['red, green and blue lie on one line', 'Rot, Grün und Blau liegen auf einer Linie'],
  ['Two of the colours red, green and blue are swapped', 'Zwei der Farben Rot, Grün und Blau sind vertauscht'],
  ['the (.+) part is not greater than 0', '$1-Anteil ist nicht größer als 0'],
  ['(\\w+) light does not rise with the laser level', '$1-Licht steigt nicht mit der Laserstufe'],
  ['far too little light for this laser level', 'viel zu wenig Licht für diese Laserstufe'],
  ['not a number: (.*)', 'keine Zahl: $1'],
  ['x and y are not a valid chromaticity', 'x und y sind keine gültige Farbart'],
  ['It crashed\\.', 'Sie ist abgestürzt.'],
  ['It stopped responding, so the projector closed it\\.', 'Sie hat nicht mehr reagiert, deshalb hat der Projektor sie beendet.'],
  ['The projector needed the memory and closed it\\.', 'Der Projektor brauchte den Speicher und hat sie beendet.'],
  ['The projector took it for unused and closed it\\.', 'Der Projektor hielt sie für unbenutzt und hat sie beendet.'],
  ['It used too much computing power, so the projector closed it\\.', 'Sie hat zu viel Rechenleistung gebraucht, deshalb hat der Projektor sie beendet.'],
  ['It was stopped from outside, in the settings or by the projector’s own clean-up\\.', 'Sie wurde von außen beendet, in den Einstellungen oder durch das Aufräumen des Projektors.'],
  ['A part of the projector’s system failed and took it along\\.', 'Ein Teil des Projektorsystems ist ausgefallen und hat sie mitgerissen.'],
  ['It was gone all at once, and the projector did not record why\\.', 'Sie war auf einmal weg, und der Projektor hat keinen Grund festgehalten.'],
  ['The projector closed it and gave no clear reason\\.', 'Der Projektor hat sie beendet und keinen klaren Grund genannt.'],
].map(([en, de]) => [new RegExp('^' + en + '$'), de]);

/** The text in the language of the page, with the values in place of {0} and {1}. */
function tr(en, ...values) {
  let text = en;
  if (GERMAN) {
    text = DE[en];
    if (text === undefined) { console.error('No German version: ' + en); text = en; }
  }
  return text.replace(/\{(\d)\}/g, (_, i) => values[i]);
}

/** A message of the app in the language of the page. */
function trMessage(en) {
  if (!GERMAN) return en;
  const [, start = '', message] = /^(Line \d+: |Calibration not active: )?([^]*)$/.exec(en);
  const [pattern, de] = DE_MESSAGES.find(([p]) => p.test(message)) || [];
  return start.replace('Line', 'Zeile').replace('Calibration not active', 'Kalibrierung inaktiv')
    + (pattern ? message.replace(pattern, (_, ...v) => de.replace(/\$(\d)/g, (_, i) => DE_COLOURS[v[i - 1]] || v[i - 1])) : message);
}

if (GERMAN) {
  // Hidden until the fixed texts are translated. Otherwise English would flash up for a moment.
  const root = document.documentElement;
  root.lang = 'de';
  root.style.visibility = 'hidden';
  addEventListener('DOMContentLoaded', () => {
    const translate = raw => raw.replace(raw.trim(), en => DE[en] ?? en);
    const texts = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    while (texts.nextNode()) texts.currentNode.data = translate(texts.currentNode.data);
    for (const name of ['aria-label', 'placeholder']) {
      document.querySelectorAll(`[${name}]`).forEach(e => e.setAttribute(name, translate(e.getAttribute(name))));
    }
    root.style.visibility = '';
  });
}
