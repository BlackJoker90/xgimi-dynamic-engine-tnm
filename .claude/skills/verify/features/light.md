# The light

In dark scenes the laser goes down and the curves lift the picture by the same amount, so black gets darker and everything else stays. Nothing of this may be visible as a step. Only a completely black picture switches the laser off.

## Sub-features

- `glide` light and curves move together at 12 Hz (exact beta.10 reactive rule without a film map, or 10 s receding-horizon DP lookahead when locked onto a NAS/recorded `.deng` map), down to floor 25 (default) or hardware level 3 (`Max`), without steps.
- `black` after a second of black the laser goes off; the next picture has its light at once.
- `short` a black shorter than a second changes nothing.
- `whole` when the projector refuses one part, the light on the screen stays as it is.
- `hdr` with HDR the laser stays full.

## How to get to it (user POV)

- Switch dimming on and watch a film.
- The page shows it under **Control**: laser level, brightest spot, light left in black.

## Driving it with verify.sh

Preconditions: for the TV, `V tv start`.

- **The rules, picture by picture.** `V tests`.
- **Against the simulated projector.** `V check A G H I`. `a short black between two bright scenes moves nothing`, `light and curves stay together until the laser is off`.
- **The built app with real timing.** `V tv drive`: `the light has no steps`. It follows six scenes for 25 s and fails above 5% of light or 3% of grey between two pictures.

## Gotchas

- **None of this is the projector.** When exactly it changes laser and curves is not known, and that decides whether a step can be seen. Never report "no jumps" from here, only "no steps in what the app writes".
- The largest step counts, not the average. Leave out pictures more than 250 ms apart: something else held them up.
- Laser level is not light. Use `lightPct`, and `lightPct` times `gain` for grey.
