<p align="center">
  <img src="docs/images/en/banner.png" width="100%" alt="Dynamic Engine: laser dimming for a calibrated picture, for the XGIMI Titan Noir Max">
</p>

<p align="center">
  <img src="docs/images/flag-en.svg" width="20" alt=""> <b>English</b>
  &nbsp;&nbsp;·&nbsp;&nbsp;
  <img src="docs/images/flag-de.svg" width="20" alt=""> <a href="README.de.md">Deutsch</a>
</p>

<p align="center">
  <a href="#what-is-better">What is better</a> &nbsp;·&nbsp;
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
> This is a test version. It runs on one real Titan Noir Max with firmware 1.3.44, and all readings come from that one. The
> HDMI connection dropped out there until HDMI was set to compatibility on the projector; whether the app plays a part is
> open. The readings in the pictures are sample values.

## What is better

Every line says how it is known. All numbers, the ones that speak against this app too, and the way to measure them on your
own screen are in [Measurements](docs/measurements.md).

| | This app | Compared with | How it is known |
|---|---|---|---|
| **Deepest black** | 0.011 cd/m² at level 25 (2.4 times darker), down to 34.8% light at level 3 | 0.027 with dimming off | **measured**, laser held at level 25 (table 3) and 30% grey at level 3 (table 1) |
| **Black window in a dark picture** | 0.014 cd/m², 2.1 times darker | 0.029 with dimming off, 0.012 with XGIMI's DBLE | **measured**, 10% grey around it. With a bright surround neither gains anything |
| **Colour against XGIMI's DBLE** | ΔE2000 0.5 in the same series | 9.2 with DBLE High: green is missing | **measured**, 30% grey |
| **Grey stays calibrated** | ΔE2000 0.6 on average at the lowest laser level | 0.6 with dimming off, the projector's own drift | **measured**, 30% grey, up to 6 minutes at that level |
| **Black in dark scenes, on average** | 56% reactive (55% with lookahead + Max) | 81% with the original | calculated from eight films |
| **Grey jumps by more than 3%** | 0.2/min reactive, 0.02/min with lookahead | 8.2/min with the original | calculated, worst case |
| **Grey flutters by more than 1%** | 1.3% reactive, 0.02% with lookahead (calibrated) | 11% with the original | calculated, worst case |
| **Colour of white at each level** | corrected by your own readings, ΔE2000 0.5 or less after adjusting the lowest one | about 5.7 at the lowest level without calibration | **measured**; the 5.7 is calculated from the readings |
| **Pumping and black, by eye** | none visible any more, clearly deeper black | earlier versions of this app | seen by the owner on 30 December 2026 |

"The original" is v1.11.0 of [XgimiDynamicEngine](https://github.com/lawguyman/XgimiDynamicEngine), on which this app is
built. It can go as deep in black, but was at its lowest level for 0.5% of the time in the films, this app for 12%. It
corrects colour with one fixed table for every projector. It has not been measured here, and newer versions are not compared,
because their source is not published.

What it costs:

- Without a film map (reactive mode), after a cut from very dark to very bright the picture needs about three seconds for
  its full light (brightest parts more than 10% too dark 9% of the time, 6% with the original, calculated). With a NAS film
  lookahead map that drops to 4.4% while cutting fine flutter >0.5% more than fourfold.
- HDR is not dimmed. The original does that.

## Off and On

One switch, for a clean A/B comparison.

<p align="center">
  <img src="docs/images/en/compare.png" width="680" alt="The page with dimming off and with dimming on">
</p>

- **Off** is your calibrated picture: full laser, no correction, XGIMI's own dimming (DBLE) off. Nothing moves, whatever
  is on the screen. The app does not read the picture either.
- **On** lets the laser follow the picture.
- **Confirmed by the projector** appears only when laser and picture curve are written and DBLE reads back as off.

Pressing Mute twice on the remote does the same as the switch, once the app is [allowed to stay on](#install).

## Calibrate the laser

A dimmed laser also shifts the colour of white. The page guides you through measuring that once, with your own probe.

No probe? The app dims all the same. It works out the light of each level from the currents that your laser reports. That
comes close, but it is not measured, and the colour of white is not corrected. On the projector we measured, that makes grey
about 7% too bright at the lowest level (calculated) and slightly reddish. The page says so until you calibrate.

<p align="center">
  <img src="docs/images/en/calibrate.png" width="100%" alt="The calibration view explains the laser levels and checks whether everything is ready">
</p>

1. Hold a laser level from the page. The laser stays there until you release it.
2. Measure a grey test pattern and enter x, y and Y, or paste all three at once.
3. Repeat this for six levels (including level 3 for the deepest black) and save. The app works out the levels in between.
4. Switch to **Check** and measure again with the correction on.

[Measurements](docs/measurements.md#how-to-measure) has every step in detail.

## Settings

Every setting says what it does and shows it in a small picture. One button brings back the recommended values.

<p align="center">
  <img src="docs/images/en/settings.png" width="100%" alt="The settings, each with a small picture, an explanation and its choices">
</p>

The page can be locked with a PIN. It comes in English and German; the flag switch is at the top right.

### Film lookahead (NAS + madVR Envy)

If your films live on a NAS (including HDR10 files tone-mapped to SDR by a madVR Envy), you can pre-scan them into compact
~250 KB `.deng` maps (with embedded JPEG cover art) using `tools/scan-nas.py` — or the hardware-accelerated native C
scanner `tools/deng-fast.c` (Apple VideoToolbox on macOS, Intel QuickSync VAAPI on Linux/Synology).

You can either upload individual `.deng` maps under **Settings → Film lookahead**, or run the 24/7 LAN matcher
(`tools/nas-matcher.py` or the ready-made QuickSync stack in `tools/docker/`) and enter `http://<nas-ip>:8788` once under
**Settings → Film lookahead → NAS address** (a live status badge confirms the connection and indexed film count).

During playback the app locks onto the film within ~5 seconds via a tone-map-invariant 64-bit spatial fingerprint, shows
the movie poster, title, playback time (and **Paused** state when paused) on **Control**, and plans the laser 10 seconds
ahead at the same 12 Hz rate. Without a map it falls back seamlessly to the reactive rule.

## Install

The Titan Noir Max has no app store, so the app comes from a USB stick (FAT32 or exFAT).
That is needed once. After that, [updates](#update) go over the page.

If the original app is already installed, uninstall it first. It is signed with another key.

1. Take the `.apk1` file from the [releases](https://github.com/BlackJoker90/xgimi-dynamic-engine-tnm/releases) and copy it to the stick.
2. Open it in the file manager of the projector and start the app.
3. Look at the line under the title. After a few seconds it turns green: the app stays on, also when you leave it.
4. Open `http://<projector-ip>:8787` on your phone. The address is at the end of the list on the start screen.

This has worked on one Titan Noir Max with firmware 1.3.44: the app was still running more than an hour after it was left.
That it comes back after a restart has so far been checked on virtual devices only.

To stay on, the app switches on its own accessibility service, and does so again at every start. Android warns that such
a service could read what you type. This one hears the keys of the remote, reacts to these and records none:

| Key | What happens |
|---|---|
| Mute twice | dimming on or off |
| Star twice; Menu, Settings or Info twice or held | a small panel with settings opens over the picture |
| Back held | the status line in the picture on or off |

<details>
<summary>If the line stays yellow</summary>

<br>

Then this projector does not let the app switch the service on, and closes the app about a minute after you leave it.

If the start screen shows the button **Keep the app on**, press it, go to the very bottom of the list, choose **XGIMI
Dynamic Engine** and switch it on.

Without the button it takes a Mac once. This way has only been checked on virtual devices.

1. Download [SystemUI Tuner 362](https://github.com/zacharee/Tweaker/releases/tag/362), rename the file to
   `SystemUITuner.apk1` and copy it to the stick. Install and open it on the projector, and press **OK** when it asks
   about USB debugging. According to the [original project](https://github.com/lawguyman/XgimiDynamicEngine), this
   switches on Network ADB. Keep it for later updates.
2. On the Mac, install `adb` with `brew install android-platform-tools`.
3. Download this repository and the `.apk` file from the [releases](https://github.com/BlackJoker90/xgimi-dynamic-engine-tnm/releases). In the folder of the
   repository, run `./install-mac.sh <projector-ip> <path to the .apk file>`. It installs the app, grants the permissions
   and says at the end whether the app stays on.
4. Close Network ADB again with the command the script prints. The projector does not check who connects, so never
   forward port 5555 on your router.

Android 14 is [reported](https://github.com/bernhardberger/tvheadend-player/issues/52) to lock the service again when an
update comes from a file. If the line is yellow after an update from the stick, repeat these steps.

</details>

<details>
<summary>What is known about the file ending <code>.apk1</code></summary>

<br>

The file manager is reported to open files that end in `.apk1` on firmware 1.2.54 to 1.3.44
([Lumen OS](https://github.com/Project-Lumen-OS/lumen-installer)). [Another source](https://avpedia.miraheze.org/wiki/XGIMI_Titan_Noir_Series)
says that installing from a stick no longer works. No way to install the app for the first time without a stick is
documented for this model.

</details>

## Update

From `2.0.0` on, the app updates over the page. If yours is older, install the new version from the stick over it, once.

1. Download the file of the newer version from the [releases](https://github.com/BlackJoker90/xgimi-dynamic-engine-tnm/releases)
   to your phone or computer. `.apk` and `.apk1` both work.
2. On the page, open **Settings** and choose **Install an update** at the top. The page names the version in the file and
   the one that is running.
3. Choose **Install**. What comes next depends on the projector, and the page tells you:

| The projector | What you do |
|---|---|
| lets the app install updates | nothing, the new version answers after a few seconds |
| asks for permission | allow it for **XGIMI Dynamic Engine** with the remote and choose **Update** |
| has no page for that permission, or cannot show its question | open the file with the projector's own file manager: the page has already put it into the `Download` folder |

Your settings and the calibration stay. Android takes a file only if it is this app, newer and signed with the same key.
If it refuses the file, the page says why and the old version keeps running.

On the Titan Noir Max with firmware v1.3.44 the last row applies, and an update has worked there that way. The others have
been checked on virtual Android 14 TVs. `./install-mac.sh` gives the permission along with the others.

## If the page is gone

Open the app on the projector. Its start screen says whether the app stays on and how it last ended. So does the page at
the end of **Settings**, with a log for troubleshooting. After a crash the app comes back by itself after about a second,
and the dimming stays off until you switch it on again. If it keeps crashing, each wait is longer than the last. Opening
the app ends the wait.

After a forced stop, in the settings or by a clean-up of the projector, Android keeps every app off until you open it.

To end the app for good, use **Stop the app** or **Remove the app** on the page.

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
The list compares it with that version. The original has moved on since.

- **Full laser** follows the brightness slider. The firmware reads back about 1.15 times the applied level, which the
  original took for a change by the user, until v1.12.3 repaired it.
- **Calibration** per laser level. SDR dims only so far that the highlights together lose at most 0.06% of the light of a
  white picture. Everything else stays exact, because each level gets its own curve for red, green and blue. The
  calibration applies while its highest level equals full laser. With HDR the laser stays full.
- **Without a calibration** the app works out the light of each level from the currents of the three lasers, which the
  projector reports: light grows with the current above a threshold. Two published measurements of a Titan Noir Max differ
  by three quarters at the lowest level, so no fixed table fits every unit. The currents of two units give both:
  [this one](https://www.laurentwillen.com/en/test-reviews/projectors-tests-reviews/xgimi-titan-noir-max-test-review/)
  within 5% up to level 500, [this one](https://us.xgimi.com/blogs/buying-guide/titan-noir-max-review-test-on-contrast-noise-calibration)
  within 3%. No colour is corrected. The original works with a fixed table.
- **The light glides at 12 Hz — and looks 10 seconds ahead with a film map.** Without a film map it rises only while the
  current picture needs more, holds briefly across short dips (0.4 s, or 1 s on short black), and sinks smoothly down to
  level 25 (or hardware level 3 with **Max**). When locked onto a pre-scanned NAS `.deng` map, a receding-horizon
  dynamic-programming planner previews the next 10 seconds at the same 12 Hz rate — raising the laser gently ahead of
  bright cuts while sinking deeper and calmer in dark scenes. There are no speed settings.
- **Laser and curves change together.** They are written at the same time. One after the other, as in the original, grey
  flashes or dips for a moment whenever the light changes.
- **The bottom 14%** of the picture does not count, so that subtitles do not move the laser. The laser switches off after
  a second of true black only, and the first picture after it has its full light at once. A shorter black does not change
  the light.
- **A new page** on port 8787. The original page with every setting, HDR included, is at `/expert`.
- **The projector gets its own settings back.** Before the app changes DBLE or HDR tone mapping, it stores the original
  value for that picture mode and signal. A value stored during HDR can only go back while HDR plays; the page says so.
  Iris and Dolby Vision, set on the expert page, stay as set.
- **Only this page controls the projector.** The app answers only when opened by its IP address and takes no change from
  another website.
- **Only On reads the picture.** The original also reads it with its dynamics bypassed. If the projector refuses, the app
  asks again after 2 s, 4 s, 8 s and so on, at most every 10 minutes, where the original asks every 2 s.
- **It stays running.** A permanent service is not enough: a Titan Noir Max on firmware 1.3.44 ranked the app as unused
  and ended it. Android does not do that to an app with a connected accessibility service.
- **After a crash** the engine stays off and the laser goes back to full power. The app ends itself on an error in its own
  code, because Android would hold it back for half an hour after the second one within two minutes. An error in the
  projector's native code cannot be caught this way: on virtual devices the half hour began with the second or third. It
  keeps a log of its starts and ends.
- **The star key** keeps its own function on the first press. The original swallows it.
- **Removed:** the updater that loads from GitHub ([here you choose the file yourself](#update)), the low-laser RGB trim, the Windows scripts, and the write of the Dolby
  Vision Tmax setting at start. The status line in the picture is off by default.

</details>

<details>
<summary><b>Version numbers</b></summary>

<br>

The numbers are `MAJOR.MINOR.PATCH`. PATCH repairs something. MINOR adds something or changes the picture. MAJOR changes so
much that you should read the notes first. A version that still has to prove itself on the projector ends in `-beta.1`,
`-beta.2` and so on.

Since `2.0.0` this project counts on its own. Before, as in `1.11.0-tnm.8`, the first part was the version of the original.
Set `versionName` and `versionCode` in `AndroidManifest.xml` and `VERSION` in `WebControlServer.java`. `build.sh` stops if
they do not fit together and names the right `versionCode`.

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
| `simulator/run.sh films` | calculates black, jumps and flutter over eight films, next to [the published values](docs/measurements.md#calculated). It needs small pictures of the films, which are not in this repository: [format](simulator/films/FilmBench.java) |

[`.claude/skills/verify`](.claude/skills/verify/SKILL.md) puts these together with a virtual Android TV and lists for every feature how
to prove that it works.

`git config core.hooksPath hooks`, once per clone, lets a push through only after all checks have passed on the commits
that go out. That takes about a minute.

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
