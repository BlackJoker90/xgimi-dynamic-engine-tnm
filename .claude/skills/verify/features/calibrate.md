# Calibrate

The user measures white at five laser levels, and the app then keeps red, green and blue where they are at full laser. Without a calibration it dims too, after the laser currents, and says that this is less precise.

## Sub-features

- `hold` keeps a level still while the probe measures.
- `enter` takes x, y and Y, one by one or pasted.
- `save` checks the values and names a wrong one at its level.
- `check` measures again with the correction on.
- `draft` keeps unsaved values over a reload and a change of language.
- `without` dims without a calibration and says so.

## How to get to it (user POV)

- Choose **Calibrate** in the header.
- Open the page with `/calibrate` or `/#calibrate`.
- Choose **Go to calibration** in the notice on **Control**.

## Driving it with verify.sh

Preconditions: the readings in the checks are invented. They prove the way, not the numbers.

- **Measure, save, check.** `V page calibrate`. `level 100 held`, `pasting fills all three`, `a wrong value is named at its level`, `saved and active`, `measures with correction`.
- **Come back later.** `V page draft oldtext limit`.
- **No calibration, or one for another brightness.** `V page currents`. It dims all the same, and the notice says what is missing.
- **The arithmetic.** `V tests`.

## Gotchas

- While a level is held, the picture must not move the laser, and the remote must not end it: `V check B`.
- A calibration counts for one brightness step of the projector. Another step makes it inactive, not wrong.
