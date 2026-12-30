# XgimiDynamicEngine, private Titan Noir build

A private build of [XgimiDynamicEngine](https://github.com/lawguyman/XgimiDynamicEngine) v1.11.0 by lawguyman
(MIT, see `LICENSE`) for one setup: XGIMI Titan Noir Max, iris f/4, laser step 3 (ceiling 300 of 1000), a madVR
Envy sending SDR gamma 2.4 through a calibrated 3D LUT, native DBLE off. The aim is that dimming the laser never
moves the picture away from the calibrated state.

## What differs from upstream

- **Laser ceiling** comes from the brightness slider. The firmware reads back about 1.15x the applied level,
  which upstream takes for a user change.
- **Calibration** of the laser: measured white per laser level. With it, SDR dims only as far as 99.5 % of the
  pixels keep their exact light once the laser has settled, and each level gets its own R, G and B curve. A bright
  object that grows in without a cut takes up to 4 s to get its full light. The bottom 14 % of the picture does not
  count, so that subtitles do not move the laser; set the subtitle mask to 0 % to include it. The full-frame
  blackout then reacts to true black only. The calibration applies when its highest level equals the current laser
  ceiling. Without it, dimming behaves as upstream.
- **`/messen`** on the web remote: hold the laser at a level (raw or corrected) and paste the measurements.
- Removed: the in-app updater, the low-laser RGB trim, the Windows scripts, and the write of the Dolby Vision
  Tmax setting at engine start.

## Calibration text

```
gamma 2.21                 # the projector's own response without any LUT, not the 2.4 target
rot 0.7215 0.2788          # xy of the projector's own primaries, also without any LUT
gruen 0.1125 0.8253
blau 0.1365 0.0462
300 0.3127 0.3290 20.10    # laser level, x y Y of the same grey patch, identity LUT
200 0.3130 0.3270 17.30
```

Gamma and primaries come from the raw profile of 2026-12-14; the level rows only show the format. The first row's
level must be the laser ceiling that `/messen` shows. If "korrigiert" measures too bright at the lower levels,
raise gamma; if it measures too dark, lower it.

## Build

Needs JDK 17 or newer, the Android build tools and a platform `android.jar`.

```
SDK_BT=<build-tools dir> SDK_JAR=<android.jar> KEY_DIR=<folder outside the repo> ./build.sh [--tests-only]
```

The signing key is created in `KEY_DIR` on the first build. Keep it: an update needs the same key.

## Install

```
./install-mac.sh <projector-ip>
./install-mac.sh <projector-ip> --uninstall
```

Needs `adb` and Network ADB enabled on the projector. A copy signed with another key (the upstream release) has to
be uninstalled first. The projector does not check ADB keys, so never forward port 5555 on the router.
