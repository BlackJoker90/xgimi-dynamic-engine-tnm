<p align="center">
  <img src="docs/images/de/banner.png" width="100%" alt="Dynamic Engine: Laser-Dimmung für ein kalibriertes Bild, für den XGIMI Titan Noir Max">
</p>

<p align="center">
  <img src="docs/images/flag-en.svg" width="20" alt=""> <a href="README.md">English</a>
  &nbsp;&nbsp;·&nbsp;&nbsp;
  <img src="docs/images/flag-de.svg" width="20" alt=""> <b>Deutsch</b>
</p>

<p align="center">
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

<table><tr><td><b>Hinweis</b><br>Das ist eine Testversion. Sie lief schon auf einem echten Titan Noir Max, gemessen wurde mit ihr aber noch
nichts. Dort war die Seite mehrmals weg, und die HDMI-Verbindung setzte aus. Beides ist noch nicht geklärt, auch nicht, ob
die App an den HDMI-Aussetzern beteiligt ist. Die Werte in den Bildern sind Beispielwerte.</td></tr></table>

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

Zweimal schnell die Stummtaste auf der Fernbedienung bewirkt dasselbe wie der Schalter. Dafür brauchst du
[Weg B](#installieren) der Installation.

## Laser kalibrieren

Ein gedimmter Laser verschiebt auch die Farbe von Weiß. Die Seite führt dich durch die Messung mit deiner eigenen
Sonde. Das machst du einmal.

<p align="center">
  <img src="docs/images/de/calibrate.png" width="100%" alt="Die Kalibrierung erklärt die Laserstufen und prüft, ob alles bereit ist">
</p>

1. Halte eine Laserstufe über die Seite. Der Laser bleibt dort, bis du ihn freigibst.
2. Miss ein graues Testbild und trage x, y und Y ein, oder füge alle drei auf einmal ein.
3. Wiederhole das für fünf Stufen und speichere. Die Werte dazwischen rechnet die App selbst.
4. Wechsle auf **Prüfen** und miss noch einmal mit eingeschalteter Korrektur.

## Einstellungen

Jede Einstellung sagt, was sie bewirkt, und zeigt es in einem kleinen Bild. Ein Knopf stellt die empfohlenen Werte
wieder her.

<p align="center">
  <img src="docs/images/de/settings.png" width="100%" alt="Die Einstellungen, jede mit einem kleinen Bild, einer Erklärung und ihrer Auswahl">
</p>

Die Seite lässt sich mit einer PIN schützen. Es gibt sie auf Deutsch und Englisch, der Umschalter mit den Flaggen sitzt
oben rechts.

## Installieren

Der Titan Noir Max hat keinen App-Store und versteckt seine Entwickleroptionen. Für die erste Installation brauchst du
deshalb einmal einen USB-Stick (FAT32 oder exFAT). Es gibt zwei Wege. Weg A hat an einem Titan Noir Max funktioniert,
Weg B ist noch nicht ausprobiert.

Ist die Original-App schon installiert, deinstalliere sie zuerst. Sie ist mit einem anderen Schlüssel signiert.

| | A: nur der Stick | B: über das Netzwerk |
|---|---|---|
| **Du brauchst** | einen USB-Stick | einmal einen USB-Stick, danach einen Mac mit `adb` |
| **Du bekommst** | die App und ihre Webseite | dazu die Stummtaste, die Statuszeile und Updates ohne Stick |

**Weg A**

1. Lade die `.apk1`-Datei aus den [Releases](https://github.com/BlackJoker90/xgimi-dynamic-engine-tnm/releases) und kopiere sie auf den Stick.
2. Öffne sie im Dateimanager des Projektors und starte die App einmal.
3. Öffne `http://<projektor-ip>:8787` auf dem Handy.

Eine neuere Version sollte sich genauso über die alte installieren lassen und deine Einstellungen behalten. Das ist noch
nicht ausprobiert.

**Weg B**

1. Kopiere SystemUI Tuner mit der Endung `.apk1` auf den Stick und schalte damit Netzwerk-ADB ein. Wie das geht, steht
   beim [Originalprojekt](https://github.com/lawguyman/XgimiDynamicEngine) (englisch).
2. Installiere `adb` auf dem Mac mit `brew install android-platform-tools`.
3. Klone dieses Repository, lege die `.apk`-Datei aus den [Releases](https://github.com/BlackJoker90/xgimi-dynamic-engine-tnm/releases) darin in einen Ordner namens
   `build` und starte `./install-mac.sh <projektor-ip>`. Das vergibt auch die Berechtigungen.
4. Schalte Netzwerk-ADB wieder aus. Der Projektor prüft nicht, wer sich verbindet. Gib Port 5555 deshalb nie im Router
   frei.

<details>
<summary>Was über die Endung <code>.apk1</code> bekannt ist</summary>

<br>

Der Dateimanager soll Dateien mit der Endung `.apk1` auf Firmware 1.2.54 bis 1.3.44 öffnen
([Lumen OS](https://github.com/Project-Lumen-OS/lumen-installer)). [Eine andere Quelle](https://avpedia.miraheze.org/wiki/XGIMI_Titan_Noir_Series)
schreibt, dass die Installation vom Stick nicht mehr geht. Ein Weg ganz ohne Stick ist für dieses Modell nirgends
beschrieben.

</details>

## Wenn die Seite weg ist

Öffne die App auf dem Projektor. Ihr Startbildschirm sagt auf Englisch, wie die App zuletzt beendet wurde. Auf der Seite
steht es am Ende der **Einstellungen**, mit einem Protokoll für die Fehlersuche. Nach einem Absturz bleibt die Dynamik
aus, bis du sie wieder einschaltest.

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
3D-LUT schickt, DBLE aus.

- **Voller Laser** richtet sich nach dem Helligkeitsregler. Die Firmware meldet etwa das 1,15-Fache der gesetzten Stufe
  zurück. Das Original hält das für eine Änderung durch den Nutzer.
- **Kalibrierung** je Laserstufe. Mit ihr dimmt SDR nur so weit, dass 99,5 % der Pixel ihr genaues Licht behalten,
  sobald der Laser steht, und jede Stufe bekommt eine eigene Kurve für Rot, Grün und Blau. Ein helles Objekt, das ohne
  Schnitt ins Bild wächst, braucht bis zu 4 s bis zum vollen Licht. Die Kalibrierung gilt, solange ihre höchste Stufe
  dem vollen Laser entspricht. Ohne sie dimmt die App wie das Original.
- **Die unteren 14 %** des Bildes zählen nicht mit, damit Untertitel den Laser nicht bewegen. Ganz aus geht der Laser
  nur bei echtem Schwarz.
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
- **Nach einem Absturz** bleibt die Engine aus, und der Laser geht auf volle Stärke zurück. Die App führt ein Protokoll
  über ihre Starts und Enden.
- **Entfernt:** der Updater in der App, der Low-Laser RGB Trim, die Windows-Skripte und das Schreiben des
  Dolby-Vision-Werts Tmax beim Start. Die Statuszeile im Bild ist ab Werk aus.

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
