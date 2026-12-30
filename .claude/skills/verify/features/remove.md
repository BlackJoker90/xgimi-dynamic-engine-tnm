# Stop or remove the app

Both put the projector back first: laser, curves, DBLE and tone mapping are then as they were before the app. The page shows for each part whether it worked, and offers the removal only after all of them were read back.

## Sub-features

- `stop` ends the app and leaves it installed.
- `remove` puts everything back, then the projector asks whether to uninstall.
- `report` names each part and what is left to do.
- `retry` a part that failed can be put back once more.

## How to get to it (user POV)

- Choose **Settings**, then **Stop the app** or **Remove the app** at the end.
- On the projector, open the app and choose **ENGINE: ON** to end it.

## Driving it with verify.sh

Preconditions: the checks set `dble=1` themselves, so that there is something to put back.

- **Stop and remove.** `V page stop remove`. `put back after … ms`, `notices that the app is gone`, `the switch brings it back`.
- **When the projector refuses.** `V page restore`. A bad result cannot be hidden with Esc, and it can be put back once more, also with a PIN.
- **On the projector.** `V tv start`, then `V tv drive`: `its button ends the engine on the projector`, `and starts it again`.
- **What the projector got.** `V check C D F`. A refused part stops the removal, another picture mode is named, services that are gone are reported and not claimed.

## Gotchas

- DBLE belongs to a picture mode. In another mode the app cannot give it back and says which mode to choose.
- Removed in the Android settings, the app gets no chance to put anything back. No check can cover that.
