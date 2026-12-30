# Measurements

**English** · [Deutsch](measurements.de.md)

What this app does to the picture, how that is known, and how to measure it on your own screen.

> [!IMPORTANT]
> Nothing has been measured with a probe yet. Until the tables under [Measured](#measured) are filled in, every number
> here is estimated or calculated.

## Measured

Rig: XGIMI Titan Noir Max, firmware 1.3.44, iris f/4, laser step 3 (level 300 of 1000), SDR, madVR Envy with a calibrated
3D LUT, 120" screen with gain 1.0. Probes: JETI specbos 2501, Admesy Prometheus.

**1. Light and white at each laser level**, without correction. This is the calibration itself.

| Laser level | x | y | Y (cd/m²) | Share of full laser | Estimated before |
|---|---|---|---|---|---|
| 300 | – | – | – | 100% | 100% |
| 200 | – | – | – | – | – |
| 100 | – | – | – | – | 54.5% |
| 50 | – | – | – | – | 43.1% |
| 25 | – | – | – | – | 37.4% |
| 300 again | – | – | – | – | 100% |

**2. The same grey with the correction on.** It should not change.

| Laser level | x | y | Y (cd/m²) | Difference from 300 |
|---|---|---|---|---|
| 300 | – | – | – | – |
| 25 | – | – | – | – |

**3. Black with the laser held**

| Laser level | Black (cd/m²) | Share of 300 |
|---|---|---|
| 300 | – | 100% |
| 25 | – | – |

**4. Black and grey while the app decides by itself.** A window in the middle, 10% of the picture, in a grey surround.

| Window | Surround | Dimming off | This app | XGIMI's DBLE High |
|---|---|---|---|---|
| black | 10% grey | – | – | – |
| black | 40% grey | – | – | – |
| black | 80% grey | – | – | – |
| black | 100% white | – | – | – |
| 30% grey: x, y, Y | black | – | – | – |

**5. The calibrated picture**, the same patches three times

| | Dimming off | This app | XGIMI's DBLE High |
|---|---|---|---|
| ΔE2000, average | – | – | – |
| ΔE2000, largest | – | – | – |

## Calculated

The app's own code watched 83 minutes from eight films: Tears of Steel, Sintel, Charge, Cosmos Laundromat, Spring, Sprite
Fright, Night of the Living Dead and The Last Man on Earth. The same was done with the original, v1.11.0. A model of the
projector turned the laser levels and curves of both into light. Done on 30 December 2026 with 2.0.0-beta.9. The tool is
not part of this repository.

| | Unit A: this app | Unit A: original | Unit B: this app | Unit B: original |
|---|---|---|---|---|
| Black in pictures that need less than 80% of the light (1 = not dimmed) | **0.57** | 0.81 | **0.68** | 0.89 |
| At the lowest laser level, share of the time | **12.4%** | 0.5% | **42.1%** | 0.5% |
| Grey jumps by more than 3% within 0.2 s, times a minute | **0.2** | 8.2 | **0.0** | 3.9 |
| Grey flutters by more than 1%, share of the time | **1.1%** | 11.3% | **0.1%** | 4.2% |
| Grey flutters by more than 0.5%, share of the time | 18.6% | 18.4% | **4.3%** | 9.0% |
| The brightest parts are more than 10% too dark, share of the time | 9.2% | **6.4%** | 4.3% | **2.4%** |
| Light missing over all films | 0.76% | **0.58%** | 0.32% | **0.23%** |

- **Both apps** go down to the same lowest level, 25. Up to 30 counts as reached.
- **Units A and B** are two real projectors whose laser currents differ. A is the one of the rig above.
- **Jumps and flutter** are the worst of 21 cases: the laser changes 0.05 s before to 0.1 s after its curves, and starts to
  shine at a current up to 15% lower or higher than assumed. How late it really is has not been measured.
- **The original** here is v1.11.0, on which this app is built. Its app files have moved on to v1.13.4, but the source in its
  repository has not changed since v1.11.0. So the newer versions are not compared.

## Estimated

The light of the laser levels in the first table comes from the currents that the projector reported on 30 December 2026.
At the lowest level 37.4% is left, so black would be about 2.7 times darker. That holds for laser step 3, whose full light is
level 300. With another laser step the share is different.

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

**4. The app decides.** Show a window of 10% (Patch Size) in a grey surround (BG Colour) and measure in the middle. Wait 20
seconds after every change, because the light sinks slowly. Note the laser level that the page shows. Take all the patterns
with **Off** first, then with **On**.

- Never use a completely black picture here: after a second the laser goes off, and you measure the room.
- The surround throws stray light into the window, with **Off** and **On** alike. The brighter it is, the less of the darker
  laser shows in the reading. It shows best with 10% grey and in step 3.
- Keep the last surround, 100% white. There the laser stays full and black gains nothing. That belongs in the result.

**5. The calibrated picture.** Run your usual verification with **Off** and again with **On**, with 4 seconds of delay before
each reading (Extra Delay). White needs about three seconds after a dark patch. With **On**, the laser is off on a completely
black patch.

**6. DBLE, last of all.** Choose **Stop the app** in the settings, set DBLE to High in the projector's picture menu, and repeat
steps 4 and 5. Then set DBLE to off and open the app on the projector again. Your calibration is still there.

**Not covered:** jumps and flutter. They need a recording of the light over time, not single readings.
