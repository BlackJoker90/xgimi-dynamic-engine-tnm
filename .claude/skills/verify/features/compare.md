# Compare with and without dimming

One switch turns dimming on and off. Off is neutral: full laser, straight curves, DBLE off. The page says "Confirmed by the projector" only after reading that back.

## Sub-features

- `switch` turns dimming on and off and names the state.
- `confirm` appears only when the projector took it.
- `light` shows how much light is left in black, now and over the last minute.
- `second` a second device follows.
- `trouble` names what is wrong: copy protection, HDR, XGIMI mode, missing services, no connection.
- `remote` pressing Mute twice does the same as the switch.

## How to get to it (user POV)

- Open the page. **Control** is the first view.
- Press Space or Enter on the switch.
- Press Mute twice on the remote.

## Driving it with verify.sh

Preconditions: none beyond the baseline.

- **Switch with the mouse, on two devices.** `V page control`. `On confirmed after … ms`, `Off shows 100%`, `a second device follows`, `9 quick taps end at On`. Pictures `control-2-on.png` and `control-3-off.png`.
- **Switch with keys, and without motion.** `V page keyboard calm motion`.
- **When the projector does not answer.** `V page stuck trouble hdr`. Each notice names its reason and neither side is marked.
- **What the projector got.** `V check A B E`. Off moves nothing over four scenes and reads no picture; what does not come back is never confirmed.
- **Remote.** `V check A`: `remote: double MUTE switches off`. It calls what the key calls; the key itself is not pressed.

## Gotchas

- The first `On` takes longer than the later ones. Wait for the confirmation, never for a time.
- `0%` light means that the laser is off because the picture is black, not that something is broken.
