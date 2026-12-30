# Verification map of XGIMI Dynamic Engine

What the user can do, how they get there, and how to prove it. Read this first, then the file of the feature. `V` stands
for `.claude/skills/verify/verify.sh`.

## Baseline

- `V doctor` ends without `MISS`.
- Every page check starts a simulator of its own: engine off, scene `film`, native DBLE off, no calibration, no PIN,
  page in English. A check sets everything else itself.
- The simulated projector is a Titan Noir Max at laser step 3: 300 of 1000 is full power.
- Run `V all` and `V tv drive` alone. With other heavy work beside them, checks fail that are fine.

## Conventions

- Names of page checks and letters of simulator parts are literal. An unknown one fails.
- `V page a b` runs only those. Each `ok` line names what was seen, each `FAIL` line what was there instead.
- Endpoints set the stage. The action itself is a click, a key or a file on the page.
- Pictures ending in `-390` are the phone, the others the computer.

## Proof and skip reporting

- Report the command, the result, and the evidence folder. Open the pictures.
- If something cannot be reached, name the command and what is missing. Another way in does not prove this one.

## Features

- [Compare with and without dimming](compare.md): the switch, its confirmation, what the page says when it cannot work.
- [Settings, PIN and language](settings.md)
- [Calibrate](calibrate.md): measuring white at each level, and dimming without a calibration.
- [Update over the page](update.md)
- [Stop or remove the app](remove.md): the projector gets its own settings back.
- [The light](light.md): deep black without visible steps.
- [Stay on](stay-on.md): starting, coming back after an end, a restart or an update.

## Not covered by anything here

- The real projector: its picture, the timing of laser and curves, its file manager, its remote.
- The expert page (`/expert`), and HDR beyond "the laser stays full".
- The panel over the picture (Star twice, or Menu, Settings or Info twice) and the status line in the picture.
- The app on a TV that lets it install updates by itself. The simulator plays that answer, no real Android does.
