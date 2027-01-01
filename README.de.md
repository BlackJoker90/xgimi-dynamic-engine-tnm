<p align="center">
  <img src="docs/images/de/banner.png" width="100%" alt="Dynamic Engine: Laser-Dimmung für ein kalibriertes Bild, für den XGIMI Titan Noir Max">
</p>

<p align="center">
  <img src="docs/images/flag-en.svg" width="20" alt=""> <a href="README.md">English</a>
  &nbsp;&nbsp;·&nbsp;&nbsp;
  <img src="docs/images/flag-de.svg" width="20" alt=""> <b>Deutsch</b>
</p>

<p align="center">
  <a href="#was-besser-ist">Was besser ist</a> &nbsp;·&nbsp;
  <a href="#aus-und-an">Aus und An</a> &nbsp;·&nbsp;
  <a href="#laser-kalibrieren">Kalibrieren</a> &nbsp;·&nbsp;
  <a href="#einstellungen">Einstellungen</a> &nbsp;·&nbsp;
  <a href="#installieren">Installieren</a> &nbsp;·&nbsp;
  <a href="#entfernen">Entfernen</a> &nbsp;·&nbsp;
  <a href="#für-entwickler">Für Entwickler</a>
</p>

Dynamic Engine ist eine App für den XGIMI Titan Noir Max. Sie dimmt den Laser in dunklen Szenen, damit Schwarz dunkler
wird, und stellt Rot, Grün und Blau auf jeder Laserstufe nach, damit das Bild so bleibt, wie es kalibriert wurde. Du
bedienst sie über eine Webseite auf dem Handy, Tablet oder Computer.

<table><tr><td><b>Hinweis</b><br>Das ist eine Testversion. Sie läuft auf einem echten Titan Noir Max mit Firmware 1.3.44, und
alle Messwerte stammen von diesem einen. Die HDMI-Verbindung setzte dort aus, bis HDMI am Projektor auf Kompatibilität
gestellt wurde. Ob die App daran beteiligt ist, ist offen. Die Werte in den Bildern sind Beispielwerte.</td></tr></table>

## Was besser ist

Jede Zeile sagt, woher man es weiß. Alle Zahlen, auch die gegen diese App, und wie du sie an deiner Leinwand misst, stehen
unter [Messungen](docs/measurements.de.md).

| | Diese App | Verglichen mit | Woher man es weiß |
|---|---|---|---|
| **Tiefstes Schwarz** | 0,011 cd/m² auf Stufe 25 (2,4-mal dunkler), bis 34,8 % Licht auf Stufe 3 | 0,027 bei Dynamik aus | **gemessen**, Laser auf Stufe 25 gehalten (Tabelle 3) und 30 % Grau auf Stufe 3 (Tabelle 1) |
| **Schwarzes Fenster im dunklen Bild** | 0,014 cd/m², 2,1-mal dunkler | 0,029 bei Dynamik aus, 0,012 mit DBLE von XGIMI | **gemessen**, 10 % Grau ringsum. In heller Umgebung gewinnt keins von beiden |
| **Farbe im Vergleich zu DBLE von XGIMI** | ΔE2000 0,5 in derselben Messreihe | 9,2 mit DBLE High: Grün fehlt | **gemessen**, 30 % Grau |
| **Grau bleibt kalibriert** | ΔE2000 im Mittel 0,6 auf der kleinsten Laserstufe | 0,6 bei Dynamik aus, so viel schwankt der Projektor selbst | **gemessen**, 30 % Grau, bis zu 6 Minuten auf dieser Stufe |
| **Schwarz in dunklen Szenen, im Mittel** | 56 % reaktiv (55 % mit Vorausschau + Max) | 81 % beim Original | berechnet aus acht Filmen |
| **Grau springt um mehr als 3 %** | 0,2-mal/Min. reaktiv, 0,02-mal/Min. mit Vorausschau | 8,2-mal beim Original | berechnet, schlechtester Fall |
| **Grau flattert um mehr als 1 %** | 1,3 % reaktiv, 0,02 % mit Vorausschau (kalibriert) | 11 % beim Original | berechnet, schlechtester Fall |
| **Farbe von Weiß auf jeder Stufe** | nach deinen Messwerten korrigiert, ΔE2000 höchstens 0,5, nachdem die kleinste angepasst war | etwa 5,7 auf der kleinsten Stufe ohne Kalibrierung | **gemessen**; die 5,7 sind aus den Messwerten berechnet |
| **Pumpen und Schwarz, mit dem Auge** | kein Pumpen mehr sichtbar, deutlich tieferes Schwarz | frühere Versionen dieser App | vom Besitzer gesehen am 30. Dezember 2026 |

„Das Original“ ist v1.11.0 von [XgimiDynamicEngine](https://github.com/lawguyman/XgimiDynamicEngine), auf dem diese App
aufbaut. Es kann genauso tief in Schwarz, war in den Filmen aber nur 0,5 % der Zeit auf seiner kleinsten Stufe, diese App
12 %. Die Farbe korrigiert es mit einer festen Tabelle für alle Projektoren. Gemessen ist es hier nicht, und neuere
Versionen sind nicht verglichen, weil ihr Quelltext nicht veröffentlicht ist.

Was es kostet:

- Ohne Filmkarte (reaktiver Betrieb) braucht das Bild nach einem Schnitt von sehr dunkel auf sehr hell etwa drei Sekunden
  für sein volles Licht (hellste Stellen 9 % der Zeit mehr als 10 % zu dunkel, beim Original 6 %, berechnet). Mit einer
  NAS-Filmkarte sinkt dieser Wert auf 4,4 %, während das feine Flattern über 0,5 % um mehr als das Vierfache fällt.
- HDR wird nicht gedimmt. Das Original kann das.

## Aus und An

Ein Schalter für einen sauberen A/B-Vergleich.

<p align="center">
  <img src="docs/images/de/compare.png" width="680" alt="Die Seite mit ausgeschalteter und mit eingeschalteter Dynamik">
</p>

- **Aus** ist dein kalibriertes Bild: voller Laser, keine Korrektur, die Dimmung von XGIMI (DBLE) aus. Nichts bewegt
  sich, egal was im Bild passiert. Die App liest das Bild dann auch nicht mit.
- **An** lässt den Laser dem Bild folgen.
- **Vom Projektor bestätigt** steht erst da, wenn Laser und Bildkurve geschrieben sind und DBLE als ausgeschaltet
  zurückgelesen wurde.

Zweimal schnell die Stummtaste auf der Fernbedienung bewirkt dasselbe wie der Schalter, sobald die App
[an bleiben darf](#installieren).

## Laser kalibrieren

Ein gedimmter Laser verschiebt auch die Farbe von Weiß. Die Seite führt dich durch die Messung mit deiner eigenen
Sonde. Das machst du einmal.

Keine Sonde? Die App dimmt trotzdem. Das Licht jeder Stufe berechnet sie aus den Strömen, die dein Laser meldet. Das kommt
nah heran, ist aber nicht gemessen, und die Farbe von Weiß wird nicht korrigiert. Auf dem Projektor, den wir gemessen haben,
ist Grau auf der kleinsten Stufe damit etwa 7 % zu hell (berechnet) und etwas rötlich. Die Seite weist darauf hin, bis du kalibrierst.

<p align="center">
  <img src="docs/images/de/calibrate.png" width="100%" alt="Die Kalibrierung erklärt die Laserstufen und prüft, ob alles bereit ist">
</p>

1. Halte eine Laserstufe über die Seite. Der Laser bleibt dort, bis du ihn freigibst.
2. Miss ein graues Testbild und trage x, y und Y ein, oder füge alle drei auf einmal ein.
3. Wiederhole das für sechs Stufen (inkl. Stufe 3 für das tiefste Schwarz) und speichere. Die Werte dazwischen rechnet die App selbst.
4. Wechsle auf **Prüfen** und miss noch einmal mit eingeschalteter Korrektur.

Unter [Messungen](docs/measurements.de.md#so-misst-du) steht jeder Schritt genau.

## Einstellungen

Jede Einstellung sagt, was sie bewirkt, und zeigt es in einem kleinen Bild. Ein Knopf stellt die empfohlenen Werte
wieder her.

<p align="center">
  <img src="docs/images/de/settings.png" width="100%" alt="Die Einstellungen, jede mit einem kleinen Bild, einer Erklärung und ihrer Auswahl">
</p>

Die Seite lässt sich mit einer PIN schützen. Es gibt sie auf Deutsch und Englisch, der Umschalter mit den Flaggen sitzt
oben rechts.

### Film-Vorausschau (NAS + madVR Envy)

Liegen deine Filme auf einem NAS (auch HDR10-Filme, die ein madVR Envy nach SDR konvertiert), kannst du sie in kompakte
ca. 250 KB große `.deng`-Filmkarten inklusive Cover-Art scannen – entweder mit `tools/scan-nas.py` oder per
hardwarebeschleunigtem nativem C-Scanner `tools/deng-fast.c` (Apple VideoToolbox unter macOS, Intel QuickSync VAAPI unter
Linux/Synology).

Du kannst einzelne `.deng`-Dateien unter **Einstellungen → Film-Vorausschau** hochladen oder den 24/7-LAN-Matcher
(`tools/nas-matcher.py` bzw. fertiger QuickSync-Docker-Stack unter `tools/docker/`) starten und einmalig
`http://<nas-ip>:8788` unter **Einstellungen → Film-Vorausschau → NAS-Adresse** speichern (ein Live-Status-Badge zeigt
sofort Verbindung und Filmanzahl).

Während der Wiedergabe erkennt die App den Film über einen tonwert-invarianten 64-Bit-Struktur-Fingerabdruck innerhalb von
ca. 5 Sekunden, zeigt Cover-Art, Titel, Laufzeit (sowie **Pausiert** bei Pause) auf **Steuern** und plant den Laser 10
Sekunden voraus – bei unverändertem 12-Hz-Takt. Ohne Filmkarte läuft nahtlos die bewährte reaktive Regel weiter.

## Installieren

Der Titan Noir Max hat keinen App-Store. Die App kommt deshalb vom USB-Stick (FAT32 oder exFAT).
Das ist einmal nötig. Danach gehen [Updates](#update) über die Seite.

Ist die Original-App schon installiert, deinstalliere sie zuerst. Sie ist mit einem anderen Schlüssel signiert.

1. Lade die `.apk1`-Datei aus den [Releases](https://github.com/BlackJoker90/xgimi-dynamic-engine-tnm/releases) und kopiere sie auf den Stick.
2. Öffne sie im Dateimanager des Projektors und starte die App.
3. Schau auf die Zeile unter dem Titel. Nach ein paar Sekunden wird sie grün: Die App bleibt an, auch wenn du sie verlässt.
4. Öffne `http://<projektor-ip>:8787` auf dem Handy. Die Adresse steht am Ende der Liste auf dem Startbildschirm.

So hat es an einem Titan Noir Max mit Firmware 1.3.44 funktioniert: Mehr als eine Stunde nach dem Verlassen lief die App
noch. Dass sie nach einem Neustart zurückkommt, ist bisher nur auf virtuellen Geräten geprüft.

Damit sie an bleibt, schaltet die App ihre eigene Bedienungshilfe ein, bei jedem Start wieder. Android warnt, dass so ein
Dienst mitlesen könnte, was du tippst. Dieser hier hört die Tasten der Fernbedienung, reagiert auf diese und zeichnet
keine auf:

| Taste | Was passiert |
|---|---|
| Zweimal Stumm | Dynamik an oder aus |
| Zweimal Stern; Menü, Einstellungen oder Info zweimal oder gehalten | ein kleines Feld mit Einstellungen öffnet sich über dem Bild |
| Zurück gehalten | die Statuszeile im Bild an oder aus |

<details>
<summary>Wenn die Zeile gelb bleibt</summary>

<br>

Dann lässt dieser Projektor die App den Dienst nicht einschalten und schließt sie etwa eine Minute, nachdem du sie
verlässt.

Zeigt der Startbildschirm den Knopf **App anlassen**, drücke ihn, geh in der Liste ganz nach unten, wähle **XGIMI Dynamic
Engine** und schalte es ein.

Ohne den Knopf brauchst du einmal einen Mac. Dieser Weg ist bisher nur auf virtuellen Geräten geprüft.

1. Lade [SystemUI Tuner 362](https://github.com/zacharee/Tweaker/releases/tag/362) herunter, benenne die Datei in
   `SystemUITuner.apk1` um und kopiere sie auf den Stick. Installiere und öffne sie auf dem Projektor und drücke **OK**,
   wenn sie nach USB-Debugging fragt. Laut dem [Originalprojekt](https://github.com/lawguyman/XgimiDynamicEngine) ist
   Netzwerk-ADB damit an. Behalte sie für spätere Updates.
2. Installiere `adb` auf dem Mac mit `brew install android-platform-tools`.
3. Lade dieses Repository und die `.apk`-Datei aus den [Releases](https://github.com/BlackJoker90/xgimi-dynamic-engine-tnm/releases) herunter. Starte im Ordner
   des Repositorys `./install-mac.sh <projektor-ip> <Pfad zur .apk-Datei>`. Das installiert die App, vergibt die
   Berechtigungen und sagt am Ende, ob die App an bleibt.
4. Schließe Netzwerk-ADB wieder mit dem Befehl, den das Skript ausgibt. Der Projektor prüft nicht, wer sich verbindet. Gib
   Port 5555 deshalb nie im Router frei.

Android 14 sperrt den Dienst [Berichten zufolge](https://github.com/bernhardberger/tvheadend-player/issues/52) wieder,
wenn ein Update aus einer Datei kommt. Ist die Zeile nach einem Update vom Stick gelb, wiederhole diese Schritte.

</details>

<details>
<summary>Was über die Endung <code>.apk1</code> bekannt ist</summary>

<br>

Der Dateimanager soll Dateien mit der Endung `.apk1` auf Firmware 1.2.54 bis 1.3.44 öffnen
([Lumen OS](https://github.com/Project-Lumen-OS/lumen-installer)). [Eine andere Quelle](https://avpedia.miraheze.org/wiki/XGIMI_Titan_Noir_Series)
schreibt, dass die Installation vom Stick nicht mehr geht. Ein Weg, die App das erste Mal ohne Stick zu installieren, ist
für dieses Modell nirgends beschrieben.

</details>

## Update

Ab `2.0.0` aktualisierst du die App über die Seite. Ist deine älter, installiere die neue Version einmal vom Stick darüber.

1. Lade die Datei der neueren Version aus den [Releases](https://github.com/BlackJoker90/xgimi-dynamic-engine-tnm/releases)
   auf dein Handy oder deinen Computer. `.apk` und `.apk1` gehen beide.
2. Öffne auf der Seite die **Einstellungen** und wähle ganz oben **Update installieren**. Die Seite nennt die Version in
   der Datei und die, die gerade läuft.
3. Wähle **Installieren**. Was dann kommt, hängt vom Projektor ab, und die Seite sagt es dir:

| Der Projektor | Was du tust |
|---|---|
| lässt die App Updates installieren | nichts, die neue Version antwortet nach ein paar Sekunden |
| fragt nach einer Erlaubnis | erlaube sie mit der Fernbedienung für **XGIMI Dynamic Engine** und wähle **Aktualisieren** |
| hat keine Seite für diese Erlaubnis oder kann die Frage nicht zeigen | öffne die Datei mit dem Dateimanager des Projektors: Die Seite hat sie schon in den Ordner `Download` gelegt |

Deine Einstellungen und die Kalibrierung bleiben. Android nimmt eine Datei nur an, wenn sie diese App ist, neuer ist und
denselben Schlüssel trägt. Lehnt es die Datei ab, sagt die Seite warum, und die alte Version läuft weiter.

Auf dem Titan Noir Max mit Firmware v1.3.44 gilt die letzte Zeile, dort hat ein Update so funktioniert. Die anderen sind auf
virtuellen Fernsehern mit Android 14 geprüft. `./install-mac.sh` erteilt die Erlaubnis zusammen mit den anderen.

## Wenn die Seite weg ist

Öffne die App auf dem Projektor. Ihr Startbildschirm sagt, ob sie an bleibt, und auf Englisch, wie sie zuletzt beendet
wurde. Auf der Seite steht beides am Ende der **Einstellungen**, mit einem Protokoll für die Fehlersuche. Nach einem
Absturz kommt die App nach etwa einer Sekunde von selbst wieder, und die Dynamik bleibt aus, bis du sie wieder
einschaltest. Stürzt sie immer wieder ab, dauert es jedes Mal länger. Öffnest du die App, ist das Warten vorbei.

Nach einem erzwungenen Beenden, in den Einstellungen oder durch das Aufräumen des Projektors, lässt Android jede App aus,
bis du sie öffnest.

Willst du die App ganz beenden, nimm auf der Seite **App beenden** oder **App entfernen**.

## Entfernen

Öffne auf der Seite **Einstellungen** und wähle **App entfernen**. Die App stellt zuerst den Projektor zurück und prüft
jeden Punkt. Erst wenn alle bestätigt sind, fragt der Projektor, ob er sie löschen soll.

<p align="center">
  <img src="docs/images/de/remove.png" width="680" alt="Die Frage vor dem Entfernen und der Bericht, in dem jeder Punkt bestätigt ist">
</p>

<table><tr><td><b>Wichtig</b><br>Deinstalliere die App nicht in den Android-Einstellungen. Dort bekommt sie keine Gelegenheit, DBLE und
Tone Mapping zurückzustellen.</td></tr></table>

`./install-mac.sh <projektor-ip> --uninstall` macht dasselbe über Netzwerk-ADB und hält an, wenn ein Punkt nicht
zurückgestellt ist.

## Für Entwickler

<details>
<summary><b>Was anders ist als im Original</b></summary>

<br>

Das ist eine Fassung von [XgimiDynamicEngine](https://github.com/lawguyman/XgimiDynamicEngine) v1.11.0 für einen
bestimmten Aufbau: Iris f/4, Laserstufe 3 (300 von 1000), ein madVR Envy, der SDR mit Gamma 2,4 durch eine kalibrierte
3D-LUT schickt, DBLE aus. Die Liste vergleicht sie mit dieser Version. Das Original hat sich seitdem weiterentwickelt.

- **Voller Laser** richtet sich nach dem Helligkeitsregler. Die Firmware meldet etwa das 1,15-Fache der gesetzten Stufe
  zurück. Das Original hielt das für eine Änderung durch den Nutzer, bis v1.12.3 es behoben hat.
- **Kalibrierung** je Laserstufe. SDR dimmt nur so weit, dass den Spitzlichtern zusammen höchstens 0,06 % des Lichts eines
  weißen Bildes fehlen. Alles andere bleibt exakt, denn jede Stufe bekommt eine eigene Kurve für Rot, Grün und Blau. Die
  Kalibrierung gilt, solange ihre höchste Stufe dem vollen Laser entspricht. Bei HDR bleibt der Laser voll.
- **Ohne Kalibrierung** berechnet die App das Licht jeder Stufe aus den Strömen der drei Laser, die der Projektor meldet:
  Licht wächst mit dem Strom über einer Schwelle. Zwei veröffentlichte Messungen eines Titan Noir Max unterscheiden sich
  auf der kleinsten Stufe um drei Viertel, darum passt keine feste Tabelle zu jedem Gerät. Die Ströme zweier Geräte ergeben
  beide: [diese](https://www.laurentwillen.com/en/test-reviews/projectors-tests-reviews/xgimi-titan-noir-max-test-review/)
  auf 5 % genau bis Stufe 500, [diese](https://us.xgimi.com/blogs/buying-guide/titan-noir-max-review-test-on-contrast-noise-calibration)
  auf 3 %. Die Farbe wird nicht korrigiert. Das Original arbeitet mit einer festen Tabelle.
- **Das Licht gleitet mit 12 Hz – und schaut mit Filmkarte 10 Sekunden voraus.** Ohne Filmkarte steigt es nur, solange das
  aktuelle Bild mehr braucht, hält bei kurzen Einbrüchen kurz an (0,4 s bzw. 1 s bei kurzem Schwarz) und sinkt weich bis
  Stufe 25 (oder Hardware-Stufe 3 mit **Max**). Mit einer vorab gescannten NAS-`.deng`-Karte schaut ein
  Dynamic-Programming-Planer bei identischem 12-Hz-Takt 10 Sekunden voraus – er zieht den Laser vor hellen Schnitten
  sanft hoch und bleibt in dunklen Szenen ruhiger und tiefer. Regler für das Tempo gibt es nicht.
- **Laser und Kurven wechseln gemeinsam.** Sie werden gleichzeitig geschrieben. Nacheinander, wie im Original, blitzt
  Grau bei jedem Lichtwechsel kurz auf oder sackt ab.
- **Die unteren 14 %** des Bildes zählen nicht mit, damit Untertitel den Laser nicht bewegen. Ganz aus geht der Laser
  nur nach einer Sekunde echtem Schwarz, und das erste Bild danach hat sofort sein volles Licht. Ein kürzeres Schwarz
  ändert das Licht nicht.
- **Eine neue Seite** auf Port 8787. Die Seite des Originals mit allen Einstellungen, auch für HDR, liegt unter
  `/expert`.
- **Der Projektor bekommt seine eigenen Einstellungen zurück.** Bevor die App DBLE oder das HDR-Tone-Mapping ändert,
  merkt sie sich den ursprünglichen Wert für diesen Bildmodus und dieses Signal. Ein Wert aus HDR lässt sich nur
  zurückstellen, während HDR läuft. Die Seite sagt das dann. Iris und Dolby Vision von der Expertenseite bleiben, wie
  sie eingestellt sind.
- **Nur diese Seite steuert den Projektor.** Die App antwortet nur, wenn sie über ihre IP-Adresse geöffnet wird, und
  nimmt keine Änderung von einer fremden Webseite an.
- **Nur „An“ liest das Bild mit.** Das Original liest es auch, wenn seine Dynamik umgangen ist. Verweigert der Projektor
  das Bild, fragt die App nach 2 s, 4 s, 8 s und so weiter erneut, höchstens alle 10 Minuten. Das Original fragt alle
  2 s.
- **Sie läuft dauerhaft.** Ein dauerhafter Dienst allein reicht nicht: Ein Titan Noir Max mit Firmware 1.3.44 hat die App
  als unbenutzt eingestuft und beendet. Mit einer verbundenen Bedienungshilfe tut Android das nicht.
- **Nach einem Absturz** bleibt die Engine aus, und der Laser geht auf volle Stärke zurück. Nach einem Fehler im eigenen
  Code beendet sich die App selbst, weil Android sie sonst nach dem zweiten innerhalb von zwei Minuten eine halbe Stunde
  lang zurückhält. Einen Fehler im nativen Code des Projektors kann sie so nicht abfangen: Auf virtuellen Geräten begann
  die halbe Stunde mit dem zweiten oder dritten. Die App führt ein Protokoll über ihre Starts und Enden.
- **Die Sterntaste** behält beim ersten Druck ihre eigene Funktion. Das Original verschluckt ihn.
- **Entfernt:** der Updater, der von GitHub lädt ([hier wählst du die Datei selbst](#update)), der Low-Laser RGB Trim, die Windows-Skripte und das Schreiben des
  Dolby-Vision-Werts Tmax beim Start. Die Statuszeile im Bild ist ab Werk aus.

</details>

<details>
<summary><b>Versionsnummern</b></summary>

<br>

Die Nummern sind `MAJOR.MINOR.PATCH`. PATCH behebt einen Fehler. MINOR bringt etwas Neues oder ändert das Bild. MAJOR ändert
so viel, dass du vorher die Hinweise lesen solltest. Eine Version, die sich am Projektor erst noch bewähren muss, endet auf
`-beta.1`, `-beta.2` und so weiter.

Seit `2.0.0` zählt dieses Projekt selbst. Vorher, wie in `1.11.0-tnm.8`, war der erste Teil die Version des Originals.
Setze `versionName` und `versionCode` in `AndroidManifest.xml` und `VERSION` in `WebControlServer.java`. `build.sh` bricht ab,
wenn sie nicht zusammenpassen, und nennt den richtigen `versionCode`.

</details>

<details>
<summary><b>Bauen</b></summary>

<br>

Du brauchst JDK 17 oder neuer, die Android Build Tools und eine `android.jar`. Ohne Android Studio entpackst du
`build-tools_r36_macosx.zip` und `platform-36_r02.zip` von `https://dl.google.com/android/repository/`.

```sh
export SDK_BT=pfad/zu/build-tools
export SDK_JAR=pfad/zu/android.jar
export KEY_DIR=pfad/außerhalb/des/repositorys
./build.sh
```

Das führt die Einheitentests aus, baut und signiert die App und legt sie als `.apk` und `.apk1` in `build/` ab. Mit
`--tests-only` endet es nach den Tests. Der Signaturschlüssel entsteht beim ersten Bau in `KEY_DIR`. Heb ihn auf: Ein
Update braucht denselben Schlüssel.

</details>

<details>
<summary><b>Ohne Projektor ausprobieren</b></summary>

<br>

Der Simulator führt den echten Dienst an einem simulierten Projektor aus. Er braucht `SDK_BT` und `SDK_JAR` wie oben.

| Befehl | Was er tut |
|---|---|
| `simulator/run.sh serve` | öffnet die Seite unter `http://127.0.0.1:18787` |
| `simulator/run.sh check` | spielt die Abläufe durch: Umschalten, Zurückstellen, Fehler |
| `simulator/run.sh page` | bedient die Seite in Chrome, in beiden Sprachen |
| `simulator/run.sh pictures` | zeichnet die Bilder dieser Seite neu |
| `simulator/run.sh films` | berechnet Schwarz, Springen und Flattern über acht Filme, neben den [veröffentlichten Werten](docs/measurements.de.md#berechnet). Er braucht kleine Bilder der Filme, die nicht in diesem Repository liegen: [Format](simulator/films/FilmBench.java) |

[`.claude/skills/verify`](.claude/skills/verify/SKILL.md) verbindet das mit einem virtuellen Android-Fernseher und führt für jede
Funktion auf, wie man beweist, dass sie geht.

`git config core.hooksPath hooks`, einmal je Klon, lässt einen Push erst durch, wenn alle Prüfungen auf den Commits bestanden
sind, die hinausgehen. Das dauert etwa eine Minute.

</details>

<details>
<summary><b>Format der Kalibrierung</b></summary>

<br>

Die Seite schreibt diesen Text. Der Dialog zum Entfernen der App bietet ihn mit **Kalibrierung sichern** zum Herunterladen an.

```
gamma 2.21                 # Gamma des Projektors selbst, ohne LUT, nicht das Ziel 2.4
red 0.7215 0.2788          # xy der Primärfarben des Projektors, ebenfalls ohne LUT
green 0.1125 0.8253
blue 0.1365 0.0462
300 0.3127 0.3290 20.10    # Laserstufe, dann x y Y desselben Graufelds
200 0.3130 0.3270 17.30
```

Gamma und Primärfarben wurden am 14. Dezember 2026 an einem Titan Noir Max gemessen. Die Zeilen mit den Stufen zeigen
hier nur das Format. Die erste muss der volle Laser sein. Misst **Prüfen** auf den unteren Stufen zu hell, erhöhe das
Gamma. Misst es zu dunkel, senke es.

</details>

## Herkunft und Lizenz

Nach [XgimiDynamicEngine](https://github.com/lawguyman/XgimiDynamicEngine) von lawguyman, unter der
[MIT-Lizenz](LICENSE). Die Schriften DM Sans und Jost stehen unter der SIL Open Font License
([DM Sans](web/ui/DM-Sans-OFL.txt), [Jost](web/ui/Jost-OFL.txt)). Das ist ein privates Projekt ohne Verbindung zu XGIMI
oder madVR.
