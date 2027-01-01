# Messungen

[English](measurements.md) · **Deutsch**

Was diese App mit dem Bild macht, woher man das weiß und wie du es an deiner Leinwand misst.

<table><tr><td><b>Wichtig</b><br>Die Werte unter <a href="#gemessen">Gemessen</a> stammen von einem Projektor, einer Sonde
und einem Tag, dem 30. Dezember 2026. Eine ganze Verifikation der Farben ist noch offen: Tabelle 5 ist leer. Wie
sich Filme verhalten, ist <a href="#berechnet">berechnet</a>, nicht gemessen.</td></tr></table>

## Gemessen

Aufbau: XGIMI Titan Noir Max, Firmware 1.3.44, Iris f/4, Laserstufe 3 (300 von 1000), SDR, madVR Envy mit einer kalibrierten
3D-LUT, Gamma 2,4, Leinwand 120 Zoll mit Gain 1,0, 2.0.0-beta.9. Sonde: Admesy Prometheus, auf ein JETI specbos 2501
abgeglichen. ΔE2000 ist aus den Messwerten berechnet, mit Weiß bei 160 cd/m².

**1. Licht und Weiß auf jeder Laserstufe**, 30 % Grau, ohne Korrektur. Das ist die Kalibrierung selbst.

| Laserstufe | x | y | Y (cd/m²) | Anteil am vollen Laser | Von der App geschätzt |
|---|---|---|---|---|---|
| 300 | 0,3085 | 0,3223 | 8,878 | 100 % | 100 % |
| 200 | 0,3114 | 0,3188 | 6,979 | 78,6 % | – |
| 100 | 0,3154 | 0,3196 | 4,947 | 55,7 % | 54,0 % |
| 50 | 0,3193 | 0,3201 | 4,006 | 45,1 % | 42,5 % |
| 25 | 0,3244 | 0,3171 | 3,486 | **39,3 %** | 36,8 % |
| 10 | 0,3253 | 0,3218 | 3,281 | 37,0 % | – |
| 3 | 0,3270 | 0,3210 | 3,093 | 34,8 % | – |

Stufe 25 ist standardmäßig die kleinste Stufe beim Dimmen; mit **Max** in den Einstellungen darf die App bis Stufe 3
herunter, sofern deine Kalibrierung sie enthält. Die Anteile gelten für die Laserstufe 3 des Projektors, deren volles Licht hier 300 heißt. Mit einer anderen sind sie anders.

**2. Dasselbe Grau mit eingeschalteter Korrektur.** Es soll sich nicht ändern.

| Laserstufe | x | y | Y (cd/m²) | Licht gegenüber 300 | ΔE2000 zu 300 |
|---|---|---|---|---|---|
| 300 | 0,3085 | 0,3223 | 8,907 | – | – |
| 200 | 0,3081 | 0,3213 | 8,929 | +0,3 % | 0,2 |
| 100 | 0,3094 | 0,3222 | 8,970 | +0,7 % | 0,3 |
| 50 | 0,3094 | 0,3239 | 8,939 | +0,4 % | 0,3 |
| 25, wie in Tabelle 1 gemessen | 0,3112 | 0,3215 | 8,796 | −1,2 % | 1,0 |
| 25, noch einmal gemessen | 0,3118 | 0,3209 | 8,820 | −1,0 % | 1,4 |
| 25, Zeile einmal angepasst | 0,3065 | 0,3230 | 8,884 | −0,3 % | 0,8 |
| 25, Zeile zweimal angepasst | 0,3077 | 0,3231 | 8,920 | +0,1 % | **0,5** |

Für die letzte Zeile wurde Stufe 25 mit x 0,3268, y 0,3163, Y 3,4468 eingetragen, nach dem, was die Prüfung gezeigt hatte.
Alles Weitere ist damit gemessen. Ohne Kalibrierung wäre Stufe 25 um 7 % zu hell und rötlich, etwa ΔE2000 5,7 (berechnet aus
Tabelle 1).

**3. Schwarz bei gehaltenem Laser**, ganz schwarzes Bild

| Laserstufe | Schwarz (cd/m²) | Anteil an 300 |
|---|---|---|
| 300 | 0,0274 | 100 % |
| 25 | **0,0112** | **41 %**, 2,4-mal dunkler |

Das passt zu den 39,3 % Licht aus Tabelle 1. Das eigene Schwarz der Sonde wurde nicht gemessen und steckt noch in beiden
Werten.

**4. Schwarz und Grau, wenn die App selbst entscheidet, und mit DBLE von XGIMI.** Ein Fenster in der Mitte, 10 % des Bildes, in
grauer Umgebung. In schwarzer Umgebung war das Fenster etwa 23 % groß.

| Fenster | Umgebung | Dynamik aus | Diese App | DBLE High von XGIMI |
|---|---|---|---|---|
| schwarz, cd/m² | 10 % Grau | 0,0291 | 0,0136, 2,1-mal dunkler | **0,0123**, 2,2-mal dunkler* |
| schwarz, cd/m² | 40 % Grau | 0,1064 | **0,0900**, 15 % dunkler | 0,0956, 10 % dunkler |
| schwarz, cd/m² | 80 % Grau | 0,4374 | 0,4325, kein Gewinn | 0,4397, kein Gewinn |
| schwarz, cd/m² | 100 % Weiß | 0,7997 | 0,8031, kein Gewinn | 0,8034, kein Gewinn |
| 30 % Grau: x, y, Y | schwarz | 0,3075, 0,3205, 8,787 | 0,3055, 0,3180, 8,737 | 0,3223, 0,2968, 8,301 |
| 30 % Grau: ΔE2000 zu Dynamik aus | schwarz | – | **0,5** | 9,2 |

\* Verglichen mit 0,0271, gemessen mit DBLE aus und beendeter App, so wie DBLE auch. Das **Aus** der App ergab 12 Minuten später
0,0291. Warum sich beide hier um 7 % unterscheiden und bei den anderen Umgebungen nicht, ist offen.

- **Alle Spalten** stammen aus einer Messreihe von 40 Minuten, mit mindestens zwei Messungen für jeden Wert.
- **Je heller die Umgebung**, desto mehr von ihrem Streulicht steckt im Wert, in jeder Spalte genauso.
- **DBLE verschiebt die Farbe:** Grün fehlt, Grau wird rötlich. Gemessen wurde es mit beendeter App. Mit beendeter App und DBLE
  aus lag dasselbe Grau wieder bei 0,3081, 0,3198, 8,785, ΔE2000 0,4. Die Verschiebung kommt also von DBLE.
- **DBLE Low**, so im Menü des Projektors eingestellt, ergab dieselben Werte wie High, auf 0,2 % genau.
- **Eine Stunde vorher** war Schwarz bei 10 % Grau ringsum 0,0303 mit Dynamik aus und 0,0142 mit der App: auch 2,1-mal dunkler.

In dieser früheren Reihe lag das Grau mit der App einmal ΔE2000 2,3 und einmal 2,8 neben **Aus**, dann 1,0. Darum wurde
dasselbe Grau in 15 Minuten 41-mal gemessen: dreimal mit **Aus** als Bezug, dann abwechselnd mit der App auf ihrer kleinsten
Stufe und mit vollem Laser, jeweils 3 bis 6 Minuten:

| 30 % Grau auf Schwarz | Messungen | ΔE2000, Mittel | ΔE2000, größter Wert |
|---|---|---|---|
| Dynamik aus, Laser 300 | 13 | 0,6 | 1,5 |
| Diese App, Laser 25 | 25 | 0,6 | 1,0 |

So viel schwankt der Projektor von selbst, und mit der App war es nicht mehr. In jedem Abschnitt wanderte das Licht langsam:
mit der App um etwa 1,2 % nach oben, mit vollem Laser um 1,0 % nach unten. Mehr als 6 Minuten auf der kleinsten Stufe sind nicht
abgedeckt. Die 2,3 und 2,8 kamen nicht wieder. Woher sie kamen, ist offen.

**5. Das kalibrierte Bild**, dieselben Farbfelder dreimal

| | Dynamik aus | Diese App | DBLE High von XGIMI |
|---|---|---|---|
| ΔE2000, Mittel | – | – | – |
| ΔE2000, größter Wert | – | – | – |

## Berechnet

Der Code der App hat 83 Minuten aus acht Filmen gesehen: Tears of Steel, Sintel, Charge, Cosmos Laundromat, Spring, Sprite
Fright, Night of the Living Dead und The Last Man on Earth. Dasselbe lief mit dem Original, v1.11.0. Ein Modell des
Projektors hat aus den Laserstufen und Kurven beider das Licht berechnet. Stand 1. Januar 2027 mit 2.0.0.
`simulator/run.sh films` berechnet die reaktiven Spalten dieser App neu. Die Bilder der Filme und der Lauf mit dem Original
gehören nicht zu diesem Repository.

**Reaktiv (ohne Filmkarte, Standard-Untergrenze 25, 12 Hz):**

| | Gerät A: diese App | Gerät A: Original | Gerät B: diese App | Gerät B: Original |
|---|---|---|---|---|
| Schwarz in Bildern, die weniger als 80 % des Lichts brauchen (1 = nicht gedimmt) | **0,56** | 0,81 | **0,67** | 0,89 |
| Auf der kleinsten Laserstufe, Anteil der Zeit | **13,1 %** | 0,5 % | **43,5 %** | 0,5 % |
| Grau springt um mehr als 3 % in 0,2 s, pro Minute | **0,2-mal** | 8,2-mal | **0,0-mal** | 3,9-mal |
| Grau flattert um mehr als 1 %, Anteil der Zeit | **1,3 %** | 11,3 % | **0,2 %** | 4,2 % |
| Grau flattert um mehr als 0,5 %, Anteil der Zeit | 18,5 % | 18,4 % | **5,5 %** | 9,0 % |
| Die hellsten Stellen sind mehr als 10 % zu dunkel, Anteil der Zeit | 9,0 % | **6,4 %** | 4,3 % | **2,4 %** |
| Fehlendes Licht über alle Filme | 0,77 % | **0,58 %** | 0,34 % | **0,23 %** |

**Mit vorab erstellter NAS-Filmkarte (10 s Vorausschau, 12 Hz, Gerät A kalibriert, berechnet):**

| | Reaktiv (Stufe 25) | Vorausschau (Stufe 25) | Vorausschau (Max, Stufe 3) |
|---|---|---|---|
| Schwarz in dunklen Szenen (1 = nicht gedimmt) | 0,564 | **0,562** | **0,553** |
| Grau flattert um mehr als 1 %, Anteil der Zeit | 0,69 % | **0,02 %** | **0,04 %** |
| Grau flattert um mehr als 0,5 %, Anteil der Zeit | 11,32 % | **2,48 %** | **2,58 %** |
| Die hellsten Stellen sind mehr als 10 % zu dunkel, Anteil der Zeit | 8,50 % | **4,42 %** | **5,31 %** |
| Fehlendes Licht über alle Filme | 0,751 % | **0,562 %** | **0,644 %** |

- **Im reaktiven Betrieb** nutzt diese App standardmäßig Stufe 25 (identisch zu beta.10); bis Stufe 30 zählt in der ersten Tabelle als erreicht.
- **Mit Film-Vorausschau** bleibt der Hardware-Takt bei denselben 12 Hz (keine höhere Binder-Last) und verbessert Schwarz,
  Grauflattern und helle Stellen gleichzeitig. Auch unkalibriert auf Gerät A sowie auf Gerät B (kalibriert und unkalibriert)
  gehen alle Spalten in dieselbe Richtung (berechnet).
- **Gerät A und B** sind zwei echte Projektoren mit verschiedenen Laserströmen. A ist der aus dem Aufbau oben.
- **Springen und Flattern** sind der schlechteste von 21 Fällen: Der Laser wechselt 0,05 s vor bis 0,1 s nach seinen Kurven,
  und er beginnt bei einem bis zu 15 % kleineren oder größeren Strom zu leuchten als angenommen. Wie spät er wirklich ist,
  ist noch nicht gemessen.
- **Das Original** ist hier v1.11.0, auf dem diese App aufbaut. Als fertige App gibt es inzwischen v1.13.4, der Quelltext in
  seinem Repository ist aber seit v1.11.0 unverändert. Die neueren Versionen sind darum nicht verglichen.

## Ohne Sonde

Solange du nicht kalibrierst, schätzt die App das Licht jeder Stufe aus den Strömen, die dein Laser meldet. Wie nah das hier
lag, zeigt die letzte Spalte von Tabelle 1: 36,8 % statt 39,3 % auf Stufe 25. Grau ist dort damit etwa 7 % zu hell (berechnet)
und etwas rötlich, denn die Farbe von Weiß wird ohne Sonde nicht korrigiert.

## So misst du

Du brauchst eine Sonde und Testbilder mit Fenster und grauer Umgebung. In Klammern steht, wie es in ColourSpace heißt.

**Vorbereiten.** Lass den Projektor 30 Minuten warmlaufen, der Raum ist dunkel. Spiel SDR und lass LUT und Zuspieler, wie sie
sind. DBLE ist aus, die Statuszeile steht nicht im Bild. Vergleiche nur Werte derselben Sonde an derselben Stelle. Hast du
zwei, nimm eine für Weiß und Grau (Schritte 1, 2 und 5 und das graue Fenster in Schritt 4) und die andere für Schwarz
(Schritt 3 und die schwarzen Fenster in Schritt 4). Notiere von der Sonde für Schwarz einen Wert mit Abdeckung: Das ist ihr
eigenes Schwarz.

**1. Licht auf jeder Stufe.** Öffne **Kalibrieren** und zeig 30 % Grau. Tippe bei 300 auf **Stufe halten**, warte auf **liegt
an** und noch 20 Sekunden, dann miss x, y und Y. Weiter mit 200, 100, 50 und 25, danach noch einmal 300. Liegen die beiden
Werte für 300 mehr als 1 % auseinander, war der Projektor nicht warm: Fang noch einmal an. Tippe auf **Kalibrierung
speichern**.

*Willst du zeigen, was die App ohne Sonde schafft, miss Schritt 4 einmal, bevor du speicherst.*

**2. Prüfen.** Wechsle auf **Prüfen**, weiter mit 30 % Grau, und miss die Stufen 300 und 25. Ist Y auf 25 um 1 % zu hoch,
erhöhe das Gamma auf der Seite um etwa 0,02. Ist es zu niedrig, verringere es. Speichere und miss noch einmal.

**3. Schwarz auf jeder Stufe.** Wechsle zurück auf **Kalibrieren** und zeig ein ganz schwarzes Bild. Halte 300 und miss, dann
halte 25 und miss. Ein gehaltener Laser bleibt auch bei Schwarz an. Der Anteil sollte der aus Schritt 1 sein. Fällt Schwarz
weniger, steckt Streulicht oder die Grenze der Sonde im Wert. Tippe auf **Messung beenden**.

**4. Die App entscheidet.** Zeig ein kleines Fenster (Patch Size) in grauer Umgebung (BG Colour) und miss in der Mitte. Lass
das Fenster bei allen Werten gleich groß. Warte nach jeder Änderung 20 Sekunden, denn das Licht sinkt langsam. Notiere die
Laserstufe, die auf der Seite steht. Nimm zuerst alle Testbilder mit **Aus**, dann mit **An**.

- Nimm hier nie ein ganz schwarzes Bild: Nach einer Sekunde geht der Laser aus, und du misst den Raum.
- Die Umgebung wirft Streulicht in das Fenster, mit **Aus** genauso wie mit **An**. Je heller sie ist, desto weniger siehst du
  im Wert vom dunkleren Laser. Am besten zeigt er sich bei 10 % Grau und in Schritt 3.
- Lass die letzte Umgebung, 100 % Weiß, nicht weg. Dort bleibt der Laser voll und Schwarz gewinnt nichts. Das gehört ins
  Ergebnis.

**5. Das kalibrierte Bild.** Lass deine übliche Verifikation mit **Aus** laufen und noch einmal mit **An**, mit 4 Sekunden
Wartezeit vor jedem Wert (Extra Delay). Weiß braucht nach einem dunklen Feld etwa drei Sekunden. Mit **An** ist der Laser bei
einem ganz schwarzen Feld aus.

**6. DBLE, ganz zum Schluss.** Wähle in den Einstellungen **App beenden** und stell DBLE im Bildmenü des Projektors auf High. Die
Seite bleibt offen und meldet, dass die App nicht läuft. Wiederhole die Schritte 4 und 5. Schalte DBLE danach aus und miss das
Grau noch einmal, bevor du weitermachst: Ist es wieder wie vorher, kam der Unterschied von DBLE. Stell die App auf der Seite
wieder auf **An**. Deine Kalibrierung ist noch da.

**Nicht enthalten:** Springen und Flattern. Dafür braucht es eine Aufzeichnung des Lichts über die Zeit, keine Einzelwerte.
