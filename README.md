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
- **A new web page** on port 8787, in German and English with a flag switch: the A/B switch, the settings with what each one does, a guided
  calibration (also at `/messen`), and ending or removing the app. The upstream page with every setting, HDR
  included, is at `/experte`.
- **A clean A/B comparison.** "Aus" holds the laser at the ceiling with an identity LUT and keeps native DBLE off,
  whatever the picture shows, even if the expert page lets native DBLE run. The page reports a switch as done only
  once laser and LUT are written, the laser output is open and native DBLE reads back as off.
  Double-pressing MUTE on the remote does the same.
- **The projector gets its own settings back.** Before the app changes native DBLE or HDR tone mapping, it stores
  the original value for that picture mode and signal. Ending or removing the app writes laser, LUT and those values
  back, reads them back, and names each part that did not take. A value stored during HDR can only go back while HDR
  plays; the page says so. Iris and Dolby Vision, set on the expert page, stay as set. The upstream app leaves DBLE off.
- **Only this page controls the projector.** The app answers only when opened by IP address, and takes no change from
  another website. Upstream answers every website.
- The status line in the picture is off by default.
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

The page writes this text. Gamma and primaries come from the raw profile of 2026-12-14; the level rows only show
the format. The first row's level must be the laser ceiling that the page shows. If "Prüfen" measures too bright at the lower levels,
raise gamma; if it measures too dark, lower it.

## Build

Needs JDK 17 or newer, the Android build tools and a platform `android.jar`. Without Android Studio, unpack
`build-tools_r36_macosx.zip` and `platform-36_r02.zip` from `https://dl.google.com/android/repository/`.

```
SDK_BT=<build-tools dir> SDK_JAR=<android.jar> KEY_DIR=<folder outside the repo> ./build.sh [--tests-only]
```

The signing key is created in `KEY_DIR` on the first build. Keep it: an update needs the same key.

## Try it without a projector

`simulator/run.sh serve` runs the real service against a simulated projector and serves the page at
`http://127.0.0.1:18787`. `simulator/run.sh check` and `simulator/run.sh page` run the scenarios and drive the page.

## Install

The firmware of the Titan Noir Max hides the developer options and has no app store. Its file manager is reported to
open files that end in `.apk1`, on firmware 1.2.54 to 1.3.44
([Lumen OS](https://github.com/Project-Lumen-OS/lumen-installer)); another
[source](https://avpedia.miraheze.org/wiki/XGIMI_Titan_Noir_Series) says that installing from a stick no longer works.
So the first installation needs a USB stick (FAT32 or exFAT) once, and no way without one is documented for this model.
Two routes, neither tried with this build yet:

1. **The app itself.** Copy `build/XgimiDynamicEngine-v….apk1` to the stick, open it in the projector's file manager
   and start the app once. That starts the web page. Double-pressing MUTE and the status line in the picture do not:
   they need permissions that only ADB can grant.
2. **Network ADB first.** Put SystemUI Tuner on the stick, also renamed to `.apk1`, and use it to switch on Network ADB
   (see the [upstream README](https://github.com/lawguyman/XgimiDynamicEngine)). After that the stick is no longer
   needed: this installs the app, grants the permissions, and installs every later version over the network:

```
./install-mac.sh <projector-ip>
```

It needs `adb` on the Mac (`brew install android-platform-tools`). A copy signed with another key (the upstream release) has to
be uninstalled first. The projector does not check ADB keys: turn Network ADB off again after installing, and never
forward port 5555 on the router.

## Remove

On the page: Einstellungen, "App entfernen". The app restores the projector first and asks for the uninstall only
when every part is confirmed. Do not uninstall it in the Android settings instead: Android gives the app no chance to
put DBLE and tone mapping back.

`./install-mac.sh <projector-ip> --uninstall` does the same over Network ADB and stops if a part is not restored.

## Fonts

DM Sans and Jost are under the SIL Open Font License, see `web/ui/*-OFL.txt`.
