# Measurements

**English** · [Deutsch](measurements.de.md)

What this app does to the picture, how that is known, and how to measure it on your own screen.

> [!IMPORTANT]
> The readings under [Measured](#measured) come from one projector, one probe and one day, 30 December 2026. A full
> colour verification is still open: table 5 is empty. How films behave is [calculated](#calculated), not measured.

## Measured

Rig: XGIMI Titan Noir Max, firmware 1.3.44, iris f/4, laser step 3 (level 300 of 1000), SDR, madVR Envy with a calibrated
3D LUT, gamma 2.4, 120" screen with gain 1.0, 2.0.0-beta.9. Probe: Admesy Prometheus, matched to a JETI specbos 2501. ΔE2000
is calculated from the readings, with white at 160 cd/m².

**1. Light and white at each laser level**, 30% grey, without correction. This is the calibration itself.

| Laser level | x | y | Y (cd/m²) | Share of full laser | Estimated by the app |
|---|---|---|---|---|---|
| 300 | 0.3085 | 0.3223 | 8.878 | 100% | 100% |
| 200 | 0.3114 | 0.3188 | 6.979 | 78.6% | – |
| 100 | 0.3154 | 0.3196 | 4.947 | 55.7% | 54.0% |
| 50 | 0.3193 | 0.3201 | 4.006 | 45.1% | 42.5% |
| 25 | 0.3244 | 0.3171 | 3.486 | **39.3%** | 36.8% |
| 10 | 0.3253 | 0.3218 | 3.281 | 37.0% | – |
| 3 | 0.3270 | 0.3210 | 3.093 | 34.8% | – |

Level 25 is the default lowest level the app uses while it dims; **Max** in Settings allows going down to level 3 if your
calibration covers it. The shares hold for laser step 3; with another one they differ.

**2. The same grey with the correction on.** It should not change.

| Laser level | x | y | Y (cd/m²) | Light compared with 300 | ΔE2000 to 300 |
|---|---|---|---|---|---|
| 300 | 0.3085 | 0.3223 | 8.907 | – | – |
| 200 | 0.3081 | 0.3213 | 8.929 | +0.3% | 0.2 |
| 100 | 0.3094 | 0.3222 | 8.970 | +0.7% | 0.3 |
| 50 | 0.3094 | 0.3239 | 8.939 | +0.4% | 0.3 |
| 25, as measured in table 1 | 0.3112 | 0.3215 | 8.796 | −1.2% | 1.0 |
| 25, measured again | 0.3118 | 0.3209 | 8.820 | −1.0% | 1.4 |
| 25, its row adjusted once | 0.3065 | 0.3230 | 8.884 | −0.3% | 0.8 |
| 25, its row adjusted twice | 0.3077 | 0.3231 | 8.920 | +0.1% | **0.5** |

For the last line, level 25 was entered as x 0.3268, y 0.3163, Y 3.4468, by what the check had shown. Everything below was
measured with that. Without a calibration, level 25 would be 7% too bright and reddish, about ΔE2000 5.7 (calculated from
table 1).

**3. Black with the laser held**, completely black picture

| Laser level | Black (cd/m²) | Share of 300 |
|---|---|---|
| 300 | 0.0274 | 100% |
| 25 | **0.0112** | **41%**, 2.4 times darker |

That fits the 39.3% of light in table 1. The probe's own black was not read and is still in both values.

**4. Black and grey while the app decides by itself, and with XGIMI's DBLE.** A window in the middle, 10% of the picture, in a
grey surround. With the black surround the window was about 23%.

| Window | Surround | Dimming off | This app | XGIMI's DBLE High |
|---|---|---|---|---|
| black, cd/m² | 10% grey | 0.0291 | 0.0136, 2.1 times darker | **0.0123**, 2.2 times darker* |
| black, cd/m² | 40% grey | 0.1064 | **0.0900**, 15% darker | 0.0956, 10% darker |
| black, cd/m² | 80% grey | 0.4374 | 0.4325, no gain | 0.4397, no gain |
| black, cd/m² | 100% white | 0.7997 | 0.8031, no gain | 0.8034, no gain |
| 30% grey: x, y, Y | black | 0.3075, 0.3205, 8.787 | 0.3055, 0.3180, 8.737 | 0.3223, 0.2968, 8.301 |
| 30% grey: ΔE2000 to dimming off | black | – | **0.5** | 9.2 |

\* Compared with 0.0271, read with DBLE off and the app stopped, as DBLE was. The app's own **Off** gave 0.0291, 12 minutes
later. Why the two differ by 7% here, and not with the other surrounds, is open.

- **All columns** come from one series within 40 minutes, two readings or more for each value.
- **The brighter the surround**, the more of its stray light is in the reading, in every column alike.
- **DBLE shifts the colour:** green is missing, so grey turns reddish. It was read with the app stopped. With the app stopped
  and DBLE off, the same grey was back at 0.3081, 0.3198, 8.785, ΔE2000 0.4. So the shift comes from DBLE.
- **DBLE Low**, as set in the projector's menu, gave the same readings as High, within 0.2%.
- **An hour earlier** black with 10% grey around it was 0.0303 with dimming off and 0.0142 with the app: 2.1 times darker as
  well.

In that earlier series the grey with the app was once ΔE2000 2.3 and once 2.8 away from **Off**, then 1.0. So the same grey was
measured 41 times in 15 minutes: three times with **Off** as the reference, then by turns with the app at its lowest level
and with full laser, for 3 to 6 minutes each:

| 30% grey on black | Readings | ΔE2000, average | ΔE2000, largest |
|---|---|---|---|
| Dimming off, laser 300 | 13 | 0.6 | 1.5 |
| This app, laser 25 | 25 | 0.6 | 1.0 |

The projector itself drifts by that much, and with the app it was no more. Within each turn the light crept: up by about
1.2% with the app, down by 1.0% with full laser. Longer than 6 minutes at the lowest level is not covered. The 2.3 and 2.8 did not come
back. Where they came from is open.

**5. The calibrated picture**, the same patches three times

| | Dimming off | This app | XGIMI's DBLE High |
|---|---|---|---|
| ΔE2000, average | – | – | – |
| ΔE2000, largest | – | – | – |

## Calculated

The app's own code watched 83 minutes from eight films: Tears of Steel, Sintel, Charge, Cosmos Laundromat, Spring, Sprite
Fright, Night of the Living Dead and The Last Man on Earth. The same was done with the original, v1.11.0. A model of the
projector turned the laser levels and curves of both into light. Updated on 1 January 2027 with 2.0.0.
`simulator/run.sh films` calculates the reactive columns of this app again. The pictures of the films and the run with the
original are not part of this repository.

**Reactive (without a film lookahead map, default floor 25, 12 Hz):**

| | Unit A: this app | Unit A: original | Unit B: this app | Unit B: original |
|---|---|---|---|---|
| Black in pictures that need less than 80% of the light (1 = not dimmed) | **0.56** | 0.81 | **0.67** | 0.89 |
| At the lowest laser level, share of the time | **13.1%** | 0.5% | **43.5%** | 0.5% |
| Grey jumps by more than 3% within 0.2 s, times a minute | **0.2** | 8.2 | **0.0** | 3.9 |
| Grey flutters by more than 1%, share of the time | **1.3%** | 11.3% | **0.2%** | 4.2% |
| Grey flutters by more than 0.5%, share of the time | 18.5% | 18.4% | **5.5%** | 9.0% |
| The brightest parts are more than 10% too dark, share of the time | 9.0% | **6.4%** | 4.3% | **2.4%** |
| Light missing over all films | 0.77% | **0.58%** | 0.34% | **0.23%** |

**With a pre-scanned NAS film map (10 s lookahead, 12 Hz, Unit A calibrated, calculated):**

| | Reactive (floor 25) | Lookahead (floor 25) | Lookahead (Max, floor 3) |
|---|---|---|---|
| Black in dark scenes (1 = not dimmed) | 0.564 | **0.562** | **0.553** |
| Grey flutters by more than 1%, share of the time | 0.69% | **0.02%** | **0.04%** |
| Grey flutters by more than 0.5%, share of the time | 11.32% | **2.48%** | **2.58%** |
| The brightest parts are more than 10% too dark, share of the time | 8.50% | **4.42%** | **5.31%** |
| Light missing over all films | 0.751% | **0.562%** | **0.644%** |

- **Reactive mode** uses level 25 by default (matching beta.10); up to level 30 counts as reached in the first table.
- **Lookahead mode** runs at the exact same 12 Hz hardware rate (no extra Binder writes) and improves black depth,
  grey flutter, and highlight headroom simultaneously. Uncalibrated Unit A and calibrated/uncalibrated Unit B show the same
  direction across all columns (calculated).
- **Units A and B** are two real projectors whose laser currents differ. A is the one of the rig above.
- **Jumps and flutter** are the worst of 21 cases: the laser changes 0.05 s before to 0.1 s after its curves, and starts to
  shine at a current up to 15% lower or higher than assumed. How late it really is has not been measured.
- **The original** here is v1.11.0, on which this app is built. Its app files have moved on to v1.13.4, but the source in its
  repository has not changed since v1.11.0. So the newer versions are not compared.

## Without a probe

Until you calibrate, the app estimates the light of each level from the currents that your laser reports. The last column of
table 1 shows how close that came here: 36.8% instead of 39.3% at level 25. That makes grey about 7% too bright there
(calculated), and slightly reddish, because the colour of white is not corrected without a probe.

## How to measure

You need a probe, and patterns with a window and a grey surround. The names in brackets are those in ColourSpace.

**Get ready.** Warm up for 30 minutes in a dark room. Play SDR and leave the LUT and the source alone. DBLE is off and the
status line is not in the picture. Compare only readings of the same probe at the same place. With two probes, use one for
white and grey (steps 1, 2 and 5, and the grey window of step 4) and the other for black (step 3 and the black windows of
step 4). Note one reading of the black probe while it is covered: that is its own black.

**1. Light at each level.** Open **Calibrate** and show 30% grey. Choose **Hold level** for 300, wait for **ready** and 20
seconds more, and measure x, y and Y. Go on with 200, 100, 50 and 25, then 300 once more. If the two readings of 300 differ
by more than 1%, the projector was not warm: start again. Choose **Save calibration**.

*To show what the app does without a probe, measure step 4 once before you save.*

**2. Check.** Switch to **Check**, still with 30% grey, and measure levels 300 and 25. If Y at 25 is 1% too high, raise the
gamma on the page by about 0.02. If it is too low, reduce it. Save and measure again.

**3. Black at each level.** Switch back to **Calibrate** and show a completely black picture. Hold 300 and measure, then hold
25 and measure. A held laser stays on in black. The share should be the one of step 1. If black falls less, stray light or
the limit of the probe is in the reading. Choose **Stop measuring**.

**4. The app decides.** Show a small window (Patch Size) in a grey surround (BG Colour) and measure in the middle. Keep the
size of the window the same for all readings. Wait 20 seconds after every change, because the light sinks slowly. Note the
laser level that the page shows. Take all the patterns with **Off** first, then with **On**.

- Never use a completely black picture here: after a second the laser goes off, and you measure the room.
- The surround throws stray light into the window, with **Off** and **On** alike. The brighter it is, the less of the darker
  laser shows in the reading. It shows best with 10% grey and in step 3.
- Keep the last surround, 100% white. There the laser stays full and black gains nothing. That belongs in the result.

**5. The calibrated picture.** Run your usual verification with **Off** and again with **On**, with 4 seconds of delay before
each reading (Extra Delay). White needs about three seconds after a dark patch. With **On**, the laser is off on a completely
black patch.

**6. DBLE, last of all.** Choose **Stop the app** in the settings and set DBLE to High in the projector's picture menu. The page
stays open and says that the app is not running. Repeat steps 4 and 5. Then set DBLE to off and measure the grey once more
before you go on: if it is back, the difference came from DBLE. Switch the app to **On** on the page. Your calibration is still
there.

**Not covered:** jumps and flutter. They need a recording of the light over time, not single readings.
