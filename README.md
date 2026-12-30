<p align="center">
  <img src="docs/images/en/banner.png" width="100%" alt="Dynamic Engine: laser dimming for a calibrated picture, for the XGIMI Titan Noir Max">
</p>

<p align="center">
  <img src="docs/images/flag-en.svg" width="20" alt=""> <b>English</b>
  &nbsp;&nbsp;·&nbsp;&nbsp;
  <img src="docs/images/flag-de.svg" width="20" alt=""> <a href="README.de.md">Deutsch</a>
</p>

<p align="center">
  <a href="#off-and-on">Off and On</a> &nbsp;·&nbsp;
  <a href="#calibrate-the-laser">Calibrate</a> &nbsp;·&nbsp;
  <a href="#settings">Settings</a> &nbsp;·&nbsp;
  <a href="#install">Install</a> &nbsp;·&nbsp;
  <a href="#remove">Remove</a> &nbsp;·&nbsp;
  <a href="#for-developers">For developers</a>
</p>

Dynamic Engine is an app for the XGIMI Titan Noir Max. It dims the laser in dark scenes, so that black gets darker, and
corrects red, green and blue at every laser level, so that the picture stays as it was calibrated. You control it from
a web page on your phone, tablet or computer.

> [!NOTE]
> This is a test version. It has run on a real Titan Noir Max, but nothing has been measured with it yet. There the page
> disappeared several times, and the HDMI connection dropped out. Neither has been explained yet, and whether the app
> plays a part in the HDMI dropouts is open. The readings in the pictures are sample values.

## Off and On

One switch, for a clean A/B comparison.

<p align="center">
  <img src="docs/images/en/compare.png" width="680" alt="The page with dimming off and with dimming on">
</p>

- **Off** is your calibrated picture: full laser, no correction, XGIMI's own dimming (DBLE) off. Nothing moves, whatever
  is on the screen. The app does not read the picture either.
- **On** lets the laser follow the picture.
- **Confirmed by the projector** appears only when laser and picture curve are written and DBLE reads back as off.

Pressing Mute twice on the remote does the same as the switch. This needs [route B](#install) of the installation.

## Calibrate the laser

A dimmed laser also shifts the colour of white. The page guides you through measuring that once, with your own probe.

<p align="center">
  <img src="docs/images/en/calibrate.png" width="100%" alt="The calibration view explains the laser levels and checks whether everything is ready">
</p>

1. Hold a laser level from the page. The laser stays there until you release it.
2. Measure a grey test pattern and enter x, y and Y, or paste all three at once.
3. Repeat this for five levels and save. The app works out the levels in between.
4. Switch to **Check** and measure again with the correction on.

## Settings

Every setting says what it does and shows it in a small picture. One button brings back the recommended values.

<p align="center">
  <img src="docs/images/en/settings.png" width="100%" alt="The settings, each with a small picture, an explanation and its choices">
</p>

The page can be locked with a PIN. It comes in English and German; the flag switch is at the top right.

## Install

The Titan Noir Max has no app store and hides its developer options. The first installation therefore needs a USB stick
once (FAT32 or exFAT). There are two routes. Route A has worked on a Titan Noir Max, route B has not been tried yet.

If the original app is already installed, uninstall it first. It is signed with another key.

| | A: only the stick | B: over the network |
|---|---|---|
| **You need** | a USB stick | a USB stick once, then a Mac with `adb` |
| **You get** | the app and its web page | also Mute on the remote, the status line, and updates without the stick |

**Route A**

1. Take the `.apk1` file from the [releases](https://github.com/BlackJoker90/xgimi-dynamic-engine-tnm/releases) and copy it to the stick.
2. Open it in the file manager of the projector and start the app once.
3. Open `http://<projector-ip>:8787` on your phone.

A newer version should install over the old one in the same way and keep your settings. This has not been tried yet.

**Route B**

1. Put SystemUI Tuner on the stick, renamed to end in `.apk1`, and use it to switch on Network ADB. The
   [original project](https://github.com/lawguyman/XgimiDynamicEngine) describes how.
2. On the Mac, install `adb` with `brew install android-platform-tools`.
3. Clone this repository, put the `.apk` file from the [releases](https://github.com/BlackJoker90/xgimi-dynamic-engine-tnm/releases) into a folder named `build` in it, and
   run `./install-mac.sh <projector-ip>`. It also grants the permissions.
4. Switch Network ADB off again. The projector does not check who connects, so never forward port 5555 on your router.

<details>
<summary>What is known about the file ending <code>.apk1</code></summary>

<br>

The file manager is reported to open files that end in `.apk1` on firmware 1.2.54 to 1.3.44
([Lumen OS](https://github.com/Project-Lumen-OS/lumen-installer)). [Another source](https://avpedia.miraheze.org/wiki/XGIMI_Titan_Noir_Series)
says that installing from a stick no longer works. No way without a stick is documented for this model.

</details>

## If the page is gone

Open the app on the projector. Its start screen says how the app last ended, and so does the page at the end of
**Settings**, with a log for troubleshooting. After a crash the dimming stays off until you switch it on again.

## Remove

On the page, open **Settings** and choose **Remove the app**. The app first puts the projector back and checks every
part. Only when all of them are confirmed does the projector ask whether to delete it.

<p align="center">
  <img src="docs/images/en/remove.png" width="680" alt="The question before removing, and the report with every part confirmed">
</p>

> [!IMPORTANT]
> Do not uninstall it in the Android settings. There the app gets no chance to put DBLE and tone mapping back.

`./install-mac.sh <projector-ip> --uninstall` does the same over Network ADB and stops if a part is not back.

## For developers

<details>
<summary><b>What differs from the original</b></summary>

<br>

This is a build of [XgimiDynamicEngine](https://github.com/lawguyman/XgimiDynamicEngine) v1.11.0, made for one setup: iris
f/4, laser step 3 (level 300 of 1000), a madVR Envy that sends SDR with gamma 2.4 through a calibrated 3D LUT, DBLE off.

- **Full laser** follows the brightness slider. The firmware reads back about 1.15 times the applied level, which the
  original takes for a change by the user.
- **Calibration** per laser level. With it, SDR dims only as far as 99.5% of the pixels keep their exact light once the
  laser has settled, and each level gets its own curve for red, green and blue. A bright object that grows in without a
  cut takes up to 4 s to get its full light. The calibration applies while its highest level equals full laser. Without
  it, dimming behaves as in the original.
- **The bottom 14%** of the picture does not count, so that subtitles do not move the laser. The laser switches off on
  true black only.
- **A new page** on port 8787. The original page with every setting, HDR included, is at `/expert`.
- **The projector gets its own settings back.** Before the app changes DBLE or HDR tone mapping, it stores the original
  value for that picture mode and signal. A value stored during HDR can only go back while HDR plays; the page says so.
  Iris and Dolby Vision, set on the expert page, stay as set.
- **Only this page controls the projector.** The app answers only when opened by its IP address and takes no change from
  another website.
- **Only On reads the picture.** The original also reads it with its dynamics bypassed. If the projector refuses, the app
  asks again after 2 s, 4 s, 8 s and so on, at most every 10 minutes, where the original asks every 2 s.
- **After a crash** the engine stays off and the laser goes back to full power. The app keeps a log of its starts and
  ends.
- **Removed:** the updater inside the app, the low-laser RGB trim, the Windows scripts, and the write of the Dolby
  Vision Tmax setting at start. The status line in the picture is off by default.

</details>

<details>
<summary><b>Build</b></summary>

<br>

You need JDK 17 or newer, the Android build tools and a platform `android.jar`. Without Android Studio, unpack
`build-tools_r36_macosx.zip` and `platform-36_r02.zip` from `https://dl.google.com/android/repository/`.

```sh
export SDK_BT=path/to/build-tools
export SDK_JAR=path/to/android.jar
export KEY_DIR=path/outside/this/repository
./build.sh
```

This runs the unit tests, then builds and signs the app as `.apk` and `.apk1` in `build/`. With `--tests-only` it stops
after the tests. The signing key is created in `KEY_DIR` on the first build. Keep it: an update needs the same key.

</details>

<details>
<summary><b>Try it without a projector</b></summary>

<br>

The simulator runs the real service against a simulated projector. It needs `SDK_BT` and `SDK_JAR` as above.

| Command | What it does |
|---|---|
| `simulator/run.sh serve` | opens the page at `http://127.0.0.1:18787` |
| `simulator/run.sh check` | runs the scenarios: switching, restoring, failures |
| `simulator/run.sh page` | drives the page in Chrome, in both languages |
| `simulator/run.sh pictures` | draws the pictures of this README again |

</details>

<details>
<summary><b>Format of the calibration</b></summary>

<br>

The page writes this text. The dialog for removing the app offers it as a download, **Save a copy of the calibration**.

```
gamma 2.21                 # the projector's own response without a LUT, not the 2.4 target
red 0.7215 0.2788          # xy of the projector's own primaries, also without a LUT
green 0.1125 0.8253
blue 0.1365 0.0462
300 0.3127 0.3290 20.10    # laser level, then x y Y of the same grey pattern
200 0.3130 0.3270 17.30
```

Gamma and primaries were measured on a Titan Noir Max on 14 December 2026. The level rows here only show the format.
The first one must be full laser. If **Check** measures too bright at the lower levels, raise gamma; if it measures too
dark, lower it.

</details>

## Credits and licence

Based on [XgimiDynamicEngine](https://github.com/lawguyman/XgimiDynamicEngine) by lawguyman, under the
[MIT licence](LICENSE). The fonts DM Sans and Jost are under the SIL Open Font License
([DM Sans](web/ui/DM-Sans-OFL.txt), [Jost](web/ui/Jost-OFL.txt)). This is a private project and not affiliated with
XGIMI or madVR.
